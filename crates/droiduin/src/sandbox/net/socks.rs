//! Droiduin's SOCKS5 proxy (`settings::proxy`) for an app's TCP connections: the broker
//! connects a socket of its own, like the app's, to the proxy and runs the handshake on it
//! (RFC 1928, with RFC 1929's user name and password when set), and once the proxy has
//! connected to the destination puts it in the app's socket's place and answers the app's
//! `connect()`. The socket is then a plain byte stream to the destination, which the app
//! uses as any connected socket. Every connection is made this way, blocking or not: the
//! app's call returns once the handshake is over (a non-blocking one with success at once
//! rather than `EINPROGRESS`, as the kernel may answer too), and nothing another thread or
//! process of the app writes into its socket meanwhile reaches the handshake (the app's
//! socket isn't connected to anything yet). The app's socket's bound port, if it bound one,
//! is not carried over.
//!
//! Proxied: TCP connections leaving through the computer's network, which includes a VPN
//! app's own connections. Not: connections inside a VPN tunnel (sockets the VPN's routing
//! moved to its namespace), to the computer's own addresses (other apps' servers, its DNS),
//! UDP, and the broker's own DNS lookups (the resolver's upstream servers are asked
//! directly). The destination is sent as an address (the app connected to one); the proxy
//! itself is reachable whatever the policy says of its address, as the broker connects to
//! it, not the app. When it can't be reached, refuses or can't connect, the app's
//! connection fails ([`reply_errno`]): nothing goes around it.
//!
//! Left as the kernel has it: `getpeername()` names the proxy.
//!
//! Specs: RFC 1928, RFC 1929.

use std::{
    net::{IpAddr, SocketAddr, ToSocketAddrs as _},
    os::fd::{AsRawFd as _, OwnedFd, RawFd},
    time::Duration,
};

use settings::proxy::{Server, SocksLogin};

use super::{
    pending::{Pending, Step},
    relocate::{self, Target},
    seccomp,
};

/// How long a proxied connection may take at most (less when the socket's send timeout
/// says so): an app's own connect timeout can't end the call while the broker holds it.
pub(super) const TIMEOUT: Duration = Duration::from_secs(30);

const VERSION: u8 = 5;
const NO_AUTH: u8 = 0;
const USER_PASSWORD: u8 = 2;
const NO_METHOD: u8 = 0xff;
const CONNECT: u8 = 1;
const IPV4: u8 = 1;
const DOMAIN: u8 = 3;
const IPV6: u8 = 4;

/// The proxy as the broker uses it: its addresses (resolved when the settings are read;
/// empty when that failed, and then every connection fails) and login.
pub(super) struct Proxy {
    addresses: Vec<SocketAddr>,
    login: Option<SocksLogin>,
}

impl Proxy {
    /// The proxy at `addresses` ([`resolve`]) with `login`.
    pub(super) fn new(addresses: Vec<SocketAddr>, login: Option<SocksLogin>) -> Proxy {
        Proxy { addresses, login }
    }

    /// The address to connect a socket of `domain` to, and whether the socket has to be
    /// replaced by one of the address's family (an IPv4 socket and an IPv6-only proxy, or
    /// an IPv6-only socket and an IPv4 one).
    fn address_for(&self, domain: i32, v6_only: bool) -> Option<(SocketAddr, bool)> {
        let v4 = self.addresses.iter().find(|a| a.is_ipv4());
        let v6 = self.addresses.iter().find(|a| a.is_ipv6());
        match (domain, v4, v6) {
            (libc::AF_INET, Some(a), _) | (libc::AF_INET6, _, Some(a)) => Some((*a, false)),
            (libc::AF_INET6, Some(a), None) if !v6_only => {
                let IpAddr::V4(ip) = a.ip() else {
                    return None;
                };
                Some((
                    SocketAddr::new(IpAddr::V6(ip.to_ipv6_mapped()), a.port()),
                    false,
                ))
            }
            _ => self.addresses.first().map(|a| (*a, true)),
        }
    }
}

/// A proxy server's addresses: its IP address, or its name's through the host's resolver
/// (blocking; the broker resolves when the settings change); empty when that fails.
pub(super) fn resolve(server: &Server) -> Vec<SocketAddr> {
    match server.host.parse::<IpAddr>() {
        Ok(ip) => vec![SocketAddr::new(ip, server.port)],
        Err(_) => (server.host.as_str(), server.port)
            .to_socket_addrs()
            .map(Iterator::collect)
            .unwrap_or_else(|e| {
                eprintln!("W/droiduin: proxy {server}: {e}");
                Vec::new()
            }),
    }
}

