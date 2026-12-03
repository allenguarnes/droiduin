//! Game controllers for apps, read from evdev (Wayland has no protocol for them): which nodes
//! may be read ([`caps`], [`node`]), their AOSP key layouts ([`layout`]), their events made
//! into Android's ([`device`]), and their rumble ([`rumble`]). The app reaches them through
//! `natives::gamepad`.
//!
//! A sandboxed app never sees `/dev/input`: the sandbox host opens game controllers for it
//! and passes their descriptors over its socket (requests `gamepad-watch` and
//! `gamepad <node>`, answered by [`node`]); an unsandboxed one opens them itself through the
//! same [`node`] functions.

pub(crate) mod caps;
pub(crate) mod device;
mod layout;
pub(crate) mod node;
pub(crate) mod rumble;

use std::{io, os::fd::OwnedFd};

use crate::sandbox;

/// An inotify watch on the nodes' directory, and the game controllers there now.
pub(crate) fn watch() -> io::Result<(OwnedFd, Vec<String>)> {
    if sandbox::host_socket().is_some() {
        return sandbox::request_fd_values(&["gamepad-watch"]);
    }
    node::watch()
}

/// Game controller node `name`, open, and its caps.
pub(crate) fn open(name: &str) -> io::Result<(OwnedFd, caps::Caps)> {
    if sandbox::host_socket().is_some() {
        let (fd, values) = sandbox::request_fd_values(&["gamepad", name])?;
        let caps = caps::Caps::parse(values.first().map_or("", String::as_str));
        return Ok((fd, caps));
    }
    node::open(name)
}
