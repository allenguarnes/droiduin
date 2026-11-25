//! Input methods (fcitx5, IBus, on-screen keyboards) through `zwp_text_input_v3`.
//!
//! The framework names the editor being served ([`Editor`]: its window, Android `inputType`
//! and `imeOptions`, surrounding text and cursor rectangle) with
//! [`Display::set_text_input`], or `None` when no editor has focus. While the seat's
//! text-input focus (`enter`) is on that editor's window, or on the toplevel a dialog holding
//! it is a subsurface of (`State::surface_root`), the object is enabled and kept up to
//! date: content type and purpose from the input type, surrounding text (UTF-8, at most
//! [`MAX_SURROUNDING`] bytes around the selection) and the cursor rectangle (logical units,
//! local to the focused surface: a dialog's position is added). Only what changed is sent,
//! then committed. Edits go to the editor's window.
//!
//! Input method events accumulate until `done`, which becomes one [`Event::TextInput`] in
//! UTF-16 terms: the preedit with its cursor, the text to commit, and how much text to delete
//! around the selection (byte counts measured on the surrounding text last sent). Events are
//! applied whatever their serial; the spec's state handshake only matters for what we send,
//! and that is always the framework's latest. `leave` clears the preedit. Without the global,
//! nothing happens and key events stay the only text input.
//!
//! Spec: text-input-unstable-v3 (version 1).

use smithay_client_toolkit::reexports::protocols::wp::text_input::zv3::client::{
    zwp_text_input_manager_v3::ZwpTextInputManagerV3,
    zwp_text_input_v3::{self, ChangeCause, ContentHint, ContentPurpose, ZwpTextInputV3},
};
use wayland_client::{
    Connection, Dispatch, QueueHandle,
    protocol::{wl_seat::WlSeat, wl_surface::WlSurface},
};

use super::{Display, Event, State, WindowId, window::px_to_logical_signed};

/// The protocol's limit on surrounding text, in bytes.
const MAX_SURROUNDING: usize = 4000;

/// The editor the framework serves.
#[derive(Debug, Clone, PartialEq)]
pub struct Editor {
    pub window: WindowId,
    /// Android `EditorInfo.inputType` and `imeOptions`.
    pub input_type: i32,
    pub ime_options: i32,
    /// Text around the selection and the selection in it (UTF-16 offsets: cursor, anchor);
    /// `None` keeps what was sent last (the framework sends none while text is composing).
    pub text: Option<(String, u32, u32)>,
    /// Cursor rectangle in window px `[x, y, w, h]`; `None` keeps the last one.
    pub cursor: Option<[i32; 4]>,
}

/// Surrounding text as sent: UTF-8 with byte offsets of the cursor and anchor.
#[derive(Debug, Default, Clone, PartialEq)]
struct Surrounding {
    text: String,
    cursor: usize,
    anchor: usize,
}

/// What the compositor was told since the last `enable`.
#[derive(Debug, Default)]
struct Sent {
    content: Option<(ContentHint, ContentPurpose)>,
    surrounding: Option<Surrounding>,
    rect: Option<[i32; 4]>,
}

/// Where the served editor's window is: the window whose surface takes the seat's focus for
/// it, that window's scale, and the editor window's position in it (px).
type At = (WindowId, u32, (i32, i32));

/// A `zwp_text_input_v3` request, as [`TextInput::plan`] decides them.
#[derive(Debug, PartialEq)]
enum Request {
    /// Enable for the editor in this window, of this input type (logged).
    Enable(WindowId, i32),
    Disable,
    ContentType(ContentHint, ContentPurpose),
    Surrounding(Surrounding, ChangeCause),
    /// Surface-local logical units.
    Cursor([i32; 4]),
    Commit,
}

/// Input method events since the last `done`.
#[derive(Debug, Default)]
struct Pending {
    preedit: Option<(String, i32, i32)>,
    commit: Option<String>,
    delete: (u32, u32),
}

pub(super) struct TextInput {
    manager: Option<ZwpTextInputManagerV3>,
    input: Option<ZwpTextInputV3>,
    /// The window whose surface has the seat's text-input focus.
    focus: Option<WindowId>,
    editor: Option<Editor>,
    /// `Some` while enabled.
    sent: Option<Sent>,
    /// The surrounding text last sent, kept across `enable`s for byte-count conversions.
    surrounding: Option<Surrounding>,
    pending: Pending,
    /// An input method event was delivered since the last sync: the next state it causes is
    /// the input method's doing.
    ime_change: bool,
}

