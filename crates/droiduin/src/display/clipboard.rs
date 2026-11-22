//! The clipboard: the seat's `wl_data_device` selection.
//!
//! Setting it (main thread, [`Display::set_selection`](super::Display::set_selection)) offers
//! a `wl_data_source` with the usual text MIME types, plus `text/html` when there is HTML,
//! and a private owner type that marks the offer as this process's own. `send` requests are
//! answered on a short-lived writer thread, so a slow reader never blocks the main Looper.
//!
//! Reading goes through a [`Selection`] handle, usable from any thread: it reports whether
//! the current offer is ours, foreign text, or something else, and reads foreign text through
//! a pipe with a deadline. A new foreign offer becomes [`Event::Selection`]. Compositors only
//! send selections to the client with keyboard focus, so the view is current while focused,
//! and regaining focus re-announces an unchanged foreign selection. A cleared selection is
//! not announced (sctk reports only new offers).
//!
//! Spec: `wayland.xml` (`wl_data_device_manager` v3).

use std::{
    io::{self, Read, Write},
    os::fd::AsFd,
    sync::{Arc, OnceLock},
    time::{Duration, Instant},
};

use rustix::event::{PollFd, PollFlags, Timespec};
use smithay_client_toolkit::data_device_manager::{
    DataDeviceManagerState, WritePipe,
    data_device::{DataDevice, DataDeviceData, DataDeviceHandler},
    data_offer::{DataOfferHandler, DragOffer, SelectionOffer},
    data_source::{CopyPasteSource, DataSourceHandler},
};
use wayland_client::{
    Connection, Proxy, QueueHandle,
    backend::WaylandError,
    protocol::{
        wl_data_device::WlDataDevice, wl_data_device_manager::DndAction,
        wl_data_source::WlDataSource, wl_seat::WlSeat, wl_surface::WlSurface,
    },
};

use super::{Event, State, io_err};

/// Text types, in the order a reader prefers them. `STRING` is Latin-1 (ICCCM).
const TEXT_MIMES: [&str; 5] = [
    "text/plain;charset=utf-8",
    "UTF8_STRING",
    "text/plain",
    "TEXT",
    "STRING",
];
const HTML_MIME: &str = "text/html";
/// Largest selection read; more is an error rather than unbounded memory.
const MAX_READ: usize = 16 << 20;

/// The private MIME type that marks this process's own offers.
fn owner_mime() -> &'static str {
    static MIME: OnceLock<String> = OnceLock::new();
    MIME.get_or_init(|| format!("application/x-droiduin-owner;pid={}", std::process::id()))
}

/// The clipboard part of the display [`State`] (main thread).
pub(super) struct Clipboard {
    manager: Option<DataDeviceManagerState>,
    device: Option<DataDevice>,
    shared: Selection,
    /// The source we offer and what it serves.
    source: Option<(CopyPasteSource, Arc<Content>)>,
}

/// What an own selection serves.
struct Content {
    text: String,
    html: Option<String>,
}

/// The current selection as [`Selection::state`] sees it.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum SelectionState {
    /// No selection (or none known: no seat, or never focused).
    None,
    /// Offered by this process.
    Own,
    /// Another client offers text.
    Text,
    /// Another client offers something without a text type.
    Other,
}

/// A handle on the seat's selection for any thread.
#[derive(Clone)]
pub struct Selection {
    conn: Connection,
    /// Set once, when the seat appears.
    device: Arc<OnceLock<WlDataDevice>>,
}

impl Clipboard {
    pub(super) fn new(manager: Option<DataDeviceManagerState>, conn: &Connection) -> Clipboard {
        Clipboard {
            manager,
            device: None,
            shared: Selection {
                conn: conn.clone(),
                device: Arc::new(OnceLock::new()),
            },
            source: None,
        }
    }

    pub(super) fn selection(&self) -> Selection {
        self.shared.clone()
    }

    /// Creates the data device for the first seat that shows up.
    pub(super) fn add_seat(&mut self, qh: &QueueHandle<State>, seat: &WlSeat) {
        if self.device.is_some() {
            return;
        }
        if let Some(m) = &self.manager {
            let device = m.get_data_device(qh, seat);
            let _ = self.shared.device.set(device.inner().clone());
            self.device = Some(device);
        }
    }