/// Connects the app's `socket` (TCP, on the host) to `target` through `proxy`, for the
/// notification of `at` (see the module docs): on a socket of the broker's own, like the
/// app's, which takes the app's place once the proxy has connected ([`finish`]), so nothing
/// the app's other threads or processes write into its socket meanwhile reaches the
/// handshake.
pub(super) fn connect(at: &Target, socket: OwnedFd, target: SocketAddr, proxy: &Proxy) -> Step {
    let domain = seccomp::sockopt(&socket, libc::SOL_SOCKET, libc::SO_DOMAIN).unwrap_or(0);
    let v6_only = seccomp::sockopt(&socket, libc::IPPROTO_IPV6, libc::IPV6_V6ONLY) == Some(1);
    let Some((server, other_family)) = proxy.address_for(domain, v6_only) else {
        return Step::Done(Err(libc::ENETUNREACH));
    };
    let family = match (other_family, server) {
        (false, _) => domain,
        (true, SocketAddr::V4(_)) => libc::AF_INET,
        (true, SocketAddr::V6(_)) => libc::AF_INET6,
    };
    let private = match relocate::unbound_like(&socket, family) {
        Ok(s) => s,
        Err(errno) => return Step::Done(Err(errno)),
    };
    let login = proxy
        .login
        .as_ref()
        .map(|l| (l.user.clone(), l.password.clone()));
    let mut handshake = Handshake::new(target, login);
    match connect_nonblocking(&private, server) {
        Ok(()) => handshake.enter(Stage::Greeting),
        Err(libc::EINPROGRESS) => {}
        Err(errno) => return Step::Done(Err(errno)),
    }
    let place = Place {
        req: *at.req,
        fd: at.fd,
        app: socket,
    };
    match handshake.advance(&private) {
        Progress::Done(result) => Step::Done(finish(at.listener, &place, &private, result)),
        Progress::Wait(events) => {
            match Pending::socks(at.listener, at.req.id, private, handshake, place, events) {
                Ok(p) => Step::Wait(p),
                Err(errno) => Step::Done(Err(errno)),
            }
        }
    }
}

/// Where a proxied connection goes once made: the app's descriptor and socket, of a
/// notification still pending.
pub(super) struct Place {
    req: libc::seccomp_notif,
    fd: RawFd,
    app: OwnedFd,
}

/// The app's answer for a finished handshake on the broker's socket `private`: once
/// connected, `private` takes the app's socket's place (`EBADF` when the app closed or
/// replaced it meanwhile); failed, it goes, and the app's socket stays as it was.
pub(super) fn finish(
    listener: &OwnedFd,
    place: &Place,
    private: &OwnedFd,
    result: Result<(), i32>,
) -> seccomp::Outcome {
    result?;
    let target = Target {
        listener,
        req: &place.req,
        fd: place.fd,
    };
    let private = private.try_clone().map_err(|e| relocate::errno(&e))?;
    target.replace(&place.app, private).map(|_| Some(0))
}

/// connect(2) of `socket` to `server` without blocking, whatever the app set.
fn connect_nonblocking(socket: &OwnedFd, server: SocketAddr) -> Result<(), i32> {
    // SAFETY: fcntl(2) F_GETFL/F_SETFL on a descriptor we hold, restored after.
    let flags = unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_GETFL) };
    if flags >= 0 && flags & libc::O_NONBLOCK == 0 {
        // SAFETY: as above.
        unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags | libc::O_NONBLOCK) };
    }
    let result = rustix::net::connect(socket, &server).map_err(|e| e.raw_os_error());
    if flags >= 0 && flags & libc::O_NONBLOCK == 0 {
        // SAFETY: as above.
        unsafe { libc::fcntl(socket.as_raw_fd(), libc::F_SETFL, flags) };
    }
    result
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Stage {
    /// The TCP connection to the proxy is being made.
    Connecting,
    /// The methods offered; reading the proxy's choice.
    Greeting,
    /// User name and password sent; reading the verdict.
    Auth,
    /// CONNECT sent; reading the reply.
    Request,
}

/// What [`Handshake::advance`] needs next.
pub(super) enum Progress {
    /// Poll the socket for these events.
    Wait(i16),
    Done(Result<(), i32>),
}