impl TextInput {
    pub(super) fn new(manager: Option<ZwpTextInputManagerV3>) -> TextInput {
        TextInput {
            manager,
            input: None,
            focus: None,
            editor: None,
            sent: None,
            surrounding: None,
            pending: Pending::default(),
            ime_change: false,
        }
    }

    /// Window `id` was destroyed: it neither has focus nor an editor any more.
    pub(super) fn window_gone(&mut self, id: WindowId) {
        if self.focus == Some(id) {
            self.focus = None;
            self.sent = None;
        }
        if self.editor.as_ref().is_some_and(|e| e.window == id) {
            self.editor = None;
        }
    }

    /// The requests that bring the compositor's view in line with the served editor, given
    /// where its window is (`at`), and records them as sent.
    fn plan(&mut self, at: Option<At>) -> Vec<Request> {
        let mut out = Vec::new();
        let editor = self
            .editor
            .as_ref()
            .zip(at)
            .filter(|(_, at)| Some(at.0) == self.focus);
        let Some((editor, (_, scale, (dx, dy)))) = editor else {
            if self.sent.take().is_some() {
                out.extend([Request::Disable, Request::Commit]);
            }
            return out;
        };
        let sent = match &mut self.sent {
            Some(sent) => sent,
            slot => {
                out.push(Request::Enable(editor.window, editor.input_type));
                slot.insert(Sent::default())
            }
        };
        let content = content_type(editor.input_type, editor.ime_options);
        if sent.content != Some(content) {
            out.push(Request::ContentType(content.0, content.1));
            sent.content = Some(content);
        }
        if let Some((text, cursor, anchor)) = &editor.text {
            let s = surrounding(text, *cursor, *anchor);
            if sent.surrounding.as_ref() != Some(&s) {
                let cause = if self.ime_change {
                    ChangeCause::InputMethod
                } else {
                    ChangeCause::Other
                };
                sent.surrounding = Some(s.clone());
                self.surrounding = Some(s.clone());
                out.push(Request::Surrounding(s, cause));
            }
        }
        if let Some([x, y, w, h]) = editor.cursor {
            let l = |v: i32| px_to_logical_signed(v, scale);
            let rect = [l(x + dx), l(y + dy), l(w).max(1), l(h).max(1)];
            if sent.rect != Some(rect) {
                out.push(Request::Cursor(rect));
                sent.rect = Some(rect);
            }
        }
        self.ime_change = false;
        if !out.is_empty() {
            out.push(Request::Commit);
        }
        out
    }

    /// Creates the text input of the (first) seat.
    pub(super) fn add_seat(&mut self, qh: &QueueHandle<State>, seat: &WlSeat) {
        if self.input.is_none()
            && let Some(m) = &self.manager
        {
            self.input = Some(m.get_text_input(seat, qh, ()));
        }
    }
}

impl Display {
    /// Whether the compositor offers `zwp_text_input_v3`.
    pub fn text_input_available(&self) -> bool {
        self.state.text_input.manager.is_some()
    }

    /// The editor to serve, or `None` when no text editor has focus.
    pub fn set_text_input(&mut self, editor: Option<Editor>) {
        let ti = &mut self.state.text_input;
        if ti.manager.is_none() {
            return;
        }
        if let (Some(new), Some(old)) = (&editor, &ti.editor)
            && new.window == old.window
        {
            // Partial updates keep what they leave out.
            let mut merged = new.clone();
            merged.text = new.text.clone().or_else(|| old.text.clone());
            merged.cursor = new.cursor.or(old.cursor);
            ti.editor = Some(merged);
        } else {
            ti.editor = editor;
        }
        self.state.sync_text_input();
    }
}

