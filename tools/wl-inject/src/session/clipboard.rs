//! Clipboard steps: set cage's selection, or read it, as a second Wayland client would.
//!
//! cage has no data-control protocol, and a client may only set the selection with the
//! serial of an input event it received, and only sees selections while it has keyboard
//! focus. So each step maps a 1x1 helper toplevel on this connection (cage focuses it, the
//! app loses focus), takes the keyboard enter serial, does its work and unmaps; cage then
//! gives focus back to the app, which receives the current selection. A selection we set
//! stays ours, served from later steps' event dispatch, until another client replaces it.

use std::io::{Read, Write};
use std::os::fd::AsFd;
use std::sync::Mutex;
use std::time::{Duration, Instant};

use rustix::event::{PollFd, PollFlags, Timespec};
use wayland_client::globals::GlobalList;
use wayland_client::protocol::{
    wl_buffer::WlBuffer,
    wl_compositor::WlCompositor,
    wl_data_device::{self, WlDataDevice},
    wl_data_device_manager::WlDataDeviceManager,
    wl_data_offer::{self, WlDataOffer},
    wl_data_source::{self, WlDataSource},
    wl_keyboard::{self, WlKeyboard},
    wl_seat::WlSeat,
    wl_shm,
    wl_surface::WlSurface,
};
use wayland_client::{
    Connection, Dispatch, Proxy, QueueHandle, delegate_noop, event_created_child,
};
use wayland_protocols::xdg::shell::client::{
    xdg_surface::{self, XdgSurface},
    xdg_toplevel::XdgToplevel,
    xdg_wm_base::{self, XdgWmBase},
};

use super::{EVENT_TIMEOUT, Session, State, memfd, wl_err};

/// What we offer; the private type tells our own selection apart.
const OWN_MIME: &str = "application/x-wl-inject";
const TEXT_MIMES: [&str; 3] = ["text/plain;charset=utf-8", "UTF8_STRING", "text/plain"];

/// The globals the clipboard steps use, bound at session start.
pub(super) struct Clip {
    compositor: WlCompositor,
    wm: XdgWmBase,
    devices: WlDataDeviceManager,
    device: WlDataDevice,
    _keyboard: WlKeyboard,
}

/// Clipboard-related client state.
#[derive(Default)]
pub(super) struct ClipState {
    /// The helper surface, while mapped.
    surface: Option<WlSurface>,
    /// Serial of the helper's pending `xdg_surface.configure`.
    configure: Option<u32>,
    /// Keyboard enter serial while the helper has focus.
    focus: Option<u32>,
    /// The current selection offer and its MIME types; bumped on each selection event.
    offer: Option<WlDataOffer>,
    selections: u32,
    /// Our source and its text, while we own the selection.
    source: Option<(WlDataSource, String)>,
}

impl Clip {
    pub(super) fn bind(
        globals: &GlobalList,
        qh: &QueueHandle<State>,
        seat: &WlSeat,
    ) -> Result<Clip, String> {
        let bind_err = |name: &'static str| move |e| format!("cage lacks {name}: {e}");
        let compositor: WlCompositor = globals
            .bind(qh, 1..=4, ())
            .map_err(bind_err("wl_compositor"))?;
        let wm: XdgWmBase = globals
            .bind(qh, 1..=1, ())
            .map_err(bind_err("xdg_wm_base"))?;
        let devices: WlDataDeviceManager = globals
            .bind(qh, 1..=3, ())
            .map_err(bind_err("wl_data_device_manager"))?;
        let device = devices.get_data_device(seat, qh, ());
        Ok(Clip {
            compositor,
            wm,
            devices,
            device,
            _keyboard: seat.get_keyboard(qh, ()),
        })
    }
}

impl Session {
    fn clip(&self) -> Result<&Clip, String> {
        self.clip.as_ref().map_err(Clone::clone)
    }

