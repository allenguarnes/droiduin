//! The account manager's calls to handle 0 (the broker's activity manager, which serves them
//! in `src/broker/am/accounts`; `android.accounts.AccountManager` and
//! `framework/src/droiduin/app/AmClient.java` mirror the codes), and the host's own client for
//! what it does as the system (uid 1000): list every account and remove one (Droiduin Hub,
//! through `droiduin accounts`), and the account chooser's and the "grant credentials"
//! prompt's calls for an app (its trusted process, `droiduin system-dialog`). Only trusted
//! host code opens a system connection.

use std::{io, os::fd::OwnedFd};

use crate::{
    am::call,
    parcel::{Reader, Writer},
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
// The account chooser's (AOSP `ChooseTypeAndAccountActivity`, a system activity): the
// system's alone.
pub const ACCOUNTS_CHOOSABLE: u32 = 38;
pub const ACCOUNT_CHOSEN: u32 = 39;
// The "grant credentials" prompt's (AOSP `GrantCredentialsPermissionActivity`): the system's
// alone.
pub const ACCOUNT_GRANT: u32 = 40;

/// Every account, as (type, name), in the order they were added; `conn` is a system
/// connection.
pub fn list(conn: &OwnedFd) -> io::Result<Vec<(String, String)>> {
    let mut w = Writer::new();
    w.string(None).string(None);
    accounts(&call(conn, ACCOUNTS_GET, &w.data)?)
}

/// What the account chooser offers `package`: the accounts it sees and those the user may
/// make visible to it, as (type, name); `conn` is a system connection.
pub fn choosable(conn: &OwnedFd, package: &str) -> io::Result<Vec<(String, String)>> {
    let mut w = Writer::new();
    w.string(Some(package));
    accounts(&call(conn, ACCOUNTS_CHOOSABLE, &w.data)?)
}

/// The user picked account `name` of type `kind` for `package` in the chooser: it becomes
/// visible to the package. Whether the package may have it.
pub fn chosen(conn: &OwnedFd, package: &str, kind: &str, name: &str) -> io::Result<bool> {
    let mut w = Writer::new();
    w.string(Some(package))
        .string(Some(name))
        .string(Some(kind));
    let reply = call(conn, ACCOUNT_CHOSEN, &w.data)?;
    Ok(Reader::new(&reply).int() == Some(1))
}

/// The user let `package` have account `name`'s (type `kind`) tokens of type `token_type`
/// (`commit`), or with `commit` false, whether such a grant would apply (the account exists
/// and the package sees it); `conn` is a system connection.
pub fn grant(
    conn: &OwnedFd,
    package: &str,
    kind: &str,
    name: &str,
    token_type: &str,
    commit: bool,
) -> io::Result<bool> {
    let mut w = Writer::new();
    w.string(Some(package))
        .string(Some(name))
        .string(Some(kind))
        .string(Some(token_type))
        .int(i32::from(commit));
    let reply = call(conn, ACCOUNT_GRANT, &w.data)?;
    Ok(Reader::new(&reply).int() == Some(1))
}

/// A reply of accounts (a count, then name and type of each), as (type, name).
fn accounts(reply: &[u8]) -> io::Result<Vec<(String, String)>> {
    let mut r = Reader::new(reply);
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