impl State {
    /// Brings the compositor's view in line with the served editor.
    fn sync_text_input(&mut self) {
        let ti = &self.text_input;
        let Some(input) = ti.input.clone() else {
            return;
        };
        let at = self.editor_at();
        for request in self.text_input.plan(at) {
            match request {
                Request::Enable(window, input_type) => {
                    input.enable();
                    if crate::run::verbose() {
                        eprintln!(
                            "I/droiduin: text input: enabled on window {window} (inputType \
                             {input_type:#x})"
                        );
                    }
                }
                Request::Disable => {
                    input.disable();
                    if crate::run::verbose() {
                        eprintln!("I/droiduin: text input: disabled");
                    }
                }
                Request::ContentType(hint, purpose) => input.set_content_type(hint, purpose),
                Request::Surrounding(s, cause) => {
                    input.set_text_change_cause(cause);
                    input.set_surrounding_text(s.text, s.cursor as i32, s.anchor as i32);
                }
                Request::Cursor([x, y, w, h]) => input.set_cursor_rectangle(x, y, w, h),
                Request::Commit => input.commit(),
            }
        }
    }

    /// Where the served editor's window is (see [`At`]).
    fn editor_at(&self) -> Option<At> {
        let editor = self.text_input.editor.as_ref()?;
        let (root, shift) = self.surface_root(editor.window)?;
        Some((root, self.win(root)?.size.scale_120, shift))
    }

    fn text_input_done(&mut self) {
        let at = self.editor_at();
        let ti = &mut self.text_input;
        let pending = std::mem::take(&mut ti.pending);
        let Some(focus) = ti.focus else {
            return;
        };
        // The edit is for the served editor when its window is shown in the focused surface.
        let window = match (&ti.editor, at) {
            (Some(e), Some((root, ..))) if root == focus => e.window,
            _ => focus,
        };
        let (delete_before, delete_after) = match &ti.surrounding {
            Some(s) => delete_units(s, pending.delete.0, pending.delete.1),
            None => pending.delete,
        };
        let (preedit, cursor) = match pending.preedit {
            Some((text, begin, end)) => {
                let cursor = utf16_offset(&text, begin).zip(utf16_offset(&text, end));
                (Some(text), cursor)
            }
            None => (None, None),
        };
        ti.ime_change = true;
        self.events.push_back(Event::TextInput {
            window,
            preedit,
            cursor,
            commit: pending.commit,
            delete_before,
            delete_after,
        });
    }
}

impl Dispatch<ZwpTextInputV3, ()> for State {
    fn event(
        state: &mut State,
        _: &ZwpTextInputV3,
        event: zwp_text_input_v3::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
        use zwp_text_input_v3::Event as E;
        match event {
            E::Enter { surface } => {
                state.text_input.focus = state.window_of(&surface);
                state.text_input.sent = None;
                state.sync_text_input();
            }
            E::Leave { surface } => leave(state, &surface),
            E::PreeditString {
                text,
                cursor_begin,
                cursor_end,
            } => {
                state.text_input.pending.preedit = text.map(|t| (t, cursor_begin, cursor_end));
            }
            E::CommitString { text } => state.text_input.pending.commit = text,
            E::DeleteSurroundingText {
                before_length,
                after_length,
            } => state.text_input.pending.delete = (before_length, after_length),
            E::Done { .. } => state.text_input_done(),
            _ => {}
        }
    }
}

/// Focus left the surface: it is disabled implicitly, and its preedit goes (an empty `done`).
fn leave(state: &mut State, surface: &WlSurface) {
    let ti = &mut state.text_input;
    let window = state
        .windows
        .iter()
        .position(|w| w.as_ref().is_some_and(|w| w.shell.wl_surface() == surface))
        .map(|i| i as WindowId);
    if window.is_none() || ti.focus != window {
        return;
    }
    ti.pending = Pending::default();
    state.text_input_done();
    let ti = &mut state.text_input;
    ti.focus = None;
    if ti.sent.take().is_some() && crate::run::verbose() {
        eprintln!("I/droiduin: text input: focus left; disabled");
    }
}

impl Dispatch<ZwpTextInputManagerV3, ()> for State {
    fn event(
        _: &mut State,
        _: &ZwpTextInputManagerV3,
        _: <ZwpTextInputManagerV3 as wayland_client::Proxy>::Event,
        _: &(),
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
    }
}

