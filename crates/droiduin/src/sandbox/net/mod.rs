//! What a sandboxed app sees of the network: `lo` and one `wlan0`, as a phone shows, never
//! the host's links (their names, MAC addresses, bridges, VPNs, other machines on the ARP
//! table), while its sockets stay the host's, so networking works as on the host.
//!
//! - PID 1 enters a network namespace of its own ([`init`]), which the app's processes
//!   share. `/proc/net`, `/proc/sys/net`, rtnetlink, and with them `getifaddrs`,
//!   `if_nameindex` and Chromium's network watcher see that namespace by themselves; sysfs
//!   is mounted fresh in it and its `class` and `devices` bound over the view's, so
//!   `/sys/class/net` and the `net` dirs of devices show its links only.
//! - In it, `wlan0` ([`link`]) mirrors the host's default-route link: the same addresses
//!   (link-local IPv6 ones too, unless made from the host's MAC address: [`link`]) and index,
//!   its MTU, the MAC address Android 11+ shows apps (02:00:00:00:00:00), and default
//!   routes. The [`broker`] keeps it current.
//! - Each app process installs a seccomp filter ([`seccomp`]) whose notifications the
//!   broker answers: an IPv4 or IPv6 `socket()` is made by the broker, in the host's
//!   namespace, and handed in (with the INTERNET permission only, as on Android), so
//!   connections, listening sockets, multicast and the host's routing (VPNs) work as
//!   before; interface ioctls (`SIOCGIFCONF`, ...) are answered from the app's namespace.
//!   The broker makes every `connect()`, every `sendto()` with an address and every
//!   `sendmsg()`/`sendmmsg()` whose message names one on an IPv4/IPv6 datagram socket itself
//!   ([`connect`], [`send`], [`message`]; blocking ones answered once done, [`pending`]), and
//!   IPv4/IPv6 `bind()`s ([`bind`]: no share of a port a host service holds), checking the
//!   destination ([`destination`]): it keeps the host's own services (its loopback and
//!   addresses) out of reach but its DNS and the servers of sandboxed apps ([`host_local`]),
//!   as a phone's loopback holds only its apps, and applies the user's IP block rules (the
//!   hub's Networking page), recording each in the app's activity log while the user has it on
//!   ([`activity`]). With the user's SOCKS proxy set, it connects TCP connections
//!   through it ([`socks`]). Whether the app has network access at all (its INTERNET
//!   permission, which the user can take away there) and the rules follow the settings
//!   while it runs ([`broker`]). Socket
//!   families an app has no business with (packet, vsock, `AF_ALG`, netfilter and xfrm
//!   netlink, ...) are refused, and so are io_uring and TCP Fast Open, which would connect
//!   past `connect()`, source routes and `SO_REUSEPORT`. Landlock ([`landlock`]) refuses the
//!   app's own TCP/UDP `bind()`, `connect()` and addressed UDP sends in the kernel, so what
//!   the filter or the broker lets the kernel run can't reach past those checks whatever
//!   the app's other threads change meanwhile, and its Unix sends never wait for the broker.
//! - The framework's own view of the host network (`android.net.HostNetwork`'s natives)
//!   asks the broker ([`query`], [`watch`]).
//! - An Android VPN app's tunnel ([`vpn`]) carries the traffic of the apps it covers: their
//!   brokers make their sockets in the VPN's own network namespace where its routes say
//!   (moving them there before they connect, [`relocate`]).
//! - The app's DNS goes to Droiduin's resolver in its broker ([`dns`]), at `127.0.0.53` in
//!   the app's namespace, which a helper there makes sockets for ([`inside`]): the user's
//!   Private DNS, custom servers and domain blocklists apply to every lookup.
//!
//! The broker is part of the sandbox's `run` process (served by its waiting loop; a
//! process in a new PID namespace's parent can't start threads), which stays in the host's network
//! namespace, is an ancestor of every app process (so it may read and write their memory
//! for the ioctls), and owns the user namespace that owns the app's network namespace (so it
//! may configure that). Without the kernel features (seccomp user notification with
//! `SECCOMP_IOCTL_NOTIF_ADDFD`, Linux 5.9) the app shares the host's namespace, as with Full
//! access; the filter then still refuses the socket families, and IPv4/IPv6 sockets without
//! the INTERNET permission. Isolated processes (no network of their own) get that filter
//! too.
//!
//! Specs: network_namespaces(7), seccomp_unotify(2), netdevice(7), rtnetlink(7).

