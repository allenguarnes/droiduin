//! The protocol between an app process and its `droiduin-webview` helper: the messages
//! ([`protocol`]) and their transport over a Unix socketpair ([`channel`]). The helper itself
//! (CEF) is the binary target (`main.rs`) and is not part of this library.

pub mod channel;
pub mod protocol;