/// Content hint and purpose for an Android `inputType` and `imeOptions`
/// (`android.text.InputType`, `EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING`).
fn content_type(input_type: i32, ime_options: i32) -> (ContentHint, ContentPurpose) {
    const CLASS_TEXT: i32 = 1;
    const CLASS_NUMBER: i32 = 2;
    const CLASS_PHONE: i32 = 3;
    const CLASS_DATETIME: i32 = 4;
    const NO_PERSONALIZED_LEARNING: i32 = 0x100_0000;
    let class = input_type & 0xf;
    let variation = input_type & 0xff0;
    let flags = input_type & 0xfff000;
    let mut hint = ContentHint::None;
    let purpose = match class {
        CLASS_TEXT => {
            let purpose = match variation {
                0x10 => ContentPurpose::Url,
                0x20 | 0xd0 => ContentPurpose::Email,
                0x60 => ContentPurpose::Name,
                0x80 | 0xe0 => {
                    hint |= ContentHint::HiddenText | ContentHint::SensitiveData;
                    ContentPurpose::Password
                }
                0x90 => {
                    hint |= ContentHint::SensitiveData;
                    ContentPurpose::Password
                }
                _ => ContentPurpose::Normal,
            };
            let suggest = flags & 0x80000 == 0 && purpose != ContentPurpose::Password;
            if suggest && purpose == ContentPurpose::Normal {
                hint |= ContentHint::Completion | ContentHint::Spellcheck;
            }
            if flags & 0x1000 != 0 {
                hint |= ContentHint::Uppercase;
            } else if flags & 0x2000 != 0 {
                hint |= ContentHint::Titlecase;
            } else if flags & 0x4000 != 0 {
                hint |= ContentHint::AutoCapitalization;
            }
            if flags & 0x8000 != 0 && suggest {
                hint |= ContentHint::Spellcheck;
            }
            if flags & 0x10000 != 0 && suggest {
                hint |= ContentHint::Completion;
            }
            if flags & 0x60000 != 0 {
                hint |= ContentHint::Multiline;
            }
            purpose
        }
        CLASS_NUMBER if variation == 0x10 => {
            hint |= ContentHint::HiddenText | ContentHint::SensitiveData;
            ContentPurpose::Pin
        }
        CLASS_NUMBER if flags & 0x3000 != 0 => ContentPurpose::Number,
        CLASS_NUMBER => ContentPurpose::Digits,
        CLASS_PHONE => ContentPurpose::Phone,
        CLASS_DATETIME => match variation {
            0x10 => ContentPurpose::Date,
            0x20 => ContentPurpose::Time,
            _ => ContentPurpose::Datetime,
        },
        _ => ContentPurpose::Normal,
    };
    if ime_options & NO_PERSONALIZED_LEARNING != 0 {
        hint |= ContentHint::SensitiveData;
    }
    (hint, purpose)
}

/// The byte offset of UTF-16 offset `units` in `s` (clamped to its end).
fn byte_offset(s: &str, units: u32) -> usize {
    let mut n = 0;
    for (i, c) in s.char_indices() {
        if n >= units as usize {
            return i;
        }
        n += c.len_utf16();
    }
    s.len()
}

/// UTF-16 length of `s[from..to]`, both rounded inward to char boundaries.
fn units(s: &str, from: usize, to: usize) -> u32 {
    let mut from = from.min(s.len());
    while !s.is_char_boundary(from) {
        from += 1;
    }
    let mut to = to.min(s.len()).max(from);
    while !s.is_char_boundary(to) {
        to -= 1;
    }
    s[from..to.max(from)].encode_utf16().count() as u32
}

/// UTF-16 offset of byte offset `byte` in `s`; `None` for a negative one (a hidden cursor).
fn utf16_offset(s: &str, byte: i32) -> Option<i32> {
    let byte = usize::try_from(byte).ok()?;
    Some(units(s, 0, byte) as i32)
}

/// Surrounding text for `text` with the selection at UTF-16 offsets `cursor`/`anchor`:
/// UTF-8, cut to [`MAX_SURROUNDING`] bytes centered on the selection (its end kept when the
/// selection alone is longer).
fn surrounding(text: &str, cursor: u32, anchor: u32) -> Surrounding {
    let (c, a) = (byte_offset(text, cursor), byte_offset(text, anchor));
    let (lo, hi) = (c.min(a), c.max(a));
    let (mut start, mut end) = (0, text.len());
    if text.len() > MAX_SURROUNDING {
        if hi - lo >= MAX_SURROUNDING {
            start = hi - MAX_SURROUNDING;
            end = hi;
        } else {
            let spare = MAX_SURROUNDING - (hi - lo);
            start = lo.saturating_sub(spare / 2);
            end = (start + MAX_SURROUNDING).min(text.len());
            start = end - MAX_SURROUNDING;
        }
        while !text.is_char_boundary(start) {
            start += 1;
        }
        while !text.is_char_boundary(end) {
            end -= 1;
        }
    }
    Surrounding {
        text: text[start..end].to_owned(),
        cursor: c.clamp(start, end) - start,
        anchor: a.clamp(start, end) - start,
    }
}

