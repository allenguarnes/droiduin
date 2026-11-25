//! The client side of `droiduin-speech`, the prefix's shared text-to-speech helper: its
//! protocol ([`protocol`]) and how to reach it ([`connect`]). The helper itself (engines,
//! queues, server) is the `droiduin-speech` binary of this crate.

pub mod connect;
pub mod protocol;
