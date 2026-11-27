//! The Wayland client side: binds cage's globals, configures the output,
//! waits for the app's toplevel, and injects input through
//! `zwlr_virtual_pointer_v1` / `zwp_virtual_keyboard_v1`. Screenshots use
//! `zwlr_screencopy_v1` into a `wl_shm` buffer. Clipboard steps are in `clipboard`.
//! Idle checks use `ext_idle_notifier_v1` notifications, which an idle inhibitor (the app's)
//! holds back.

mod clipboard;

use std::fs::File;
use std::io::Write;
use std::os::fd::AsFd;
use std::os::unix::fs::FileExt;
use std::os::unix::net::UnixStream;
use std::time::{Duration, Instant};

use rustix::event::{PollFd, PollFlags, Timespec};
use wayland_client::globals::{BindError, GlobalList, GlobalListContents, registry_queue_init};
use wayland_client::protocol::wl_pointer::{Axis, AxisSource, ButtonState};
use wayland_client::protocol::{
    wl_buffer, wl_keyboard, wl_output, wl_registry, wl_seat, wl_shm, wl_shm_pool,
};
use wayland_client::{
    Connection, Dispatch, EventQueue, Proxy, QueueHandle, WEnum, delegate_noop, event_created_child,
};
use wayland_protocols::ext::idle_notify::v1::client::{
    ext_idle_notification_v1::{self, ExtIdleNotificationV1},
    ext_idle_notifier_v1::ExtIdleNotifierV1,
};
use wayland_protocols_misc::zwp_virtual_keyboard_v1::client::{
    zwp_virtual_keyboard_manager_v1::ZwpVirtualKeyboardManagerV1,
    zwp_virtual_keyboard_v1::ZwpVirtualKeyboardV1,
};
use wayland_protocols_wlr::foreign_toplevel::v1::client::{
    zwlr_foreign_toplevel_handle_v1::{self as toplevel, ZwlrForeignToplevelHandleV1},
    zwlr_foreign_toplevel_manager_v1::{self as toplevel_manager, ZwlrForeignToplevelManagerV1},
};
use wayland_protocols_wlr::output_management::v1::client::{
    zwlr_output_configuration_head_v1::ZwlrOutputConfigurationHeadV1,
    zwlr_output_configuration_v1::{self as output_config, ZwlrOutputConfigurationV1},
    zwlr_output_head_v1::{self as head, ZwlrOutputHeadV1},
    zwlr_output_manager_v1::{self as output_manager, ZwlrOutputManagerV1},
    zwlr_output_mode_v1::ZwlrOutputModeV1,
};
use wayland_protocols_wlr::screencopy::v1::client::{
    zwlr_screencopy_frame_v1::{self as frame, ZwlrScreencopyFrameV1},
    zwlr_screencopy_manager_v1::ZwlrScreencopyManagerV1,
};
use wayland_protocols_wlr::virtual_pointer::v1::client::{
    zwlr_virtual_pointer_manager_v1::ZwlrVirtualPointerManagerV1,
    zwlr_virtual_pointer_v1::ZwlrVirtualPointerV1,
};

use crate::cage::Cage;
use crate::keymap::{Key, Keymap};

fn axis(horizontal: bool) -> Axis {
    if horizontal {
        Axis::HorizontalScroll
    } else {
        Axis::VerticalScroll
    }
}

/// libinput's scroll distance per wheel detent.
const WHEEL_STEP: f64 = 15.0;
/// JVM start, translation cache check and first draw.
const MAP_TIMEOUT: Duration = Duration::from_secs(60);
const EVENT_TIMEOUT: Duration = Duration::from_secs(5);

/// An RGB8 capture of the output.
pub struct Image {
    pub width: u32,
    pub height: u32,
    pub rgb: Vec<u8>,
}

impl Image {
    pub fn pixel(&self, x: i32, y: i32) -> Option<[u8; 3]> {
        if x < 0 || y < 0 || x as u32 >= self.width || y as u32 >= self.height {
            return None;
        }
        let i = (y as usize * self.width as usize + x as usize) * 3;
        Some([self.rgb[i], self.rgb[i + 1], self.rgb[i + 2]])
    }
}