/// `delete_surrounding_text` byte counts (before the selection, after it) as UTF-16 counts.
fn delete_units(s: &Surrounding, before: u32, after: u32) -> (u32, u32) {
    let (lo, hi) = (s.cursor.min(s.anchor), s.cursor.max(s.anchor));
    (
        units(&s.text, lo.saturating_sub(before as usize), lo),
        units(&s.text, hi, hi.saturating_add(after as usize)),
    )
}

#[cfg(test)]
mod tests {
    use super::*;

    fn editor(window: WindowId, text: &str, cursor: u32) -> Editor {
        Editor {
            window,
            input_type: 0x1, // TYPE_CLASS_TEXT
            ime_options: 0,
            text: Some((text.into(), cursor, cursor)),
            cursor: Some([10, 20, 2, 16]),
        }
    }

    /// Focus and editor changes as the compositor and the framework would make them, and the
    /// requests each one sends.
    #[test]
    fn requests_follow_focus_and_editor() {
        use Request as Q;
        let mut ti = TextInput::new(None);
        // Window 1 is a toplevel at 2x: px halve to logical units.
        let scale = Some((1, 240, (0, 0)));
        // Text-input focus on window 0 without an editor: nothing to say.
        ti.focus = Some(0);
        assert_eq!(ti.plan(scale), []);
        // An editor in window 1 while focus is on window 0: still nothing.
        ti.editor = Some(editor(1, "hi", 2));
        assert_eq!(ti.plan(scale), []);
        // Focus on its window: enable with everything, then commit.
        ti.focus = Some(1);
        let hint = ContentHint::Completion | ContentHint::Spellcheck;
        let s = surrounding("hi", 2, 2);
        assert_eq!(
            ti.plan(scale),
            [
                Q::Enable(1, 0x1),
                Q::ContentType(hint, ContentPurpose::Normal),
                Q::Surrounding(s, ChangeCause::Other),
                Q::Cursor([5, 10, 1, 8]),
                Q::Commit,
            ]
        );
        // Nothing changed: nothing sent.
        assert_eq!(ti.plan(scale), []);
        // The input method typed: the new text is its doing.
        ti.ime_change = true;
        ti.editor = Some(editor(1, "hi!", 3));
        assert_eq!(
            ti.plan(scale),
            [
                Q::Surrounding(surrounding("hi!", 3, 3), ChangeCause::InputMethod),
                Q::Commit
            ]
        );
        // Composing: no text (kept), only the cursor moves.
        let mut e = editor(1, "", 0);
        e.text = None;
        e.cursor = Some([30, 20, 2, 16]);
        ti.editor = Some(e);
        assert_eq!(ti.plan(scale), [Q::Cursor([15, 10, 1, 8]), Q::Commit]);
        // Focus leaves (the compositor disabled it) and comes back: enabled again, in full.
        ti.focus = None;
        ti.sent = None;
        assert_eq!(ti.plan(scale), []);
        ti.focus = Some(1);
        assert_eq!(ti.plan(scale).first(), Some(&Q::Enable(1, 0x1)));
        // An editor in dialog 2, a subsurface of window 1 at (100, 40) px: served while window
        // 1 has focus, its cursor in window 1's coordinates.
        ti.editor = Some(editor(2, "hi", 2));
        let rect = ti.plan(Some((1, 240, (100, 40))));
        let s = surrounding("hi", 2, 2);
        assert_eq!(
            rect[..2],
            [
                Q::Surrounding(s, ChangeCause::Other),
                Q::Cursor([55, 30, 1, 8])
            ]
        );
        // The editor goes: disable.
        ti.editor = None;
        assert_eq!(ti.plan(scale), [Q::Disable, Q::Commit]);
        assert_eq!(ti.plan(scale), []);
    }

