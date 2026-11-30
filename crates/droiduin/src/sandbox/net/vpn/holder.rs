//! `droiduin vpn-net` (internal; the prefix is `DROIDUIN_ROOT`'s): the holder of a VPN's network namespace,
//! started by the VPN's owner ([`super::owner`]) with its control socket at descriptor
//! [`CONTROL_FD`] (a `SOCK_SEQPACKET` pair).
//!
//! 1. Reads the configuration ([`Config`]) from the control socket, enters a user and network
//!    namespace of its own ([`enter`]), brings `lo` up and makes `tun0` ([`tunnel`]), then
//!    listens on the prefix's VPN socket (bound under a name of its own, then renamed into
//!    place, so a broker that sees it appear finds it listening) and answers `ok` with the
//!    TUN descriptor (non-blocking unless `setBlocking(true)`), or why not.
//! 2. Shows the desktop notification that a VPN is on (Android's key indication), closed
//!    when it ends.
//! 3. Serves, until the VPN ends:
//!    - brokers: `config` (answered with `ns <cookie>`, its network namespace's, and the
//!      configuration's fields),
//!      `socket <domain> <type> <protocol>` (answered `ok` with a socket made in its
//!      namespace, or the errno);
//!    - another owner taking over: `revoke` (another app's VPN replaces it: the app is told,
//!      `onRevoke`) or `replace` (the same app established again: it is not);
//!    - its owner on the control socket: `revoke` (the user took the consent back).
//!
//! It ends, deleting `tun0` (the app's reads and writes then fail with `EBADFD`) and its
//! socket, when revoked or replaced (telling its owner `revoked` or `replaced` first), when
//! the app closes the TUN descriptor (`tun0` is gone), or when its owner goes away (the
//! control socket's end).

use std::{
    ffi::CString,
    fs::{self, File},
    io,
    os::{
        fd::{AsFd as _, AsRawFd as _, FromRawFd as _, OwnedFd},
        unix::fs::MetadataExt as _,
    },
    path::PathBuf,
};

use rustix::net::{AddressFamily, SocketAddrUnix, SocketFlags, SocketType};

use super::{
    super::{
        link::{self, Address, Msg},
        receive, send,
    },
    config::Config,
};
use crate::natives::network::netlink::{Socket, Subscription};

/// Where the owner puts the control socket.
pub(crate) const CONTROL_FD: i32 = 3;
/// The TUN device's name, as Android's first VPN interface.
const TUN: &str = "tun0";

// include/uapi/linux/if_tun.h
const TUNSETIFF: libc::c_ulong = 0x4004_54ca;
const IFF_TUN: libc::c_short = 0x0001;
const IFF_NO_PI: libc::c_short = 0x1000;

/// How the VPN ended.
enum End {
    /// Another app's VPN, or the user, took over: the app gets `onRevoke`.
    Revoked,
    /// The same app established a new one.
    Replaced,
    /// The app closed the descriptor, or went away.
    Closed,
}

