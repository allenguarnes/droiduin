//! A GPU decoder context made ready in the background for a stream that software decodes
//! meanwhile (`Decoder::software_until`), so that handing the stream to it at an access point
//! costs no more than a picture.
//!
//! A hardware context sets up the driver's side of its decoding at its first picture: the
//! pool of picture surfaces and the driver's decoder. With nvidia-vaapi-driver at 1080x1920
//! that is about 14 ms of surfaces and 16 ms of `cuvidCreateDecoder` in an idle process, and
//! 40 to 70 ms in an app that plays video, which a context made at the hand-over spends while
//! the stream waits for its picture. Here a thread waits for the device to open, opens the
//! context, decodes the stream's first access point with it, drains and flushes it: the
//! set-up stays (the next first picture costs well under a millisecond), and the context
//! starts the stream again at the access point it takes over at, as a new one would.

use std::{
    ffi::{CStr, c_int},
    sync::{Arc, Mutex},
};

use super::{
    super::{
        api::{self, Api, Ptr},
        encoders::Family,
        layout::{self, frame, packet},
    },
    Open, vaapi,
};

/// A context being prepared; the thread frees what it made if this is dropped first.
pub(crate) struct Preparing {
    state: Arc<Mutex<State>>,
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

enum State {
    Running,
    Done(Result<Prepared, String>),
    /// Taken, or its decoder is gone (the thread frees what it made).
    Gone,
}

impl Preparing {
    /// Starts preparing `ctx` (a context of [`Open`]'s decoder for FFmpeg codec `name`, with
    /// the stream's parameters, not open) to decode with `family`, on `key`, a packet a
    /// context can start at. `None` when no thread starts (`ctx` is freed).
    pub(crate) fn start(
        api: &'static Api,
        family: Family,
        name: &'static CStr,
        ctx: Ptr,
        key: &[u8],
    ) -> Option<Self> {
        let state = Arc::new(Mutex::new(State::Running));
        let shared = Arc::clone(&state);
        // An address: the context goes to the thread before it has a device.
        let unopened = ctx as usize;
        let key = key.to_vec();
        let started = std::thread::Builder::new()
            .name("codec-prepare".into())
            .spawn(move || {
                let made = prepare(api, family, name, unopened, &key);
                let mut state = shared.lock().unwrap_or_else(|e| e.into_inner());
                // Gone: its decoder was dropped, and `made` with it here.
                if !matches!(*state, State::Gone) {
                    *state = State::Done(made);
                }
            });
        if started.is_err() {
            // SAFETY: the closure that owned it never ran; nothing else has it.
            let mut ctx = ctx;
            unsafe { (api.avcodec_free_context)(&mut ctx) };
            return None;
        }
        Some(Self { state })
    }

    /// The prepared context, or why it could not be made; `None` while it is being made, and
    /// after it was taken.
    pub(crate) fn take(&self) -> Option<Result<Prepared, String>> {
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        match std::mem::replace(&mut *state, State::Gone) {
            State::Done(made) => Some(made),
            other => {
                *state = other;
                None
            }
        }
    }

    /// Waits until the context is made or failed (tests).
    #[cfg(test)]
    pub(crate) fn wait(&self) {
        while matches!(
            *self.state.lock().unwrap_or_else(|e| e.into_inner()),
            State::Running
        ) {
            std::thread::sleep(std::time::Duration::from_millis(1));
        }
    }
}

impl Drop for Preparing {
    fn drop(&mut self) {
        // A prepared context is freed here; one still being made, by its thread.
        let mut state = self.state.lock().unwrap_or_else(|e| e.into_inner());
        *state = State::Gone;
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

/// Opens context `ctx` (an address, see [`Prepared::unopened`]) on `family`'s device once it
/// is open, decodes `key` with it, drains and flushes it.
fn prepare(
    api: &'static Api,
    family: Family,
    name: &CStr,
    ctx: usize,
    key: &[u8],
) -> Result<Prepared, String> {
    let ctx = ctx as Ptr;
    let free = |mut ctx: Ptr| {
        // SAFETY: ours, unused by anyone else.
        unsafe { (api.avcodec_free_context)(&mut ctx) };
    };
    // Waits for the device while another thread opens it.
    let Some(open) = Open::new(api, name, family) else {
        free(ctx);
        return Err("its device did not open".into());
    };
    if let Err(e) = open.attach(api, ctx) {
        free(ctx);
        return Err(e);
    }
    let wait = match family {
        Family::Vaapi => vaapi::Waiter::new(open.device.device(), api.major),
        _ => None,
    };
    // SAFETY: fresh packet and frame of ours, freed below; the packet's data is ours and
    // copied by FFmpeg before `avcodec_send_packet` returns; a null packet drains.
    let hardware = unsafe {
        let mut pkt = (api.av_packet_alloc)();
        let mut f = (api.av_frame_alloc)();
        let mut hardware = false;
        if !pkt.is_null() && !f.is_null() {
            layout::set(pkt, packet::DATA, key.as_ptr().cast_mut());
            layout::set(pkt, packet::SIZE, key.len() as c_int);
            layout::set(pkt, packet::PTS, 0i64);
            layout::set(pkt, packet::DTS, api::NOPTS);
            (api.avcodec_send_packet)(ctx, pkt);
            layout::set(pkt, packet::DATA, std::ptr::null_mut::<u8>());
            layout::set(pkt, packet::SIZE, 0 as c_int);
            (api.avcodec_send_packet)(ctx, std::ptr::null_mut());
            while (api.avcodec_receive_frame)(ctx, f) >= 0 {
                if layout::get::<c_int>(f, frame::FORMAT) == open.format {
                    hardware = true;
                    if let Some(wait) = &wait {
                        wait.wait(f);
                    }
                }
                (api.av_frame_unref)(f);
            }
            (api.avcodec_flush_buffers)(ctx);
        }
        (api.av_packet_free)(&mut pkt);
        (api.av_frame_free)(&mut f);
        hardware
    };
    let prepared = Prepared::new(api, ctx, open);
    if !hardware {
        return Err("its first picture did not decode on the GPU".into());
    }
    Ok(prepared)
}