    #[test]
    fn content_types() {
        use ContentHint as H;
        use ContentPurpose as P;
        // Plain text, multi-line with sentence caps: suggestions on.
        assert_eq!(
            content_type(0x1 | 0x4000 | 0x20000, 0),
            (
                H::Completion | H::Spellcheck | H::AutoCapitalization | H::Multiline,
                P::Normal
            )
        );
        // No suggestions; caps words.
        assert_eq!(
            content_type(0x1 | 0x80000 | 0x2000, 0),
            (H::Titlecase, P::Normal)
        );
        assert_eq!(content_type(0x11, 0), (H::None, P::Url));
        assert_eq!(content_type(0x21, 0), (H::None, P::Email));
        assert_eq!(content_type(0xd1, 0), (H::None, P::Email));
        assert_eq!(content_type(0x61, 0), (H::None, P::Name));
        assert_eq!(
            content_type(0x81, 0),
            (H::HiddenText | H::SensitiveData, P::Password)
        );
        assert_eq!(content_type(0x91, 0), (H::SensitiveData, P::Password));
        assert_eq!(content_type(0x2, 0), (H::None, P::Digits));
        assert_eq!(content_type(0x2 | 0x2000, 0), (H::None, P::Number));
        assert_eq!(content_type(0x2 | 0x1000, 0), (H::None, P::Number));
        assert_eq!(
            content_type(0x12, 0),
            (H::HiddenText | H::SensitiveData, P::Pin)
        );
        assert_eq!(content_type(0x3, 0), (H::None, P::Phone));
        assert_eq!(content_type(0x14, 0), (H::None, P::Date));
        assert_eq!(content_type(0x24, 0), (H::None, P::Time));
        assert_eq!(content_type(0x4, 0), (H::None, P::Datetime));
        // Incognito: no personalized learning.
        assert_eq!(
            content_type(0x1 | 0x80000, 0x100_0000),
            (H::SensitiveData, P::Normal)
        );
    }

    #[test]
    fn utf16_and_utf8_offsets() {
        let s = "aé😀b"; // UTF-8 bytes 1+2+4+1, UTF-16 units 1+1+2+1
        assert_eq!(byte_offset(s, 0), 0);
        assert_eq!(byte_offset(s, 2), 3);
        assert_eq!(byte_offset(s, 4), 7);
        assert_eq!(byte_offset(s, 99), 8);
        assert_eq!(utf16_offset(s, 3), Some(2));
        assert_eq!(utf16_offset(s, 7), Some(4));
        // Inside a character: rounded back to its start.
        assert_eq!(utf16_offset(s, 5), Some(2));
        assert_eq!(utf16_offset(s, -1), None);
        assert_eq!(utf16_offset(s, 100), Some(5));
    }

    #[test]
    fn surrounding_text_in_bytes() {
        let s = surrounding("aé😀b", 4, 2);
        assert_eq!((s.text.as_str(), s.cursor, s.anchor), ("aé😀b", 7, 3));
    }

    #[test]
    fn long_surrounding_text_is_cut_around_the_selection() {
        let text = "é".repeat(3000); // 6000 bytes
        let s = surrounding(&text, 1500, 1500);
        assert!(s.text.len() <= MAX_SURROUNDING);
        assert_eq!(s.cursor, s.anchor);
        // Centered: as much before the cursor as after it.
        assert_eq!(s.cursor, s.text.len() - s.cursor);
        // Near the start: the cut is all after.
        let s = surrounding(&text, 10, 10);
        assert_eq!((s.cursor, s.text.len()), (20, MAX_SURROUNDING));
        // A selection longer than the limit keeps its end, where the cursor is.
        let s = surrounding(&text, 2900, 10);
        assert_eq!(s.text.len(), MAX_SURROUNDING);
        assert_eq!((s.cursor, s.anchor), (MAX_SURROUNDING, 0));
    }

    #[test]
    fn deletions_convert_to_utf16() {
        let s = surrounding("aé😀b|cd", 4, 4); // cursor after the emoji
        assert_eq!(delete_units(&s, 4, 0), (2, 0), "the emoji is two units");
        assert_eq!(delete_units(&s, 6, 0), (3, 0), "é and the emoji");
        assert_eq!(delete_units(&s, 100, 2), (4, 2), "clamped to the text");
        // A cut through a character deletes only whole ones.
        assert_eq!(delete_units(&s, 3, 0), (0, 0));
        // Around a selection: before its start, after its end.
        let s = surrounding("abcdef", 4, 2);
        assert_eq!(delete_units(&s, 1, 1), (1, 1));
        assert_eq!((s.cursor, s.anchor), (4, 2));
    }
}