/// One proxied connection's handshake, driven by the socket's readiness.
pub(super) struct Handshake {
    stage: Stage,
    target: SocketAddr,
    login: Option<(String, String)>,
    /// What the current stage sends, and how much of it went.
    out: Vec<u8>,
    sent: usize,
    /// What the current stage read so far.
    reply: Vec<u8>,
}

impl Handshake {
    fn new(target: SocketAddr, login: Option<(String, String)>) -> Handshake {
        Handshake {
            stage: Stage::Connecting,
            target,
            login,
            out: Vec::new(),
            sent: 0,
            reply: Vec::new(),
        }
    }

    /// Starts `stage`: what it sends.
    fn enter(&mut self, stage: Stage) {
        self.stage = stage;
        self.sent = 0;
        self.reply.clear();
        self.out = match (stage, &self.login) {
            (Stage::Connecting, _) => Vec::new(),
            (Stage::Greeting, login) => greeting(login.is_some()),
            (Stage::Auth, Some((user, password))) => auth(user, password),
            (Stage::Auth, None) | (Stage::Request, _) => request(self.target),
        };
    }

    /// Goes on as far as the socket allows without blocking.
    pub(super) fn advance(&mut self, socket: &OwnedFd) -> Progress {
        loop {
            if self.stage == Stage::Connecting {
                match seccomp::sockopt(socket, libc::SOL_SOCKET, libc::SO_ERROR) {
                    Some(0) if relocate::connected(socket) => self.enter(Stage::Greeting),
                    Some(0) => return Progress::Wait(libc::POLLOUT),
                    Some(errno) => return Progress::Done(Err(errno)),
                    None => return Progress::Done(Err(libc::EBADF)),
                }
            }
            if self.sent < self.out.len() {
                match send_some(socket, &self.out[self.sent..]) {
                    Ok(n) => self.sent += n,
                    Err(libc::EAGAIN) => return Progress::Wait(libc::POLLOUT),
                    Err(errno) => return Progress::Done(Err(errno)),
                }
                continue;
            }
            let need = match self.needed() {
                Ok(n) => n,
                Err(errno) => return Progress::Done(Err(errno)),
            };
            if self.reply.len() < need {
                let mut buf = [0u8; 262];
                match recv_some(socket, &mut buf[..need - self.reply.len()]) {
                    Ok(0) => return Progress::Done(Err(libc::ECONNRESET)),
                    Ok(n) => self.reply.extend_from_slice(&buf[..n]),
                    Err(libc::EAGAIN) => return Progress::Wait(libc::POLLIN),
                    Err(errno) => return Progress::Done(Err(errno)),
                }
                continue;
            }
            // The stage's reply is complete.
            let next = match self.stage {
                Stage::Greeting => match chosen(&self.reply, self.login.is_some()) {
                    Ok(USER_PASSWORD) => Stage::Auth,
                    Ok(_) => Stage::Request,
                    Err(errno) => return Progress::Done(Err(errno)),
                },
                Stage::Auth => match auth_ok(&self.reply) {
                    Ok(()) => Stage::Request,
                    Err(errno) => return Progress::Done(Err(errno)),
                },
                Stage::Request | Stage::Connecting => {
                    return Progress::Done(reply_errno(self.reply[1]));
                }
            };
            self.enter(next);
        }
    }

    /// How many bytes the current stage's reply has.
    fn needed(&self) -> Result<usize, i32> {
        match self.stage {
            Stage::Greeting | Stage::Auth => Ok(2),
            Stage::Request if self.reply.len() < 5 => Ok(5),
            Stage::Request => reply_len(&self.reply),
            Stage::Connecting => Ok(0),
        }
    }
}

const IO_FLAGS: libc::c_int = libc::MSG_DONTWAIT | libc::MSG_NOSIGNAL;

/// One non-blocking send on `socket` (never `SIGPIPE`).
fn send_some(socket: &OwnedFd, buf: &[u8]) -> Result<usize, i32> {
    // SAFETY: send(2) with a buffer and its length.
    let n = unsafe { libc::send(socket.as_raw_fd(), buf.as_ptr().cast(), buf.len(), IO_FLAGS) };
    io_result(n)
}

/// One non-blocking receive on `socket`.
fn recv_some(socket: &OwnedFd, buf: &mut [u8]) -> Result<usize, i32> {
    // SAFETY: recv(2) into a buffer of the given length.
    let n = unsafe {
        libc::recv(
            socket.as_raw_fd(),
            buf.as_mut_ptr().cast(),
            buf.len(),
            IO_FLAGS,
        )
    };
    io_result(n)
}