pub(crate) fn main(args: &[String]) -> crate::Result<()> {
    if !args.is_empty() {
        return Err("usage: droiduin vpn-net (with the control socket at fd 3)".into());
    }
    let prefix = prefix::Prefix::from_env()?;
    // SAFETY: the owner put the control socket at this descriptor for us alone.
    let control = unsafe { OwnedFd::from_raw_fd(CONTROL_FD) };
    rustix::io::fcntl_setfd(&control, rustix::io::FdFlags::CLOEXEC)?;
    let (msg, _) = receive(&control)?;
    let config = Config::parse(super::fields(&msg))?;
    let dir = File::open(&prefix.root)?;
    let started = enter().and_then(|()| tunnel(&config)).and_then(|tun| {
        let ns = make_socket(libc::AF_INET, libc::SOCK_DGRAM, 0)
            .ok()
            .and_then(|s| super::namespace(&s))
            .ok_or_else(|| io::Error::other("no network namespace cookies (Linux < 5.14)"))?;
        Ok((tun, ns, listen(&dir)?))
    });
    let (tun, ns, (listener, bound)) = match started {
        Ok(s) => s,
        Err(e) => {
            let _ = send(&control, e.to_string().as_bytes(), &[]);
            return Err(e.into());
        }
    };
    send(&control, b"ok", &[tun.as_fd()])?;
    drop(tun);
    eprintln!(
        "I/droiduin: VPN of {} up ({})",
        config.owner,
        config.fields()[1..].join(", ")
    );
    let note = notification::show(&prefix, &config.owner);
    let end = serve(&control, &listener, &config, ns);
    // Brokers find no VPN from here on; another one may bind the socket after we answer.
    if fs::metadata(super::registry(&dir)).is_ok_and(|m| m.ino() == bound) {
        let _ = fs::remove_file(super::registry(&dir));
    }
    drop(listener);
    let _ = delete_tunnel();
    let told: &[u8] = match end {
        End::Revoked => b"revoked",
        End::Replaced => b"replaced",
        End::Closed => b"",
    };
    if !told.is_empty() {
        let _ = send(&control, told, &[]);
    }
    if let Some(note) = note {
        notification::close(note);
    }
    eprintln!(
        "I/droiduin: VPN of {} down ({})",
        config.owner,
        match end {
            End::Revoked => "revoked",
            End::Replaced => "replaced",
            End::Closed => "closed",
        }
    );
    Ok(())
}

/// Enters a new user namespace, in which this process (its user mapped to itself) holds every
/// capability, and a network namespace it owns. Single-threaded, as unshare(2) requires.
fn enter() -> io::Result<()> {
    // SAFETY: getuid/getgid cannot fail.
    let (uid, gid) = unsafe { (libc::getuid(), libc::getgid()) };
    // SAFETY: unshare(2) with flags; the process has no other thread.
    if unsafe { libc::unshare(libc::CLONE_NEWUSER | libc::CLONE_NEWNET) } != 0 {
        return Err(io::Error::last_os_error());
    }
    fs::write("/proc/self/setgroups", "deny")?;
    fs::write("/proc/self/uid_map", format!("{uid} {uid} 1"))?;
    fs::write("/proc/self/gid_map", format!("{gid} {gid} 1"))?;
    // Ping sockets for every group (a new namespace allows none); best effort.
    let _ = fs::write("/proc/sys/net/ipv4/ping_group_range", "0 2147483647");
    Ok(())
}

/// Brings `lo` up and makes `tun0` with `config`'s MTU, addresses and routes; its descriptor.
fn tunnel(config: &Config) -> io::Result<OwnedFd> {
    let rtnl = Socket::open(libc::NETLINK_ROUTE, 0)?;
    let transact = |m: Msg| rtnl.transact(&m.done(), |_| {});
    let up = libc::IFF_UP as u32;
    transact(Msg::new(libc::RTM_NEWLINK, 0, &link::ifinfomsg(1, up, up)))?;
    let tun = fs::OpenOptions::new()
        .read(true)
        .write(true)
        .open("/dev/net/tun")?;
    let mut ifr = [0u8; 40];
    ifr[..TUN.len()].copy_from_slice(TUN.as_bytes());
    ifr[16..18].copy_from_slice(&(IFF_TUN | IFF_NO_PI).to_ne_bytes());
    // SAFETY: TUNSETIFF reads a 40-byte `struct ifreq`.
    if unsafe { libc::ioctl(tun.as_raw_fd(), TUNSETIFF, ifr.as_mut_ptr()) } < 0 {
        return Err(io::Error::last_os_error());
    }
    let index = index_of(TUN).ok_or_else(|| io::Error::other("no tun0"))?;
    if config.mtu > 0 {
        transact(
            Msg::new(libc::RTM_NEWLINK, 0, &link::ifinfomsg(index, 0, 0))
                .attr(link::IFLA_MTU, &config.mtu.to_ne_bytes()),
        )?;
    }
    let flags = (libc::NLM_F_CREATE | libc::NLM_F_REPLACE) as u16;
    for a in &config.addresses {
        transact(link::address(
            libc::RTM_NEWADDR,
            flags,
            index,
            &Address::new(a.ip, a.len),
        ))?;
    }
    transact(Msg::new(
        libc::RTM_NEWLINK,
        0,
        &link::ifinfomsg(index, up, up),
    ))?;
    for (r, include) in &config.routes {
        let oif = include.then_some(index);
        transact(link::route(&Address::new(r.ip, r.len), oif))
            .map_err(|e| io::Error::new(e.kind(), format!("route {r}: {e}")))?;
    }
    let tun = OwnedFd::from(tun);
    if !config.blocking {
        rustix::io::ioctl_fionbio(&tun, true)?;
    }
    Ok(tun)
}

