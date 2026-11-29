//! The protocol between an app process and its `droiduin-webview` helper: the messages
//! ([`protocol`]) and their transport over a Unix socketpair ([`channel`]), plus the
//! JavaScript bridge's sockets between renderers and the app ([`bridge`]). The helper itself
//! (CEF) is the binary target (`main.rs`) and is not part of this library.

pub mod bridge;
pub mod channel;
pub mod protocol;

/// The environment variables naming the HTTP proxy the helper's Chromium uses (Android's
/// WebView uses the system's): `<host>:<port>`, and the hosts that bypass it,
/// comma-separated.
pub const PROXY_ENV: &str = "DROIDUIN_WEBVIEW_PROXY";
pub const PROXY_BYPASS_ENV: &str = "DROIDUIN_WEBVIEW_PROXY_BYPASS";
