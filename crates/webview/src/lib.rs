//! The protocol between an app process and its `droiduin-webview` helper: the messages
//! ([`protocol`]) and their transport over a Unix socketpair ([`channel`]), plus the
//! JavaScript bridge's sockets between renderers and the app ([`bridge`]). The helper itself
//! (CEF) is the binary target (`main.rs`) and is not part of this library.

pub mod bridge;
pub mod channel;
pub mod protocol;