/// `name`'s link index in this namespace.
fn index_of(name: &str) -> Option<u32> {
    let name = CString::new(name).ok()?;
    // SAFETY: if_nametoindex(3) with a NUL-terminated name.
    let index = unsafe { libc::if_nametoindex(name.as_ptr()) };
    (index != 0).then_some(index)
}

/// Deletes `tun0` (the app's descriptor then fails with `EBADFD`).
fn delete_tunnel() -> io::Result<()> {
    let Some(index) = index_of(TUN) else {
        return Ok(());
    };
    let rtnl = Socket::open(libc::NETLINK_ROUTE, 0)?;
    rtnl.transact(
        &Msg::new(libc::RTM_DELLINK, 0, &link::ifinfomsg(index, 0, 0)).done(),
        |_| {},
    )
}

/// Listens on the prefix's VPN socket; the listener and the socket file's inode.
fn listen(dir: &File) -> io::Result<(OwnedFd, u64)> {
    let listener = rustix::net::socket_with(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )?;
    let fresh = PathBuf::from(format!(
        "/proc/self/fd/{}/{}.{}",
        dir.as_raw_fd(),
        super::SOCKET,
        std::process::id()
    ));
    let _ = fs::remove_file(&fresh);
    rustix::net::bind(&listener, &SocketAddrUnix::new(&fresh)?)?;
    rustix::net::listen(&listener, 64)?;
    let inode = fs::metadata(&fresh)?.ino();
    fs::rename(&fresh, super::registry(dir))?;
    Ok((listener, inode))
}

/// Serves brokers and owners until the VPN ends.
fn serve(control: &OwnedFd, listener: &OwnedFd, config: &Config, ns: u64) -> End {
    let mut answer = vec![format!("ns {ns}")];
    answer.extend(config.fields());
    let answer = answer.join("\0");
    // Link changes here: `tun0` going away when the app closes its descriptor.
    let changes = Subscription::open()
        .inspect_err(|e| eprintln!("W/droiduin: the VPN's end is not seen: {e}"))
        .ok();
    let mut conns: Vec<OwnedFd> = Vec::new();
    loop {
        let mut fds: Vec<libc::pollfd> = [control, listener]
            .into_iter()
            .chain(changes.as_ref().map(Subscription::fd))
            .chain(&conns)
            .map(|fd| libc::pollfd {
                fd: fd.as_raw_fd(),
                events: libc::POLLIN,
                revents: 0,
            })
            .collect();
        // SAFETY: poll(2) on a live array.
        if unsafe { libc::poll(fds.as_mut_ptr(), fds.len() as _, -1) } < 0 {
            continue;
        }
        if fds[0].revents != 0 {
            match receive(control) {
                Ok((msg, _)) if msg == b"revoke" => return End::Revoked,
                Ok((msg, _)) if !msg.is_empty() => {}
                _ => return End::Closed,
            }
        }
        if fds[1].revents != 0
            && let Ok(conn) = rustix::net::accept_with(listener, SocketFlags::CLOEXEC)
        {
            conns.push(conn);
        }
        let mut at = 2;
        if let Some(changes) = &changes {
            if fds[at].revents != 0 {
                let _ = changes.drain();
                if index_of(TUN).is_none() {
                    return End::Closed;
                }
            }
            at += 1;
        }
        let ready: Vec<bool> = fds[at..].iter().map(|f| f.revents != 0).collect();
        let mut gone = Vec::new();
        for (i, ready) in ready.into_iter().enumerate() {
            if !ready {
                continue;
            }
            let Ok((msg, _)) = receive(&conns[i]) else {
                gone.push(i);
                continue;
            };
            let request: Vec<&str> = super::fields(&msg).collect();
            let replied = match request[..] {
                ["config"] => send(&conns[i], answer.as_bytes(), &[]),
                ["socket", domain, kind, protocol] => {
                    let made =
                        [domain, kind, protocol].map(|n| n.parse::<libc::c_int>().unwrap_or(-1));
                    match make_socket(made[0], made[1], made[2]) {
                        Ok(fd) => send(&conns[i], b"ok", &[fd.as_fd()]),
                        Err(e) => send(&conns[i], e.to_string().as_bytes(), &[]),
                    }
                }
                ["revoke"] => return End::Revoked,
                ["replace"] => return End::Replaced,
                [] => {
                    gone.push(i);
                    continue;
                }
                _ => Ok(()),
            };
            if replied.is_err() {
                gone.push(i);
            }
        }
        for i in gone.into_iter().rev() {
            conns.remove(i);
        }
    }
}

