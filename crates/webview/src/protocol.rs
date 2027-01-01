//! The messages between an app process (`crates/droiduin/src/webview`) and its
//! `droiduin-webview` helper, and their wire format. Std only.
//!
//! The two talk over an inherited `AF_UNIX` stream socketpair ([`crate::channel`]). Each
//! message is `u32 length (LE)` + `u16 kind (LE)` + fields, where `length` counts the kind and
//! the fields. Fields are little-endian; `bool` is one byte; `String` and `Vec<u8>` are a `u32`
//! byte length plus the bytes (UTF-8 for strings). [`Event::Buffer`] carries one file
//! descriptor as `SCM_RIGHTS` ancillary data on its own bytes.
//!
//! Views are numbered by the app (`view`, one CEF browser each). Coordinates are physical
//! pixels; `scale` is the density (device pixels per DIP).
//!
//! Frames: the helper paints a view into a shared memfd of [`FRAME_SLOTS`] frames, each
//! `width * height` BGRA premultiplied pixels (sent once per size as [`Event::Buffer`], with
//! a generation number), then sends [`Event::Frame`] naming the slot it wrote and the
//! rectangle that changed since the previous frame. A slot belongs to the app from its
//! `Frame` until the app releases it, which it does when nothing draws it any more (any
//! thread). Releases do not use this connection: each is one [`release`] datagram on a
//! socket the app hands over first ([`Request::Releases`]). The helper writes only slots it
//! owns, so the app draws straight from the mapping and never sees a half-written frame.
//!
//! The JavaScript bridge (`addJavascriptInterface`) does not use this connection: renderers
//! talk to the app directly with [`BridgeRequest`] and [`BridgeReply`] (see [`crate::bridge`]).
//!
//! The Java side (`android.webkit.WebViewHost`) mirrors the event kinds and the request
//! constants below; a test in the app's `natives/webview.rs` checks that the two agree.

use std::io;

/// The largest message either side accepts (a `loadData` page or an asset).
pub const MAX_MESSAGE: usize = 64 << 20;

/// Values with a wire encoding.
trait Wire: Sized {
    fn put(&self, out: &mut Vec<u8>);
    fn get(r: &mut Reader<'_>) -> io::Result<Self>;
}

/// Reads fields from one message body.
struct Reader<'a> {
    data: &'a [u8],
}

impl<'a> Reader<'a> {
    fn take(&mut self, n: usize) -> io::Result<&'a [u8]> {
        if self.data.len() < n {
            return Err(invalid("message too short"));
        }
        let (head, rest) = self.data.split_at(n);
        self.data = rest;
        Ok(head)
    }
}

fn invalid(what: &str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, what)
}

macro_rules! wire_int {
    ($($t:ty),*) => {$(
        impl Wire for $t {
            fn put(&self, out: &mut Vec<u8>) {
                out.extend_from_slice(&self.to_le_bytes());
            }
            fn get(r: &mut Reader<'_>) -> io::Result<Self> {
                let b = r.take(size_of::<$t>())?;
                Ok(<$t>::from_le_bytes(b.try_into().expect("sized")))
            }
        }
    )*};
}
wire_int!(u8, u16, u32, i32, u64, u128, f32, f64);

impl Wire for bool {
    fn put(&self, out: &mut Vec<u8>) {
        out.push(u8::from(*self));
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        Ok(r.take(1)?[0] != 0)
    }
}

impl Wire for Vec<u8> {
    fn put(&self, out: &mut Vec<u8>) {
        (self.len() as u32).put(out);
        out.extend_from_slice(self);
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        let n = u32::get(r)? as usize;
        Ok(r.take(n)?.to_vec())
    }
}

impl Wire for String {
    fn put(&self, out: &mut Vec<u8>) {
        (self.len() as u32).put(out);
        out.extend_from_slice(self.as_bytes());
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        String::from_utf8(Vec::get(r)?).map_err(|_| invalid("string is not UTF-8"))
    }
}

impl<T: Wire> Wire for Option<T> {
    fn put(&self, out: &mut Vec<u8>) {
        self.is_some().put(out);
        if let Some(v) = self {
            v.put(out);
        }
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        Ok(if bool::get(r)? {
            Some(T::get(r)?)
        } else {
            None
        })
    }
}

/// Lists of values other than bytes.
macro_rules! wire_vec {
    ($($t:ty),*) => {$(
        impl Wire for Vec<$t> {
            fn put(&self, out: &mut Vec<u8>) {
                (self.len() as u32).put(out);
                for v in self {
                    v.put(out);
                }
            }
            fn get(r: &mut Reader<'_>) -> io::Result<Self> {
                let n = u32::get(r)? as usize;
                // Every element takes at least one byte: a bad count fails without allocating.
                if n > r.data.len() {
                    return Err(invalid("list longer than the message"));
                }
                (0..n).map(|_| <$t>::get(r)).collect()
            }
        }
    )*};
}
wire_vec!(String, JsValue, JsObject);