fn io_result(n: isize) -> Result<usize, i32> {
    match n {
        n if n >= 0 => Ok(n as usize),
        _ => Err(seccomp::errno()),
    }
}

/// The method selection message: no authentication, and user name/password when there
/// is a login.
fn greeting(login: bool) -> Vec<u8> {
    match login {
        true => vec![VERSION, 2, NO_AUTH, USER_PASSWORD],
        false => vec![VERSION, 1, NO_AUTH],
    }
}

/// The method the proxy chose; one not offered (or none acceptable) refuses.
fn chosen(reply: &[u8], login: bool) -> Result<u8, i32> {
    match reply {
        [VERSION, NO_AUTH] => Ok(NO_AUTH),
        [VERSION, USER_PASSWORD] if login => Ok(USER_PASSWORD),
        [VERSION, NO_METHOD] => Err(libc::ECONNREFUSED),
        _ => Err(libc::EPROTO),
    }
}

/// RFC 1929's request (both at most 255 bytes, which `SocksLogin::valid` ensures).
fn auth(user: &str, password: &str) -> Vec<u8> {
    let mut out = vec![1, user.len() as u8];
    out.extend_from_slice(user.as_bytes());
    out.push(password.len() as u8);
    out.extend_from_slice(password.as_bytes());
    out
}

fn auth_ok(reply: &[u8]) -> Result<(), i32> {
    match reply {
        [1, 0] => Ok(()),
        [1, _] => Err(libc::ECONNREFUSED),
        _ => Err(libc::EPROTO),
    }
}

/// CONNECT to `target`, as an address.
fn request(target: SocketAddr) -> Vec<u8> {
    let mut out = vec![VERSION, CONNECT, 0];
    match target.ip() {
        IpAddr::V4(ip) => {
            out.push(IPV4);
            out.extend_from_slice(&ip.octets());
        }
        IpAddr::V6(ip) => match ip.to_ipv4_mapped() {
            Some(v4) => {
                out.push(IPV4);
                out.extend_from_slice(&v4.octets());
            }
            None => {
                out.push(IPV6);
                out.extend_from_slice(&ip.octets());
            }
        },
    }
    out.extend_from_slice(&target.port().to_be_bytes());
    out
}

/// The whole reply's length from its first 5 bytes (the 4-byte header and the address's
/// first byte, a domain's length).
fn reply_len(head: &[u8]) -> Result<usize, i32> {
    match head {
        [VERSION, _, _, IPV4, ..] => Ok(4 + 4 + 2),
        [VERSION, _, _, IPV6, ..] => Ok(4 + 16 + 2),
        [VERSION, _, _, DOMAIN, len, ..] => Ok(4 + 1 + *len as usize + 2),
        _ => Err(libc::EPROTO),
    }
}