pub struct Session {
    cage: Cage,
    queue: EventQueue<State>,
    qh: QueueHandle<State>,
    state: State,
    globals: GlobalList,
    /// Screenshots capture it; bound again after `output on` (cage makes a new global).
    output: wl_output::WlOutput,
    shm: wl_shm::WlShm,
    screencopy: ZwlrScreencopyManagerV1,
    pointer: ZwlrVirtualPointerV1,
    keyboard: ZwpVirtualKeyboardV1,
    keymap: Keymap,
    output_manager: ZwlrOutputManagerV1,
    /// The clipboard globals, or why cage lacks them (reported when a step needs them).
    clip: Result<clipboard::Clip, String>,
    seat: wl_seat::WlSeat,
    idle: Option<ExtIdleNotifierV1>,
    /// Captures include the cursor (screencopy `overlay_cursor`).
    pub overlay_cursor: bool,
}

#[derive(Default)]
struct State {
    /// Current output mode in pixels.
    output_size: (i32, i32),
    mapped: bool,
    /// cage's toplevels, oldest first, and whether each is activated.
    toplevels: Vec<(ZwlrForeignToplevelHandleV1, bool)>,
    heads: Vec<ZwlrOutputHeadV1>,
    output_serial: Option<u32>,
    config_ok: Option<bool>,
    frame: FrameState,
    clip: clipboard::ClipState,
    /// The pending idle notification fired.
    idled: bool,
}

#[derive(Default)]
struct FrameState {
    /// format, width, height, stride of the first `wl_shm` buffer offered.
    shm: Option<(wl_shm::Format, u32, u32, u32)>,
    buffer_done: bool,
    y_invert: bool,
    ready: Option<bool>,
}

fn wl_err(e: impl std::fmt::Display) -> String {
    format!("wayland: {e}")
}

impl Session {
    /// Connects to cage, applies `size`/`scale`, uploads the keymap, lets
    /// the app start and waits for its toplevel to map.
    pub fn start(
        mut cage: Cage,
        size: Option<(i32, i32)>,
        scale: Option<f64>,
    ) -> Result<Session, String> {
        let stream: UnixStream = cage.connect()?;
        let conn = Connection::from_socket(stream).map_err(wl_err)?;
        let (globals, queue) = registry_queue_init::<State>(&conn).map_err(wl_err)?;
        let qh = queue.handle();
        let bind_err = |name: &'static str| move |e: BindError| format!("cage lacks {name}: {e}");
        let seat: wl_seat::WlSeat = globals.bind(&qh, 1..=1, ()).map_err(bind_err("wl_seat"))?;
        let output: wl_output::WlOutput = globals
            .bind(&qh, 1..=4, ())
            .map_err(bind_err("wl_output"))?;
        let shm: wl_shm::WlShm = globals.bind(&qh, 1..=1, ()).map_err(bind_err("wl_shm"))?;
        let screencopy: ZwlrScreencopyManagerV1 = globals
            .bind(&qh, 1..=3, ())
            .map_err(bind_err("zwlr_screencopy_manager_v1"))?;
        let pointers: ZwlrVirtualPointerManagerV1 = globals
            .bind(&qh, 1..=2, ())
            .map_err(bind_err("zwlr_virtual_pointer_manager_v1"))?;
        let keyboards: ZwpVirtualKeyboardManagerV1 = globals
            .bind(&qh, 1..=1, ())
            .map_err(bind_err("zwp_virtual_keyboard_manager_v1"))?;
        let _toplevels: ZwlrForeignToplevelManagerV1 = globals
            .bind(&qh, 1..=3, ())
            .map_err(bind_err("zwlr_foreign_toplevel_manager_v1"))?;

        let output_manager: ZwlrOutputManagerV1 = globals
            .bind(&qh, 1..=4, ())
            .map_err(bind_err("zwlr_output_manager_v1"))?;
        let pointer = pointers.create_virtual_pointer(Some(&seat), &qh, ());
        let keyboard = keyboards.create_virtual_keyboard(&seat, &qh, ());
        let keymap = Keymap::us()?;
        upload_keymap(&keyboard, &keymap)?;
        let clip = clipboard::Clip::bind(&globals, &qh, &seat);
        let idle = globals.bind(&qh, 1..=2, ()).ok();

        let mut s = Session {
            cage,
            queue,
            qh,
            state: State::default(),
            globals,
            output,
            shm,
            screencopy,
            pointer,
            keyboard,
            keymap,
            output_manager,
            clip,
            seat,
            idle,
            overlay_cursor: false,
        };
        s.queue.roundtrip(&mut s.state).map_err(wl_err)?;
        if size.is_some() || scale.is_some() {
            s.configure_output(true, size, scale)?;
        }
        s.cage.release()?;
        s.wait_until("the app to map a toplevel", MAP_TIMEOUT, |st| st.mapped)?;
        Ok(s)
    }