/// An IPv4/IPv6 socket in this namespace (the broker checked the request); the errno.
fn make_socket(
    domain: libc::c_int,
    kind: libc::c_int,
    protocol: libc::c_int,
) -> Result<OwnedFd, i32> {
    if ![libc::AF_INET, libc::AF_INET6].contains(&domain) {
        return Err(libc::EAFNOSUPPORT);
    }
    super::super::socket(domain, kind, protocol).map_err(|e| super::super::relocate::errno(&e))
}

/// The desktop notification that a VPN is on.
mod notification {
    use dbus_lite::{Arg, Connection, Value};

    const DESTINATION: &str = "org.freedesktop.Notifications";
    const PATH: &str = "/org/freedesktop/Notifications";
    const INTERFACE: &str = "org.freedesktop.Notifications";

    /// Shows that `owner`'s VPN is on; the connection and the notification's id.
    pub(super) fn show(prefix: &prefix::Prefix, owner: &str) -> Option<(Connection, u32)> {
        let mut conn = crate::natives::notifications::connect().ok()?;
        let app_id = crate::desktop::app_id(owner);
        // The label is the app's own text: never markup for the server.
        let label = crate::consent::label(prefix, owner);
        let label = match crate::natives::notifications::body_markup(&mut conn) {
            Ok(true) => crate::natives::notifications::escape_markup(&label),
            _ => label,
        };
        let body = format!("{label} handles the network of your Droiduin apps.");
        let reply = conn
            .call(
                DESTINATION,
                PATH,
                INTERFACE,
                "Notify",
                &[
                    Arg::Str("Droiduin"),
                    Arg::U32(0),
                    Arg::Str(&app_id),
                    Arg::Str("VPN is on"),
                    Arg::Str(&body),
                    Arg::StrArray(&[]),
                    Arg::Dict(vec![
                        ("resident", Arg::Bool(true)),
                        ("urgency", Arg::Byte(0)),
                        ("category", Arg::Str("network.connected")),
                    ]),
                    Arg::I32(0),
                ],
            )
            .inspect_err(|e| eprintln!("W/droiduin: no VPN notification: {e}"))
            .ok()?;
        match reply.first() {
            Some(Value::Uint(id)) => Some((conn, *id as u32)),
            _ => None,
        }
    }

    pub(super) fn close((mut conn, id): (Connection, u32)) {
        let _ = conn.call(
            DESTINATION,
            PATH,
            INTERFACE,
            "CloseNotification",
            &[Arg::U32(id)],
        );
    }
}
