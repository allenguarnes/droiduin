//! A GPU decoder context made ready in the background for a stream that software decodes
//! meanwhile (`Decoder::software_until`), which follows the stream there until it takes over.
//!
//! A hardware context sets up the driver's side of its decoding at its first picture: the
//! pool of picture surfaces and the driver's decoder. With nvidia-vaapi-driver at 1080x1920
//! that is about 14 ms of surfaces and 16 ms of `cuvidCreateDecoder` in an idle process, and
//! 40 to 75 ms in an app that plays video, which the stream's first picture would wait for.
//! Here a thread waits for the device to open, opens the context and decodes what the stream
//! gave software ([`Preparing::push`]) from an access point on, dropping the pictures. Once
//! it has decoded all of it, the context has every reference the stream's next packet needs
//! and decodes on from there ([`Preparing::take`]): the stream need not reach another access
//! point, which may be seconds away or never come.

use std::{
    collections::VecDeque,
    ffi::{CStr, c_int},
    sync::{Arc, Condvar, Mutex, MutexGuard},
    time::Instant,
};

use super::{
    super::{
        api::{self, Api, Ptr},
        encoders::Family,
        layout::{self, frame, packet},
    },
    Open, vaapi,
};

/// Bytes and packets the context may be behind by: past either, it starts again at the
/// stream's next access point. A device that opens slowly (0.45 s) leaves far less.
const MOST_BYTES: usize = 32 << 20;
const MOST_PACKETS: usize = 240;
/// Packets the context may take without giving a picture before it counts as failed: more
/// than any stream's reorder delay (16 pictures).
const UNPROVEN_LIMIT: usize = 48;

/// A context following a stream; its thread frees what it made if this is dropped first.
pub(crate) struct Preparing {
    shared: Arc<Shared>,
}

/// An open hardware context, freed with this unless taken apart ([`Prepared::into_parts`]),
/// with what it decodes with.
pub(crate) struct Prepared {
    api: &'static Api,
    /// `AVCodecContext *`.
    ctx: Ptr,
    open: Option<Open>,
}

// SAFETY: the context and the codec pointer in `open` are used by one thread at a time: the
// preparing thread until it stores them, then the decoder's.
unsafe impl Send for Prepared {}

struct Shared {
    state: Mutex<State>,
    /// Told of a packet for the thread, and of its end.
    wake: Condvar,
}

impl Shared {
    fn lock(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }
}

#[derive(Default)]
struct State {
    /// What the context has yet to decode.
    feed: VecDeque<Packet>,
    bytes: usize,
    /// The stream went on without the context: it waits for an access point.
    behind: bool,
    /// The context, while it has nothing to decode.
    idle: Option<Follower>,
    failed: Option<String>,
    /// The context was taken, or its decoder is gone.
    gone: bool,
}

struct Packet {
    data: Vec<u8>,
    pts_us: i64,
    /// An access point the context starts at, forgetting what came before.
    start: bool,
}

impl State {
    fn add(&mut self, data: &[u8], pts_us: i64, access: bool) {
        // An access point spares the context what it has not decoded yet.
        let start = access && (self.behind || !self.feed.is_empty());
        if start {
            self.lose();
            self.behind = false;
        }
        if self.behind {
            return;
        }
        if self.feed.len() >= MOST_PACKETS || self.bytes + data.len() > MOST_BYTES {
            self.lose();
            return;
        }
        self.bytes += data.len();
        self.feed.push_back(Packet {
            data: data.to_vec(),
            pts_us,
            start,
        });
    }

    fn next(&mut self) -> Option<Packet> {
        let p = self.feed.pop_front()?;
        self.bytes -= p.data.len();
        Some(p)
    }

    /// The stream's next packet is not the one after what the context decodes.
    fn lose(&mut self) {
        self.feed.clear();
        self.bytes = 0;
        self.behind = true;
    }
}