    /// Changes the output mode to `w`x`h` pixels; the app's window follows.
    pub fn resize(&mut self, w: i32, h: i32) -> Result<(), String> {
        self.configure_output(true, Some((w, h)), None)
    }

    pub fn set_scale(&mut self, scale: f64) -> Result<(), String> {
        self.configure_output(true, None, Some(scale))
    }

    /// Enables or disables the output (off: nothing on screen, no frame callbacks).
    pub fn set_output(&mut self, on: bool) -> Result<(), String> {
        self.configure_output(on, None, None)?;
        if on {
            // A disabled output's wl_output global goes; enabled, it comes back as a new one.
            self.queue.roundtrip(&mut self.state).map_err(wl_err)?;
            self.output = self
                .globals
                .bind(&self.qh, 1..=4, ())
                .map_err(|e| format!("cage lacks wl_output: {e}"))?;
        }
        Ok(())
    }

    fn configure_output(
        &mut self,
        on: bool,
        size: Option<(i32, i32)>,
        scale: Option<f64>,
    ) -> Result<(), String> {
        self.state.config_ok = None;
        self.wait_until("output heads", EVENT_TIMEOUT, |st| {
            st.output_serial.is_some()
        })?;
        let [head] = self.state.heads.as_slice() else {
            return Err(format!(
                "expected one output head, got {}",
                self.state.heads.len()
            ));
        };
        let config = self.output_manager.create_configuration(
            self.state.output_serial.unwrap(),
            &self.qh,
            (),
        );
        if on {
            let ch = config.enable_head(head, &self.qh, ());
            if let Some((w, h)) = size {
                ch.set_custom_mode(w, h, 0);
            }
            if let Some(scale) = scale {
                ch.set_scale(scale);
            }
        } else {
            config.disable_head(head);
        }
        config.apply();
        self.wait_until("output configuration", EVENT_TIMEOUT, |st| {
            st.config_ok.is_some()
        })?;
        config.destroy();
        if self.state.config_ok != Some(true) {
            return Err("cage rejected the output configuration".into());
        }
        if let Some((w, h)) = size {
            self.wait_until("the new output mode", EVENT_TIMEOUT, |st| {
                st.output_size == (w, h)
            })?;
        }
        Ok(())
    }

    /// Dispatches events until `done` holds; fails on timeout or if cage exits.
    fn wait_until(
        &mut self,
        what: &str,
        timeout: Duration,
        done: impl Fn(&State) -> bool,
    ) -> Result<(), String> {
        let deadline = Instant::now() + timeout;
        loop {
            self.queue
                .dispatch_pending(&mut self.state)
                .map_err(wl_err)?;
            if done(&self.state) {
                return Ok(());
            }
            if let Some(status) = self.cage.try_status()? {
                return Err(format!("cage exited ({status}) while waiting for {what}"));
            }
            let now = Instant::now();
            if now >= deadline {
                return Err(format!(
                    "timed out after {} ms waiting for {what}",
                    timeout.as_millis()
                ));
            }
            self.pump((deadline - now).min(Duration::from_millis(50)))?;
        }
    }

    /// Explains a broken connection: usually cage exited because the app did.
    fn lost(&mut self, e: impl std::fmt::Display) -> String {
        match self.cage.wait_exit(Duration::from_millis(500)) {
            Ok(status) => format!("cage exited ({status})"),
            Err(_) => wl_err(e),
        }
    }