mod activity;
mod bind;
mod broker;
mod connect;
mod destination;
mod dns;
mod host_local;
mod inside;
mod landlock;
mod link;
mod message;
mod pending;
mod relocate;
mod seccomp;
mod send;
mod socks;
pub(crate) mod vpn;

use std::{
    ffi::CStr,
    fs, io,
    mem::MaybeUninit,
    os::fd::{AsFd, AsRawFd as _, BorrowedFd, OwnedFd},
    path::Path,
    sync::{Mutex, OnceLock},
};

use rustix::net::{
    AddressFamily, RecvAncillaryBuffer, RecvAncillaryMessage, RecvFlags, SendAncillaryBuffer,
    SendAncillaryMessage, SendFlags, SocketFlags, SocketType, recvmsg, sendmsg, socketpair,
};

/// The one link an app sees besides `lo`.
pub(crate) const APP_LINK: &str = "wlan0";
/// The link an app sees while a VPN covers it.
pub(crate) const VPN_LINK: &str = "tun0";

pub(super) use broker::Broker;
pub(super) use host_local::app_resolv_conf;

/// The most descriptors one message carries.
const MAX_FDS: usize = 4;

/// The channel between the app's processes and the broker, made before PID 1 is forked: the
/// broker's end (for `run`) and the app's (for PID 1); `None` when the kernel lacks what
/// hiding the links needs.
pub(super) fn channel() -> io::Result<Option<(OwnedFd, OwnedFd)>> {
    if !supported() {
        eprintln!("W/droiduin: the host's network interfaces stay visible (Linux < 5.9)");
        return Ok(None);
    }
    seqpacket().map(Some)
}

/// The app's end of the channel, in PID 1 and (inherited) the app processes, once [`init`]
/// made the namespace.
static CHANNEL: OnceLock<OwnedFd> = OnceLock::new();

/// PID 1: enters the app's network namespace, has the broker set it up, and shows its links
/// in the view at `root`'s sysfs. A namespace without the broker would have no network, so
/// failing after entering it is fatal.
pub(super) fn init(root: &Path, channel: OwnedFd) -> io::Result<()> {
    // SAFETY: unshare(2) of the network namespace; PID 1 is single-threaded.
    if unsafe { libc::unshare(libc::CLONE_NEWNET) } != 0 {
        let e = io::Error::last_os_error();
        eprintln!("W/droiduin: the host's network interfaces stay visible: {e}");
        return Ok(());
    }
    let rtnl = socket(libc::AF_NETLINK, libc::SOCK_RAW, libc::NETLINK_ROUTE)?;
    let inet = socket(libc::AF_INET, libc::SOCK_DGRAM, 0)?;
    let inet6 = socket(libc::AF_INET6, libc::SOCK_DGRAM, 0)?;
    let mut fds = vec![rtnl.as_fd(), inet.as_fd(), inet6.as_fd()];
    // The DNS resolver's way into the namespace; without it, apps use the host's servers.
    let inside = inside::spawn()
        .inspect_err(|e| eprintln!("W/droiduin: no DNS resolver for this app: {e}"))
        .ok();
    fds.extend(inside.as_ref().map(|i| i.as_fd()));
    send(&channel, b"init", &fds)?;
    drop(inside);
    let (reply, _) = receive(&channel)?;
    if reply != b"ok" {
        return Err(io::Error::other(
            String::from_utf8_lossy(&reply).into_owned(),
        ));
    }
    let _ = CHANNEL.set(channel);
    if let Err(e) = sysfs(root) {
        eprintln!("W/droiduin: /sys shows the host's network interfaces: {e}");
    }
    Ok(())
}