impl Preparing {
    /// Starts preparing `ctx` (a context of [`Open`]'s decoder for FFmpeg codec `name`, with
    /// the stream's parameters, not open) to decode with `family` the stream whose packets
    /// are [`push`](Self::push)ed. `None` when no thread starts (`ctx` is freed).
    pub(crate) fn start(
        api: &'static Api,
        family: Family,
        name: &'static CStr,
        ctx: Ptr,
    ) -> Option<Self> {
        let shared = Arc::new(Shared {
            state: Mutex::new(State {
                behind: true,
                ..State::default()
            }),
            wake: Condvar::new(),
        });
        let theirs = Arc::clone(&shared);
        // An address: the context goes to the thread before it has a device.
        let unopened = ctx as usize;
        let started = std::thread::Builder::new()
            .name("codec-prepare".into())
            .spawn(move || {
                let end =
                    open(api, family, name, unopened).and_then(|p| follow(p, family, &theirs));
                if let Err(why) = end {
                    let mut state = theirs.lock();
                    state.lose();
                    state.failed = Some(why);
                }
            });
        if started.is_err() {
            // SAFETY: the closure that owned it never ran; nothing else has it.
            let mut ctx = ctx;
            unsafe { (api.avcodec_free_context)(&mut ctx) };
            return None;
        }
        Some(Self { shared })
    }

    /// Gives the context a packet the stream's decoder took; `access`: a context can start
    /// at it.
    pub(crate) fn push(&self, data: &[u8], pts_us: i64, access: bool) {
        self.shared.lock().add(data, pts_us, access);
        self.shared.wake.notify_one();
    }

    /// The stream was flushed: its next packets do not follow those before.
    pub(crate) fn lose(&self) {
        self.shared.lock().lose();
    }

    /// Why the context could not be made or does not decode the stream.
    pub(crate) fn failed(&self) -> Option<String> {
        self.shared.lock().failed.take()
    }

    /// The context, for the stream's next packet: with `fresh` an access point, for which it
    /// is flushed, else once it has decoded every packet before. `None` until then, and
    /// after it was taken.
    pub(crate) fn take(&self, fresh: bool) -> Option<Prepared> {
        let mut state = self.shared.lock();
        if !fresh && (state.behind || !state.feed.is_empty()) {
            return None;
        }
        // One that gave no picture yet may still fail.
        let mut f = state.idle.take_if(|f| f.pictures > 0)?;
        state.gone = true;
        drop(state);
        self.shared.wake.notify_one();
        if fresh {
            f.restart().ok()?;
        }
        f.p.take()
    }

    /// Waits until the context has decoded all it was given, or failed (tests).
    #[cfg(test)]
    pub(crate) fn wait(&self) {
        let idle = |s: &State| s.failed.is_some() || s.feed.is_empty() && s.idle.is_some();
        while !idle(&self.shared.lock()) {
            std::thread::sleep(std::time::Duration::from_millis(1));
        }
    }
}

impl Drop for Preparing {
    fn drop(&mut self) {
        let mut state = self.shared.lock();
        state.gone = true;
        // One the thread is using is freed by it.
        let idle = state.idle.take();
        drop(state);
        self.shared.wake.notify_one();
        drop(idle);
    }
}

impl Prepared {
    /// Open context `ctx` of `open`'s decoder on its device.
    pub(crate) fn new(api: &'static Api, ctx: Ptr, open: Open) -> Self {
        Self {
            api,
            ctx,
            open: Some(open),
        }
    }

    /// The context, now the caller's to free, and what it decodes with.
    pub(crate) fn into_parts(mut self) -> (Ptr, Open) {
        let ctx = std::mem::replace(&mut self.ctx, std::ptr::null_mut());
        let open = self.open.take().expect("only taken apart here");
        (ctx, open)
    }
}

impl Drop for Prepared {
    fn drop(&mut self) {
        // SAFETY: ours unless taken apart (then null, which this accepts).
        unsafe { (self.api.avcodec_free_context)(&mut self.ctx) };
    }
}