    /// Flushes requests and reads events for at most `timeout`.
    fn pump(&mut self, timeout: Duration) -> Result<(), String> {
        if let Err(e) = self.queue.flush() {
            return Err(self.lost(e));
        }
        if let Some(guard) = self.queue.prepare_read() {
            let ts = Timespec::try_from(timeout).unwrap_or(Timespec {
                tv_sec: 0,
                tv_nsec: 0,
            });
            let mut fds = [PollFd::from_borrowed_fd(
                guard.connection_fd(),
                PollFlags::IN,
            )];
            match rustix::event::poll(&mut fds, Some(&ts)) {
                Ok(n) if n > 0 => {
                    if let Err(e) = guard.read() {
                        return Err(self.lost(e));
                    }
                }
                Ok(_) | Err(rustix::io::Errno::INTR) => {}
                Err(e) => return Err(e.to_string()),
            }
        }
        self.queue
            .dispatch_pending(&mut self.state)
            .map_err(wl_err)?;
        Ok(())
    }

    /// Waits `d` while keeping the connection serviced.
    pub fn sleep(&mut self, d: Duration) -> Result<(), String> {
        let deadline = Instant::now() + d;
        while let Some(left) = deadline
            .checked_duration_since(Instant::now())
            .filter(|l| !l.is_zero())
        {
            self.pump(left)?;
        }
        Ok(())
    }

    /// Makes sure cage has processed everything sent so far.
    pub fn sync(&mut self) -> Result<(), String> {
        match self.queue.roundtrip(&mut self.state) {
            Ok(_) => Ok(()),
            Err(e) => Err(self.lost(e)),
        }
    }

    /// Asks cage to close the activated toplevel, else the newest
    /// (`zwlr_foreign_toplevel_handle_v1.close`: cage sends it `xdg_toplevel.close`).
    pub fn close_window(&mut self) -> Result<(), String> {
        self.sync()?;
        let toplevels = &self.state.toplevels;
        let handle = toplevels
            .iter()
            .find(|(_, activated)| *activated)
            .or(toplevels.last())
            .map(|(h, _)| h.clone())
            .ok_or("no toplevel to close")?;
        handle.close();
        self.sync()
    }

    pub fn cage(&mut self) -> &mut Cage {
        &mut self.cage
    }

    /// An input event time: `CLOCK_MONOTONIC` ms, as libinput stamps real devices' events
    /// (wlroots hands virtual devices' times to clients as given).
    fn time(&self) -> u32 {
        let t = rustix::time::clock_gettime(rustix::time::ClockId::Monotonic);
        (t.tv_sec as u64 * 1000 + t.tv_nsec as u64 / 1_000_000) as u32
    }

    // --- pointer ---

    pub fn motion(&mut self, x: i32, y: i32) -> Result<(), String> {
        let (w, h) = self.state.output_size;
        if x < 0 || y < 0 || x >= w || y >= h {
            return Err(format!("({x}, {y}) is outside the {w}x{h} output"));
        }
        self.pointer
            .motion_absolute(self.time(), x as u32, y as u32, w as u32, h as u32);
        self.pointer.frame();
        Ok(())
    }

    pub fn button(&mut self, code: u32, pressed: bool) {
        let state = if pressed {
            ButtonState::Pressed
        } else {
            ButtonState::Released
        };
        self.pointer.button(self.time(), code, state);
        self.pointer.frame();
    }

    /// `dx`/`dy` wheel detents; positive is right/down.
    pub fn scroll(&mut self, dx: i32, dy: i32) {
        let t = self.time();
        self.pointer.axis_source(AxisSource::Wheel);
        for (axis, d) in [(Axis::VerticalScroll, dy), (Axis::HorizontalScroll, dx)] {
            if d != 0 {
                self.pointer
                    .axis_discrete(t, axis, WHEEL_STEP * d as f64, d);
            }
        }
        self.pointer.frame();
    }

    /// Touchpad (finger) scroll motion of `d` px, vertical or `horizontal`; positive is
    /// down or right.
    pub fn swipe(&mut self, horizontal: bool, d: f64) {
        let t = self.time();
        self.pointer.axis_source(AxisSource::Finger);
        self.pointer.axis(t, axis(horizontal), d);
        self.pointer.frame();
    }

    /// The fingers lift: ends a [`Self::swipe`] sequence.
    pub fn swipe_end(&mut self, horizontal: bool) {
        let t = self.time();
        self.pointer.axis_source(AxisSource::Finger);
        self.pointer.axis_stop(t, axis(horizontal));
        self.pointer.frame();
    }

    // --- keyboard ---

    pub fn lookup(&self, name: &str) -> Result<Key, String> {
        self.keymap.by_name(name)
    }