/// Declares a message enum with numbered variants of named fields, plus its encoding.
macro_rules! messages {
    ($(#[$doc:meta])* $name:ident { $($(#[$vdoc:meta])* $kind:literal $variant:ident { $($field:ident : $ty:ty),* $(,)? }),* $(,)? }) => {
        $(#[$doc])*
        #[derive(Debug, Clone, PartialEq)]
        pub enum $name {
            $($(#[$vdoc])* $variant { $($field: $ty),* }),*
        }

        impl $name {
            /// Every kind with its variant's name.
            pub const KINDS: &[(u16, &str)] = &[$(($kind, stringify!($variant))),*];

            /// This message's kind (its number on the wire).
            pub fn kind(&self) -> u16 {
                match self {
                    $($name::$variant { .. } => $kind,)*
                }
            }

            /// Appends this message, length prefix included, to `out`.
            pub fn encode(&self, out: &mut Vec<u8>) {
                let start = out.len();
                out.extend_from_slice(&[0; 4]);
                self.kind().put(out);
                match self {
                    $($name::$variant { $($field),* } => {
                        $($field.put(out);)*
                    })*
                }
                let len = (out.len() - start - 4) as u32;
                out[start..start + 4].copy_from_slice(&len.to_le_bytes());
            }

            /// Decodes one message body (what follows the length prefix).
            pub fn decode(body: &[u8]) -> io::Result<$name> {
                let mut r = Reader { data: body };
                let message = match u16::get(&mut r)? {
                    $($kind => $name::$variant { $($field: <$ty>::get(&mut r)?),* },)*
                    _ => return Err(invalid("unknown message kind")),
                };
                if !r.data.is_empty() {
                    return Err(invalid("trailing bytes in message"));
                }
                Ok(message)
            }
        }
    };
}

/// Per-view settings (`WebSettings`), sent at creation and on change. What Chromium cannot
/// change on a live browser applies from creation only (see the helper's `browser`).
#[derive(Debug, Clone, PartialEq)]
pub struct Settings {
    /// [`settings`] bits.
    pub flags: u32,
    /// CSS px.
    pub default_font_size: u32,
    pub default_fixed_font_size: u32,
    pub minimum_font_size: u32,
    pub minimum_logical_font_size: u32,
    /// Empty for Chromium's default.
    pub user_agent: String,
    /// The generic families' font family names, as `WebSettings` sets them.
    pub font_families: FontFamilies,
}

/// `WebSettings`' font family names (Android's defaults: `sans-serif`, `monospace`, `serif`,
/// `sans-serif`, `cursive`, `fantasy`), which the helper's font configuration resolves to the
/// bundled fonts as Android does (see the helper's `fonts`).
#[derive(Debug, Clone, PartialEq)]
pub struct FontFamilies {
    pub standard: String,
    pub fixed: String,
    pub serif: String,
    pub sans_serif: String,
    pub cursive: String,
    pub fantasy: String,
}

impl Default for FontFamilies {
    fn default() -> Self {
        FontFamilies {
            standard: "sans-serif".into(),
            fixed: "monospace".into(),
            serif: "serif".into(),
            sans_serif: "sans-serif".into(),
            cursive: "cursive".into(),
            fantasy: "fantasy".into(),
        }
    }
}

impl Settings {
    pub fn has(&self, flag: u32) -> bool {
        self.flags & flag != 0
    }
}

/// [`Settings::flags`] bits.
pub mod settings {
    pub const JAVASCRIPT: u32 = 1;
    pub const DOM_STORAGE: u32 = 2;
    /// `loadsImagesAutomatically` (from creation).
    pub const LOAD_IMAGES: u32 = 4;
    pub const BLOCK_NETWORK_IMAGE: u32 = 8;
    pub const BLOCK_NETWORK_LOADS: u32 = 16;
    /// `supportMultipleWindows`: new-window requests go to the app ([`super::Event::CreateWindow`])
    /// instead of loading in the view.
    pub const MULTIPLE_WINDOWS: u32 = 32;
    /// The app's theme is dark (`isLightTheme` false): pages get `prefers-color-scheme: dark`.
    pub const DARK: u32 = 64;
    /// Pages are darkened algorithmically (`setAlgorithmicDarkeningAllowed`, `setForceDark`).
    pub const FORCE_DARK: u32 = 128;
    /// `setAllowFileAccess`: `file:` URLs other than the APK's assets and resources load
    /// (Android's default for apps targeting Android 10 or lower only).
    pub const ALLOW_FILE_ACCESS: u32 = 256;
    /// The app's `WebViewClient` overrides `shouldInterceptRequest`: requests are offered to
    /// it ([`super::Event::InterceptRequest`]). Without, they never wait for the app.
    pub const INTERCEPT: u32 = 512;
}

impl Wire for Settings {
    fn put(&self, out: &mut Vec<u8>) {
        self.flags.put(out);
        self.default_font_size.put(out);
        self.default_fixed_font_size.put(out);
        self.minimum_font_size.put(out);
        self.minimum_logical_font_size.put(out);
        self.user_agent.put(out);
        let f = &self.font_families;
        for family in [
            &f.standard,
            &f.fixed,
            &f.serif,
            &f.sans_serif,
            &f.cursive,
            &f.fantasy,
        ] {
            family.put(out);
        }
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        Ok(Settings {
            flags: u32::get(r)?,
            default_font_size: u32::get(r)?,
            default_fixed_font_size: u32::get(r)?,
            minimum_font_size: u32::get(r)?,
            minimum_logical_font_size: u32::get(r)?,
            user_agent: String::get(r)?,
            font_families: FontFamilies {
                standard: String::get(r)?,
                fixed: String::get(r)?,
                serif: String::get(r)?,
                sans_serif: String::get(r)?,
                cursive: String::get(r)?,
                fantasy: String::get(r)?,
            },
        })
    }
}

/// A JavaScript value crossing the bridge: what `@JavascriptInterface` methods take and
/// return (primitives and strings; anything else arrives as [`JsValue::Undefined`]).
#[derive(Debug, Clone, PartialEq)]
pub enum JsValue {
    Undefined,
    Null,
    Bool(bool),
    Number(f64),
    String(String),
}

impl Wire for JsValue {
    fn put(&self, out: &mut Vec<u8>) {
        match self {
            JsValue::Undefined => 0u8.put(out),
            JsValue::Null => 1u8.put(out),
            JsValue::Bool(b) => {
                2u8.put(out);
                b.put(out);
            }
            JsValue::Number(n) => {
                3u8.put(out);
                n.put(out);
            }
            JsValue::String(s) => {
                4u8.put(out);
                s.put(out);
            }
        }
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        Ok(match u8::get(r)? {
            0 => JsValue::Undefined,
            1 => JsValue::Null,
            2 => JsValue::Bool(bool::get(r)?),
            3 => JsValue::Number(f64::get(r)?),
            4 => JsValue::String(String::get(r)?),
            _ => return Err(invalid("unknown value type")),
        })
    }
}

/// An object the app injected (`addJavascriptInterface`): its global name and the names of
/// its exposed methods.
#[derive(Debug, Clone, PartialEq)]
pub struct JsObject {
    pub name: String,
    pub methods: Vec<String>,
}

impl Wire for JsObject {
    fn put(&self, out: &mut Vec<u8>) {
        self.name.put(out);
        self.methods.put(out);
    }
    fn get(r: &mut Reader<'_>) -> io::Result<Self> {
        Ok(JsObject {
            name: String::get(r)?,
            methods: Vec::get(r)?,
        })
    }
}

/// [`Request::Navigate`] operations.
pub mod nav {
    pub const RELOAD: u8 = 0;
    pub const STOP: u8 = 1;
    pub const BACK: u8 = 2;
    pub const FORWARD: u8 = 3;
}

/// [`Request::Mouse`] kinds.
pub mod mouse {
    pub const MOVE: u8 = 0;
    pub const DOWN: u8 = 1;
    pub const UP: u8 = 2;
    pub const LEAVE: u8 = 3;
    pub const WHEEL: u8 = 4;
    /// A touchpad scroll (fingers down): `dx`/`dy` px as for [`WHEEL`]; the first of a
    /// gesture is `SWIPE_BEGIN`.
    pub const SWIPE_BEGIN: u8 = 5;
    pub const SWIPE: u8 = 6;
    /// The fingers lift: `dx`/`dy` the fling velocity in px/s (same signs), 0 for none.
    pub const SWIPE_END: u8 = 7;
    /// Buttons, as CEF numbers them.
    pub const LEFT: u8 = 0;
    pub const MIDDLE: u8 = 1;
    pub const RIGHT: u8 = 2;
}

/// [`Request::Touch`] kinds: CEF's `cef_touch_event_type_t`.
pub mod touch {
    pub const RELEASED: u8 = 0;
    pub const PRESSED: u8 = 1;
    pub const MOVED: u8 = 2;
    pub const CANCELLED: u8 = 3;
}

/// [`Request::Key`] kinds.
pub mod key {
    pub const DOWN: u8 = 0;
    pub const UP: u8 = 1;
}

/// Frames per [`Event::Buffer`]: one the app shows, one a frame being drawn may still read,
/// one the helper writes.
pub const FRAME_SLOTS: u32 = 3;

/// Frame releases, app to helper: one datagram per released slot, `view`, `generation` and
/// `slot` as little-endian `u32`s. A release for an older generation is ignored.
pub mod release {
    pub const LEN: usize = 12;

    pub fn encode(view: u32, generation: u32, slot: u32) -> [u8; LEN] {
        let mut out = [0; LEN];
        out[..4].copy_from_slice(&view.to_le_bytes());
        out[4..8].copy_from_slice(&generation.to_le_bytes());
        out[8..].copy_from_slice(&slot.to_le_bytes());
        out
    }

    /// `(view, generation, slot)`, or `None` if `bytes` is not one release.
    pub fn decode(bytes: &[u8]) -> Option<(u32, u32, u32)> {
        let b: &[u8; LEN] = bytes.try_into().ok()?;
        let word = |i: usize| u32::from_le_bytes([b[i], b[i + 1], b[i + 2], b[i + 3]]);
        Some((word(0), word(4), word(8)))
    }
}

/// [`Event::JsDialog`] kinds: CEF's `cef_jsdialog_type_t`, plus the page-leave dialog.
pub mod dialog {
    pub const ALERT: u8 = 0;
    pub const CONFIRM: u8 = 1;
    pub const PROMPT: u8 = 2;
    pub const BEFORE_UNLOAD: u8 = 3;
}

/// [`Event::PermissionRequest`] resources: what a page asks to use (Android's
/// `PermissionRequest.RESOURCE_*`).
pub mod resource {
    /// The camera (`getUserMedia` video).
    pub const VIDEO_CAPTURE: u32 = 1;
    /// The microphone (`getUserMedia` audio).
    pub const AUDIO_CAPTURE: u32 = 2;
    /// The protected media (EME) identifier.
    pub const PROTECTED_MEDIA_ID: u32 = 4;
}

/// [`Request::Edit`] commands, on the focused frame.
pub mod edit {
    /// Sends the selection to the app ([`super::Event::Copied`]), then deletes it.
    pub const CUT: u8 = 0;
    /// Sends the selection to the app ([`super::Event::Copied`]).
    pub const COPY: u8 = 1;
    /// Inserts the request's text (the app's clipboard) as typed text.
    pub const PASTE: u8 = 2;
    pub const SELECT_ALL: u8 = 3;
}

/// [`Event::ContextMenu`] flags.
pub mod menu {
    /// The menu is over an editable field.
    pub const EDITABLE: u32 = 1;
    /// The page has a selection.
    pub const SELECTION: u32 = 2;
}

/// `meta` bits of input events: Android's `KeyEvent.META_*` values.
pub mod meta {
    pub const SHIFT: u32 = 0x1;
    pub const ALT: u32 = 0x2;
    pub const CTRL: u32 = 0x1000;
    pub const META: u32 = 0x10000;
}

messages! {
    /// App to helper.
    Request {
        /// A new browser, `width` x `height` px, showing nothing until a load. `bridge_key` is
        /// the view's secret for the JavaScript bridge (see [`crate::bridge`]).
        /// Creates a new browser for `view`, or claims pending popup `popup` when non-zero.
        1 Create { view: u32, popup: u32, width: u32, height: u32, scale: f32, settings: Settings, bridge_key: u128 },
        2 Resize { view: u32, width: u32, height: u32, scale: f32 },
        3 Close { view: u32 },
        /// `headers`: extra request headers for this navigation, `Name: value` lines.
        4 LoadUrl { view: u32, url: String, headers: String },
        /// Shows `data` as a document of type `mime` (charset `encoding`, empty for the
        /// default) at `base_url`. (Without a base URL the app loads a `data:` URL instead.)
        5 LoadData { view: u32, data: Vec<u8>, mime: String, encoding: String, base_url: String },
        /// One of [`nav`].
        6 Navigate { view: u32, op: u8 },
        /// Runs `script` in the main frame; answered by [`Event::JsResult`] with the same `id`.
        7 Evaluate { view: u32, id: u32, script: String },
        8 Configure { view: u32, settings: Settings },
        /// One of [`mouse`]; `button` for down/up, `dx`/`dy` (px, positive: up, left) for
        /// wheel and swipes.
        9 Mouse { view: u32, kind: u8, x: i32, y: i32, button: u8, clicks: u32, meta: u32, dx: i32, dy: i32 },
        /// One of [`key`]: an Android key code and the character it types (0 for none).
        10 Key { view: u32, kind: u8, key_code: u32, character: u32, meta: u32, repeat: bool },
        11 Focus { view: u32, focused: bool },
        /// The helper's end of the frame release socket rides along (see [`release`]); sent
        /// first, once.
        12 Releases {},
        /// The answer to [`Event::ShouldOverride`]: true cancels the navigation.
        13 OverrideReply { id: u32, cancel: bool },
        /// The answer to [`Event::AssetRequest`]: the bytes, or none if missing.
        14 AssetReply { id: u32, data: Option<Vec<u8>>, mime: String },
        /// Cookie requests are applied in the order sent, each after the ones before it, as
        /// Android's `CookieManager` calls are.
        /// Answered by [`Event::CookieDone`] with the same `id` once stored (`ok`) or refused.
        15 SetCookie { id: u32, url: String, value: String },
        /// Answered by [`Event::Cookies`] with the same `id`.
        16 GetCookies { id: u32, url: String },
        /// Answered by [`Event::CookieDone`] with the same `id` once removed (`ok` if any was).
        17 RemoveAllCookies { id: u32 },
        /// Answered by [`Event::CookieDone`] with the same `id` once on disk.
        18 FlushCookies { id: u32 },
        /// Drops the HTTP cache (Chromium's is per profile, so every view's).
        19 ClearCache { view: u32 },
        /// Forgets the session history except the current entry.
        20 ClearHistory { view: u32 },
        /// `onPause`/`onResume`: a paused view is hidden (no painting, throttled timers).
        21 Pause { view: u32, paused: bool },
        /// `pauseTimers`/`resumeTimers`: freezes or thaws every view's pages.
        22 PauseTimers { paused: bool },
        /// `postUrl`: a main-frame POST of `data` (`application/x-www-form-urlencoded`).
        23 PostUrl { view: u32, url: String, data: Vec<u8> },
        /// Find in page: a new search, or with `find_next` the next match of the current one;
        /// answered by [`Event::FindResult`]s.
        24 Find { view: u32, text: String, forward: bool, find_next: bool },
        /// Ends the search; `clear` drops the highlights and the selection.
        25 StopFinding { view: u32, clear: bool },
        /// The page scale (pinch zoom), 1 for none.
        26 Zoom { view: u32, page_scale: f32 },
        /// The answer to [`Event::JsDialog`]: OK (with the prompt's text) or cancel.
        27 DialogReply { id: u32, ok: bool, text: String },
        /// The answer to [`Event::SslError`]: true loads the page anyway, and remembers that
        /// for the host and error until [`Request::ClearSslPreferences`].
        28 SslReply { id: u32, proceed: bool },
        /// The answer to [`Event::HttpAuth`]: credentials, or none to cancel.
        29 AuthReply { id: u32, username: Option<String>, password: String },
        /// Forgets the certificate errors the app let pages proceed past.
        30 ClearSslPreferences {},
        /// Deletes the web storage (local storage, IndexedDB, Web SQL, Cache API, service
        /// workers, file systems; not cookies) of `origin`, or with an empty origin of every
        /// origin a page used since the helper started.
        31 DeleteStorage { origin: String },
        /// The page as a PDF (`WebView.createPrintDocumentAdapter`) on paper of `width` x
        /// `height` inches with these margins (inches); answered by [`Event::Pdf`] with the
        /// same `id`.
        32 PrintPdf { view: u32, id: u32, width: f32, height: f32, top: f32, bottom: f32, left: f32, right: f32 },
        /// One of [`edit`]; `text` is what [`edit::PASTE`] inserts, empty otherwise. (The
        /// clipboard is the app's: Chromium's in the helper is its own, not the desktop's.)
        33 Edit { view: u32, op: u8, text: String },
        /// Answered by [`Event::CookieDone`] with the same `id`, `ok` if any cookie is stored.
        34 HasCookies { id: u32 },
        /// The answer to [`Event::PermissionRequest`]: every requested resource granted, or
        /// the request denied.
        35 PermissionReply { id: u32, granted: bool },
        /// One of [`touch`] for the finger `id` at `x`, `y` (px): a finger's press, motion
        /// and release reach the page as touches, as Android's WebView forwards a finger.
        36 Touch { view: u32, kind: u8, id: u32, x: f32, y: f32, meta: u32 },
        /// The answer to [`Event::InterceptRequest`]. Without a `response` (the app returned
        /// null) the request loads normally; `failed`: the app's callback threw, and the
        /// request fails. A response has `status` and `reason`, the type (`mime`, `charset`)
        /// and `headers` (`Name: value` lines); with `body`, the read end of a pipe the app
        /// writes the body into rides along (the request ends when the app closes it).
        37 InterceptReply { id: u32, response: bool, failed: bool, status: u32, reason: String, mime: String, charset: String, headers: String, body: bool },
        /// The app's reply to the document that sent [`Event::WebMessage`], whose `frame`,
        /// `document` and `listener` come back; dropped if the document is gone.
        38 PostWebReply { view: u32, frame: String, document: i32, listener: String, data: String },
        /// Declines and closes the pending popup `id` from [`Event::CreateWindow`].
        39 ClosePopup { id: u32 },
    }
}

messages! {
    /// Helper to app.
    Event {
        /// The helper initialized CEF and loaded its cookie store (or failed to, with the
        /// reason) and takes requests.
        1 Ready { error: String },
        /// The view's new frame buffer, generation `generation`: `slots` frames of `width` x
        /// `height` px, slot `i` at byte `i * width * height * 4`; its memfd rides along.
        2 Buffer { view: u32, generation: u32, width: u32, height: u32, slots: u32 },
        /// Frame `seq` is in slot `slot` of the latest buffer, which now belongs to the app;
        /// the rectangle `x, y, w, h` changed since the previous frame.
        3 Frame { view: u32, seq: u64, slot: u32, x: u32, y: u32, w: u32, h: u32 },
        4 PageStarted { view: u32, url: String },
        5 PageFinished { view: u32, url: String },
        /// 0 to 100.
        6 Progress { view: u32, percent: u32 },
        7 Title { view: u32, title: String },
        /// The main frame's URL and history state changed.
        8 State { view: u32, url: String, loading: bool, can_back: bool, can_forward: bool },
        /// `code` is a CEF/Chromium net error.
        9 LoadError { view: u32, url: String, code: i32, description: String, main_frame: bool },
        /// A navigation the page started; the app answers [`Request::OverrideReply`].
        10 ShouldOverride { view: u32, id: u32, url: String, method: String, main_frame: bool, gesture: bool, redirect: bool },
        /// The JSON value of an evaluated script (`null` for undefined or an error).
        11 JsResult { view: u32, id: u32, json: String },
        /// A `console.*` message: Android's `ConsoleMessage.MessageLevel` ordinal.
        12 Console { view: u32, level: u8, message: String, source: String, line: u32 },
        /// The page loads `file:///android_asset/<path>` (or `android_res`); the app answers
        /// [`Request::AssetReply`].
        13 AssetRequest { id: u32, url: String },
        14 Cookies { id: u32, value: String },
        /// The cookie request `id` ([`Request::SetCookie`], [`Request::RemoveAllCookies`],
        /// [`Request::FlushCookies`], [`Request::HasCookies`]) is done; see each for `ok`.
        15 CookieDone { id: u32, ok: bool },
        /// The page wants this cursor over the view: an Android `PointerIcon.TYPE_*` value.
        16 Cursor { view: u32, icon: i32 },
        /// Find in page: match `ordinal` (1-based, 0 for none) of `count`; `done` once the
        /// count is final.
        17 FindResult { view: u32, ordinal: u32, count: u32, done: bool },
        /// A page's `alert`/`confirm`/`prompt` or page-leave dialog ([`dialog`]); the app
        /// answers [`Request::DialogReply`]. The page waits until then.
        18 JsDialog { view: u32, id: u32, kind: u8, url: String, message: String, default_text: String },
        /// A certificate error loading `url` (`error` a Chromium net error); the certificate
        /// is DER, empty if unknown. The app answers [`Request::SslReply`].
        19 SslError { view: u32, id: u32, url: String, error: i32, certificate: Vec<u8> },
        /// A server or proxy asks for credentials; the app answers [`Request::AuthReply`].
        20 HttpAuth { view: u32, id: u32, host: String, realm: String, proxy: bool },
        /// The session history: entry `current` of the lists (`-1` and empty lists before the
        /// first navigation); `certificate` is the current entry's (DER, empty if none).
        21 History { view: u32, current: i32, urls: Vec<String>, original_urls: Vec<String>, titles: Vec<String>, certificate: Vec<u8> },
        /// The PDF of [`Request::PrintPdf`] `id`, or why there is none (`data` empty).
        22 Pdf { view: u32, id: u32, data: Vec<u8>, error: String },
        /// The page's selection was copied or cut (its copy and cut keys, or
        /// [`Request::Edit`]): the app puts it on its clipboard.
        23 Copied { view: u32, text: String },
        /// The user asked for the page's context menu (a right click) at `x, y` px, with
        /// [`menu`] flags; the app shows it, and its commands come back as [`Request::Edit`].
        24 ContextMenu { view: u32, x: i32, y: i32, flags: u32 },
        /// With [`settings::MULTIPLE_WINDOWS`], the page asks for a new window (`window.open`,
        /// a link or form with a new target) showing `url`: the app's `onCreateWindow` may give
        /// a WebView, which loads it, or decline it ([`Request::ClosePopup`] with `id`).
        /// `dialog`: a popup with window features.
        25 CreateWindow { view: u32, id: u32, key: u128, url: String, dialog: bool, gesture: bool },
        /// The main frame committed a navigation to `url`, a new document or within its
        /// document (`pushState`, `replaceState`, a fragment): the app's
        /// `doUpdateVisitedHistory`. `reload`: the navigation was a reload.
        26 VisitedHistory { view: u32, url: String, reload: bool },
        /// A page of `origin` asks to use [`resource`]s: the app's `onPermissionRequest`,
        /// answered by [`Request::PermissionReply`]. The page waits until then.
        27 PermissionRequest { view: u32, id: u32, origin: String, resources: u32 },
        /// Permission request `id` was withdrawn before the app answered (the page navigated
        /// away): the app's `onPermissionRequestCanceled`. A late answer is ignored.
        28 PermissionCanceled { view: u32, id: u32 },
        /// The view's pages now capture (or stopped capturing) the camera and the microphone.
        29 MediaAccess { view: u32, video: bool, audio: bool },
        /// With [`settings::INTERCEPT`], a request of the view's pages, before it loads: the
        /// app's `shouldInterceptRequest` (on a background thread), answered by
        /// [`Request::InterceptReply`]. The request waits until then. `headers`: the request's
        /// headers, `Name: value` lines.
        30 InterceptRequest { view: u32, id: u32, url: String, method: String, headers: String, main_frame: bool },
        /// A page posted `data` to the web message listener object `listener`, from a frame of
        /// `origin` (`null` for an opaque one), which the browser process vouches for. `frame`
        /// and `document` (the renderer's number) name the sender for [`Request::PostWebReply`].
        31 WebMessage { view: u32, frame: String, document: i32, listener: String, origin: String, main_frame: bool, data: String },
        /// A page called `window.close()` (or the browser is closing): the app's `onCloseWindow`.
        32 CloseWindow { view: u32 },
    }
}

messages! {
    /// Renderer to app, over the bridge (see [`crate::bridge`]).
    BridgeRequest {
        /// A renderer's own bridge socket rides along (on the broker connection).
        1 Connect {},
        /// A script context of view `view` was created: answered by [`BridgeReply::Context`].
        /// `key` is the view's bridge key; once it is accepted, this connection may call the
        /// view's objects. `origin`: the context's, as the renderer says; it only selects the
        /// web message listeners the context gets.
        2 Context { view: u32, key: u128, origin: String },
        /// `object.method(args)` from a page of view `view`: answered by
        /// [`BridgeReply::Value`] or [`BridgeReply::Error`] (refused unless this connection
        /// presented the view's key).
        3 Call { view: u32, object: String, method: String, args: Vec<JsValue> },
        /// A script context of pending/claimed popup `popup` was created: answered by
        /// [`BridgeReply::Context`] with the claimed `view` once the app adopts the popup.
        4 PopupContext { popup: u32, key: u128, origin: String },
    }
}

messages! {
    /// App to renderer, over the bridge.
    BridgeReply {
        /// What a new script context gets: whether DOM storage is on, whether the view
        /// supports multiple windows (without, new-window requests load in it), the objects, and
        /// the names of the web message listeners for its origin.
        1 Context { view: u32, dom_storage: bool, multiple_windows: bool, objects: Vec<JsObject>, listeners: Vec<String> },
        2 Value { value: JsValue },
        /// The call failed; the page sees an exception with this message.
        3 Error { message: String },
    }
}

/// Splits complete messages off the front of `buf`: the body of the first one and its
/// total length, or `None` if it is not all there yet.
pub fn split(buf: &[u8]) -> io::Result<Option<(&[u8], usize)>> {
    let Some(len) = buf.get(..4) else {
        return Ok(None);
    };
    let len = u32::from_le_bytes(len.try_into().expect("4 bytes")) as usize;
    if len > MAX_MESSAGE {
        return Err(invalid("message too large"));
    }
    Ok(buf.get(4..4 + len).map(|body| (body, 4 + len)))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn settings() -> Settings {
        Settings {
            flags: settings::JAVASCRIPT | settings::BLOCK_NETWORK_LOADS,
            default_font_size: 16,
            default_fixed_font_size: 13,
            minimum_font_size: 8,
            minimum_logical_font_size: 6,
            user_agent: "UA ü".into(),
            font_families: FontFamilies {
                fantasy: "Impact".into(),
                ..Default::default()
            },
        }
    }

    #[test]
    fn requests_round_trip() {
        let all = [
            Request::Create {
                view: 1,
                popup: 0,
                width: 640,
                height: 480,
                scale: 2.0,
                settings: settings(),
                bridge_key: u128::MAX - 1,
            },
            Request::LoadData {
                view: 2,
                data: b"<p>\0".to_vec(),
                mime: "text/html".into(),
                encoding: String::new(),
                base_url: "https://x/".into(),
            },
            Request::Mouse {
                view: 3,
                kind: mouse::WHEEL,
                x: -1,
                y: 7,
                button: mouse::LEFT,
                clicks: 1,
                meta: meta::SHIFT,
                dx: 0,
                dy: -120,
            },
            Request::Touch {
                view: 3,
                kind: touch::MOVED,
                id: 1,
                x: 10.5,
                y: -2.25,
                meta: meta::CTRL,
            },
            Request::AssetReply {
                id: 9,
                data: Some(vec![1, 2]),
                mime: "image/png".into(),
            },
            Request::AssetReply {
                id: 10,
                data: None,
                mime: String::new(),
            },
            Request::RemoveAllCookies { id: 7 },
            Request::HasCookies { id: 8 },
            Request::LoadUrl {
                view: 4,
                url: "http://127.0.0.1/".into(),
                headers: "X-A: 1\nX-B: two".into(),
            },
            Request::PostWebReply {
                view: 1,
                frame: "4-AB".into(),
                document: 2,
                listener: "app".into(),
                data: "reply".into(),
            },
            Request::ClearCache { view: 5 },
            Request::ClearHistory { view: 6 },
            Request::ClosePopup { id: 7 },
            Request::Pause {
                view: 7,
                paused: true,
            },
            Request::PauseTimers { paused: false },
            Request::AuthReply {
                id: 11,
                username: Some("u".into()),
                password: "p".into(),
            },
            Request::AuthReply {
                id: 12,
                username: None,
                password: String::new(),
            },
            Request::Zoom {
                view: 8,
                page_scale: 1.25,
            },
            Request::PrintPdf {
                view: 8,
                id: 2,
                width: 8.5,
                height: 11.0,
                top: 0.25,
                bottom: 0.5,
                left: 0.0,
                right: 1.0,
            },
            Request::Edit {
                view: 8,
                op: edit::PASTE,
                text: "pasted ü\n".into(),
            },
        ];
        let mut buf = Vec::new();
        for r in &all {
            r.encode(&mut buf);
        }
        let mut rest = &buf[..];
        for r in &all {
            let (body, n) = split(rest).unwrap().unwrap();
            assert_eq!(&Request::decode(body).unwrap(), r);
            rest = &rest[n..];
        }
        assert!(rest.is_empty());
    }

    #[test]
    fn events_round_trip() {
        let all = [
            Event::ShouldOverride {
                view: 1,
                id: 2,
                url: "https://example.org/".into(),
                method: "GET".into(),
                main_frame: true,
                gesture: true,
                redirect: false,
            },
            Event::History {
                view: 1,
                current: 1,
                urls: vec!["https://a/".into(), "https://b/".into()],
                original_urls: vec!["https://a/".into(), "https://c/".into()],
                titles: vec!["A".into(), String::new()],
                certificate: vec![0x30, 0x82],
            },
            Event::Copied {
                view: 1,
                text: "copied".into(),
            },
            Event::ContextMenu {
                view: 1,
                x: 10,
                y: -2,
                flags: menu::EDITABLE | menu::SELECTION,
            },
            Event::WebMessage {
                view: 1,
                frame: "4-AB".into(),
                document: 2,
                listener: "app".into(),
                origin: "https://example.org".into(),
                main_frame: false,
                data: "hello".into(),
            },
            Event::CreateWindow {
                view: 1,
                id: 7,
                key: 0x1122_3344_5566_7788_99aa_bbcc_ddee_ff00,
                url: "https://example.org/popup".into(),
                dialog: true,
                gesture: false,
            },
            Event::CloseWindow { view: 1 },
        ];
        for e in all {
            let mut buf = Vec::new();
            e.encode(&mut buf);
            let (body, n) = split(&buf).unwrap().unwrap();
            assert_eq!(n, buf.len());
            assert_eq!(Event::decode(body).unwrap(), e);
        }
    }

    #[test]
    fn bridge_messages_round_trip() {
        let requests = [
            BridgeRequest::Connect {},
            BridgeRequest::Context {
                view: 3,
                key: 0x0123_4567_89ab_cdef_0011_2233_4455_6677,
                origin: "https://example.org".into(),
            },
            BridgeRequest::PopupContext {
                popup: 9,
                key: 0x0123_4567_89ab_cdef_0011_2233_4455_6677,
                origin: "https://example.org".into(),
            },
            BridgeRequest::Call {
                view: 3,
                object: "app".into(),
                method: "add".into(),
                args: vec![
                    JsValue::Undefined,
                    JsValue::Null,
                    JsValue::Bool(true),
                    JsValue::Number(-1.5),
                    JsValue::String("ü".into()),
                ],
            },
        ];
        let replies = [
            BridgeReply::Context {
                view: 3,
                dom_storage: true,
                multiple_windows: false,
                objects: vec![
                    JsObject {
                        name: "app".into(),
                        methods: vec!["add".into(), "log".into()],
                    },
                    JsObject {
                        name: "empty".into(),
                        methods: vec![],
                    },
                ],
                listeners: vec!["app".into()],
            },
            BridgeReply::Value {
                value: JsValue::Number(42.0),
            },
            BridgeReply::Error {
                message: "Method not found".into(),
            },
        ];
        for r in &requests {
            let mut buf = Vec::new();
            r.encode(&mut buf);
            assert_eq!(&BridgeRequest::decode(&buf[4..]).unwrap(), r);
        }
        for r in &replies {
            let mut buf = Vec::new();
            r.encode(&mut buf);
            assert_eq!(&BridgeReply::decode(&buf[4..]).unwrap(), r);
        }
        // A list count beyond the message fails cleanly.
        let mut buf = Vec::new();
        BridgeReply::Context {
            view: 3,
            dom_storage: false,
            multiple_windows: true,
            objects: vec![],
            listeners: vec![],
        }
        .encode(&mut buf);
        let body = &mut buf[4..];
        body[8..12].copy_from_slice(&u32::MAX.to_le_bytes());
        assert!(BridgeReply::decode(body).is_err());
    }

    #[test]
    fn kinds_match_the_wire() {
        let e = Event::Progress {
            view: 1,
            percent: 5,
        };
        let mut buf = Vec::new();
        e.encode(&mut buf);
        assert_eq!(u16::from_le_bytes([buf[4], buf[5]]), e.kind());
        assert!(Event::KINDS.contains(&(e.kind(), "Progress")));
        assert_eq!(Request::KINDS.len(), 39);
        assert_eq!(Event::KINDS.len(), 32);
    }

    #[test]
    fn wire_layout_is_little_endian_with_a_length_prefix() {
        let mut buf = Vec::new();
        Request::Close { view: 0x0102_0304 }.encode(&mut buf);
        assert_eq!(buf, [6, 0, 0, 0, 3, 0, 4, 3, 2, 1]);
        assert_eq!(
            release::decode(&release::encode(1, 0x0203, 2)),
            Some((1, 0x0203, 2))
        );
        assert_eq!(release::decode(&[0; 11]), None);
    }

    #[test]
    fn partial_and_bad_messages() {
        let mut buf = Vec::new();
        Event::Title {
            view: 1,
            title: "t".into(),
        }
        .encode(&mut buf);
        assert!(split(&buf[..3]).unwrap().is_none());
        assert!(split(&buf[..buf.len() - 1]).unwrap().is_none());
        // Truncated field, trailing byte, unknown kind, invalid UTF-8.
        let body = &buf[4..];
        assert!(Event::decode(&body[..body.len() - 1]).is_err());
        assert!(Event::decode(&[body, &[0]].concat()).is_err());
        assert!(Event::decode(&[0xff, 0xff]).is_err());
        assert!(Event::decode(&[7, 0, 1, 0, 0, 0, 1, 0, 0, 0, 0xff]).is_err());
        assert!(split(&(u32::MAX).to_le_bytes()).is_err());
    }
}