/// Opens context `ctx` (an address, see [`Preparing::start`]) on `family`'s device once it is
/// open.
fn open(api: &'static Api, family: Family, name: &CStr, ctx: usize) -> Result<Prepared, String> {
    let mut ctx = ctx as Ptr;
    // Waits for the device while another thread opens it.
    let opened = Open::new(api, name, family)
        .ok_or_else(|| "its device did not open".to_owned())
        .and_then(|open| open.attach(api, ctx).map(|()| open));
    match opened {
        Ok(open) => Ok(Prepared::new(api, ctx, open)),
        Err(e) => {
            // SAFETY: ours, unused by anyone else.
            unsafe { (api.avcodec_free_context)(&mut ctx) };
            Err(e)
        }
    }
}

/// Decodes with `p` what `shared` is fed and drops the pictures, leaving it there whenever
/// nothing is left; returns once it is taken or its decoder is gone.
fn follow(p: Prepared, family: Family, shared: &Shared) -> Result<(), String> {
    let mut follower = Some(Follower::new(p, family)?);
    let mut sent = 0;
    loop {
        let next = {
            let mut state = shared.lock();
            loop {
                if state.gone {
                    // The follower, if it is here, is freed outside the lock.
                    break None;
                }
                if !state.feed.is_empty() {
                    follower = follower.or_else(|| state.idle.take());
                    break state.next();
                }
                if follower.is_some() {
                    state.idle = follower.take();
                }
                state = shared.wake.wait(state).unwrap_or_else(|e| e.into_inner());
            }
        };
        let (Some(next), Some(f)) = (next, &mut follower) else {
            return Ok(());
        };
        let began = Instant::now();
        f.decode(&next)?;
        if sent == 0 {
            super::set_up(family, began.elapsed());
        }
        sent += 1;
        if f.pictures == 0 && sent > UNPROVEN_LIMIT {
            return Err("it gave no picture".into());
        }
    }
}

/// A context whose pictures are dropped.
struct Follower {
    api: &'static Api,
    /// There until it is taken to decode the stream.
    p: Option<Prepared>,
    /// `AVPacket *` and `AVFrame *`.
    pkt: Ptr,
    frame: Ptr,
    /// The pixel format of hardware pictures.
    format: c_int,
    wait: Option<vaapi::Waiter>,
    /// The pictures it gave.
    pictures: usize,
}

// SAFETY: its FFmpeg objects are its own, and the display in `wait` is thread-safe (libva);
// one thread uses it at a time, the lock of [`Shared`] handing it over.
unsafe impl Send for Follower {}

impl Follower {
    fn new(p: Prepared, family: Family) -> Result<Self, String> {
        let api = p.api;
        let open = p.open.as_ref().ok_or("no device")?;
        let (format, wait) = (
            open.format,
            match family {
                Family::Vaapi => vaapi::Waiter::new(open.device.device(), api.major),
                _ => None,
            },
        );
        // SAFETY: allocations, checked, freed with this.
        let (pkt, frame) = unsafe { ((api.av_packet_alloc)(), (api.av_frame_alloc)()) };
        let f = Self {
            api,
            p: Some(p),
            pkt,
            frame,
            format,
            wait,
            pictures: 0,
        };
        if pkt.is_null() || frame.is_null() {
            return Err("out of memory".into());
        }
        Ok(f)
    }

    /// The open context (`AVCodecContext *`).
    fn ctx(&self) -> Result<Ptr, String> {
        Ok(self.p.as_ref().ok_or("taken")?.ctx)
    }