    /// Presses or releases one evdev key and reports the new modifiers.
    pub fn key(&mut self, code: u32, pressed: bool) {
        let mods = self.keymap.update(code, pressed);
        let state = if pressed {
            wl_keyboard::KeyState::Pressed
        } else {
            wl_keyboard::KeyState::Released
        };
        self.keyboard.key(self.time(), code, state.into());
        self.keyboard
            .modifiers(mods.depressed, mods.latched, mods.locked, mods.group);
    }

    /// Uploads a keymap of `layouts` (see [`Keymap::new`]) in place of the current one.
    pub fn set_keymap(&mut self, layouts: &str) -> Result<(), String> {
        let keymap = Keymap::new(layouts)?;
        upload_keymap(&self.keyboard, &keymap)?;
        self.keymap = keymap;
        self.keyboard.modifiers(0, 0, 0, 0);
        Ok(())
    }

    /// Makes layout `group` of the keymap the active one.
    pub fn set_layout(&mut self, group: u32) -> Result<(), String> {
        let m = self.keymap.lock_layout(group)?;
        self.keyboard
            .modifiers(m.depressed, m.latched, m.locked, m.group);
        Ok(())
    }

    /// Taps `key`, holding Shift around it when its level needs it.
    pub fn tap(&mut self, key: Key) {
        let shift = self.keymap.shift().code;
        if key.shift {
            self.key(shift, true);
        }
        self.key(key.code, true);
        self.key(key.code, false);
        if key.shift {
            self.key(shift, false);
        }
    }

    pub fn type_text(&mut self, text: &str) -> Result<(), String> {
        for c in text.chars() {
            let key = self.keymap.by_char(c)?;
            self.tap(key);
        }
        Ok(())
    }

    // --- idle ---

    /// Checks whether idle is inhibited: an idle notification of `ms` must not fire within
    /// twice that time (`inhibited`), or must fire. Inject no input meanwhile: it resets idle.
    pub fn expect_idle_inhibit(&mut self, inhibited: bool, ms: u64) -> Result<(), String> {
        let notifier = self
            .idle
            .as_ref()
            .ok_or("cage lacks ext_idle_notifier_v1")?;
        self.state.idled = false;
        let n = notifier.get_idle_notification(ms as u32, &self.seat, &self.qh, ());
        let waited = self.wait_until(
            "the idle notification",
            Duration::from_millis(ms * 2 + 500),
            |st| st.idled,
        );
        n.destroy();
        match (inhibited, waited) {
            (false, Ok(())) => Ok(()),
            (true, Ok(())) => Err("the compositor went idle: no inhibitor".into()),
            (true, Err(e)) if e.starts_with("timed out") => Ok(()),
            (_, Err(e)) => Err(e),
        }
    }

    // --- screencopy ---

    pub fn capture(&mut self) -> Result<Image, String> {
        self.state.frame = FrameState::default();
        let frame =
            self.screencopy
                .capture_output(self.overlay_cursor.into(), &self.output, &self.qh, ());
        let v3 = frame.version() >= 3;
        let result = self.copy_frame(&frame, v3);
        frame.destroy();
        result
    }

    fn copy_frame(&mut self, frame: &ZwlrScreencopyFrameV1, v3: bool) -> Result<Image, String> {
        self.wait_until("screencopy buffer info", EVENT_TIMEOUT, |st| {
            st.frame.ready == Some(false)
                || (st.frame.shm.is_some() && (!v3 || st.frame.buffer_done))
        })?;
        let (format, width, height, stride) = self.state.frame.shm.ok_or("screencopy failed")?;
        let len = stride as usize * height as usize;
        let file = memfd("wl-inject-screencopy")?;
        file.set_len(len as u64).map_err(|e| e.to_string())?;
        let pool = self.shm.create_pool(file.as_fd(), len as i32, &self.qh, ());
        let buffer = pool.create_buffer(
            0,
            width as i32,
            height as i32,
            stride as i32,
            format,
            &self.qh,
            (),
        );
        frame.copy(&buffer);
        let done = self.wait_until("screencopy", EVENT_TIMEOUT, |st| st.frame.ready.is_some());
        buffer.destroy();
        pool.destroy();
        done?;
        if self.state.frame.ready != Some(true) {
            return Err("screencopy failed".into());
        }
        let mut raw = vec![0; len];
        file.read_exact_at(&mut raw, 0).map_err(|e| e.to_string())?;
        let rgb = to_rgb(
            &raw,
            format,
            width,
            height,
            stride,
            self.state.frame.y_invert,
        )?;
        Ok(Image { width, height, rgb })
    }
}

