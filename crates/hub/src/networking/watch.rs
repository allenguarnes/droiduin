//! What tells the Networking page its status or activity may have changed, so it reads them
//! again only then (no timer):
//!
//! - the host's links and routes: a `NETLINK_ROUTE` socket in the link and IPv4/IPv6 route
//!   groups (the default link, its kind and `operstate`; addresses aren't shown, so their
//!   groups aren't joined);
//! - the prefix's files, by inotify: `vpn.sock` (the VPN holder renames it into place when a
//!   VPN starts, deletes it when it ends), `data/system/packages.list` (replaced by rename)
//!   and the activity logs in `data/system/netlog` (appended, compacted by rename, cleared),
//!   with the directories on the way, watched again as they appear;
//! - the VPN holder itself: a connection to `vpn.sock` held open, which ends when the holder
//!   does, also when it is killed and leaves `vpn.sock` behind.
//!
//! Each source blocks on its descriptor in a thread of its own; a change is one message on a
//! channel of one, so a burst wakes the page once or twice.

use std::{
    mem::MaybeUninit,
    os::fd::{AsRawFd as _, OwnedFd},
    path::Path,
    path::PathBuf,
};

use rustix::{
    event::{PollFd, PollFlags, poll},
    fs::inotify,
    io::Errno,
    net::{
        AddressFamily, RecvFlags, SocketAddrUnix, SocketFlags, SocketType, bind, connect,
        netlink::SocketAddrNetlink, recv, socket_with,
    },
};
use settings::netlog;

// include/uapi/linux/rtnetlink.h
const RTMGRP_LINK: u32 = 0x1;
const RTMGRP_IPV4_ROUTE: u32 = 0x40;
const RTMGRP_IPV6_ROUTE: u32 = 0x400;

/// Starts watching the host and the prefix at `root`; the receiver gets a message after a
/// change.
pub(super) fn start(root: &Path) -> async_channel::Receiver<()> {
    let (tx, rx) = async_channel::bounded(1);
    let net = tx.clone();
    std::thread::spawn(move || {
        if let Err(e) = routes(&net) {
            eprintln!("hub: link changes are not seen: {e}");
        }
    });
    let root = root.to_owned();
    std::thread::spawn(move || {
        if let Err(e) = files(&root, &tx) {
            eprintln!("hub: VPN and activity changes are not seen: {e}");
        }
    });
    rx
}

/// Signals each batch of link or route messages, until the page is gone.
fn routes(tx: &async_channel::Sender<()>) -> rustix::io::Result<()> {
    let socket = socket_with(
        AddressFamily::NETLINK,
        SocketType::RAW,
        SocketFlags::CLOEXEC,
        None, // NETLINK_ROUTE
    )?;
    let groups = RTMGRP_LINK | RTMGRP_IPV4_ROUTE | RTMGRP_IPV6_ROUTE;
    bind(&socket, &SocketAddrNetlink::new(0, groups))?;
    let mut buf = vec![0u8; 16 << 10];
    loop {
        match recv(&socket, &mut buf[..], RecvFlags::empty()) {
            // ENOBUFS: messages were lost; something changed all the same.
            Ok(_) | Err(Errno::NOBUFS) => {}
            Err(Errno::INTR) => continue,
            Err(e) => return Err(e),
        }
        if tx.try_send(()).is_err_and(|e| e.is_closed()) {
            return Ok(());
        }
    }
}

/// Signals changes of the files the page reads, until the page is gone.
fn files(root: &Path, tx: &async_channel::Sender<()>) -> rustix::io::Result<()> {
    use inotify::WatchFlags as W;
    let fd = inotify::init(inotify::CreateFlags::CLOEXEC)?;
    let system = root.join("data/system");
    let dirs: [PathBuf; 4] = [
        root.to_owned(),
        root.join("data"),
        netlog::dir(root),
        system,
    ];
    let mask = W::CREATE | W::DELETE | W::MOVED_TO | W::MOVED_FROM | W::CLOSE_WRITE | W::ONLYDIR;
    // Again after each change: a directory that appeared is watched from then on (a watched
    // one keeps its watch).
    let watch = || {
        for dir in &dirs {
            _ = inotify::add_watch(&fd, dir, mask);
        }
    };
    watch();
    let mut holder = holder(root);
    let mut buf = [MaybeUninit::<u8>::uninit(); 4096];
    loop {
        let mut fds = [PollFd::new(&fd, PollFlags::IN)]
            .into_iter()
            .chain(holder.as_ref().map(|h| PollFd::new(h, PollFlags::IN)))
            .collect::<Vec<_>>();
        match poll(&mut fds, None) {
            Ok(_) | Err(Errno::INTR) => {}
            Err(e) => return Err(e),
        }
        let ended = fds.get(1).is_some_and(|h| !h.revents().is_empty());
        let notified = !fds[0].revents().is_empty();
        drop(fds);
        if ended {
            // The holder answers only requests: anything here is its end.
            holder = None;
            if tx.try_send(()).is_err_and(|e| e.is_closed()) {
                return Ok(());
            }
        }
        if !notified {
            continue;
        }
        let mut events = inotify::Reader::new(&fd, &mut buf);
        let mut changed = false;
        loop {
            match events.next() {
                Ok(event) => changed |= event.file_name().is_none_or(|n| read(n.to_bytes())),
                Err(Errno::INTR) => {}
                Err(e) => return Err(e),
            }
            if events.is_buffer_empty() {
                break;
            }
        }
        if changed {
            watch();
            holder = holder.or_else(|| self::holder(root));
            if tx.try_send(()).is_err_and(|e| e.is_closed()) {
                return Ok(());
            }
        }
    }
}