/// The app's answer for the proxy's reply code: what the kernel says for the same failure
/// of a direct connection.
fn reply_errno(code: u8) -> Result<(), i32> {
    match code {
        0 => Ok(()),
        2 => Err(libc::EACCES),
        3 => Err(libc::ENETUNREACH),
        4 => Err(libc::EHOSTUNREACH),
        6 => Err(libc::ETIMEDOUT),
        // General failure, connection refused, command or address type not supported.
        _ => Err(libc::ECONNREFUSED),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{
        io::{Read as _, Write as _},
        net::TcpListener,
        os::fd::AsFd as _,
    };

    #[test]
    fn messages() {
        assert_eq!(greeting(false), [5, 1, 0]);
        assert_eq!(greeting(true), [5, 2, 0, 2]);
        assert_eq!(chosen(&[5, 0], true), Ok(0));
        assert_eq!(chosen(&[5, 2], true), Ok(2));
        assert_eq!(chosen(&[5, 2], false), Err(libc::EPROTO));
        assert_eq!(chosen(&[5, 0xff], false), Err(libc::ECONNREFUSED));
        assert_eq!(auth("me", "pw"), [1, 2, b'm', b'e', 2, b'p', b'w']);
        assert_eq!(auth_ok(&[1, 0]), Ok(()));
        assert_eq!(auth_ok(&[1, 1]), Err(libc::ECONNREFUSED));
        let v4: SocketAddr = "192.0.2.7:443".parse().unwrap();
        assert_eq!(request(v4), [5, 1, 0, 1, 192, 0, 2, 7, 1, 187]);
        let mapped: SocketAddr = "[::ffff:192.0.2.7]:443".parse().unwrap();
        assert_eq!(request(mapped), request(v4));
        let v6: SocketAddr = "[2001:db8::1]:80".parse().unwrap();
        let r = request(v6);
        assert_eq!((r[3], r.len(), &r[20..]), (4, 22, &[0u8, 80][..]));
        assert_eq!(reply_len(&[5, 0, 0, 1, 0]), Ok(10));
        assert_eq!(reply_len(&[5, 0, 0, 4, 0]), Ok(22));
        assert_eq!(reply_len(&[5, 0, 0, 3, 9]), Ok(16));
        assert_eq!(reply_len(&[4, 0, 0, 1, 0]), Err(libc::EPROTO));
        assert_eq!(reply_errno(0), Ok(()));
        assert_eq!(reply_errno(5), Err(libc::ECONNREFUSED));
        assert_eq!(reply_errno(4), Err(libc::EHOSTUNREACH));
    }

    #[test]
    fn addresses_by_family() {
        let proxy = |a: &[&str]| Proxy {
            addresses: a.iter().map(|a| a.parse().unwrap()).collect(),
            login: None,
        };
        let v4 = proxy(&["127.0.0.1:1080"]);
        let at = |p: &Proxy, d, only| p.address_for(d, only).map(|(a, r)| (a.to_string(), r));
        assert_eq!(
            at(&v4, libc::AF_INET, false),
            Some(("127.0.0.1:1080".into(), false))
        );
        assert_eq!(
            at(&v4, libc::AF_INET6, false),
            Some(("[::ffff:127.0.0.1]:1080".into(), false))
        );
        assert_eq!(
            at(&v4, libc::AF_INET6, true),
            Some(("127.0.0.1:1080".into(), true))
        );
        let v6 = proxy(&["[::1]:1080"]);
        assert_eq!(
            at(&v6, libc::AF_INET, false),
            Some(("[::1]:1080".into(), true))
        );
        assert_eq!(at(&proxy(&[]), libc::AF_INET, false), None);
    }

    /// The handshake against a scripted proxy, the reply followed at once by the
    /// destination's first bytes, which stay unread for the app.
    #[test]
    fn handshake_reads_only_its_reply() {
        let listener = TcpListener::bind("127.0.0.1:0").unwrap();
        let address = listener.local_addr().unwrap();
        let server = std::thread::spawn(move || {
            let (mut s, _) = listener.accept().unwrap();
            let mut buf = [0u8; 64];
            s.read_exact(&mut buf[..4]).unwrap();
            assert_eq!(&buf[..4], [5, 2, 0, 2]);
            s.write_all(&[5, 2]).unwrap();
            s.read_exact(&mut buf[..7]).unwrap();
            assert_eq!(&buf[..7], [1, 2, b'm', b'e', 2, b'p', b'w']);
            s.write_all(&[1, 0]).unwrap();
            s.read_exact(&mut buf[..10]).unwrap();
            assert_eq!(&buf[..10], [5, 1, 0, 1, 192, 0, 2, 7, 0, 25]);
            s.write_all(&[5, 0, 0, 3, 4, b'p', b'r', b'o', b'x', 0, 1])
                .unwrap();
            s.write_all(b"220 hello").unwrap();
        });
        let socket = super::super::socket(libc::AF_INET, libc::SOCK_STREAM, 0).unwrap();
        let login = Some(("me".to_owned(), "pw".to_owned()));
        let mut handshake = Handshake::new("192.0.2.7:25".parse().unwrap(), login);
        match connect_nonblocking(&socket, address) {
            Ok(()) => handshake.enter(Stage::Greeting),
            Err(libc::EINPROGRESS) => {}
            Err(e) => panic!("connect: {e}"),
        }
        let result = loop {
            match handshake.advance(&socket) {
                Progress::Done(r) => break r,
                Progress::Wait(events) => {
                    let mut fd = libc::pollfd {
                        fd: socket.as_fd().as_raw_fd(),
                        events,
                        revents: 0,
                    };
                    // SAFETY: poll(2) of one pollfd.
                    unsafe { libc::poll(&mut fd, 1, 5000) };
                }
            }
        };
        assert_eq!(result, Ok(()));
        server.join().unwrap();
        let mut rest = [0u8; 16];
        let mut stream = std::net::TcpStream::from(socket);
        let n = stream.read(&mut rest).unwrap();
        assert_eq!(&rest[..n], b"220 hello");
    }
}