/// A screencopy buffer as top-down RGB rows.
fn to_rgb(
    raw: &[u8],
    format: wl_shm::Format,
    width: u32,
    height: u32,
    stride: u32,
    y_invert: bool,
) -> Result<Vec<u8>, String> {
    // Bytes per pixel and the offsets of R, G, B: DRM formats name the channels of a
    // little-endian word, so XRGB8888 is B,G,R,X in memory and BGR888 is R,G,B.
    let (bpp, [r, g, b]) = match format {
        wl_shm::Format::Argb8888 | wl_shm::Format::Xrgb8888 => (4, [2, 1, 0]),
        wl_shm::Format::Abgr8888 | wl_shm::Format::Xbgr8888 => (4, [0, 1, 2]),
        wl_shm::Format::Bgr888 => (3, [0, 1, 2]),
        wl_shm::Format::Rgb888 => (3, [2, 1, 0]),
        f => return Err(format!("unsupported screencopy format {f:?}")),
    };
    let (width, height) = (width as usize, height as usize);
    let mut rgb = Vec::with_capacity(width * height * 3);
    for y in 0..height {
        let src_y = if y_invert { height - 1 - y } else { y };
        let row = &raw[src_y * stride as usize..][..width * bpp];
        for px in row.chunks_exact(bpp) {
            rgb.extend_from_slice(&[px[r], px[g], px[b]]);
        }
    }
    Ok(rgb)
}

fn memfd(name: &str) -> Result<File, String> {
    rustix::fs::memfd_create(name, rustix::fs::MemfdFlags::CLOEXEC)
        .map(File::from)
        .map_err(|e| format!("memfd: {e}"))
}

fn upload_keymap(keyboard: &ZwpVirtualKeyboardV1, keymap: &Keymap) -> Result<(), String> {
    let text = keymap.text();
    let mut file = memfd("wl-inject-keymap")?;
    file.write_all(text.as_bytes()).map_err(|e| e.to_string())?;
    keyboard.keymap(
        wl_keyboard::KeymapFormat::XkbV1.into(),
        file.as_fd(),
        text.len() as u32,
    );
    Ok(())
}

impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for State {
    fn event(
        _: &mut Self,
        _: &wl_registry::WlRegistry,
        _: wl_registry::Event,
        _: &GlobalListContents,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }
}

impl Dispatch<wl_output::WlOutput, ()> for State {
    fn event(
        st: &mut Self,
        _: &wl_output::WlOutput,
        e: wl_output::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_output::Event::Mode {
            flags: WEnum::Value(flags),
            width,
            height,
            ..
        } = e
            && flags.contains(wl_output::Mode::Current)
        {
            st.output_size = (width, height);
        }
    }
}

impl Dispatch<ZwlrForeignToplevelManagerV1, ()> for State {
    fn event(
        _: &mut Self,
        _: &ZwlrForeignToplevelManagerV1,
        _: toplevel_manager::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }

    event_created_child!(State, ZwlrForeignToplevelManagerV1, [
        toplevel_manager::EVT_TOPLEVEL_OPCODE => (ZwlrForeignToplevelHandleV1, ()),
    ]);
}

impl Dispatch<ZwlrForeignToplevelHandleV1, ()> for State {
    fn event(
        st: &mut Self,
        handle: &ZwlrForeignToplevelHandleV1,
        e: toplevel::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        let i = st.toplevels.iter().position(|(h, _)| h == handle);
        match e {
            toplevel::Event::Done => {
                st.mapped = true;
                if i.is_none() {
                    st.toplevels.push((handle.clone(), false));
                }
            }
            toplevel::Event::State { state } => {
                let activated = state
                    .as_chunks::<4>()
                    .0
                    .iter()
                    .any(|v| u32::from_ne_bytes(*v) == toplevel::State::Activated as u32);
                match i {
                    Some(i) => st.toplevels[i].1 = activated,
                    None => st.toplevels.push((handle.clone(), activated)),
                }
            }
            toplevel::Event::Closed => {
                if let Some(i) = i {
                    st.toplevels.remove(i);
                }
                handle.destroy();
            }
            _ => {}
        }
    }
}

