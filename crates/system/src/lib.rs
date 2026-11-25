//! Droiduin's system broker, `droiduin-system`: Binder between apps (Android's system
//! server role for IPC). This library is the part apps and the launcher share with it: the
//! wire protocol and the client side of a connection. The broker itself is the binary
//! (`src/main.rs`, `src/broker/`).

pub mod client;
pub mod index;
pub mod intent;
pub mod protocol;
