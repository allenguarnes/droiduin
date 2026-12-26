//! The broker driven through socket pairs, one thread: an app's end writes frames, the
//! broker reads them with `message`, the app's end reads what came back.

use std::os::fd::{AsFd as _, OwnedFd};

use rustix::{
    event::epoll,
    net::{AddressFamily, SocketFlags, SocketType},
};
use system::{
    client,
    protocol::{self, Frame, HEADER_LEN, Header, OBJECT_LEN, Object},
};

use super::{Broker, Id, Stats, am, virtual_pid_after};

struct App {
    end: OwnedFd,
    conn: Id,
}

fn broker() -> Broker {
    Broker::new(
        epoll::create(epoll::CreateFlags::CLOEXEC).unwrap(),
        None,
        None,
    )
}

/// A welcomed connection for `package` (uid `uid`).
fn app(b: &mut Broker, uid: u32, package: &str) -> App {
    let app = raw(b);
    pump(
        b,
        &app,
        Header {
            kind: protocol::HELLO,
            uid,
            data_len: package.len() as u32,
            ..Header::default()
        },
        &[],
        package.as_bytes(),
    );
    let (h, ..) = take(&app);
    assert_eq!(h.kind, protocol::WELCOME);
    app
}

/// A connection that sent nothing yet.
fn raw(b: &mut Broker) -> App {
    let (end, theirs) = rustix::net::socketpair(
        AddressFamily::UNIX,
        SocketType::SEQPACKET,
        SocketFlags::CLOEXEC | SocketFlags::NONBLOCK,
        None,
    )
    .unwrap();
    let conn = b.add(theirs).unwrap();
    App { end, conn }
}

/// Sends a frame from `app` and lets the broker handle it.
fn pump(b: &mut Broker, app: &App, header: Header, objects: &[Object], data: &[u8]) {
    let mut head = vec![0u8; HEADER_LEN + objects.len() * OBJECT_LEN];
    let header = Header {
        objects: objects.len() as u16,
        data_len: data.len() as u32,
        ..header
    };
    header.encode((&mut head[..HEADER_LEN]).try_into().unwrap());
    for (i, o) in objects.iter().enumerate() {
        o.encode(&mut head[HEADER_LEN + i * OBJECT_LEN..]);
    }
    client::send(&app.end, &mut head, data, &[]).unwrap();
    deliver(b, app);
}

/// Lets the broker read what `app` sent (if it is still connected).
fn deliver(b: &mut Broker, app: &App) {
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    let Some(fd) = b.fd(app.conn) else { return };
    let n = client::recv(fd, &mut buf, &mut fds).unwrap();
    b.message(app.conn, &buf[..n], &mut fds);
}

/// The next frame `app` got: header, objects, data.
fn take(app: &App) -> (Header, Vec<Object>, Vec<u8>) {
    try_take(app).expect("a frame")
}

fn try_take(app: &App) -> Option<(Header, Vec<Object>, Vec<u8>)> {
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    let n = client::recv(&app.end, &mut buf, &mut fds).ok()?;
    let f = Frame::parse(&buf[..n], fds.len()).unwrap();
    Some((f.header, f.objects().collect(), f.data.to_vec()))
}

fn binder(cookie: u64) -> Object {
    Object {
        kind: protocol::BINDER,
        value: cookie,
    }
}

fn handle(h: u32) -> Object {
    Object {
        kind: protocol::HANDLE,
        value: u64::from(h),
    }
}

/// `owner` registers its binder `cookie` as `name`; `client` looks it up: the handle.
fn share(b: &mut Broker, owner: &App, cookie: u64, name: &str, client: &App, package: &str) -> u32 {
    let add = Header {
        kind: protocol::ADD_SERVICE,
        txn: 1,
        ..Header::default()
    };
    pump(b, owner, add, &[binder(cookie)], name.as_bytes());
    assert_eq!(take(owner).0.status, protocol::OK);
    let full = format!("{package}/{name}");
    let get = Header {
        kind: protocol::GET_SERVICE,
        txn: 2,
        ..Header::default()
    };
    pump(b, client, get, &[], full.as_bytes());
    let (h, objects, _) = take(client);
    assert_eq!(h.status, protocol::OK);
    assert_eq!(objects[0].kind, protocol::HANDLE);
    objects[0].value as u32
}

fn call(target: u32, thread: u32, txn: u64, parent: u64) -> Header {
    Header {
        kind: protocol::TRANSACT,
        handle: target,
        code: 1,
        thread,
        txn,
        aux: parent,
        ..Header::default()
    }
}

#[test]
fn stamps_the_callers_identity_and_answers() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let h = share(&mut b, &s, 77, "svc", &a, "com.s");
    // A says it is uid 0: the broker stamps 10001 anyway.
    let forged = Header {
        uid: 0,
        pid: 999,
        ..call(h, 5, 42, 0)
    };
    pump(&mut b, &a, forged, &[], b"ping");
    let (t, _, data) = take(&s);
    assert_eq!(t.kind, protocol::TRANSACTION);
    assert_eq!((t.uid, t.aux, t.thread), (10_001, 77, 0));
    // The first connection's virtual pid: never a pid the kernel gives a process, which
    // the receiver's own `Process.myPid()` is.
    assert_eq!(t.pid, protocol::FIRST_VIRTUAL_PID);
    assert!(t.pid > 1 << 22);
    assert_eq!(data, b"ping");
    let reply = Header {
        kind: protocol::REPLY,
        txn: t.txn,
        ..Header::default()
    };
    pump(&mut b, &s, reply, &[], b"pong");
    let (r, _, data) = take(&a);
    assert_eq!(
        (r.kind, r.txn, r.thread, r.status),
        (protocol::REPLIED, 42, 5, 0)
    );
    assert_eq!(data, b"pong");
    assert_eq!(b.stats().txns, 0);
}

#[test]
fn a_second_hello_closes_the_connection() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let hello = Header {
        kind: protocol::HELLO,
        uid: 1000,
        ..Header::default()
    };
    pump(&mut b, &a, hello, &[], b"android");
    assert_eq!(b.stats().conns, 0);
    // Nothing before HELLO either.
    let r = raw(&mut b);
    pump(&mut b, &r, call(1, 1, 1, 0), &[], &[]);
    assert_eq!(b.stats().conns, 0);
}

#[test]
fn an_isolated_uid_needs_the_broker_to_give_it_out() {
    let mut b = broker();
    let r = raw(&mut b);
    let hello = Header {
        kind: protocol::HELLO,
        uid: system::am::FIRST_ISOLATED_UID,
        ..Header::default()
    };
    pump(&mut b, &r, hello, &[], b"com.a");
    assert_eq!(b.stats().conns, 0);
}

#[test]
fn garbage_closes_only_its_sender() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let mut junk = vec![0xAB; 100];
    client::send(&a.end, &mut junk, &[], &[]).unwrap();
    deliver(&mut b, &a);
    assert_eq!(b.conn_ids(), [s.conn]);
    // An unknown handle is refused, not fatal.
    pump(&mut b, &s, call(9, 1, 3, 0), &[], &[]);
    assert_eq!(take(&s).0.status, protocol::BAD_HANDLE);
    pump(&mut b, &s, call(1, 1, 4, 0), &[handle(5)], &[]);
    assert_eq!(take(&s).0.status, protocol::BAD_HANDLE);
    // A reply to a transaction it was not sent closes it.
    let reply = Header {
        kind: protocol::REPLY,
        txn: 12345,
        ..Header::default()
    };
    pump(&mut b, &s, reply, &[], &[]);
    assert_eq!(b.stats().conns, 0);
}

#[test]
fn translates_binders_between_three_apps() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let c = app(&mut b, 10_003, "com.c");
    let a_to_s = share(&mut b, &s, 1, "svc", &a, "com.s");
    let c_to_s = share(&mut b, &s, 1, "svc", &c, "com.s");
    // A hands S its callback 500: S gets a handle.
    pump(&mut b, &a, call(a_to_s, 1, 1, 0), &[binder(500)], &[]);
    let (t, objects, _) = take(&s);
    assert_eq!(objects, [handle(objects[0].value as u32)]);
    let s_cb = objects[0].value as u32;
    let reply = Header {
        kind: protocol::REPLY,
        txn: t.txn,
        ..Header::default()
    };
    pump(&mut b, &s, reply, &[], &[]);
    take(&a);
    // S forwards it to C (in a call on C's... here: C calls S, S answers with A's binder).
    pump(&mut b, &c, call(c_to_s, 1, 9, 0), &[], &[]);
    let (t, ..) = take(&s);
    let reply = Header {
        kind: protocol::REPLY,
        txn: t.txn,
        ..Header::default()
    };
    pump(&mut b, &s, reply, &[handle(s_cb)], &[]);
    let (_, objects, _) = take(&c);
    assert_eq!(objects[0].kind, protocol::HANDLE);
    let c_cb = objects[0].value as u32;
    // C calls A's binder: A gets its own cookie back as the target.
    pump(&mut b, &c, call(c_cb, 1, 10, 0), &[handle(c_cb)], &[]);
    let (t, objects, _) = take(&a);
    assert_eq!((t.aux, t.uid), (500, 10_003));
    // Its own binder comes back as itself, not a handle.
    assert_eq!(objects, [binder(500)]);
}

#[test]
fn nested_calls_return_to_the_waiting_thread() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let h = share(&mut b, &s, 1, "svc", &a, "com.s");
    // A's thread 7 calls S with callback 600.
    pump(&mut b, &a, call(h, 7, 1, 0), &[binder(600)], &[]);
    let (t1, objects, _) = take(&s);
    let cb = objects[0].value as u32;
    // S's thread handling t1 calls the callback: it runs on A's thread 7.
    pump(&mut b, &s, call(cb, 3, 50, t1.txn), &[], &[]);
    let (t2, ..) = take(&a);
    assert_eq!((t2.aux, t2.thread), (600, 7));
    // A's thread 7, inside t2, calls S again: back to S's thread 3.
    pump(&mut b, &a, call(h, 7, 2, t2.txn), &[], &[]);
    let (t3, ..) = take(&s);
    assert_eq!(t3.thread, 3);
    // A claimed parent it doesn't handle is ignored: any thread.
    pump(&mut b, &a, call(h, 8, 3, t1.txn), &[], &[]);
    assert_eq!(take(&s).0.thread, 0);
    // One-way calls never go to a waiting thread.
    let oneway = Header {
        flags: protocol::FLAG_ONEWAY,
        ..call(cb, 3, 0, t1.txn)
    };
    pump(&mut b, &s, oneway, &[], &[]);
    let (o, ..) = take(&a);
    assert_eq!((o.thread, o.txn), (0, 0));
}

#[test]
fn releasing_the_last_handle_frees_the_node() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let h = share(&mut b, &s, 1, "svc", &a, "com.s");
    // S hands A a token twice in replies: one handle, two references.
    for txn in [1, 2] {
        pump(&mut b, &a, call(h, 1, txn, 0), &[], &[]);
        let (t, ..) = take(&s);
        let reply = Header {
            kind: protocol::REPLY,
            txn: t.txn,
            ..Header::default()
        };
        pump(&mut b, &s, reply, &[binder(900)], &[]);
        take(&a);
    }
    let before = b.stats();
    assert_eq!(before.nodes, 2);
    let token = 2; // the second handle A got
    let release = |count| Header {
        kind: protocol::RELEASE,
        handle: token,
        code: count,
        ..Header::default()
    };
    pump(&mut b, &a, release(1), &[], &[]);
    assert_eq!(b.stats().nodes, 2);
    assert!(try_take(&s).is_none());
    pump(&mut b, &a, release(1), &[], &[]);
    assert_eq!(b.stats().nodes, 1);
    let (r, ..) = take(&s);
    assert_eq!((r.kind, r.aux, r.code), (protocol::NODE_RELEASED, 900, 2));
}