/// Mounts a sysfs of the current network namespace and binds its `class` and `devices`
/// over the view's (sysfs shows the network devices of the namespace that mounted it), with
/// the view's cpufreq policies on top again.
fn sysfs(root: &Path) -> io::Result<()> {
    let stage = root.join(".sys");
    fs::create_dir_all(&stage)?;
    let c = |p: &Path| std::ffi::CString::new(p.as_os_str().as_encoded_bytes()).unwrap_or_default();
    let mount = |src: &CStr, dst: &Path, fstype: Option<&CStr>, flags| {
        // SAFETY: mount(2) with NUL-terminated strings that outlive the call.
        let r = unsafe {
            libc::mount(
                src.as_ptr(),
                c(dst).as_ptr(),
                fstype.map_or(std::ptr::null(), CStr::as_ptr),
                flags,
                std::ptr::null(),
            )
        };
        match r {
            0 => Ok(()),
            _ => Err(io::Error::last_os_error()),
        }
    };
    mount(
        c"sysfs",
        &stage,
        Some(c"sysfs"),
        libc::MS_NOSUID | libc::MS_NODEV | libc::MS_NOEXEC,
    )?;
    let bound = ["class", "devices"].iter().try_for_each(|dir| {
        let src = c(&stage.join(dir));
        mount(
            &src,
            &root.join("sys").join(dir),
            None,
            libc::MS_BIND | libc::MS_REC,
        )
    });
    // SAFETY: umount2(2) of the stage mounted above; the binds stay.
    unsafe { libc::umount2(c(&stage).as_ptr(), libc::MNT_DETACH) };
    let _ = fs::remove_dir(&stage);
    // The new `devices` covers the view's cluster policies.
    super::mounts::cpufreq_clusters(root);
    bound
}

/// This app process's question socket (see [`query`]).
static QUESTIONS: OnceLock<Mutex<OwnedFd>> = OnceLock::new();

/// An isolated process (it has no network; after no-new-privileges): lets go of the
/// channel to the broker, which would make sockets on the host for it, and installs the
/// filter for sockets of its own namespace.
pub(super) fn leave() -> io::Result<()> {
    if let Some(channel) = CHANNEL.get() {
        crate::supervisor::close_in_place(channel.as_raw_fd());
    }
    if seccomp::ARCH.is_some() {
        seccomp::install(seccomp::Mode::Local { inet: true })?;
    }
    Ok(())
}

/// An app process (after no-new-privileges): installs the filter and hands its listener and
/// a question socket to the broker. When PID 1 made no namespace, the filter with sockets
/// the kernel makes (none without the INTERNET permission, `internet`).
///
/// The filter sends `sendmsg()` to the broker, which doesn't have the listener yet, so the
/// listener can't go in one: the process sends a pidfd of itself and the question socket
/// first, then installs the filter and names the listener's number on the question socket
/// (a plain send, which the filter lets run); the broker takes it from the process
/// (`pidfd_getfd`) and answers `ok`.
pub(super) fn enter(internet: bool) -> io::Result<()> {
    let Some(channel) = CHANNEL.get() else {
        if seccomp::ARCH.is_some() {
            seccomp::install(seccomp::Mode::Local { inet: internet })?;
        }
        return Ok(());
    };
    // SAFETY: pidfd_open(2) of this process; the result is checked.
    let me = unsafe { libc::syscall(libc::SYS_pidfd_open, libc::getpid(), 0) };
    if me < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: a new descriptor nothing else owns.
    let me = unsafe { <OwnedFd as std::os::fd::FromRawFd>::from_raw_fd(me as i32) };
    let (mine, theirs) = seqpacket()?;
    send(channel, b"app", &[me.as_fd(), theirs.as_fd()])?;
    drop((me, theirs));
    let landlocked = landlock::restrict()?;
    let Some(listener) = seccomp::install(seccomp::Mode::Brokered { landlocked })? else {
        return Err(io::Error::other("no seccomp listener"));
    };
    send(
        &mine,
        format!("listener {}", listener.as_raw_fd()).as_bytes(),
        &[],
    )?;
    match receive(&mine)?.0.as_slice() {
        b"ok" => {}
        _ => return Err(io::Error::other("the broker did not take the listener")),
    }
    let _ = QUESTIONS.set(Mutex::new(mine));
    Ok(())
}

