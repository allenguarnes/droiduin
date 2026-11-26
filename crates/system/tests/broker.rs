//! The `droiduin-system` binary through `system::client`: started on demand when nothing
//! listens (the fallback without systemd), calls between two connections, a forged HELLO,
//! and exit once idle. `round_trips` (ignored) measures the per-call latency.

use std::{
    os::fd::OwnedFd,
    path::PathBuf,
    time::{Duration, Instant},
};

use system::{
    client,
    protocol::{self, Frame, HEADER_LEN, Header, OBJECT_LEN, Object},
};

fn dir(name: &str) -> PathBuf {
    let d = PathBuf::from(env!("CARGO_TARGET_TMPDIR")).join(format!("sys-{name}"));
    let _ = std::fs::remove_dir_all(&d);
    std::fs::create_dir_all(&d).unwrap();
    d
}

fn open(d: &std::path::Path, uid: u32, package: &str) -> (OwnedFd, u32) {
    let exe = PathBuf::from(env!("CARGO_BIN_EXE_droiduin-system"));
    client::open(
        &d.join("droiduin/s.sock"),
        &exe,
        &d.join("system.log"),
        uid,
        package,
        &[],
    )
    .unwrap()
}

fn send(conn: &OwnedFd, header: Header, objects: &[Object], data: &[u8]) {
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
    client::send(conn, &mut head, data, &[]).unwrap();
}

fn take(conn: &OwnedFd, buf: &mut Vec<u8>) -> (Header, Vec<Object>) {
    let mut fds = Vec::new();
    let n = client::recv(conn, buf, &mut fds).unwrap();
    let f = Frame::parse(&buf[..n], fds.len()).unwrap();
    (f.header, f.objects().collect())
}

/// `s` registers binder 1 as "svc", `a` looks it up: the handle.
fn share(s: &OwnedFd, a: &OwnedFd, buf: &mut Vec<u8>) -> u32 {
    let add = Header {
        kind: protocol::ADD_SERVICE,
        txn: 1,
        ..Header::default()
    };
    let binder = Object {
        kind: protocol::BINDER,
        value: 1,
    };
    send(s, add, &[binder], b"svc");
    assert_eq!(take(s, buf).0.status, protocol::OK);
    let get = Header {
        kind: protocol::GET_SERVICE,
        txn: 2,
        ..Header::default()
    };
    send(a, get, &[], b"com.s/svc");
    let (h, objects) = take(a, buf);
    assert_eq!(h.status, protocol::OK);
    objects[0].value as u32
}

fn call(conn: &OwnedFd, handle: u32, txn: u64) {
    let h = Header {
        kind: protocol::TRANSACT,
        handle,
        code: 1,
        thread: 1,
        txn,
        ..Header::default()
    };
    send(conn, h, &[], b"ping");
}

fn answer(conn: &OwnedFd, buf: &mut Vec<u8>) -> Header {
    let (t, _) = take(conn, buf);
    let reply = Header {
        kind: protocol::REPLY,
        txn: t.txn,
        ..Header::default()
    };
    send(conn, reply, &[], b"pong");
    t
}

#[test]
fn starts_on_demand_serves_and_refuses_forgery() {
    let d = dir("demand");
    let (s, spid) = open(&d, 10_002, "com.s");
    let (a, apid) = open(&d, 10_001, "com.a");
    assert_ne!(spid, apid);
    let mut buf = Vec::new();
    let h = share(&s, &a, &mut buf);
    call(&a, h, 7);
    assert_eq!(answer(&s, &mut buf).uid, 10_001);
    let (r, _) = take(&a, &mut buf);
    assert_eq!((r.kind, r.txn), (protocol::REPLIED, 7));
    // A forged HELLO ends the forger's connection, not the service.
    let forged = Header {
        kind: protocol::HELLO,
        uid: 10_002,
        ..Header::default()
    };
    send(&a, forged, &[], b"com.s");
    let mut fds = Vec::new();
    let err = client::recv(&a, &mut buf, &mut fds).unwrap_err();
    assert_eq!(err.kind(), std::io::ErrorKind::UnexpectedEof);
    let (a2, _) = open(&d, 10_001, "com.a");
    let h = share(&s, &a2, &mut buf);
    call(&a2, h, 8);
    assert_eq!(answer(&s, &mut buf).uid, 10_001);
}

#[test]
fn exits_when_idle() {
    let d = dir("idle");
    let socket = d.join("droiduin/s.sock");
    let (a, _) = open(&d, 10_001, "com.a");
    send(
        &a,
        Header {
            kind: protocol::STATS,
            txn: 1,
            ..Header::default()
        },
        &[],
        &[],
    );
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    let n = client::recv(&a, &mut buf, &mut fds).unwrap();
    let f = Frame::parse(&buf[..n], 0).unwrap();
    let pid = u32::from_le_bytes(f.data[20..24].try_into().unwrap());
    assert_eq!(u32::from_le_bytes(f.data[0..4].try_into().unwrap()), 1);
    drop(a);
    let proc = PathBuf::from(format!("/proc/{pid}"));
    let start = Instant::now();
    while proc.exists() && start.elapsed() < Duration::from_secs(20) {
        std::thread::sleep(Duration::from_millis(200));
    }
    assert!(!proc.exists(), "the broker still runs after 20 s idle");
    // The next app starts a new one.
    let (b, _) = open(&d, 10_001, "com.a");
    drop(b);
    assert!(socket.exists());
}

#[test]
#[ignore = "benchmark: cargo test -p system --release --test broker -- --ignored --nocapture"]
fn round_trips() {
    let d = dir("bench");
    let (s, _) = open(&d, 10_002, "com.s");
    let (a, _) = open(&d, 10_001, "com.a");
    let mut buf = Vec::new();
    let h = share(&s, &a, &mut buf);
    let server = std::thread::spawn(move || {
        let mut buf = Vec::new();
        for _ in 0..10_000 {
            answer(&s, &mut buf);
        }
    });
    let start = Instant::now();
    for i in 0..10_000 {
        call(&a, h, i);
        take(&a, &mut buf);
    }
    let took = start.elapsed();
    server.join().unwrap();
    println!(
        "10000 round trips in {:?}: {:.1} us per call",
        took,
        took.as_secs_f64() * 1e6 / 10_000.0
    );
}