/// A connection to the prefix's VPN holder, which it keeps until it ends; `None` without one.
fn holder(root: &Path) -> Option<OwnedFd> {
    let conn = socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )
    .ok()?;
    let dir = std::fs::File::open(root).ok()?;
    // Through the prefix's descriptor, as `status` connects: no `sun_path` limit.
    let path = format!("/proc/self/fd/{}/vpn.sock", dir.as_raw_fd());
    connect(&conn, &SocketAddrUnix::new(path).ok()?).ok()?;
    Some(conn)
}

/// Whether a change of the entry `name` in a watched directory is one the page reads (or a
/// directory on the way to them).
fn read(name: &[u8]) -> bool {
    matches!(
        name,
        b"vpn.sock" | b"data" | b"system" | b"packages.list" | b"netlog"
    ) || name.ends_with(b".log")
}

#[cfg(test)]
mod tests {
    use std::{
        fs,
        time::{Duration, Instant},
    };

    use super::*;

    /// Waits up to `ms` for a change; then empties the channel.
    fn changed(rx: &async_channel::Receiver<()>, ms: u64) -> bool {
        let until = Instant::now() + Duration::from_millis(ms);
        while Instant::now() < until {
            if rx.try_recv().is_ok() {
                std::thread::sleep(Duration::from_millis(50));
                while rx.try_recv().is_ok() {}
                return true;
            }
            std::thread::sleep(Duration::from_millis(10));
        }
        false
    }

    #[test]
    fn files_the_page_reads() {
        let root = std::env::temp_dir().join(format!("hub-net-watch-{}", std::process::id()));
        _ = fs::remove_dir_all(&root);
        fs::create_dir_all(&root).unwrap();
        // The files' thread alone: the host's links may change meanwhile.
        let (tx, rx) = async_channel::bounded(1);
        let watched = root.clone();
        std::thread::spawn(move || files(&watched, &tx));
        std::thread::sleep(Duration::from_millis(100));
        // Directories appearing one by one are watched as they do.
        fs::create_dir(root.join("data")).unwrap();
        assert!(changed(&rx, 5000));
        fs::create_dir(root.join("data/system")).unwrap();
        assert!(changed(&rx, 5000));
        fs::create_dir(root.join("data/system/netlog")).unwrap();
        assert!(changed(&rx, 5000));
        fs::write(root.join("data/system/netlog/org.example.log"), "x").unwrap();
        assert!(changed(&rx, 5000));
        fs::write(root.join("data/system/packages.list.tmp"), "").unwrap();
        fs::rename(
            root.join("data/system/packages.list.tmp"),
            root.join("data/system/packages.list"),
        )
        .unwrap();
        assert!(changed(&rx, 5000));
        fs::write(root.join("vpn.sock"), "").unwrap();
        assert!(changed(&rx, 5000));
        // Files the page doesn't read.
        fs::write(root.join("data/system/settings.toml"), "").unwrap();
        fs::write(root.join("data/system/netlog/.lock"), "").unwrap();
        assert!(!changed(&rx, 300));
        fs::remove_dir_all(&root).unwrap();
    }

    #[test]
    fn a_killed_holder() {
        let root = std::env::temp_dir().join(format!("hub-net-holder-{}", std::process::id()));
        _ = fs::remove_dir_all(&root);
        fs::create_dir_all(&root).unwrap();
        // SEQPACKET like the holder's.
        let listener = socket_with(
            AddressFamily::UNIX,
            SocketType::SEQPACKET,
            SocketFlags::CLOEXEC,
            None,
        )
        .unwrap();
        bind(
            &listener,
            &SocketAddrUnix::new(root.join("vpn.sock")).unwrap(),
        )
        .unwrap();
        rustix::net::listen(&listener, 1).unwrap();
        let (tx, rx) = async_channel::bounded(1);
        let watched = root.clone();
        std::thread::spawn(move || files(&watched, &tx));
        let conn = rustix::net::accept(&listener).unwrap();
        assert!(!changed(&rx, 300));
        // The holder's end leaves vpn.sock in place: only the connection tells.
        drop(conn);
        drop(listener);
        assert!(changed(&rx, 5000));
        fs::remove_dir_all(&root).unwrap();
    }
}