/// Asks the broker `question` (see `natives::network::answer`): `None` when this process
/// isn't in a namespace of its own (the host's links are its own then).
pub(crate) fn query(question: &[&str]) -> Option<io::Result<Vec<Option<String>>>> {
    let socket = QUESTIONS.get()?;
    let socket = socket.lock().unwrap_or_else(|e| e.into_inner());
    let ask = || {
        send(&socket, question.join("\0").as_bytes(), &[])?;
        let (reply, _) = receive(&socket)?;
        Ok(decode(&reply))
    };
    Some(ask())
}

/// A descriptor that becomes readable once per burst of changes of the host's network (see
/// [`wait`]): `None` when this process isn't in a namespace of its own.
pub(crate) fn watch() -> Option<io::Result<OwnedFd>> {
    let socket = QUESTIONS.get()?;
    let socket = socket.lock().unwrap_or_else(|e| e.into_inner());
    let open = || {
        let (mine, theirs) = seqpacket()?;
        send(&socket, b"watch", &[theirs.as_fd()])?;
        receive(&socket)?;
        Ok(mine)
    };
    Some(open())
}

/// Blocks until the broker reports a change on `watch`; `Err` when it is gone.
pub(crate) fn wait(watch: &OwnedFd) -> io::Result<()> {
    match receive(watch)?.0.is_empty() {
        true => Err(io::Error::other("the sandbox's broker is gone")),
        false => Ok(()),
    }
}

/// `answer` as a reply: each value `+` and the value, or `-` for none, NUL-separated.
fn encode(answer: &[Option<String>]) -> Vec<u8> {
    let fields: Vec<String> = answer
        .iter()
        .map(|v| {
            v.as_ref()
                .map_or_else(|| "-".to_owned(), |v| format!("+{v}"))
        })
        .collect();
    fields.join("\0").into_bytes()
}

fn decode(reply: &[u8]) -> Vec<Option<String>> {
    if reply.is_empty() {
        return Vec::new();
    }
    reply
        .split(|&b| b == 0)
        .map(|f| {
            f.strip_prefix(b"+")
                .map(|v| String::from_utf8_lossy(v).into_owned())
        })
        .collect()
}

/// Whether the kernel has `SECCOMP_IOCTL_NOTIF_ADDFD` (Linux 5.9) on an architecture the
/// filter knows.
fn supported() -> bool {
    if seccomp::ARCH.is_none() {
        return false;
    }
    // SAFETY: uname(2) into a zeroed struct of the right type.
    let mut name: libc::utsname = unsafe { std::mem::zeroed() };
    if unsafe { libc::uname(&mut name) } != 0 {
        return false;
    }
    // SAFETY: uname NUL-terminates the release.
    let release = unsafe { CStr::from_ptr(name.release.as_ptr()) }.to_string_lossy();
    let mut parts = release.split(|c: char| !c.is_ascii_digit());
    let mut number = || {
        parts
            .next()
            .and_then(|p| p.parse::<u32>().ok())
            .unwrap_or(0)
    };
    (number(), number()) >= (5, 9)
}

fn seqpacket() -> io::Result<(OwnedFd, OwnedFd)> {
    Ok(socketpair(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC,
        None,
    )?)
}