    /// Offers `text` (and `html`) as the selection, with input `serial`.
    pub(super) fn set(
        &mut self,
        qh: &QueueHandle<State>,
        serial: u32,
        text: String,
        html: Option<String>,
    ) -> io::Result<()> {
        let (Some(m), Some(device)) = (&self.manager, &self.device) else {
            return Err(io::Error::other("no data device"));
        };
        let html_mime = html.as_ref().map(|_| HTML_MIME);
        let mimes = TEXT_MIMES
            .iter()
            .copied()
            .chain(html_mime)
            .chain([owner_mime()]);
        let source = m.create_copy_paste_source(qh, mimes);
        source.set_selection(device, serial);
        // Replacing the old source drops (destroys) it.
        self.source = Some((source, Arc::new(Content { text, html })));
        Ok(())
    }

    /// Withdraws our selection, if we own it.
    pub(super) fn clear(&mut self, serial: u32) {
        if let (Some(_), Some(device)) = (self.source.take(), &self.device) {
            device.unset_selection(serial);
        }
    }
}

impl Selection {
    fn offer(&self) -> Option<SelectionOffer> {
        self.device
            .get()?
            .data::<DataDeviceData>()?
            .selection_offer()
    }

    pub fn state(&self) -> SelectionState {
        match self.offer() {
            None => SelectionState::None,
            Some(offer) => offer.with_mime_types(classify),
        }
    }

    /// Reads a foreign selection's text, waiting at most `timeout` for its owner. `Ok(None)`
    /// when there is no foreign text selection (an own one is never read: the main thread
    /// would be waiting on itself).
    pub fn read_text(&self, timeout: Duration) -> io::Result<Option<String>> {
        let Some(offer) = self.offer() else {
            return Ok(None);
        };
        let Some(mime) = offer.with_mime_types(|m| {
            (classify(m) == SelectionState::Text).then(|| best_text_mime(m).map(str::to_owned))?
        }) else {
            return Ok(None);
        };
        let pipe = offer.receive(mime.clone()).map_err(io_err)?;
        match self.conn.flush() {
            Ok(()) => {}
            Err(WaylandError::Io(e)) if e.kind() == io::ErrorKind::WouldBlock => {}
            Err(e) => return Err(io_err(e)),
        }
        let bytes = read_until_eof(pipe, Instant::now() + timeout)?;
        Ok(Some(decode(&mime, bytes)))
    }
}

fn classify(mimes: &[String]) -> SelectionState {
    if mimes.iter().any(|m| m == owner_mime()) {
        SelectionState::Own
    } else if best_text_mime(mimes).is_some() {
        SelectionState::Text
    } else {
        SelectionState::Other
    }
}

/// The text type to request from an offer of `mimes`.
fn best_text_mime(mimes: &[String]) -> Option<&'static str> {
    TEXT_MIMES
        .into_iter()
        .find(|t| mimes.iter().any(|m| m.eq_ignore_ascii_case(t)))
}

fn decode(mime: &str, bytes: Vec<u8>) -> String {
    if mime == "STRING" {
        bytes.iter().map(|&b| b as char).collect()
    } else {
        String::from_utf8(bytes).unwrap_or_else(|e| String::from_utf8_lossy(e.as_bytes()).into())
    }
}

/// Reads `pipe` to EOF, failing with `TimedOut` at `deadline` and past [`MAX_READ`] bytes.
fn read_until_eof(mut pipe: impl Read + AsFd, deadline: Instant) -> io::Result<Vec<u8>> {
    let mut out = Vec::new();
    let mut buf = [0u8; 8192];
    loop {
        let left = deadline.saturating_duration_since(Instant::now());
        let timeout = Timespec::try_from(left).map_err(io::Error::other)?;
        let mut fds = [PollFd::new(&pipe, PollFlags::IN)];
        match rustix::event::poll(&mut fds, Some(&timeout)) {
            Ok(0) => return Err(io::ErrorKind::TimedOut.into()),
            Ok(_) => {}
            Err(rustix::io::Errno::INTR) => continue,
            Err(e) => return Err(e.into()),
        }
        match pipe.read(&mut buf) {
            Ok(0) => return Ok(out),
            Ok(n) if out.len() + n > MAX_READ => {
                return Err(io::Error::other("selection too large"));
            }
            Ok(n) => out.extend_from_slice(&buf[..n]),
            Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
            Err(e) => return Err(e),
        }
    }
}

