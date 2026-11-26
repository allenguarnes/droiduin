//! The account manager's calls to handle 0 (the broker's activity manager, which serves them
//! in `src/broker/am/accounts`; `android.accounts.AccountManager` and
//! `framework/src/droiduin/app/AmClient.java` mirror the codes), and the host's own client for
//! what it does as the system (uid 1000): list every account and remove one (Droiduin Hub,
//! through `droiduin accounts`). Only trusted host code opens a system connection.

use std::{io, os::fd::OwnedFd};

use crate::{
    client,
    parcel::{Reader, Writer},
    protocol::{self, Frame, HEADER_LEN, Header},
};

pub const ACCOUNTS_GET: u32 = 25;
pub const ACCOUNT_ADD: u32 = 26;
pub const ACCOUNT_REMOVE: u32 = 27;
pub const ACCOUNT_RENAME: u32 = 28;
pub const ACCOUNT_READ: u32 = 29;
pub const ACCOUNT_WRITE: u32 = 30;
pub const TOKEN_INVALIDATE: u32 = 31;
pub const ACCOUNT_VISIBILITIES: u32 = 32;
pub const AUTHENTICATORS: u32 = 33;
pub const ACCOUNT_SESSION: u32 = 34;

/// Every account, as (type, name), in the order they were added; `conn` is a system
/// connection.
pub fn list(conn: &OwnedFd) -> io::Result<Vec<(String, String)>> {
    let mut w = Writer::new();
    w.string(None).string(None);
    let reply = call(conn, ACCOUNTS_GET, &w.data)?;
    let mut r = Reader::new(&reply);
    let bad = || io::Error::new(io::ErrorKind::InvalidData, "bad accounts reply");
    let n = r.int().ok_or_else(bad)?;
    let mut out = Vec::with_capacity(n.max(0) as usize);
    for _ in 0..n {
        let name = r.string().flatten().ok_or_else(bad)?;
        let kind = r.string().flatten().ok_or_else(bad)?;
        out.push((kind, name));
    }
    Ok(out)
}

/// Removes account `name` of type `kind`: whether it existed.
pub fn remove(conn: &OwnedFd, kind: &str, name: &str) -> io::Result<bool> {
    let mut w = Writer::new();
    w.string(Some(name)).string(Some(kind));
    let reply = call(conn, ACCOUNT_REMOVE, &w.data)?;
    Ok(Reader::new(&reply).int() == Some(1))
}

/// A synchronous call to the activity manager: the reply's data.
fn call(conn: &OwnedFd, code: u32, data: &[u8]) -> io::Result<Vec<u8>> {
    let header = Header {
        kind: protocol::TRANSACT,
        handle: 0,
        code,
        thread: 1,
        txn: 1,
        data_len: data.len() as u32,
        ..Header::default()
    };
    let mut head = [0; HEADER_LEN];
    header.encode(&mut head);
    client::send(conn, &mut head, data, &[])?;
    let mut buf = Vec::new();
    let mut fds = Vec::new();
    loop {
        let n = client::recv(conn, &mut buf, &mut fds)?;
        let frame = Frame::parse(&buf[..n], fds.len())
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "bad frame"))?;
        if frame.header.kind != protocol::REPLIED {
            continue;
        }
        if frame.header.status != protocol::OK {
            return Err(io::Error::other(format!(
                "droiduin-system refused call {code}: {}",
                frame.header.status
            )));
        }
        if frame.header.flags & protocol::FLAG_DATA_IN_FD != 0 {
            let mut out = Vec::new();
            let fd = fds.pop().ok_or(io::ErrorKind::InvalidData)?;
            client::read_data_fd(&fd, frame.header.data_len as usize, &mut out)?;
            return Ok(out);
        }
        return Ok(frame.data.to_vec());
    }
}