    /// Makes `text` the selection, owned by this client until another one replaces it.
    pub fn clipboard_set(&mut self, text: &str) -> Result<(), String> {
        self.with_focus(|s, serial| {
            let clip = s.clip()?;
            let source = clip.devices.create_data_source(&s.qh, ());
            for mime in TEXT_MIMES.iter().chain([&OWN_MIME]) {
                source.offer(mime.to_string());
            }
            clip.device.set_selection(Some(&source), serial);
            if let Some((old, _)) = s.state.clip.source.replace((source, text.to_owned())) {
                old.destroy();
            }
            s.sync()
        })
    }

    /// Waits up to `ms` for the selection to be `want` (as text).
    pub fn expect_clipboard(&mut self, want: &str, ms: u64) -> Result<(), String> {
        self.with_focus(|s, _| {
            let deadline = Instant::now() + Duration::from_millis(ms);
            let mut got = None;
            let mut seen = None;
            loop {
                if seen != Some(s.state.clip.selections) {
                    seen = Some(s.state.clip.selections);
                    got = s.read_selection(deadline)?;
                    if got.as_deref() == Some(want) {
                        return Ok(());
                    }
                }
                let now = Instant::now();
                if now >= deadline {
                    return Err(format!("clipboard is {got:?}"));
                }
                s.pump((deadline - now).min(Duration::from_millis(50)))?;
            }
        })
    }

    /// The current selection as text; `None` without one or without a text type.
    fn read_selection(&mut self, deadline: Instant) -> Result<Option<String>, String> {
        let Some(offer) = self.state.clip.offer.clone() else {
            return Ok(None);
        };
        let mimes = offer.data::<Mutex<Vec<String>>>().expect("offer data");
        let mimes = mimes.lock().unwrap().clone();
        if mimes.iter().any(|m| m == OWN_MIME) {
            return Ok(self.state.clip.source.as_ref().map(|(_, t)| t.clone()));
        }
        let Some(mime) = TEXT_MIMES.iter().find(|t| mimes.iter().any(|m| m == *t)) else {
            return Ok(None);
        };
        let (mut r, w) = std::io::pipe().map_err(|e| e.to_string())?;
        offer.receive(mime.to_string(), w.as_fd());
        drop(w);
        self.queue.flush().map_err(wl_err)?;
        let mut bytes = Vec::new();
        let mut buf = [0; 4096];
        loop {
            let left = deadline.saturating_duration_since(Instant::now());
            let ts = Timespec::try_from(left).map_err(|e| e.to_string())?;
            let mut fds = [PollFd::new(&r, PollFlags::IN)];
            match rustix::event::poll(&mut fds, Some(&ts)) {
                Ok(0) => return Err("the selection owner sent nothing in time".into()),
                Ok(_) => {}
                Err(rustix::io::Errno::INTR) => continue,
                Err(e) => return Err(e.to_string()),
            }
            match r.read(&mut buf) {
                Ok(0) => break,
                Ok(n) => bytes.extend_from_slice(&buf[..n]),
                Err(e) => return Err(e.to_string()),
            }
        }
        String::from_utf8(bytes)
            .map(Some)
            .map_err(|_| "the selection is not UTF-8".into())
    }