#[test]
fn death_fails_waiting_callers_and_notifies_linked_holders() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let h = share(&mut b, &s, 1, "svc", &a, "com.s");
    let link = Header {
        kind: protocol::LINK_DEATH,
        handle: h,
        ..Header::default()
    };
    pump(&mut b, &a, link, &[], &[]);
    pump(&mut b, &a, call(h, 4, 31, 0), &[], &[]);
    take(&s);
    b.close(s.conn);
    let mut got = [take(&a).0, take(&a).0];
    got.sort_by_key(|h| h.kind);
    assert_eq!(
        (got[0].kind, got[0].txn, got[0].status),
        (protocol::REPLIED, 31, protocol::DEAD_OBJECT)
    );
    assert_eq!((got[1].kind, got[1].handle), (protocol::DEAD_BINDER, h));
    // Calls on the dead handle fail; the service is gone.
    pump(&mut b, &a, call(h, 4, 32, 0), &[], &[]);
    assert_eq!(take(&a).0.status, protocol::DEAD_OBJECT);
    assert_eq!(b.stats().services, 0);
    // Linking now notifies at once; releasing the handle frees the dead node.
    pump(&mut b, &a, link, &[], &[]);
    assert_eq!(take(&a).0.kind, protocol::DEAD_BINDER);
    let release = Header {
        kind: protocol::RELEASE,
        handle: h,
        code: 1,
        ..Header::default()
    };
    pump(&mut b, &a, release, &[], &[]);
    assert_eq!(
        b.stats(),
        Stats {
            conns: 1,
            ..Stats::default()
        }
    );
}

#[test]
fn services_are_named_by_their_owner() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    share(&mut b, &s, 1, "svc", &a, "com.s");
    // A can register "svc" too, but as com.a/svc: never com.s/svc.
    let add = Header {
        kind: protocol::ADD_SERVICE,
        txn: 5,
        ..Header::default()
    };
    pump(&mut b, &a, add, &[binder(3)], b"svc");
    assert_eq!(take(&a).0.status, protocol::OK);
    pump(&mut b, &a, add, &[binder(3)], b"com.s/svc");
    assert_eq!(take(&a).0.status, protocol::BAD_FRAME);
    let get = Header {
        kind: protocol::GET_SERVICE,
        txn: 6,
        ..Header::default()
    };
    pump(&mut b, &s, get, &[], b"com.a/svc");
    let (h, objects, _) = take(&s);
    assert_eq!(h.status, protocol::OK);
    assert_eq!(objects[0].kind, protocol::HANDLE);
    // Its own service comes back as its binder.
    pump(&mut b, &s, get, &[], b"com.s/svc");
    assert_eq!(take(&s).1, [binder(1)]);
    pump(&mut b, &s, get, &[], b"com.x/none");
    assert_eq!(take(&s).0.status, protocol::NOT_FOUND);
}

#[test]
fn forwards_descriptors_and_data_in_a_memfd() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let s = app(&mut b, 10_002, "com.s");
    let h = share(&mut b, &s, 1, "svc", &a, "com.s");
    let (r, mut w) = std::io::pipe().unwrap();
    std::io::Write::write_all(&mut w, b"through").unwrap();
    let data = vec![7u8; 300_000];
    let header = Header {
        fds: 1,
        objects: 1,
        data_len: data.len() as u32,
        ..call(h, 1, 1, 0)
    };
    let mut head = vec![0u8; HEADER_LEN + OBJECT_LEN];
    header.encode((&mut head[..HEADER_LEN]).try_into().unwrap());
    Object {
        kind: protocol::FD,
        value: 0,
    }
    .encode(&mut head[HEADER_LEN..]);
    client::send(&a.end, &mut head, &data, &[r.as_fd()]).unwrap();
    drop(r);
    deliver(&mut b, &a);
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    let n = client::recv(&s.end, &mut buf, &mut fds).unwrap();
    let f = Frame::parse(&buf[..n], fds.len()).unwrap();
    assert_ne!(f.header.flags & protocol::FLAG_DATA_IN_FD, 0);
    assert_eq!(fds.len(), 2);
    let mut got = Vec::new();
    client::read_data_fd(&fds[1], f.header.data_len as usize, &mut got).unwrap();
    assert_eq!(got, data);
    let mut piped = [0u8; 7];
    rustix::io::read(&fds[0], &mut piped).unwrap();
    assert_eq!(&piped, b"through");
}

#[test]
fn caps_nodes_per_connection() {
    let mut b = broker();
    let owner = app(&mut b, 10_001, "com.example.owner");
    let flooder = app(&mut b, 10_002, "com.example.flooder");
    let target = share(&mut b, &owner, 1, "svc", &flooder, "com.example.owner");
    let frame = protocol::MAX_OBJECTS;
    let mut next = 100u64;
    let mut send = |b: &mut Broker, txn: u64| {
        let objects: Vec<Object> = (0..frame)
            .map(|_| {
                next += 1;
                binder(next)
            })
            .collect();
        pump(b, &flooder, call(target, 1, txn, 0), &objects, &[]);
    };
    // Up to the cap, every binder becomes a node.
    for i in 0..super::NODES_MAX / frame {
        send(&mut b, i as u64 + 10);
        // The owner reads each call (so its socket doesn't fill) and replies.
        let (h, ..) = take(&owner);
        assert_eq!(h.kind, protocol::TRANSACTION);
        let reply = Header {
            kind: protocol::REPLY,
            txn: h.txn,
            ..Header::default()
        };
        pump(&mut b, &owner, reply, &[], &[]);
        assert_eq!(take(&flooder).0.status, protocol::OK);
    }
    // One more frame of new binders is refused, and the broker grew no further.
    let nodes = b.stats().nodes;
    send(&mut b, 9999);
    let (h, ..) = take(&flooder);
    assert_eq!((h.kind, h.status), (protocol::REPLIED, protocol::NO_MEMORY));
    assert_eq!(b.stats().nodes, nodes);
    assert!(try_take(&owner).is_none());
}

#[test]
fn hello_carries_the_display_environment() {
    let mut b = broker();
    let a = raw(&mut b);
    let hello = Header {
        kind: protocol::HELLO,
        uid: 10_001,
        ..Header::default()
    };
    pump(
        &mut b,
        &a,
        hello,
        &[],
        b"com.a\0WAYLAND_DISPLAY=wl-9\0XDG_RUNTIME_DIR=/r",
    );
    assert_eq!(take(&a).0.kind, protocol::WELCOME);
    let want = [
        ("WAYLAND_DISPLAY".to_owned(), "wl-9".to_owned()),
        ("XDG_RUNTIME_DIR".to_owned(), "/r".to_owned()),
    ];
    assert_eq!(b.display, want);
    // A headless app's (no display) keeps the default.
    let headless = raw(&mut b);
    pump(&mut b, &headless, hello, &[], b"com.h\0XDG_RUNTIME_DIR=/h");
    assert_eq!(take(&headless).0.kind, protocol::WELCOME);
    assert_eq!(b.display, want);
    // Only display variables: anything else is refused with the connection.
    let r = raw(&mut b);
    pump(&mut b, &r, hello, &[], b"com.r\0LD_PRELOAD=/x.so");
    assert!(try_take(&r).is_none());
    assert_eq!(b.stats().conns, 2);
}

/// Parcel data the activity manager reads: ints and strings.
#[derive(Default)]
struct Data(Vec<u8>);

impl Data {
    fn int(mut self, v: i32) -> Data {
        self.0.extend_from_slice(&v.to_le_bytes());
        self
    }

    fn long(mut self, v: i64) -> Data {
        self.0.extend_from_slice(&v.to_le_bytes());
        self
    }

    fn string(self, s: Option<&str>) -> Data {
        let Some(s) = s else { return self.int(-1) };
        let units: Vec<u16> = s.encode_utf16().collect();
        let mut d = self.int(units.len() as i32);
        for u in units.iter().chain([&0]) {
            d.0.extend_from_slice(&u.to_le_bytes());
        }
        while !d.0.len().is_multiple_of(4) {
            d.0.push(0);
        }
        d
    }

    /// An intent: a length, its summary (action only), then `parcel` as its Intent parcel.
    fn intent(self, action: &str, parcel: &[u8]) -> Data {
        let mut summary = Data::default().string(Some(action));
        for _ in 0..5 {
            summary = summary.string(None);
        }
        let mut summary = summary.int(0).int(0).int(-1);
        summary.0.extend_from_slice(parcel);
        let mut d = self.int(summary.0.len() as i32);
        d.0.extend_from_slice(&summary.0);
        d
    }
}

/// A call to the activity manager: the reply's status (its first int) and objects.
fn am_call(
    b: &mut Broker,
    app: &App,
    code: u32,
    objects: &[Object],
    data: &[u8],
) -> (i32, Vec<Object>) {
    let h = Header {
        kind: protocol::TRANSACT,
        code,
        txn: 9,
        ..Header::default()
    };
    pump(b, app, h, objects, data);
    let (r, objects, data) = take(app);
    assert_eq!((r.kind, r.status), (protocol::REPLIED, protocol::OK));
    let status = i32::from_le_bytes(data[..4].try_into().unwrap());
    (status, objects)
}

/// `creator` registers a broadcast PendingIntent for `action` with `flags`: the status and
/// the record's handle.
fn register(b: &mut Broker, creator: &App, action: &str, flags: u32, parcel: &[u8]) -> (i32, u32) {
    let data = Data::default()
        .int(2)
        .int(0)
        .int(flags as i32)
        .int(1)
        .intent(action, parcel);
    let (status, objects) = am_call(b, creator, am::PENDING_REGISTER, &[], &data.0);
    (status, objects.first().map_or(0, |o| o.value as u32))
}

const ONE_SHOT: u32 = 1 << 30;
const NO_CREATE: u32 = 1 << 29;
const CANCEL_CURRENT: u32 = 1 << 28;

#[test]
fn pending_intents_are_records_held_by_their_holders() {
    let mut b = broker();
    let creator = app(&mut b, 10_001, "com.c");
    let holder = app(&mut b, 10_002, "com.h");
    // Same key, same record; a miss under NO_CREATE; CANCEL_CURRENT makes a new one.
    let (status, token) = register(&mut b, &creator, "A", 0, b"x");
    assert_eq!(status, 0);
    assert_eq!(register(&mut b, &creator, "A", 0, b"y").1, token);
    assert_eq!(register(&mut b, &creator, "B", NO_CREATE, b"").0, -1);
    assert_eq!(register(&mut b, &creator, "A", NO_CREATE, b"").1, token);
    let (_, fresh) = register(&mut b, &creator, "A", CANCEL_CURRENT, b"z");
    assert_ne!(fresh, token);
    let info = |b: &mut Broker, app: &App, h: u32| {
        let data = Data::default().int(0);
        am_call(b, app, am::PENDING_INFO, &[handle(h)], &data.0)
    };
    // The canceled one fails to send; the new one is held by the holder after the creator
    // gives it over and exits.
    let send = |b: &mut Broker, app: &App, h: u32| {
        let data = Data::default()
            .int(0)
            .int(0)
            .string(None)
            .int(-1)
            .int(0)
            .int(0)
            .int(0)
            .int(0);
        am_call(b, app, am::PENDING_SEND, &[handle(h)], &data.0).0
    };
    assert_eq!(send(&mut b, &creator, token), -3);
    let to_holder = share(&mut b, &holder, 5, "svc", &creator, "com.h");
    pump(
        &mut b,
        &creator,
        call(to_holder, 1, 1, 0),
        &[handle(fresh)],
        &[],
    );
    let (t, objects, _) = take(&holder);
    assert_eq!(t.kind, protocol::TRANSACTION);
    let held = objects[0].value as u32;
    assert_eq!(objects[0].kind, protocol::HANDLE);
    let canceled = Data::default().int(0);
    let (status, _) = am_call(
        &mut b,
        &holder,
        am::PENDING_CANCEL,
        &[handle(held)],
        &canceled.0,
    );
    assert_eq!(status, -2, "only the creator cancels");
    b.close(creator.conn);
    assert_eq!(info(&mut b, &holder, held).0, 1);
    // Sending acts as the creator, whose process the broker would start (none here).
    assert_eq!(send(&mut b, &holder, held), 0);
    // The holder's service and the record; the canceled one went with its creator.
    assert_eq!(b.stats().nodes, 2);
    b.close(holder.conn);
    assert_eq!(b.stats().nodes, 0);
}