impl DataSourceHandler for State {
    fn accept_mime(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlDataSource,
        _: Option<String>,
    ) {
    }

    fn send_request(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        source: &WlDataSource,
        mime: String,
        mut pipe: WritePipe,
    ) {
        let Some((_, content)) = self
            .clipboard
            .source
            .as_ref()
            .filter(|(s, _)| s.inner() == source)
        else {
            return; // Dropping the pipe closes it: the reader sees an empty selection.
        };
        let html = mime == HTML_MIME;
        if !html && !TEXT_MIMES.iter().any(|t| mime.eq_ignore_ascii_case(t)) {
            return;
        }
        let content = content.clone();
        // A reader may take its time (or never read): write on a thread of its own.
        let _ = std::thread::Builder::new()
            .name("clipboard-send".into())
            .spawn(move || {
                let bytes = match (html, &content.html) {
                    (true, Some(h)) => h.as_bytes(),
                    _ => content.text.as_bytes(),
                };
                let _ = pipe.write_all(bytes);
            });
    }

    fn cancelled(&mut self, _: &Connection, _: &QueueHandle<Self>, source: &WlDataSource) {
        let c = &mut self.clipboard;
        if c.source.as_ref().is_some_and(|(s, _)| s.inner() == source) {
            c.source = None; // Dropping destroys it.
        } else {
            source.destroy();
        }
    }

    fn dnd_dropped(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataSource) {}

    fn dnd_finished(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataSource) {}

    fn action(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataSource, _: DndAction) {}
}

impl DataDeviceHandler for State {
    fn enter(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &WlDataDevice,
        _: f64,
        _: f64,
        _: &WlSurface,
    ) {
    }

    fn leave(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataDevice) {}

    fn motion(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataDevice, _: f64, _: f64) {}

    fn selection(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataDevice) {
        if self.clipboard.shared.state() != SelectionState::Own {
            self.events.push_back(Event::Selection);
        }
    }

    fn drop_performed(&mut self, _: &Connection, _: &QueueHandle<Self>, _: &WlDataDevice) {}
}

impl DataOfferHandler for State {
    fn source_actions(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &mut DragOffer,
        _: DndAction,
    ) {
    }

    fn selected_action(
        &mut self,
        _: &Connection,
        _: &QueueHandle<Self>,
        _: &mut DragOffer,
        _: DndAction,
    ) {
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn strings(v: &[&str]) -> Vec<String> {
        v.iter().map(|s| s.to_string()).collect()
    }

    #[test]
    fn classifies_offers() {
        let own = strings(&["text/plain", owner_mime()]);
        assert_eq!(classify(&own), SelectionState::Own);
        let text = strings(&["image/png", "TEXT", "text/plain;charset=UTF-8"]);
        assert_eq!(classify(&text), SelectionState::Text);
        assert_eq!(best_text_mime(&text), Some("text/plain;charset=utf-8"));
        assert_eq!(best_text_mime(&strings(&["STRING", "TEXT"])), Some("TEXT"));
        assert_eq!(classify(&strings(&["image/png"])), SelectionState::Other);
    }

    #[test]
    fn decodes_latin1_and_utf8() {
        assert_eq!(decode("STRING", vec![0x63, 0xe9]), "cé");
        assert_eq!(decode("UTF8_STRING", "cé".into()), "cé");
        assert_eq!(decode("text/plain", vec![0x63, 0xff]), "c\u{fffd}");
    }

    #[test]
    fn reads_pipe_to_eof_or_deadline() {
        let (r, mut w) = io::pipe().unwrap();
        let writer = std::thread::spawn(move || {
            w.write_all(b"hello ").unwrap();
            std::thread::sleep(Duration::from_millis(20));
            w.write_all(b"world").unwrap();
        });
        let got = read_until_eof(r, Instant::now() + Duration::from_secs(5));
        writer.join().unwrap();
        assert_eq!(got.unwrap(), b"hello world");

        // A writer that never closes: the deadline ends the read.
        let (r, _w) = io::pipe().unwrap();
        let start = Instant::now();
        let got = read_until_eof(r, start + Duration::from_millis(50));
        assert_eq!(got.unwrap_err().kind(), io::ErrorKind::TimedOut);
        assert!(start.elapsed() < Duration::from_secs(2));
    }
}