    /// Maps the helper toplevel, runs `f` with its keyboard enter serial, and unmaps it.
    fn with_focus<T>(
        &mut self,
        f: impl FnOnce(&mut Session, u32) -> Result<T, String>,
    ) -> Result<T, String> {
        let clip = self.clip()?;
        let surface = clip.compositor.create_surface(&self.qh, ());
        let xdg = clip.wm.get_xdg_surface(&surface, &self.qh, ());
        let toplevel = xdg.get_toplevel(&self.qh, ());
        toplevel.set_title("wl-inject clipboard".into());
        self.state.clip.surface = Some(surface.clone());
        self.state.clip.configure = None;
        self.state.clip.focus = None;
        surface.commit();
        let file = memfd("wl-inject-clipboard")?;
        file.set_len(4).map_err(|e| e.to_string())?;
        let pool = self.shm.create_pool(file.as_fd(), 4, &self.qh, ());
        let buffer: WlBuffer =
            pool.create_buffer(0, 1, 1, 4, wl_shm::Format::Argb8888, &self.qh, ());
        let result = self
            .wait_until("the clipboard helper's configure", EVENT_TIMEOUT, |st| {
                st.clip.configure.is_some()
            })
            .and_then(|()| {
                xdg.ack_configure(self.state.clip.configure.unwrap());
                surface.attach(Some(&buffer), 0, 0);
                surface.commit();
                self.wait_until(
                    "keyboard focus on the clipboard helper",
                    EVENT_TIMEOUT,
                    |st| st.clip.focus.is_some(),
                )
            })
            .and_then(|()| {
                let serial = self.state.clip.focus.unwrap();
                f(self, serial)
            });
        toplevel.destroy();
        xdg.destroy();
        surface.destroy();
        buffer.destroy();
        pool.destroy();
        self.state.clip.surface = None;
        self.state.clip.focus = None;
        let synced = self.sync();
        result.and_then(|r| synced.map(|()| r))
    }
}

impl Dispatch<XdgWmBase, ()> for State {
    fn event(
        _: &mut Self,
        wm: &XdgWmBase,
        e: xdg_wm_base::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_wm_base::Event::Ping { serial } = e {
            wm.pong(serial);
        }
    }
}

impl Dispatch<XdgSurface, ()> for State {
    fn event(
        st: &mut Self,
        _: &XdgSurface,
        e: xdg_surface::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let xdg_surface::Event::Configure { serial } = e {
            st.clip.configure = Some(serial);
        }
    }
}

impl Dispatch<WlKeyboard, ()> for State {
    fn event(
        st: &mut Self,
        _: &WlKeyboard,
        e: wl_keyboard::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        match e {
            wl_keyboard::Event::Enter {
                serial, surface, ..
            } if st.clip.surface.as_ref() == Some(&surface) => st.clip.focus = Some(serial),
            wl_keyboard::Event::Leave { .. } => st.clip.focus = None,
            _ => {}
        }
    }
}

impl Dispatch<WlDataDevice, ()> for State {
    fn event(
        st: &mut Self,
        _: &WlDataDevice,
        e: wl_data_device::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_data_device::Event::Selection { id } = e {
            if let Some(old) = st.clip.offer.take() {
                old.destroy();
            }
            st.clip.offer = id;
            st.clip.selections += 1;
        }
    }

    event_created_child!(State, WlDataDevice, [
        wl_data_device::EVT_DATA_OFFER_OPCODE => (WlDataOffer, Mutex::new(Vec::new())),
    ]);
}

impl Dispatch<WlDataOffer, Mutex<Vec<String>>> for State {
    fn event(
        _: &mut Self,
        _: &WlDataOffer,
        e: wl_data_offer::Event,
        mimes: &Mutex<Vec<String>>,
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        if let wl_data_offer::Event::Offer { mime_type } = e {
            mimes.lock().unwrap().push(mime_type);
        }
    }
}

impl Dispatch<WlDataSource, ()> for State {
    fn event(
        st: &mut Self,
        source: &WlDataSource,
        e: wl_data_source::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<Self>,
    ) {
        let ours = st.clip.source.as_ref().filter(|(s, _)| s == source);
        match e {
            wl_data_source::Event::Send { fd, .. } => {
                if let Some((_, text)) = ours {
                    // Small texts fit the pipe buffer: this does not block.
                    let _ = std::fs::File::from(fd).write_all(text.as_bytes());
                }
            }
            wl_data_source::Event::Cancelled => {
                if ours.is_some() {
                    st.clip.source = None;
                }
                source.destroy();
            }
            _ => {}
        }
    }
}

delegate_noop!(State: WlCompositor);
delegate_noop!(State: ignore WlSurface);
delegate_noop!(State: ignore XdgToplevel);
delegate_noop!(State: WlDataDeviceManager);