#[test]
fn one_shot_pending_intents_send_once() {
    let mut b = broker();
    let creator = app(&mut b, 10_001, "com.c");
    let (_, token) = register(&mut b, &creator, "A", ONE_SHOT, b"");
    let data = Data::default()
        .int(0)
        .int(0)
        .string(None)
        .int(-1)
        .int(0)
        .int(0)
        .int(0)
        .int(0);
    let send = am::PENDING_SEND;
    assert_eq!(
        am_call(&mut b, &creator, send, &[handle(token)], &data.0).0,
        0
    );
    assert_eq!(
        am_call(&mut b, &creator, send, &[handle(token)], &data.0).0,
        -3
    );
    assert_eq!(b.stats().nodes, 1);
    // Releasing the creator's handle frees the canceled record.
    pump(
        &mut b,
        &creator,
        Header {
            kind: protocol::RELEASE,
            handle: token,
            code: 1,
            ..Header::default()
        },
        &[],
        &[],
    );
    assert_eq!(b.stats().nodes, 0);
}

#[test]
fn takes_requests_in_a_memfd() {
    let mut b = broker();
    let creator = app(&mut b, 10_001, "com.c");
    // 700 KB of intent: over a socket message, under Android's 1 MB.
    let big = vec![7u8; 700 * 1024];
    let (status, token) = register(&mut b, &creator, "A", 0, &big);
    assert_eq!(status, 0);
    assert_ne!(token, 0);
}

#[test]
fn virtual_pids_stay_above_kernel_pids_and_in_an_int() {
    let first = protocol::FIRST_VIRTUAL_PID;
    assert_eq!(virtual_pid_after(first), first + 1);
    assert_eq!(virtual_pid_after(i32::MAX as u32 - 1), i32::MAX as u32);
    assert_eq!(virtual_pid_after(i32::MAX as u32), first);
}

/// An app's application thread: attaches its binder `cookie` to the activity manager.
fn attach(b: &mut Broker, app: &App, cookie: u64) {
    let data = Data::default().int(0).string(None);
    assert_eq!(am_call(b, app, am::ATTACH, &[binder(cookie)], &data.0).0, 0);
}

/// Whether `app` is let go idle (`DETACH(1)`): it may exit, or stays cached.
fn detach(b: &mut Broker, app: &App) -> bool {
    am_call(b, app, am::DETACH, &[], &Data::default().int(1).0).0 != 0
}

/// A broker with com.p, whose exported `component` runs in its attached process (`host`), and
/// `client`, com.c, which sees com.p.
fn host_and_client(component: system::index::Component) -> (Broker, App, App) {
    use system::index::Index;
    let mut b = broker();
    let p = Index {
        components: vec![component],
        ..Index::default()
    };
    let c = Index {
        queries: vec!["com.p".into()],
        ..Index::default()
    };
    b.am.install(vec![("com.p", 10_001, p), ("com.c", 10_002, c)]);
    let host = app(&mut b, 10_001, "com.p");
    attach(&mut b, &host, 1);
    let client = app(&mut b, 10_002, "com.c");
    (b, host, client)
}

/// An exported component of com.p, in its main process.
fn exported(kind: system::index::Kind, name: &str) -> system::index::Component {
    use system::index::{Component, ENABLED, EXPORTED};
    Component {
        kind,
        name: name.into(),
        flags: ENABLED | EXPORTED,
        permission: None,
        process: "com.p".into(),
        filters: Vec::new(),
        authorities: Vec::new(),
        read_permission: None,
        write_permission: None,
        authenticator: None,
    }
}

/// [`host_and_client`] with com.p's provider com.p.notes.
fn provider_apps() -> (Broker, App, App) {
    let provider = system::index::Component {
        authorities: vec!["com.p.notes".into()],
        ..exported(system::index::Kind::Provider, "com.p.Notes")
    };
    host_and_client(provider)
}

/// `client` asks for com.p.notes (`GET_PROVIDER`).
fn get_provider(b: &mut Broker, client: &App) {
    let h = Header {
        kind: protocol::TRANSACT,
        code: am::GET_PROVIDER,
        txn: 9,
        ..Header::default()
    };
    pump(
        b,
        client,
        h,
        &[],
        &Data::default().string(Some("com.p.notes")).0,
    );
}