fn socket(domain: libc::c_int, kind: libc::c_int, protocol: libc::c_int) -> io::Result<OwnedFd> {
    // SAFETY: socket(2) with integer arguments; the result is checked.
    let fd = unsafe { libc::socket(domain, kind | libc::SOCK_CLOEXEC, protocol) };
    if fd < 0 {
        return Err(io::Error::last_os_error());
    }
    // SAFETY: a new descriptor nothing else owns.
    Ok(unsafe { std::os::fd::FromRawFd::from_raw_fd(fd) })
}

/// Sends one message with `fds` on `socket` (without descriptors a plain send, which an app
/// process's filter lets run; `sendmsg()` goes to the broker).
fn send(socket: &OwnedFd, msg: &[u8], fds: &[BorrowedFd]) -> io::Result<()> {
    if fds.is_empty() {
        rustix::net::send(socket, msg, SendFlags::NOSIGNAL)?;
        return Ok(());
    }
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(MAX_FDS))];
    let mut control = SendAncillaryBuffer::new(&mut space);
    if !fds.is_empty() {
        control.push(SendAncillaryMessage::ScmRights(fds));
    }
    sendmsg(
        socket,
        &[io::IoSlice::new(msg)],
        &mut control,
        SendFlags::NOSIGNAL,
    )?;
    Ok(())
}

/// Receives one message and its descriptors from `socket` (empty at the end), whole: its
/// length is peeked first (`MSG_TRUNC` gives a `SOCK_SEQPACKET` message's real length; a
/// peek without control space takes no descriptors).
fn receive(socket: &OwnedFd) -> io::Result<(Vec<u8>, Vec<OwnedFd>)> {
    let len = loop {
        match rustix::net::recv(
            socket,
            &mut [0u8; 0][..],
            RecvFlags::PEEK | RecvFlags::TRUNC,
        ) {
            Err(rustix::io::Errno::INTR) => {}
            r => break r?.1,
        }
    };
    let mut buf = vec![0u8; len.max(1)];
    let mut space = [MaybeUninit::uninit(); rustix::cmsg_space!(ScmRights(MAX_FDS))];
    let mut control = RecvAncillaryBuffer::new(&mut space);
    let got = loop {
        match recvmsg(
            socket,
            &mut [io::IoSliceMut::new(&mut buf)],
            &mut control,
            RecvFlags::CMSG_CLOEXEC,
        ) {
            Err(rustix::io::Errno::INTR) => {}
            r => break r?,
        }
    };
    let mut fds = Vec::new();
    for message in control.drain() {
        if let RecvAncillaryMessage::ScmRights(received) = message {
            fds.extend(received);
        }
    }
    buf.truncate(got.bytes);
    Ok((buf, fds))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn replies_round_trip() {
        let answer = vec![Some("1".to_owned()), None, Some(String::new())];
        assert_eq!(decode(&encode(&answer)), answer);
        assert_eq!(decode(&encode(&[])), Vec::<Option<String>>::new());
    }

    /// A message longer than a page (a VPN configuration with many routes and apps) arrives
    /// whole, with its descriptors.
    #[test]
    fn long_messages_arrive_whole() {
        let (a, b) = seqpacket().unwrap();
        let long: Vec<u8> = (0..20_000u32).map(|i| i as u8).collect();
        send(&a, &long, &[a.as_fd()]).unwrap();
        let (got, fds) = receive(&b).unwrap();
        assert_eq!(got, long);
        assert_eq!(fds.len(), 1);
        drop(fds);
        send(&a, b"short", &[]).unwrap();
        assert_eq!(receive(&b).unwrap().0, b"short");
        drop(a);
        assert!(receive(&b).unwrap().0.is_empty());
    }

    #[test]
    fn this_kernel_is_supported() {
        // The tests run on Linux 5.9 or later.
        assert!(supported());
    }
}