    /// Decodes `next` and drops what comes out.
    fn decode(&mut self, next: &Packet) -> Result<(), String> {
        if next.start {
            self.restart()?;
        }
        let (api, ctx) = (self.api, self.ctx()?);
        // SAFETY: an open context and our packet, whose data FFmpeg copies before
        // `avcodec_send_packet` returns.
        let ret = unsafe {
            layout::set(self.pkt, packet::DATA, next.data.as_ptr().cast_mut());
            layout::set(self.pkt, packet::SIZE, next.data.len() as c_int);
            layout::set(self.pkt, packet::PTS, next.pts_us);
            layout::set(self.pkt, packet::DTS, api::NOPTS);
            let ret = (api.avcodec_send_packet)(ctx, self.pkt);
            layout::set(self.pkt, packet::DATA, std::ptr::null_mut::<u8>());
            layout::set(self.pkt, packet::SIZE, 0 as c_int);
            ret
        };
        // Never full: every picture was taken out after the packet before. A damaged packet
        // is dropped, as the stream's decoder does.
        if ret < 0 && ret != api::INVALIDDATA {
            return Err(api.error(ret));
        }
        self.drop_pictures()
    }

    /// Forgets the stream, to start at an access point; the driver's set-up stays (the next
    /// first picture costs well under a millisecond). The pictures it still holds are waited
    /// for first, as every other one is.
    fn restart(&mut self) -> Result<(), String> {
        let (api, ctx) = (self.api, self.ctx()?);
        // SAFETY: an open context; a null packet drains it.
        unsafe { (api.avcodec_send_packet)(ctx, std::ptr::null_mut()) };
        self.drop_pictures()?;
        // SAFETY: as above.
        unsafe { (api.avcodec_flush_buffers)(ctx) };
        Ok(())
    }

    /// Takes the pictures that are ready out of the context.
    fn drop_pictures(&mut self) -> Result<(), String> {
        let (api, ctx) = (self.api, self.ctx()?);
        // SAFETY: an open context and our frame, emptied after each picture.
        while unsafe { (api.avcodec_receive_frame)(ctx, self.frame) } >= 0 {
            let hardware =
                unsafe { layout::get::<c_int>(self.frame, frame::FORMAT) } == self.format;
            if hardware && let Some(wait) = &self.wait {
                wait.wait(self.frame);
            }
            unsafe { (api.av_frame_unref)(self.frame) };
            if !hardware {
                return Err("its pictures did not decode on the GPU".into());
            }
            self.pictures += 1;
        }
        Ok(())
    }
}

impl Drop for Follower {
    fn drop(&mut self) {
        // SAFETY: ours, freed once; the free functions accept null.
        unsafe {
            (self.api.av_packet_free)(&mut self.pkt);
            (self.api.av_frame_free)(&mut self.frame);
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn state() -> State {
        State {
            behind: true,
            ..State::default()
        }
    }

    fn fed(s: &State) -> Vec<(i64, bool)> {
        s.feed.iter().map(|p| (p.pts_us, p.start)).collect()
    }

    #[test]
    fn a_context_follows_from_an_access_point_and_skips_ahead_to_the_next() {
        let mut s = state();
        s.add(&[0], 0, false);
        assert_eq!(fed(&s), []);
        s.add(&[0], 1, true);
        s.add(&[0], 2, false);
        assert_eq!(fed(&s), [(1, true), (2, false)]);
        // Not decoded yet: an access point makes it needless.
        s.add(&[0], 3, true);
        assert_eq!(fed(&s), [(3, true)]);
        assert_eq!(s.next().map(|p| p.pts_us), Some(3));
        // All decoded: the context goes on through the access point.
        s.add(&[0], 4, true);
        assert_eq!(fed(&s), [(4, false)]);
        assert_eq!(s.bytes, 1);
    }

    #[test]
    fn a_context_too_far_behind_waits_for_an_access_point() {
        let mut s = state();
        for i in 0..=MOST_PACKETS as i64 {
            s.add(&[0; 4], i, i == 0);
        }
        assert!(s.behind && s.feed.is_empty() && s.bytes == 0);
        s.add(&[0], 1000, false);
        assert_eq!(fed(&s), []);
        s.add(&vec![0; MOST_BYTES], 1001, true);
        assert_eq!(fed(&s), [(1001, true)]);
        s.add(&[0], 1002, false);
        assert!(s.behind && s.feed.is_empty());
    }
}