/// `host` publishes its provider for the request in `schedule` (`SCHEDULE_GET_PROVIDER`'s
/// data: the wait's id first).
fn publish_provider(b: &mut Broker, host: &App, schedule: &[u8]) {
    let publish = Header {
        kind: protocol::TRANSACT,
        code: am::PUBLISH_PROVIDER,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    let mut d = schedule[..8].to_vec();
    d.extend_from_slice(&Data::default().int(0).0);
    pump(b, host, publish, &[binder(7)], &d);
}

#[test]
fn provider_references_keep_the_providers_process() {
    let (mut b, host, client) = provider_apps();
    assert!(!b.am.sees("com.p", "com.c"));
    // The first ask goes to the provider's process, which publishes it; the client gets it.
    get_provider(&mut b, &client);
    // The provider's package sees its caller from now on (AOSP grantImplicitAccess).
    assert!(b.am.sees("com.p", "com.c"));
    let (h, _, data) = take(&host);
    assert_eq!(h.code, 6, "SCHEDULE_GET_PROVIDER");
    publish_provider(&mut b, &host, &data);
    let (r, objects, data) = take(&client);
    assert_eq!((r.kind, &data[..4]), (protocol::REPLIED, &[0u8; 4][..]));
    assert_eq!(objects[0].kind, protocol::HANDLE);
    // A second ask is answered from the broker: two references.
    get_provider(&mut b, &client);
    assert_eq!(take(&client).0.kind, protocol::REPLIED);
    assert!(!detach(&mut b, &host), "held by the client");
    let release = Header {
        kind: protocol::TRANSACT,
        code: am::RELEASE_PROVIDER,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    let authority = Data::default().string(Some("com.p.notes"));
    pump(&mut b, &client, release, &[], &authority.0);
    assert!(try_take(&host).is_none());
    assert!(!detach(&mut b, &host), "one reference left");
    pump(&mut b, &client, release, &[], &authority.0);
    // The last one: the process hears it and may go.
    assert_eq!(take(&host).0.code, 10, "SCHEDULE_PROVIDERS_RELEASED");
    assert!(detach(&mut b, &host));
}

#[test]
fn a_provider_whose_process_exits_waits_for_the_next_process() {
    let (mut b, host, client) = provider_apps();
    get_provider(&mut b, &client);
    let (_, _, data) = take(&host);
    publish_provider(&mut b, &host, &data);
    assert_eq!(take(&client).0.kind, protocol::REPLIED);
    b.close(client.conn);
    assert_eq!(take(&host).0.code, 10, "SCHEDULE_PROVIDERS_RELEASED");
    assert!(detach(&mut b, &host));
    // The process exits: a new ask never gets its dying binder, but waits for the next one.
    let client = app(&mut b, 10_002, "com.c");
    get_provider(&mut b, &client);
    assert!(try_take(&client).is_none());
    assert!(try_take(&host).is_none());
    let next = app(&mut b, 10_001, "com.p");
    let attach = Header {
        kind: protocol::TRANSACT,
        code: am::ATTACH,
        txn: 9,
        ..Header::default()
    };
    let data = Data::default().int(0).string(None);
    pump(&mut b, &next, attach, &[binder(2)], &data.0);
    // The queued ask goes to it as it attaches.
    let (h, _, data) = take(&next);
    assert_eq!(h.code, 6, "SCHEDULE_GET_PROVIDER");
    assert_eq!(take(&next).0.kind, protocol::REPLIED);
    publish_provider(&mut b, &next, &data);
    assert_eq!(take(&client).0.kind, protocol::REPLIED);
}

#[test]
fn a_closed_client_gives_back_its_provider_references() {
    let (mut b, host, client) = provider_apps();
    get_provider(&mut b, &client);
    let (_, _, data) = take(&host);
    // While the client waits for the publish, the process may not go.
    assert!(!detach(&mut b, &host));
    publish_provider(&mut b, &host, &data);
    assert_eq!(take(&client).0.kind, protocol::REPLIED);
    assert!(!detach(&mut b, &host));
    b.close(client.conn);
    assert_eq!(take(&host).0.code, 10, "SCHEDULE_PROVIDERS_RELEASED");
    assert!(detach(&mut b, &host));
}

/// `client` binds com.p.Echo for `action` (none: explicitly; one intent binding per action) with its
/// connection binder `cookie` and `BIND_AUTO_CREATE`; the host's `SCHEDULE_BIND_SERVICE` is
/// answered, and the client connected. The binding's id (the schedule's first 8 bytes).
fn bind_echo(
    b: &mut Broker,
    host: &App,
    client: &App,
    cookie: u64,
    action: Option<&str>,
) -> Vec<u8> {
    let data = Data::default()
        .int(0)
        .int(1)
        .string(None)
        .string(action)
        .string(None)
        .string(None)
        .string(None)
        .string(Some("com.p"))
        .string(Some("com.p.Echo"))
        .int(0)
        .int(0)
        .int(-1);
    assert_eq!(
        am_call(b, client, am::BIND_SERVICE, &[binder(cookie)], &data.0).0,
        0
    );
    let (h, _, schedule) = take(host);
    assert_eq!(h.code, 3, "SCHEDULE_BIND_SERVICE");
    let publish = Header {
        kind: protocol::TRANSACT,
        code: am::PUBLISH_SERVICE,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    let mut d = schedule[..8].to_vec();
    d.extend_from_slice(&Data::default().int(0).0);
    pump(b, host, publish, &[binder(100 + cookie)], &d);
    assert_eq!(take(client).0.code, 1, "CONNECTED");
    schedule[..8].to_vec()
}

/// `client` unbinds its connection `cookie`: how many bindings went. The connection's binder
/// is released (once the broker holds it no more) before the reply.
fn unbind(b: &mut Broker, client: &App, cookie: u64) -> i32 {
    let h = Header {
        kind: protocol::TRANSACT,
        code: am::UNBIND_SERVICE,
        txn: 9,
        ..Header::default()
    };
    pump(b, client, h, &[binder(cookie)], &Data::default().int(0).0);
    assert_eq!(take(client).0.kind, protocol::NODE_RELEASED);
    let (r, _, data) = take(client);
    assert_eq!((r.kind, r.status), (protocol::REPLIED, protocol::OK));
    i32::from_le_bytes(data[..4].try_into().unwrap())
}

#[test]
fn an_autofill_service_nobody_chose_is_bound_by_none() {
    // Only the system holds BIND_AUTOFILL_SERVICE: an app binds the service only while it is
    // the one the user chose (the end-to-end test, tests/framework/autofill.sh, binds one).
    assert_system_bound_refused(
        system::index::BIND_AUTOFILL_SERVICE,
        system::index::AUTOFILL_SERVICE_ACTION,
    );
}

#[test]
fn a_credential_provider_nobody_enabled_is_bound_by_none() {
    // As autofill: an app binds a credential provider only while the user has it enabled
    // (tests/framework/credentials.sh binds one).
    assert_system_bound_refused(
        system::index::BIND_CREDENTIAL_PROVIDER_SERVICE,
        system::index::CREDENTIAL_PROVIDER_ACTION,
    );
}

#[test]
fn only_a_system_package_s_system_credential_provider_is_bound() {
    // A system credential provider (microG's Sign in with Google) is bound without the user
    // enabling it, but only a system package's: an app's own is refused as any service only
    // the system may bind.
    use system::{
        index::{BIND_CREDENTIAL_PROVIDER_SERVICE, Index, Kind},
        intent::Filter,
    };
    let action = system::index::SYSTEM_CREDENTIAL_PROVIDER_ACTION;
    let provider = |package: &str| Index {
        components: vec![system::index::Component {
            permission: Some(BIND_CREDENTIAL_PROVIDER_SERVICE.into()),
            process: package.into(),
            filters: vec![Filter {
                actions: vec![action.into()],
                ..Filter::default()
            }],
            ..exported(Kind::Service, &format!("{package}.Id"))
        }],
        ..Index::default()
    };
    let gms = prefix::microg::PACKAGES[0];
    let client = Index {
        queries: vec!["com.p".into(), gms.into()],
        ..Index::default()
    };
    let (root, mut b) = prefix_broker(
        "syscred",
        vec![
            (gms, 10_001, provider(gms)),
            ("com.p", 10_002, provider("com.p")),
            ("com.c", 10_003, client),
        ],
        "",
    );
    let client = app(&mut b, 10_003, "com.c");
    let bind = |b: &mut Broker, package: &str, cookie: u64| {
        let data = Data::default()
            .int(0)
            .int(1)
            .string(None)
            .string(Some(action))
            .string(None)
            .string(None)
            .string(None)
            .string(Some(package))
            .string(Some(&format!("{package}.Id")))
            .int(0)
            .int(0)
            .int(-1);
        let h = Header {
            kind: protocol::TRANSACT,
            code: am::BIND_SERVICE,
            txn: 9,
            ..Header::default()
        };
        pump(b, &client, h, &[binder(cookie)], &data.0);
        let mut r = take(&client);
        // A refused binding's connection binder, not kept, is released before the reply.
        if r.0.kind == protocol::NODE_RELEASED {
            r = take(&client);
        }
        assert_eq!((r.0.kind, r.0.status), (protocol::REPLIED, protocol::OK));
        i32::from_le_bytes(r.2[..4].try_into().unwrap())
    };
    assert_eq!(bind(&mut b, "com.p", 2), system::am::RESULT_DENIED);
    assert_eq!(bind(&mut b, gms, 3), system::am::RESULT_OK);
    assert_eq!(b.am.starting(), [gms]);
    let _ = std::fs::remove_dir_all(&root);
}

/// Binding com.p's exported service guarded by `permission` with `action`, which no store
/// chose, is denied, and the service's process hears nothing.
fn assert_system_bound_refused(permission: &str, action: &str) {
    let mut service = exported(system::index::Kind::Service, "com.p.S");
    service.permission = Some(permission.into());
    let (mut b, host, client) = host_and_client(service);
    let data = Data::default()
        .int(0)
        .int(1)
        .string(None)
        .string(Some(action))
        .string(None)
        .string(None)
        .string(None)
        .string(Some("com.p"))
        .string(Some("com.p.S"))
        .int(0)
        .int(0)
        .int(-1);
    let h = Header {
        kind: protocol::TRANSACT,
        code: am::BIND_SERVICE,
        txn: 9,
        ..Header::default()
    };
    pump(&mut b, &client, h, &[binder(2)], &data.0);
    // The connection's binder, not kept, is released before the reply.
    assert_eq!(take(&client).0.kind, protocol::NODE_RELEASED);
    let (r, _, reply) = take(&client);
    assert_eq!((r.kind, r.status), (protocol::REPLIED, protocol::OK));
    assert_eq!(
        i32::from_le_bytes(reply[..4].try_into().unwrap()),
        system::am::RESULT_DENIED
    );
    assert!(try_take(&host).is_none());
}

#[test]
fn each_binding_is_unbound_once() {
    let (mut b, host, client) =
        host_and_client(exported(system::index::Kind::Service, "com.p.Echo"));
    let explicit = bind_echo(&mut b, &host, &client, 2, None);
    let implicit = bind_echo(&mut b, &host, &client, 3, Some("com.p.ECHO"));
    // An explicit unbind: its binding's unbind, once.
    assert_eq!(unbind(&mut b, &client, 2), 1);
    let (h, _, data) = take(&host);
    assert_eq!(
        (h.code, &data[..]),
        (4, &explicit[..]),
        "SCHEDULE_UNBIND_SERVICE"
    );
    assert!(try_take(&host).is_none());
    // Unbinding it again, or the client then going, does not unbind it again; the client's
    // other binding is unbound once.
    assert_eq!(unbind(&mut b, &client, 2), 0);
    assert!(try_take(&host).is_none());
    b.close(client.conn);
    // Besides the release of the service's binders the client held.
    let unbinds: Vec<(u32, Vec<u8>)> = std::iter::from_fn(|| try_take(&host))
        .filter(|(h, ..)| h.kind != protocol::NODE_RELEASED)
        .map(|(h, _, data)| (h.code, data))
        .collect();
    assert_eq!(unbinds, [(4, implicit)], "SCHEDULE_UNBIND_SERVICE");
}

/// A welcomed connection for `package` (uid `uid`) whose opener's display environment is
/// `env` (`NAME=value`, NUL-separated).
fn app_with_env(b: &mut Broker, uid: u32, package: &str, env: &str) -> App {
    let app = raw(b);
    let hello = Header {
        kind: protocol::HELLO,
        uid,
        ..Header::default()
    };
    pump(b, &app, hello, &[], format!("{package}\0{env}").as_bytes());
    assert_eq!(take(&app).0.kind, protocol::WELCOME);
    app
}

/// `client` starts com.p's activity com.p.Show (it is visible, so the start is allowed).
fn start_show(b: &mut Broker, client: &App) {
    start_show_from(b, client, None);
}

/// [`start_show`] from `client`'s window `window` (an xdg-foreign handle).
fn start_show_from(b: &mut Broker, client: &App, window: Option<&str>) {
    let shown = Header {
        kind: protocol::TRANSACT,
        code: system::am::VISIBILITY,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    pump(b, client, shown, &[], &Data::default().int(1).0);
    let mut summary = Data::default();
    for s in [None, None, None, None, Some("com.p"), Some("com.p.Show")] {
        summary = summary.string(s);
    }
    // Flags, no categories, no fill-in; then the Intent parcel (a stand-in int).
    let summary = summary.int(0).int(0).int(-1).int(0);
    // No result receiver, request code 0, the caller's window, the intent.
    let mut data = Data::default().int(-1).int(0).string(window).0;
    data.extend_from_slice(&summary.0);
    assert_eq!(am_call(b, client, am::START_ACTIVITY, &[], &data).0, 0);
}

/// The string at `at` of parcel `data` (`Data::string`'s encoding) and the offset after it.
fn read_string(data: &[u8], at: usize) -> (String, usize) {
    let len = i32::from_le_bytes(data[at..at + 4].try_into().unwrap()) as usize;
    let units: Vec<u16> = (0..len)
        .map(|i| u16::from_le_bytes([data[at + 4 + 2 * i], data[at + 5 + 2 * i]]))
        .collect();
    let end = at + 4 + (len + 1) * 2;
    (String::from_utf16(&units).unwrap(), end.next_multiple_of(4))
}

/// An activity PendingIntent sent for a result (`startIntentSenderForResult`) starts as its
/// creator's, but the activity's caller (`getCallingActivity`) is the sender, whose
/// activity gets the result, as AOSP's `resultTo`; never the creator (microG's FIDO took
/// itself for the caller and computed its own origin).
#[test]
fn an_activity_pending_intent_sent_for_a_result_names_the_sender_as_caller() {
    let (mut b, host, client) =
        host_and_client(exported(system::index::Kind::Activity, "com.p.Show"));
    // com.p registers an activity PendingIntent for its com.p.Show.
    let mut summary = Data::default();
    for s in [None, None, None, None, Some("com.p"), Some("com.p.Show")] {
        summary = summary.string(s);
    }
    let summary = summary.int(0).int(0).int(-1).int(0);
    let mut data = Data::default().int(1).int(0).int(0).int(1);
    data = data.int(summary.0.len() as i32);
    data.0.extend_from_slice(&summary.0);
    let (status, objects) = am_call(&mut b, &host, am::PENDING_REGISTER, &[], &data.0);
    assert_eq!(status, 0);
    let token = objects[0].value as u32;
    // It gives it to com.c, which is visible and sends it with its result receiver.
    let to_client = share(&mut b, &client, 5, "svc", &host, "com.c");
    pump(
        &mut b,
        &host,
        call(to_client, 1, 1, 0),
        &[handle(token)],
        &[],
    );
    let (_, objects, _) = take(&client);
    let held = objects[0].value as u32;
    let shown = Header {
        kind: protocol::TRANSACT,
        code: system::am::VISIBILITY,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    pump(&mut b, &client, shown, &[], &Data::default().int(1).0);
    let send = Data::default()
        .int(0)
        .int(0)
        .string(None)
        .int(1)
        .int(42)
        .int(0)
        .int(0)
        .int(0);
    let objects = [handle(held), binder(6)];
    assert_eq!(
        am_call(&mut b, &client, am::PENDING_SEND, &objects, &send.0).0,
        0
    );
    // SCHEDULE_ACTIVITY(result id (a long), caller, class, ...): a result, from com.c.
    let (h, _, data) = take(&host);
    assert_eq!(h.code, 7, "SCHEDULE_ACTIVITY");
    assert_ne!(data[..8], [0; 8], "a result is expected");
    let (caller, at) = read_string(&data, 8);
    assert_eq!(caller, "com.c");
    let (class, at) = read_string(&data, at);
    assert_eq!(class, "com.p.Show");
    // A PendingIntent's sender names no window.
    assert_eq!(data[at..at + 4], (-1i32).to_le_bytes());
}

/// The caller's window handle reaches the activity's process with the start, after the class:
/// a window opened for it is the caller's child.
#[test]
fn an_activity_start_carries_the_callers_window() {
    let (mut b, host, _) = host_and_client(exported(system::index::Kind::Activity, "com.p.Show"));
    let shown = app_with_env(&mut b, 10_002, "com.c", "XDG_RUNTIME_DIR=/r");
    start_show_from(&mut b, &shown, Some("a1b2-c3"));
    let (h, _, data) = take(&host);
    assert_eq!(h.code, 7, "SCHEDULE_ACTIVITY");
    let (caller, at) = read_string(&data, 8);
    assert_eq!(caller, "com.c");
    let (class, at) = read_string(&data, at);
    assert_eq!(class, "com.p.Show");
    assert_eq!(read_string(&data, at).0, "a1b2-c3");
    // An overlong one is dropped.
    start_show_from(&mut b, &shown, Some(&"x".repeat(300)));
    let (_, _, data) = take(&host);
    let (_, at) = read_string(&data, 8);
    let (_, at) = read_string(&data, at);
    assert_eq!(data[at..at + 4], (-1i32).to_le_bytes());
}

#[test]
fn a_display_that_never_answers_gives_no_connection() {
    use std::os::unix::net::UnixListener;
    let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let dir = root
        .canonicalize()
        .unwrap()
        .join("target/bt")
        .join(format!("{}-mute", std::process::id()));
    std::fs::create_dir_all(&dir).unwrap();
    let socket = dir.join("wl");
    let _ = std::fs::remove_file(&socket);
    // Connections queue on it, but nothing ever answers them.
    let _compositor = UnixListener::bind(&socket).unwrap();
    let (mut b, host, _) = host_and_client(exported(system::index::Kind::Activity, "com.p.Show"));
    let env = format!("WAYLAND_DISPLAY={}", socket.display());
    let shown = app_with_env(&mut b, 10_002, "com.c", &env);
    let t0 = std::time::Instant::now();
    start_show(&mut b, &shown);
    let (h, objects, data) = take(&host);
    // The broker waited a bounded time, then gave the process no display, not the
    // compositor's own socket.
    assert!(t0.elapsed() < system::security_context::TIMEOUT * 3);
    assert_eq!(h.code, 7, "SCHEDULE_ACTIVITY");
    assert!(objects.is_empty());
    assert_eq!(data[data.len() - 4..], (-1i32).to_le_bytes());
    let _ = std::fs::remove_dir_all(&dir);
}

/// A compositor without globals for the first client of `listener` (non-blocking): answers
/// its `wl_display.sync` (after its `get_registry`) and waits for it to leave.
fn answer_no_globals(listener: std::os::unix::net::UnixListener) -> std::thread::JoinHandle<()> {
    use std::io::{Read as _, Write as _};
    std::thread::spawn(move || {
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(10);
        let mut client = loop {
            match listener.accept() {
                Ok((c, _)) => break c,
                Err(_) if std::time::Instant::now() < deadline => {
                    std::thread::sleep(std::time::Duration::from_millis(5))
                }
                Err(e) => panic!("no client: {e}"),
            }
        };
        client
            .set_read_timeout(Some(std::time::Duration::from_secs(10)))
            .unwrap();
        let mut got = Vec::new();
        let word = |b: &[u8], at: usize| u32::from_le_bytes(b[at..at + 4].try_into().unwrap());
        // Messages: object id, size << 16 | opcode, then the arguments.
        let callback = 'found: loop {
            let mut buf = [0u8; 256];
            let n = client.read(&mut buf).unwrap();
            assert!(n > 0, "the client left before its round trip");
            got.extend_from_slice(&buf[..n]);
            let mut at = 0;
            while got.len() >= at + 8 {
                let size = (word(&got, at + 4) >> 16) as usize;
                if got.len() < at + size {
                    break;
                }
                if word(&got, at) == 1 && word(&got, at + 4) & 0xffff == 0 {
                    break 'found word(&got, at + 8);
                }
                at += size;
            }
        };
        let mut reply = Vec::new();
        // wl_callback.done(0), then wl_display.delete_id(callback).
        for w in [callback, 12 << 16, 0, 1, (12 << 16) | 1, callback] {
            reply.extend_from_slice(&u32::to_le_bytes(w));
        }
        client.write_all(&reply).unwrap();
        let mut rest = Vec::new();
        let _ = client.read_to_end(&mut rest);
    })
}

#[test]
fn a_headless_process_gets_the_callers_display_with_an_activity_start() {
    use std::os::unix::net::UnixListener;
    // Short: a socket path must fit in sun_path.
    let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR")).join("../..");
    let dir = root
        .canonicalize()
        .unwrap()
        .join("target/bt")
        .join(std::process::id().to_string());
    std::fs::create_dir_all(&dir).unwrap();
    let socket = dir.join("wl");
    let _ = std::fs::remove_file(&socket);
    let compositor = UnixListener::bind(&socket).unwrap();
    compositor.set_nonblocking(true).unwrap();
    let (mut b, host, _) = host_and_client(exported(system::index::Kind::Activity, "com.p.Show"));
    // A caller with a display: the headless host gets a connection to it, as the last entry.
    // The broker first asks the compositor for security contexts: this one has none.
    let env = format!("WAYLAND_DISPLAY={}", socket.display());
    let shown = app_with_env(&mut b, 10_002, "com.c", &env);
    let answering = answer_no_globals(compositor.try_clone().unwrap());
    start_show(&mut b, &shown);
    answering.join().unwrap();
    let (h, objects, data) = take(&host);
    assert_eq!(h.code, 7, "SCHEDULE_ACTIVITY");
    assert_eq!(objects.len(), 1);
    assert_eq!(objects[0].kind, protocol::FD);
    assert_eq!(data[data.len() - 4..], 0i32.to_le_bytes());
    assert!(
        compositor.accept().is_ok(),
        "the broker connected to the caller's display"
    );
    // A headless caller passes none.
    let headless = app_with_env(&mut b, 10_002, "com.c", "XDG_RUNTIME_DIR=/r");
    start_show(&mut b, &headless);
    let (h, objects, data) = take(&host);
    assert_eq!(h.code, 7, "SCHEDULE_ACTIVITY");
    assert!(objects.is_empty());
    assert_eq!(data[data.len() - 4..], (-1i32).to_le_bytes());
    assert!(compositor.accept().is_err());
    // Nor does a host that has a display of its own.
    let (mut b, _, _) = host_and_client(exported(system::index::Kind::Activity, "com.p.Show"));
    let host = app_with_env(&mut b, 10_001, "com.p", &env);
    attach(&mut b, &host, 2);
    let shown = app_with_env(&mut b, 10_002, "com.c", &env);
    start_show(&mut b, &shown);
    let (_, objects, data) = take(&host);
    assert!(objects.is_empty());
    assert_eq!(data[data.len() - 4..], (-1i32).to_le_bytes());
    let _ = std::fs::remove_dir_all(&dir);
}

#[test]
fn only_the_system_speaks_for_the_account_chooser() {
    let mut b = broker();
    b.am.install(vec![("com.c", 10_002, system::index::Index::default())]);
    // Hidden from com.c until the user picks it (no authenticator, no legacy visibility).
    b.add_account("t", "ada");
    let c = app(&mut b, 10_002, "com.c");
    let sys = app(&mut b, 1000, "android");
    let choosable = Data::default().string(Some("com.c"));
    let chosen = || {
        Data::default()
            .string(Some("com.c"))
            .string(Some("ada"))
            .string(Some("t"))
    };
    let visible = |b: &mut Broker| {
        let get = Data::default().string(Some("t")).string(None);
        am_call(b, &c, system::accounts::ACCOUNTS_GET, &[], &get.0).0
    };
    // The app itself: offered nothing, its pick refused, ada stays hidden.
    let (n, _) = am_call(
        &mut b,
        &c,
        system::accounts::ACCOUNTS_CHOOSABLE,
        &[],
        &choosable.0,
    );
    assert_eq!(n, 0);
    let (ok, _) = am_call(
        &mut b,
        &c,
        system::accounts::ACCOUNT_CHOSEN,
        &[],
        &chosen().0,
    );
    assert_eq!(ok, 0);
    assert_eq!(visible(&mut b), 0);
    // The system, for the app: ada offered, the pick makes it visible.
    let (n, _) = am_call(
        &mut b,
        &sys,
        system::accounts::ACCOUNTS_CHOOSABLE,
        &[],
        &choosable.0,
    );
    assert_eq!(n, 1);
    let (ok, _) = am_call(
        &mut b,
        &sys,
        system::accounts::ACCOUNT_CHOSEN,
        &[],
        &chosen().0,
    );
    assert_eq!(ok, 1);
    assert_eq!(visible(&mut b), 1);
    // An unknown package gets nothing.
    let other = Data::default().string(Some("com.x"));
    let (n, _) = am_call(
        &mut b,
        &sys,
        system::accounts::ACCOUNTS_CHOOSABLE,
        &[],
        &other.0,
    );
    assert_eq!(n, 0);
}

/// Another app's `getAuthToken` for an authenticator without `customTokens` gets the cached
/// token only after the user let it have that token type (the system records the grant).
#[test]
fn auth_tokens_need_the_users_grant() {
    use system::index::{Authenticator, Index, Kind};
    let mut b = broker();
    let authenticator = system::index::Component {
        authenticator: Some(Authenticator {
            account_type: "t".into(),
            label: 0,
            icon: 0,
            small_icon: 0,
            preferences: 0,
            custom_tokens: false,
        }),
        ..exported(Kind::Service, "com.p.Auth")
    };
    let p = Index {
        components: vec![authenticator],
        ..Index::default()
    };
    b.am.install(vec![
        ("com.p", 10_001, p),
        ("com.c", 10_002, Index::default()),
    ]);
    b.add_account_with_token(("t", "ada"), ("scope", "tok"), "com.c");
    let c = app(&mut b, 10_002, "com.c");
    let sys = app(&mut b, 1000, "android");
    let get_token = |b: &mut Broker, token_type: &str| {
        let session = Data::default()
            .int(1)
            .string(Some("t"))
            .string(Some("ada"))
            .string(Some(token_type))
            .int(0)
            .int(0);
        am_call(b, &c, system::accounts::ACCOUNT_SESSION, &[], &session.0).0
    };
    let grant = |token_type: &str, commit: i32| {
        Data::default()
            .string(Some("com.c"))
            .string(Some("ada"))
            .string(Some("t"))
            .string(Some(token_type))
            .int(commit)
    };
    assert_eq!(get_token(&mut b, "scope"), 2, "RESULT_GRANT");
    // The authenticator's own package never needs one.
    let p = app(&mut b, 10_001, "com.p");
    let own = Data::default()
        .int(1)
        .string(Some("t"))
        .string(Some("ada"))
        .string(Some("scope"))
        .int(0)
        .int(0);
    let (status, _) = am_call(&mut b, &p, system::accounts::ACCOUNT_SESSION, &[], &own.0);
    assert_eq!(status, 1, "RESULT_CACHED");
    // The app can't grant itself; a check changes nothing.
    let mine = grant("scope", 1);
    assert_eq!(
        am_call(&mut b, &c, system::accounts::ACCOUNT_GRANT, &[], &mine.0).0,
        0
    );
    let check = grant("scope", 0);
    assert_eq!(
        am_call(&mut b, &sys, system::accounts::ACCOUNT_GRANT, &[], &check.0).0,
        1
    );
    assert_eq!(get_token(&mut b, "scope"), 2);
    assert_eq!(
        am_call(&mut b, &sys, system::accounts::ACCOUNT_GRANT, &[], &mine.0).0,
        1
    );
    assert_eq!(get_token(&mut b, "scope"), 1, "RESULT_CACHED");
    // Per token type.
    assert_eq!(get_token(&mut b, "other"), 2);
}

/// A malicious app targeting API 25 with `GET_ACCOUNTS`, which the default "Allow privately"
/// grants without asking: stand-in data is no accounts, never the user's.
#[test]
fn a_private_get_accounts_lists_no_accounts() {
    let mut b = broker();
    let legacy = system::index::Index {
        target_sdk: 25,
        uses: vec!["android.permission.GET_ACCOUNTS".into()],
        ..system::index::Index::default()
    };
    b.am.install(vec![("com.c", 10_002, legacy)]);
    b.add_account("t", "ada");
    let c = app(&mut b, 10_002, "com.c");
    let get = Data::default().string(None).string(None);
    assert_eq!(
        am_call(&mut b, &c, system::accounts::ACCOUNTS_GET, &[], &get.0).0,
        0
    );
}

/// A client holding an exact URI grant re-grants it to itself with the prefix flag, which
/// would open everything below the URI; and asks below a prefix grant with `..`.
#[test]
fn a_grant_never_widens() {
    use system::index::{ENABLED, GRANT_URIS, Kind};
    let provider = system::index::Component {
        flags: ENABLED | GRANT_URIS,
        authorities: vec!["com.p.notes".into()],
        ..exported(Kind::Provider, "com.p.Notes")
    };
    let (mut b, host, client) = host_and_client(provider);
    let grant = |to: &str, uri: &str, mode: i32| {
        Data::default()
            .string(Some(to))
            .string(Some(uri))
            .int(mode)
            .0
    };
    let may_read = |b: &mut Broker, uri: &str| {
        let check = Data::default().int(10_002).string(Some(uri)).int(0);
        am_call(b, &host, am::CHECK_PROVIDER, &[], &check.0).0 == 0
    };
    let (read, prefix) = (1, 0x80);
    let note = "content://com.p.notes/n/1";
    assert_eq!(
        am_call(
            &mut b,
            &host,
            am::GRANT_URI,
            &[],
            &grant("com.c", note, read)
        )
        .0,
        0
    );
    let widen = grant("com.c", note, read | prefix);
    assert_ne!(am_call(&mut b, &client, am::GRANT_URI, &[], &widen).0, 0);
    assert!(may_read(&mut b, note));
    assert!(!may_read(&mut b, "content://com.p.notes/n/1/2"));
    // The provider's own prefix grant covers what is below, by whole segments.
    let dir = "content://com.p.notes/n/2";
    assert_eq!(
        am_call(
            &mut b,
            &host,
            am::GRANT_URI,
            &[],
            &grant("com.c", dir, read | prefix)
        )
        .0,
        0
    );
    assert!(may_read(&mut b, "content://com.p.notes/n/2/a"));
    assert!(!may_read(&mut b, "content://com.p.notes/n/20"));
    assert!(!may_read(&mut b, "content://com.p.notes/n/2/../1x"));
}

// `AlarmManager` types.
const RTC: i32 = 1;
const ELAPSED: i32 = 3;

/// `app` sets an alarm of `kind` at `trigger` (repeating every `interval` ms) for the record
/// it holds as `token`; `clock`: an alarm clock, with its show intent's handle: the status.
fn set_alarm(
    b: &mut Broker,
    app: &App,
    token: u32,
    (kind, trigger, interval): (i32, i64, i64),
    clock: Option<Option<u32>>,
) -> i32 {
    let mut objects = vec![handle(token)];
    let mut d = Data::default()
        .int(0)
        .int(kind)
        .long(trigger)
        .long(interval);
    d = match clock {
        None => d.int(0),
        Some(None) => d.int(1).int(-1),
        Some(Some(show)) => {
            objects.push(handle(show));
            d.int(1).int(1)
        }
    };
    am_call(b, app, system::am::ALARM_SET, &objects, &d.0).0
}

/// `app`'s process reports its window `shown` or hidden (`VISIBILITY`).
fn visibility(b: &mut Broker, app: &App, shown: bool) {
    let h = Header {
        kind: protocol::TRANSACT,
        code: system::am::VISIBILITY,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    pump(b, app, h, &[], &Data::default().int(i32::from(shown)).0);
}

fn cancel_alarm(b: &mut Broker, app: &App, token: u32) -> i32 {
    am_call(
        b,
        app,
        system::am::ALARM_CANCEL,
        &[handle(token)],
        &Data::default().int(0).0,
    )
    .0
}

#[test]
fn alarms_outlive_their_setter_and_cancel_by_record() {
    let mut b = broker();
    let first = app(&mut b, 10_001, "com.c");
    let (_, token) = register(&mut b, &first, "A", 0, b"x");
    let later = (ELAPSED, i64::MAX / 2, 0);
    assert_eq!(set_alarm(&mut b, &first, token, later, None), 0);
    // Set again: one alarm, replaced.
    assert_eq!(set_alarm(&mut b, &first, token, later, None), 0);
    b.close(first.conn);
    // The alarm holds the record, and the broker stays for it.
    assert_eq!(b.stats().nodes, 1);
    assert!(!b.idle());
    // A later process finds the same record and cancels the alarm; another app can't.
    let next = app(&mut b, 10_001, "com.c");
    let (status, again) = register(&mut b, &next, "A", NO_CREATE, b"");
    assert_eq!(status, 0);
    let other = app(&mut b, 10_002, "com.o");
    let to_other = share(&mut b, &other, 5, "svc", &next, "com.o");
    pump(
        &mut b,
        &next,
        call(to_other, 1, 1, 0),
        &[handle(again)],
        &[],
    );
    let (_, objects, _) = take(&other);
    assert_eq!(cancel_alarm(&mut b, &other, objects[0].value as u32), 0);
    b.close(other.conn);
    b.close(next.conn);
    assert_eq!(b.stats().nodes, 1, "the alarm still holds the record");
    let last = app(&mut b, 10_001, "com.c");
    let (_, again) = register(&mut b, &last, "A", NO_CREATE, b"");
    assert_eq!(cancel_alarm(&mut b, &last, again), 0);
    b.close(last.conn);
    assert_eq!(b.stats().nodes, 0);
    assert!(b.idle());
}

#[test]
fn due_alarms_send_their_record_to_the_creators_process() {
    let mut b = broker();
    b.am.install(vec![("com.c", 10_001, system::index::Index::default())]);
    let creator = app(&mut b, 10_001, "com.c");
    attach(&mut b, &creator, 77);
    // In use: App Standby lets every alarm go off (an app never used gets none).
    visibility(&mut b, &creator, true);
    let (_, once) = register(&mut b, &creator, "A", 0, b"");
    let (_, every) = register(&mut b, &creator, "B", 0, b"");
    assert_eq!(set_alarm(&mut b, &creator, once, (ELAPSED, 0, 0), None), 0);
    assert_eq!(set_alarm(&mut b, &creator, every, (RTC, 0, 1), None), 0);
    b.alarms_due();
    let int = |d: &[u8], at: usize| i32::from_le_bytes(d[at..at + 4].try_into().unwrap());
    for missed in [false, true] {
        let (h, _, data) = take(&creator);
        assert_eq!((h.kind, h.code, h.aux), (protocol::TRANSACTION, 8, 77));
        // SCHEDULE_SEND_PENDING: the broadcast kind first.
        assert_eq!(int(&data, 0), 2);
        // A fill-in last: EXTRA_ALARM_COUNT (VAL_INTEGER), 1 on time, more for the
        // repeating alarm's periods missed since 1970.
        let end = data.len();
        assert_eq!(int(&data, end - 8), 1);
        assert_eq!(int(&data, end - 4) > 1, missed);
    }
    assert!(try_take(&creator).is_none());
    // The repeating one is set again, a minute on at least: nothing more is due.
    b.alarms_due();
    assert!(try_take(&creator).is_none());
    // Canceling the record drops its alarm.
    let cancel = Data::default().int(0);
    am_call(
        &mut b,
        &creator,
        am::PENDING_CANCEL,
        &[handle(every)],
        &cancel.0,
    );
    b.close(creator.conn);
    assert_eq!(b.stats().nodes, 0);
    assert!(b.idle());
}

#[test]
fn the_next_alarm_clock_is_the_earliest_of_any_app() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let c = app(&mut b, 10_002, "com.c");
    let (_, alarm) = register(&mut b, &a, "A", 0, b"");
    let (_, show) = register(&mut b, &a, "S", 0, b"");
    let next = |b: &mut Broker| {
        let h = Header {
            kind: protocol::TRANSACT,
            code: system::am::NEXT_ALARM_CLOCK,
            txn: 3,
            ..Header::default()
        };
        pump(b, &c, h, &[], &[]);
        let (_, objects, data) = take(&c);
        (data, objects.len())
    };
    assert_eq!(next(&mut b), (0i32.to_le_bytes().to_vec(), 0));
    let at = 4_102_444_800_000; // 2100
    let clock = (RTC, at, 0);
    assert_eq!(set_alarm(&mut b, &a, alarm, clock, Some(Some(show))), 0);
    let (data, objects) = next(&mut b);
    let want = Data::default().int(1).long(at).int(0);
    assert_eq!((data, objects), (want.0, 1));
    assert_eq!(cancel_alarm(&mut b, &a, alarm), 0);
    assert_eq!(next(&mut b).1, 0);
}

#[test]
fn only_the_system_says_the_session_started() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    assert_eq!(
        am_call(&mut b, &a, system::am::BOOT_COMPLETED, &[], &[]).0,
        -2
    );
    let system = app(&mut b, 1000, "android");
    assert_eq!(
        am_call(&mut b, &system, system::am::BOOT_COMPLETED, &[], &[]).0,
        0
    );
}

#[test]
fn a_restricted_app_is_not_started_for_its_alarm_until_it_is_used() {
    // com.c's background activity is restricted (the hub's switch).
    let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../..")
        .canonicalize()
        .unwrap()
        .join("target/bt")
        .join(format!("{}-restricted", std::process::id()));
    let permissions = root.join("data/system/permissions.toml");
    std::fs::create_dir_all(permissions.parent().unwrap()).unwrap();
    std::fs::write(
        &permissions,
        "[app.\"com.c\"]\nbackground = \"restricted\"\n",
    )
    .unwrap();
    // `true` stands in for droiduin: a start the broker makes leaves a deadline.
    let mut b = Broker::new(
        epoll::create(epoll::CreateFlags::CLOEXEC).unwrap(),
        Some(prefix::Prefix { root: root.clone() }),
        Some("true".into()),
    );
    let creator = app(&mut b, 10_001, "com.c");
    let (_, token) = register(&mut b, &creator, "A", 0, b"");
    assert_eq!(set_alarm(&mut b, &creator, token, (ELAPSED, 0, 0), None), 0);
    b.alarms_due();
    assert!(b.deadline().is_none(), "nothing started");
    // Its broadcast PendingIntent, sent, doesn't start it either (the send succeeds).
    let send = Data::default()
        .int(0)
        .int(0)
        .string(None)
        .int(-1)
        .int(0)
        .int(0)
        .int(0)
        .int(0);
    let sent = am_call(
        &mut b,
        &creator,
        am::PENDING_SEND,
        &[handle(token)],
        &send.0,
    );
    assert_eq!(sent.0, 0);
    assert!(b.deadline().is_none(), "nothing started");
    // Opened, its alarm goes off: its process starts for it.
    visibility(&mut b, &creator, true);
    b.alarms_due();
    assert!(b.deadline().is_some(), "started for the alarm");
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_force_stop_drops_the_packages_alarms_and_records() {
    let mut b = broker();
    let a = app(&mut b, 10_001, "com.a");
    let (_, token) = register(&mut b, &a, "A", 0, b"");
    assert_eq!(
        set_alarm(&mut b, &a, token, (ELAPSED, i64::MAX / 2, 0), None),
        0
    );
    let stop = Data::default().string(Some("com.a"));
    assert_eq!(
        am_call(&mut b, &a, system::am::FORCE_STOP, &[], &stop.0).0,
        -2
    );
    b.close(a.conn);
    assert!(!b.idle(), "the alarm keeps the broker");
    let system = app(&mut b, 1000, "android");
    assert_eq!(
        am_call(&mut b, &system, system::am::FORCE_STOP, &[], &stop.0).0,
        0
    );
    b.close(system.conn);
    assert_eq!(b.stats().nodes, 0);
    assert!(b.idle());
}

/// A test prefix under target/bt named `name` with `apps` installed (name, uid, index; microG's
/// names as the hub installs them, system packages) and `permissions` as its
/// permissions.toml, and a broker for it that starts apps with `true` (a start leaves a
/// deadline).
fn prefix_broker(
    name: &str,
    apps: Vec<(&str, u32, system::index::Index)>,
    permissions: &str,
) -> (std::path::PathBuf, Broker) {
    let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../..")
        .canonicalize()
        .unwrap()
        .join("target/bt")
        .join(format!("{}-{name}", std::process::id()));
    let _ = std::fs::remove_dir_all(&root);
    let prefix = prefix::Prefix { root: root.clone() };
    let mut list = Vec::new();
    for (name, uid, index) in apps {
        let dir = prefix.app_dir(name);
        std::fs::create_dir_all(&dir).unwrap();
        index.write(&dir).unwrap();
        list.push(prefix::packages::Package {
            name: name.into(),
            version_code: 1,
            version_name: "1".into(),
            label: name.into(),
            apk: String::new(),
            install_time_ms: 1,
            installer: prefix::microg::is_reserved(name).then(|| prefix::microg::INSTALLER.into()),
            uid: Some(uid),
        });
    }
    std::fs::create_dir_all(root.join("data/system")).unwrap();
    std::fs::write(prefix.packages_list(), prefix::packages::format(&list)).unwrap();
    std::fs::write(root.join("data/system/permissions.toml"), permissions).unwrap();
    let b = Broker::new(
        epoll::create(epoll::CreateFlags::CLOEXEC).unwrap(),
        Some(prefix),
        Some("true".into()),
    );
    (root, b)
}

/// App `package` with a manifest receiver for `actions`, holding RECEIVE_BOOT_COMPLETED.
fn boot_receiver(package: &str, actions: &[&str]) -> system::index::Index {
    use system::index::{Component, ENABLED, EXPORTED, Index, Kind};
    let filter = system::intent::Filter {
        actions: actions.iter().map(|a| a.to_string()).collect(),
        ..system::intent::Filter::default()
    };
    Index {
        uses: vec!["android.permission.RECEIVE_BOOT_COMPLETED".into()],
        components: vec![Component {
            kind: Kind::Receiver,
            name: "Boot".into(),
            flags: ENABLED | EXPORTED,
            permission: None,
            process: package.into(),
            filters: vec![filter],
            authorities: Vec::new(),
            read_permission: None,
            write_permission: None,
            authenticator: None,
        }],
        ..Index::default()
    }
}

#[test]
fn boot_completed_starts_one_app_at_a_time_and_none_stopped_or_restricted() {
    let boot = ["android.intent.action.BOOT_COMPLETED"];
    let (root, mut b) = prefix_broker(
        "boot",
        vec![
            ("com.never", 10_001, boot_receiver("com.never", &boot)),
            (
                "com.restricted",
                10_002,
                boot_receiver("com.restricted", &boot),
            ),
            ("com.used", 10_003, boot_receiver("com.used", &boot)),
            ("com.used2", 10_004, boot_receiver("com.used2", &boot)),
        ],
        "[app.\"com.restricted\"]\nbackground = \"restricted\"\n",
    );
    // Launched once: a recorded use. com.never was installed and never launched: stopped.
    std::fs::write(
        root.join("data/system/app_usage"),
        "com.restricted\t1\ncom.used\t1\ncom.used2\t1\n",
    )
    .unwrap();
    let system = app(&mut b, 1000, "android");
    assert_eq!(
        am_call(&mut b, &system, system::am::BOOT_COMPLETED, &[], &[]).0,
        0
    );
    // Ordered: the first app that may start, alone; the stopped and the restricted one never.
    assert_eq!(b.am.starting(), ["com.used"]);
    // Its receiver done (here: its start timed out), the next one starts.
    let later = std::time::Instant::now() + std::time::Duration::from_secs(3600);
    b.expire(later);
    assert_eq!(b.am.starting(), ["com.used2"]);
    b.expire(later + std::time::Duration::from_secs(3600));
    assert!(b.am.starting().is_empty());
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_restricted_default_leaves_out_exempt_and_allowed_apps() {
    let boot = ["android.intent.action.BOOT_COMPLETED"];
    let gms = prefix::microg::PACKAGES[0];
    let (root, mut b) = prefix_broker(
        "default-restricted",
        vec![
            (gms, 10_001, boot_receiver(gms, &boot)),
            ("com.allowed", 10_002, boot_receiver("com.allowed", &boot)),
            // No entry in permissions.toml.
            ("com.plain", 10_003, boot_receiver("com.plain", &boot)),
        ],
        "[default]\nversion = \"3\"\nbackground = \"restricted\"\n\
         [app.\"com.allowed\"]\nbackground = \"allowed\"\n",
    );
    std::fs::write(
        root.join("data/system/app_usage"),
        "com.allowed\t1\ncom.plain\t1\n",
    )
    .unwrap();
    let system = app(&mut b, 1000, "android");
    am_call(&mut b, &system, system::am::BOOT_COMPLETED, &[], &[]);
    let mut started = Vec::new();
    let mut later = std::time::Instant::now();
    while !b.am.starting().is_empty() {
        started.extend(b.am.starting().iter().map(|p| p.to_string()));
        later += std::time::Duration::from_secs(3600);
        b.expire(later);
    }
    started.sort();
    assert_eq!(started, ["com.allowed", gms]);
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_launch_or_an_explicit_broadcast_clears_the_stopped_state() {
    let (root, mut b) = prefix_broker(
        "unstop",
        vec![(
            "com.never",
            10_001,
            boot_receiver(
                "com.never",
                &["android.intent.action.BOOT_COMPLETED", "com.x.PING"],
            ),
        )],
        "",
    );
    let prefix = prefix::Prefix { root: root.clone() };
    assert!(prefix::stopped::is(&prefix, "com.never"));
    // An implicit broadcast from another app doesn't reach it; an explicit one (its package
    // set) starts it, and it is no longer stopped.
    let sender = app(&mut b, 10_002, "com.s");
    let ping = |b: &mut Broker, package: Option<&str>| {
        let d = Data::default()
            .string(None)
            .int(0)
            .string(None)
            .int(-1)
            .int(0)
            .string(None)
            .string(Some("com.x.PING"))
            .string(None)
            .string(None)
            .string(package)
            .string(None)
            .string(None)
            .int(0)
            .int(0)
            .int(-1);
        let h = Header {
            kind: protocol::TRANSACT,
            code: am::BROADCAST,
            txn: 9,
            ..Header::default()
        };
        pump(b, &sender, h, &[], &d.0);
        let (_, _, data) = take(&sender);
        // Status, then how many receivers it goes to.
        i32::from_le_bytes(data[4..8].try_into().unwrap())
    };
    assert_eq!(ping(&mut b, None), 0);
    assert!(b.am.starting().is_empty());
    assert!(prefix::stopped::is(&prefix, "com.never"));
    assert_eq!(ping(&mut b, Some("com.never")), 1);
    assert_eq!(b.am.starting(), ["com.never"]);
    assert!(!prefix::stopped::is(&prefix, "com.never"));
    // Force stopped, then shown (the user launched it): no longer stopped.
    prefix::stopped::set(&prefix, "com.never", true).unwrap();
    let launched = app(&mut b, 10_001, "com.never");
    visibility(&mut b, &launched, true);
    assert!(!prefix::stopped::is(&prefix, "com.never"));
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn alarms_outlive_a_broker_restart_until_the_session_starts() {
    let (root, mut b) = prefix_broker("restart", Vec::new(), "");
    let prefix = prefix::Prefix { root: root.clone() };
    let a = app(&mut b, 10_001, "com.c");
    let (_, plain) = register(&mut b, &a, "A", 0, b"x");
    let (_, clock) = register(&mut b, &a, "C", 0, b"");
    let (_, show) = register(&mut b, &a, "S", 0, b"");
    let far = (ELAPSED, i64::MAX / 2, 0);
    assert_eq!(set_alarm(&mut b, &a, plain, far, None), 0);
    let at = 4_102_444_800_000; // 2100
    assert_eq!(
        set_alarm(&mut b, &a, clock, (RTC, at, 0), Some(Some(show))),
        0
    );
    // The broker ends (SIGTERM: no goodbye); the next one has them, records and all.
    drop(a);
    drop(b);
    let new = || {
        Broker::new(
            epoll::create(epoll::CreateFlags::CLOEXEC).unwrap(),
            Some(prefix.clone()),
            None,
        )
    };
    let mut b = new();
    assert!(!b.idle(), "the alarms keep the new broker");
    assert_eq!(b.stats().nodes, 3);
    let c = app(&mut b, 10_002, "com.other");
    let h = Header {
        kind: protocol::TRANSACT,
        code: system::am::NEXT_ALARM_CLOCK,
        txn: 3,
        ..Header::default()
    };
    pump(&mut b, &c, h, &[], &[]);
    let (_, objects, data) = take(&c);
    let want = Data::default().int(1).long(at).int(0);
    assert_eq!((data, objects.len()), (want.0, 1));
    b.close(c.conn);
    // The app finds its record again and cancels the alarm with it.
    let a = app(&mut b, 10_001, "com.c");
    let (status, again) = register(&mut b, &a, "A", NO_CREATE, b"");
    assert_eq!(status, 0);
    assert_eq!(cancel_alarm(&mut b, &a, again), 0);
    b.close(a.conn);
    assert_eq!(b.stats().nodes, 2, "the alarm clock's records");
    // A broker started again still has the alarm clock; the session's start ends it.
    drop(b);
    let mut b = new();
    assert_eq!(b.stats().nodes, 2);
    let system = app(&mut b, 1000, "android");
    assert_eq!(
        am_call(&mut b, &system, system::am::BOOT_COMPLETED, &[], &[]).0,
        0
    );
    b.close(system.conn);
    assert_eq!(b.stats().nodes, 0);
    assert!(b.idle());
    drop(b);
    assert!(new().idle(), "nothing kept after the session started");
    let _ = std::fs::remove_dir_all(&root);
}

/// Whether memory is plenty for caching (`am::cached`: 2 GiB available).
fn memory_for_caching() -> bool {
    let info = std::fs::read_to_string("/proc/meminfo").unwrap_or_default();
    info.lines()
        .find_map(|l| {
            l.strip_prefix("MemAvailable:")?
                .trim()
                .strip_suffix("kB")?
                .trim()
                .parse::<u64>()
                .ok()
        })
        .is_some_and(|kb| kb >= 2 * 1024 * 1024)
}

#[test]
fn idle_processes_stay_cached_and_the_oldest_go() {
    if !memory_for_caching() {
        return;
    }
    // Caching is on in the prefix's settings (the hub's switch).
    let root = std::path::Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../..")
        .canonicalize()
        .unwrap()
        .join("target/bt")
        .join(format!("{}-cache", std::process::id()));
    let settings = root.join("data/system/settings.toml");
    std::fs::create_dir_all(settings.parent().unwrap()).unwrap();
    std::fs::write(&settings, "[droiduin]\nbackground_caching = \"on\"\n").unwrap();
    let mut b = Broker::new(
        epoll::create(epoll::CreateFlags::CLOEXEC).unwrap(),
        Some(prefix::Prefix { root: root.clone() }),
        None,
    );
    let detach_as = |b: &mut Broker, app: &App, mode: i32| {
        am_call(b, app, am::DETACH, &[], &Data::default().int(mode).0).0
    };
    let apps: Vec<App> = (0..5)
        .map(|i| {
            let a = app(&mut b, 10_001 + i, &format!("com.a{i}"));
            attach(&mut b, &a, 70 + u64::from(i));
            a
        })
        .collect();
    // Four are cached (DETACH answers 2); the fifth evicts the oldest (SCHEDULE_EXIT).
    for a in &apps[..4] {
        assert_eq!(detach_as(&mut b, a, 1), 2);
    }
    assert!(try_take(&apps[0]).is_none());
    assert_eq!(detach_as(&mut b, &apps[4], 1), 2);
    let (h, ..) = take(&apps[0]);
    assert_eq!((h.code, h.aux), (11, 70), "SCHEDULE_EXIT");
    // Evicted, it asks to exit and may.
    assert_eq!(detach_as(&mut b, &apps[0], 2), 1);
    // Busy again, a cached one leaves the cache; idle again, it is the newest.
    assert_eq!(detach_as(&mut b, &apps[1], 0), 0);
    assert_eq!(detach_as(&mut b, &apps[1], 1), 2);
    let a5 = app(&mut b, 10_010, "com.a5");
    attach(&mut b, &a5, 80);
    assert_eq!(detach_as(&mut b, &a5, 1), 2);
    assert_eq!(take(&apps[2]).0.code, 11, "the oldest now");
    assert!(try_take(&apps[1]).is_none());
    // Off (the default), a process that asks to exit may.
    std::fs::remove_file(&settings).unwrap();
    assert_eq!(detach_as(&mut b, &apps[3], 0), 0);
    assert_eq!(detach_as(&mut b, &apps[3], 1), 1);
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_bound_service_is_not_restarted_for_a_client_that_goes_too() {
    let mut index = boot_receiver("com.p", &["com.x.PING"]);
    index
        .components
        .push(exported(system::index::Kind::Service, "com.p.Echo"));
    let c = system::index::Index {
        queries: vec!["com.p".into()],
        ..system::index::Index::default()
    };
    let (root, mut b) = prefix_broker(
        "exits",
        vec![("com.p", 10_001, index), ("com.c", 10_002, c)],
        "",
    );
    let client = app(&mut b, 10_002, "com.c");
    let host = app(&mut b, 10_001, "com.p");
    attach(&mut b, &host, 1);
    bind_echo(&mut b, &host, &client, 2, None);
    // The service's process goes first, its client right after.
    b.close(host.conn);
    assert_eq!(take(&client).0.code, 2, "DISCONNECTED");
    assert!(b.deadline().is_some(), "a restart is due");
    b.close(client.conn);
    assert!(b.deadline().is_none(), "nobody needs it any more");
    b.expire(std::time::Instant::now() + std::time::Duration::from_secs(3600));
    assert!(b.am.starting().is_empty());
    let _ = std::fs::remove_dir_all(&root);
}

#[test]
fn a_process_that_crashes_twice_quickly_is_not_restarted_until_started_on_request() {
    let mut index = boot_receiver("com.p", &["com.x.PING"]);
    index
        .components
        .push(exported(system::index::Kind::Service, "com.p.Echo"));
    let c = system::index::Index {
        queries: vec!["com.p".into()],
        ..system::index::Index::default()
    };
    let (root, mut b) = prefix_broker(
        "crashes",
        vec![("com.p", 10_001, index), ("com.c", 10_002, c)],
        "",
    );
    let client = app(&mut b, 10_002, "com.c");
    let crash = |b: &mut Broker, host: App| {
        let crashed = Header {
            kind: protocol::TRANSACT,
            code: system::am::APP_CRASHED,
            flags: protocol::FLAG_ONEWAY,
            ..Header::default()
        };
        pump(b, &host, crashed, &[], &[]);
        b.close(host.conn);
    };
    // Bound, then crashed once: disconnected, and the binding restarts its process a second
    // later.
    let host = app(&mut b, 10_001, "com.p");
    attach(&mut b, &host, 1);
    bind_echo(&mut b, &host, &client, 2, None);
    crash(&mut b, host);
    assert_eq!(take(&client).0.code, 2, "DISCONNECTED");
    assert!(b.am.starting().is_empty());
    b.expire(b.deadline().expect("a restart is due"));
    assert_eq!(b.am.starting(), ["com.p"]);
    // Its new process attaches: the queued bind comes before the reply.
    let host = app(&mut b, 10_001, "com.p");
    let attaching = Header {
        kind: protocol::TRANSACT,
        code: am::ATTACH,
        txn: 9,
        ..Header::default()
    };
    let attach_data = Data::default().int(0).string(None);
    pump(&mut b, &host, attaching, &[binder(1)], &attach_data.0);
    let (h, _, schedule) = take(&host);
    assert_eq!(h.code, 3, "SCHEDULE_BIND_SERVICE");
    assert_eq!(take(&host).0.kind, protocol::REPLIED);
    let publish = Header {
        kind: protocol::TRANSACT,
        code: am::PUBLISH_SERVICE,
        flags: protocol::FLAG_ONEWAY,
        ..Header::default()
    };
    let mut d = schedule[..8].to_vec();
    d.extend_from_slice(&Data::default().int(0).0);
    pump(&mut b, &host, publish, &[binder(102)], &d);
    assert_eq!(take(&client).0.code, 1, "CONNECTED");
    // Crashed again at once: a bad process. The binding dies, nothing restarts it, and a
    // broadcast to its receiver does not start it.
    crash(&mut b, host);
    let codes: Vec<u32> = std::iter::from_fn(|| try_take(&client))
        .filter(|(h, ..)| h.kind == protocol::TRANSACTION)
        .map(|(h, ..)| h.code)
        .collect();
    assert_eq!(codes, [2, 3], "DISCONNECTED, BINDING_DIED");
    assert!(b.am.starting().is_empty());
    let ping = |b: &mut Broker| {
        let d = Data::default()
            .string(None)
            .int(0)
            .string(None)
            .int(-1)
            .int(0)
            .string(None)
            .string(Some("com.x.PING"))
            .string(None)
            .string(None)
            .string(Some("com.p"))
            .string(None)
            .string(None)
            .int(0)
            .int(0)
            .int(-1);
        let h = Header {
            kind: protocol::TRANSACT,
            code: am::BROADCAST,
            txn: 9,
            ..Header::default()
        };
        pump(b, &client, h, &[], &d.0);
        take(&client);
    };
    ping(&mut b);
    assert!(b.am.starting().is_empty());
    // A start the client asks for makes it good again: once it is gone (a death it didn't
    // announce, no crash), a broadcast starts it.
    assert_eq!(unbind(&mut b, &client, 2), 1);
    let data = Data::default()
        .int(0)
        .int(1)
        .string(None)
        .string(None)
        .string(None)
        .string(None)
        .string(None)
        .string(Some("com.p"))
        .string(Some("com.p.Echo"))
        .int(0)
        .int(0)
        .int(-1);
    assert_eq!(
        am_call(&mut b, &client, am::BIND_SERVICE, &[binder(3)], &data.0).0,
        0
    );
    assert_eq!(b.am.starting(), ["com.p"]);
    let host = app(&mut b, 10_001, "com.p");
    pump(&mut b, &host, attaching, &[binder(1)], &attach_data.0);
    b.close(host.conn);
    ping(&mut b);
    assert_eq!(b.am.starting(), ["com.p"]);
    let _ = std::fs::remove_dir_all(&root);
}

/// An app passing location on (a location provider checking its clients' app op): with Allow
/// (the user's own location) it may pass it only to Allow clients; with Allow privately
/// (stand-in data) to Allow privately ones too; never to one without the permission.
#[test]
fn an_app_with_real_data_passes_none_to_an_app_with_stand_in_data() {
    const FINE: &str = "android.permission.ACCESS_FINE_LOCATION";
    let uses = || system::index::Index {
        uses: vec![FINE.into()],
        ..system::index::Index::default()
    };
    let answers = |provider: &str| {
        format!(
            "[app.\"com.p\"]\nlocation = \"{provider}\"\n[app.\"com.allow\"]\nlocation = \"allow\"\n\
             [app.\"com.private\"]\nlocation = \"private\"\n[app.\"com.deny\"]\nlocation = \"deny\"\n"
        )
    };
    let (root, mut b) = prefix_broker(
        "pass",
        vec![
            ("com.p", 10_001, uses()),
            ("com.allow", 10_002, uses()),
            ("com.private", 10_003, uses()),
            ("com.deny", 10_004, uses()),
        ],
        &answers("allow"),
    );
    let provider = app(&mut b, 10_001, "com.p");
    let check = |b: &mut Broker, uid| {
        let data = Data::default().string(Some(FINE)).int(uid);
        am_call(b, &provider, system::am::CHECK_OP, &[], &data.0).0
    };
    assert_eq!(check(&mut b, 10_002), 0);
    assert_eq!(check(&mut b, 10_003), -1);
    assert_eq!(check(&mut b, 10_004), -1);
    std::fs::write(
        root.join("data/system/permissions.toml"),
        answers("private"),
    )
    .unwrap();
    assert_eq!(check(&mut b, 10_002), 0);
    assert_eq!(check(&mut b, 10_003), 0);
    assert_eq!(check(&mut b, 10_004), -1);
    let _ = std::fs::remove_dir_all(&root);
}

/// com.p's activities `names` (exported or not), each with a default filter for `com.x.GO`;
/// com.c (uid 10_002, targeting `client_sdk`) and com.q, which shares com.p's uid. The host
/// process is attached; returns the broker, the host, com.c and com.q.
fn go_activities(names: &[(&str, bool)], client_sdk: u32) -> (Broker, App, App, App) {
    use system::index::{ENABLED, EXPORTED, Index, Kind};
    use system::intent::Filter;
    let mut b = broker();
    let components = names
        .iter()
        .map(|&(name, open)| system::index::Component {
            flags: if open { ENABLED | EXPORTED } else { ENABLED },
            filters: vec![Filter {
                actions: vec!["com.x.GO".into()],
                categories: vec!["android.intent.category.DEFAULT".into()],
                ..Filter::default()
            }],
            ..exported(Kind::Activity, name)
        })
        .collect();
    let p = Index {
        components,
        ..Index::default()
    };
    let c = Index {
        target_sdk: client_sdk,
        queries: vec!["com.p".into()],
        ..Index::default()
    };
    b.am.install(vec![
        ("com.p", 10_001, p),
        ("com.c", 10_002, c),
        ("com.q", 10_001, Index::default()),
    ]);
    let host = app(&mut b, 10_001, "com.p");
    attach(&mut b, &host, 1);
    let client = app(&mut b, 10_002, "com.c");
    let same_uid = app(&mut b, 10_001, "com.q");
    for a in [&client, &same_uid] {
        let shown = Header {
            kind: protocol::TRANSACT,
            code: system::am::VISIBILITY,
            flags: protocol::FLAG_ONEWAY,
            ..Header::default()
        };
        pump(&mut b, a, shown, &[], &Data::default().int(1).0);
    }
    (b, host, client, same_uid)
}

/// `from` starts `com.x.GO` (implicit), or com.p's `class` when given: the status, and the
/// class com.p's process is asked to start, if any.
fn start_go(b: &mut Broker, from: &App, host: &App, class: Option<&str>) -> (i32, Option<String>) {
    let mut summary = Data::default().string(Some("com.x.GO"));
    for s in [None, None, None, class.map(|_| "com.p"), class] {
        summary = summary.string(s);
    }
    let summary = summary.int(0).int(0).int(-1).int(0);
    let mut data = Data::default().int(-1).int(0).string(None).0;
    data.extend_from_slice(&summary.0);
    let status = am_call(b, from, am::START_ACTIVITY, &[], &data).0;
    let started = try_take(host).map(|(h, _, data)| {
        assert_eq!(h.code, 7, "SCHEDULE_ACTIVITY");
        let (_, at) = read_string(&data, 8);
        read_string(&data, at).0
    });
    (status, started)
}

/// An implicit start passes over another app's unexported activity to the next match the
/// caller may start, as Android's resolver offers only those.
#[test]
fn an_implicit_start_skips_another_apps_unexported_activity() {
    let (mut b, host, client, _) =
        go_activities(&[("com.p.Hidden", false), ("com.p.Show", true)], 30);
    let (status, started) = start_go(&mut b, &client, &host, None);
    assert_eq!(status, 0);
    assert_eq!(started.as_deref(), Some("com.p.Show"));
}

/// Another app's unexported activity is denied, implicitly or by name; one of the caller's
/// own uid (another package sharing it) starts.
#[test]
fn another_uids_unexported_activity_is_denied() {
    let (mut b, host, client, same_uid) = go_activities(&[("com.p.Hidden", false)], 30);
    assert_eq!(
        start_go(&mut b, &client, &host, None),
        (system::am::RESULT_DENIED, None)
    );
    assert_eq!(
        start_go(&mut b, &client, &host, Some("com.p.Hidden")),
        (system::am::RESULT_DENIED, None)
    );
    let (status, started) = start_go(&mut b, &same_uid, &host, Some("com.p.Hidden"));
    assert_eq!(status, 0);
    assert_eq!(started.as_deref(), Some("com.p.Hidden"));
}

/// A caller targeting Android 14 finds no unexported activity implicitly: not found rather
/// than denied.
#[test]
fn an_android_14_caller_finds_no_unexported_activity() {
    let (mut b, host, client, _) = go_activities(&[("com.p.Hidden", false)], 34);
    assert_eq!(
        start_go(&mut b, &client, &host, None),
        (system::am::RESULT_NOT_FOUND, None)
    );
}