impl Dispatch<ZwlrOutputManagerV1, ()> for State {
    fn event(
        st: &mut Self,
        _: &ZwlrOutputManagerV1,
        e: output_manager::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match e {
            output_manager::Event::Head { head } => st.heads.push(head),
            output_manager::Event::Done { serial } => st.output_serial = Some(serial),
            _ => {}
        }
    }

    event_created_child!(State, ZwlrOutputManagerV1, [
        output_manager::EVT_HEAD_OPCODE => (ZwlrOutputHeadV1, ()),
    ]);
}

impl Dispatch<ZwlrOutputHeadV1, ()> for State {
    fn event(
        _: &mut Self,
        _: &ZwlrOutputHeadV1,
        _: head::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
    }

    event_created_child!(State, ZwlrOutputHeadV1, [
        head::EVT_MODE_OPCODE => (ZwlrOutputModeV1, ()),
    ]);
}

impl Dispatch<ZwlrOutputConfigurationV1, ()> for State {
    fn event(
        st: &mut Self,
        _: &ZwlrOutputConfigurationV1,
        e: output_config::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        st.config_ok = Some(matches!(e, output_config::Event::Succeeded));
    }
}

impl Dispatch<ZwlrScreencopyFrameV1, ()> for State {
    fn event(
        st: &mut Self,
        _: &ZwlrScreencopyFrameV1,
        e: frame::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        let f = &mut st.frame;
        match e {
            frame::Event::Buffer {
                format: WEnum::Value(format),
                width,
                height,
                stride,
            } if f.shm.is_none() => {
                f.shm = Some((format, width, height, stride));
            }
            frame::Event::BufferDone => f.buffer_done = true,
            frame::Event::Flags {
                flags: WEnum::Value(flags),
            } => f.y_invert = flags.contains(frame::Flags::YInvert),
            frame::Event::Ready { .. } => f.ready = Some(true),
            frame::Event::Failed => f.ready = Some(false),
            _ => {}
        }
    }
}

impl Dispatch<ExtIdleNotificationV1, ()> for State {
    fn event(
        st: &mut Self,
        _: &ExtIdleNotificationV1,
        e: ext_idle_notification_v1::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let ext_idle_notification_v1::Event::Idled = e {
            st.idled = true;
        }
    }
}

delegate_noop!(State: ExtIdleNotifierV1);
delegate_noop!(State: ignore wl_seat::WlSeat);
delegate_noop!(State: ignore wl_shm::WlShm);
delegate_noop!(State: wl_shm_pool::WlShmPool);
delegate_noop!(State: ignore wl_buffer::WlBuffer);
delegate_noop!(State: ZwlrScreencopyManagerV1);
delegate_noop!(State: ZwlrVirtualPointerManagerV1);
delegate_noop!(State: ZwlrVirtualPointerV1);
delegate_noop!(State: ZwpVirtualKeyboardManagerV1);
delegate_noop!(State: ZwpVirtualKeyboardV1);
delegate_noop!(State: ignore ZwlrOutputModeV1);
delegate_noop!(State: ZwlrOutputConfigurationHeadV1);

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn screencopy_formats_become_rgb() {
        // One red pixel then one blue one, rows padded to 8 bytes; the 24-bit formats pad too.
        let xrgb = [0, 0, 255, 0, 255, 0, 0, 0];
        let bgr = [255, 0, 0, 0, 0, 255, 0, 0];
        let want = [255, 0, 0, 0, 0, 255];
        assert_eq!(
            to_rgb(&xrgb, wl_shm::Format::Xrgb8888, 2, 1, 8, false).unwrap(),
            want
        );
        assert_eq!(
            to_rgb(&bgr, wl_shm::Format::Bgr888, 2, 1, 8, false).unwrap(),
            want
        );
        // Two rows, bottom-up.
        let two = [255, 0, 0, 0, 0, 255];
        assert_eq!(
            to_rgb(&two, wl_shm::Format::Rgb888, 1, 2, 3, true).unwrap(),
            [255, 0, 0, 0, 0, 255]
        );
    }
}
