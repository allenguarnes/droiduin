//! The account manager: Android's `AccountManagerService`, in the broker because accounts
//! (Google's master token among them) must never be readable by apps that don't own them.
//! One store per user ([`store`]), secrets in the desktop keyring ([`keyring`]).
//!
//! Who may do what follows AOSP: an account type belongs to the package whose service is its
//! authenticator (`system::index::Authenticator`, the first registration:
//! `system::permissions::registration_rank`, so microG's for Google's types); only that
//! package adds and removes accounts explicitly, reads and writes passwords, user data,
//! cached tokens and visibility. Other apps see an account when it is visible to them
//! (Android 8 visibility: explicit per package, else legacy rules: same signer as the
//! authenticator, `GET_ACCOUNTS` allowed with real data, not privately, before API 26, or
//! `GET_ACCOUNTS_PRIVILEGED`), and anyone may invalidate a token. The account chooser offers
//! an app the accounts it sees and those the user may make
//! visible to it, and the user's pick makes one visible, as AOSP's system chooser: both calls
//! are the system's alone (uid 1000), naming the app, since the chooser is drawn by a trusted
//! process outside the app (`droiduin system-dialog`, which the app's sandbox host or its own
//! `run` process starts: `crates/droiduin/src/consent.rs`), never by the app itself, which
//! could otherwise make another app's accounts visible to itself without the user.
//!
//! Requests an authenticator serves (adding an account, a new auth token, credentials,
//! features, whether removal is allowed) are sessions: the broker checks the caller, answers
//! a cached token itself (unless the authenticator caches its own, `customTokens`), and
//! otherwise has the authenticator's process run the request
//! ([`SCHEDULE_ACCOUNT_SESSION`](super::SCHEDULE_ACCOUNT_SESSION), starting it in the
//! background if needed) with the caller's uid, pid and package written by the broker,
//! never by the app; the framework there puts them in the options as `KEY_CALLER_UID` and
//! `KEY_CALLER_PID` and answers the caller's response binder directly. The authenticator's
//! own framework then caches a returned token (it owns the type).
//!
//! An auth token of an authenticator without `customTokens` goes only to a caller the user
//! let have that token type of that account (AOSP `permissionIsGranted`), unless it is the
//! system or signed by the authenticator's key: any other caller gets [`RESULT_GRANT`], and
//! its framework has the user asked outside the app (AOSP's
//! `GrantCredentialsPermissionActivity`, here `crates/droiduin/src/consent.rs`), whose Allow
//! the system records (`ACCOUNT_GRANT`, per uid, account and token type) before the caller
//! asks again.
//!
//! Every change of the accounts is broadcast as `LOGIN_ACCOUNTS_CHANGED_ACTION` (a removal
//! also as `ACTION_ACCOUNT_REMOVED` with the account's name and type), sent by the system.

mod keyring;
mod store;

use std::os::fd::OwnedFd;

use system::protocol::Frame;

use self::store::{Account, Store, set};
use super::{
    Caller, Outgoing, RESULT_DENIED, RESULT_NOT_FOUND, RESULT_OK, SCHEDULE_ACCOUNT_SESSION,
    packages::{Packages, SYSTEM_UID},
    parcel::{Reader, Writer},
};
use crate::broker::Broker;

// `ACCOUNT_READ`/`ACCOUNT_WRITE` fields.
const FIELD_PASSWORD: i32 = 0;
const FIELD_USER_DATA: i32 = 1;
const FIELD_AUTH_TOKEN: i32 = 2;
const FIELD_PREVIOUS_NAME: i32 = 3;
const FIELD_VISIBILITY: i32 = 4;

// Session methods (`AccountSessions.java` mirrors them).
const ADD_ACCOUNT: i32 = 0;
const GET_AUTH_TOKEN: i32 = 1;
const CONFIRM_CREDENTIALS: i32 = 2;
const UPDATE_CREDENTIALS: i32 = 3;
const EDIT_PROPERTIES: i32 = 4;
const HAS_FEATURES: i32 = 5;
const REMOVAL_ALLOWED: i32 = 6;
const IS_CREDENTIALS_UPDATE_SUGGESTED: i32 = 7;

/// `ACCOUNT_SESSION` reply status: a cached token follows.
const RESULT_CACHED: i32 = 1;
/// `ACCOUNT_SESSION` reply status: the user must first let the caller have the token.
const RESULT_GRANT: i32 = 2;

// `AccountManager.VISIBILITY_*` and the legacy keys.
const VISIBILITY_UNDEFINED: i32 = 0;
const VISIBILITY_VISIBLE: i32 = 1;
const VISIBILITY_USER_MANAGED_VISIBLE: i32 = 2;
const VISIBILITY_USER_MANAGED_NOT_VISIBLE: i32 = 4;
const KEY_LEGACY_VISIBLE: &str = "android:accounts:key_legacy_visible";
const KEY_LEGACY_NOT_VISIBLE: &str = "android:accounts:key_legacy_not_visible";
const GET_ACCOUNTS: &str = "android.permission.GET_ACCOUNTS";
const GET_ACCOUNTS_PRIVILEGED: &str = "android.permission.GET_ACCOUNTS_PRIVILEGED";
/// Android 8: visibility replaced `GET_ACCOUNTS`.
const SDK_O: u32 = 26;

pub(crate) const LOGIN_ACCOUNTS_CHANGED: &str = "android.accounts.LOGIN_ACCOUNTS_CHANGED";
pub(crate) const ACCOUNT_REMOVED: &str = "android.accounts.action.ACCOUNT_REMOVED";

/// The account store's directory in the prefix (`store`'s module docs).
const STORE_DIR: &str = "data/system_ce/0";

/// Most strings in one list of a request (features, user data, visibility).
const LIST_MAX: i32 = 1024;

/// The store, opened on first use.
pub(crate) struct Accounts {
    store: Option<Store>,
}

impl Accounts {
    pub fn new() -> Accounts {
        Accounts { store: None }
    }
}

/// The package owning `kind`'s authenticator, its uid, service class and `customTokens`.
fn owner(packages: &Packages, kind: &str) -> Option<(String, u32, String, bool)> {
    let (p, c) = packages.authenticator(kind)?;
    let custom = c.authenticator.as_ref().is_some_and(|a| a.custom_tokens);
    Some((p.name.clone(), p.uid, c.name.clone(), custom))
}

/// Whether `uid` owns account type `kind` or is the system.
fn manages(packages: &Packages, kind: &str, uid: u32) -> bool {
    uid == SYSTEM_UID || owner(packages, kind).is_some_and(|(_, owner_uid, ..)| owner_uid == uid)
}

/// AOSP `permissionIsGranted`: whether `caller` may have account `a`'s tokens of type
/// `token_type` without asking the user: the system, `owner` (the authenticator's package)
/// or a package signed by its key, or one the user let have them.
fn token_granted(
    packages: &Packages,
    a: &Account,
    owner: &str,
    caller: &Caller,
    token_type: &str,
) -> bool {
    caller.uid == SYSTEM_UID
        || a.granted(caller.uid, token_type)
        || packages.get(owner).is_some_and(|o| {
            o.uid == caller.uid
                || packages
                    .get(&caller.package)
                    .is_some_and(|c| c.uid == caller.uid && packages.same_signers(c, o))
        })
}

/// AOSP `resolveAccountVisibility`: account `a`'s visibility for `package` (`uid`).
fn visibility(packages: &Packages, a: &Account, package: &str, uid: u32) -> i32 {
    if manages(packages, &a.kind, uid) {
        return VISIBILITY_VISIBLE;
    }
    if let Some(v) = a.visibility(package).filter(|v| *v != VISIBILITY_UNDEFINED) {
        return v;
    }
    let caller = packages.get(package);
    let signer_match = caller
        .zip(packages.authenticator(&a.kind).map(|(p, _)| p))
        .is_some_and(|(c, o)| packages.same_signers(c, o));
    let pre_o = caller.is_some_and(|c| c.index.target_sdk < SDK_O);
    let legacy = signer_match
        // Allow privately is stand-in data: no accounts (contacts offer nothing else).
        || (pre_o && packages.holds_real(uid, GET_ACCOUNTS))
        || packages.holds(uid, Some(GET_ACCOUNTS_PRIVILEGED), None);
    let (key, default) = match legacy {
        true => (KEY_LEGACY_VISIBLE, VISIBILITY_USER_MANAGED_VISIBLE),
        false => (KEY_LEGACY_NOT_VISIBLE, VISIBILITY_USER_MANAGED_NOT_VISIBLE),
    };
    a.visibility(key)
        .filter(|v| *v != VISIBILITY_UNDEFINED)
        .unwrap_or(default)
}

fn visible(packages: &Packages, a: &Account, package: &str, uid: u32) -> bool {
    matches!(
        visibility(packages, a, package, uid),
        VISIBILITY_VISIBLE | VISIBILITY_USER_MANAGED_VISIBLE
    )
}

/// AOSP `filterAccounts` with `includeManagedNotVisible`: what the type's manager (or the
/// system) gets asking for `package`'s accounts, which includes the ones the user may still
/// make visible to it (microG's account provider lists those for Google's apps).
fn listed_for(packages: &Packages, a: &Account, package: &str, uid: u32) -> bool {
    matches!(
        visibility(packages, a, package, uid),
        VISIBILITY_VISIBLE | VISIBILITY_USER_MANAGED_VISIBLE | VISIBILITY_USER_MANAGED_NOT_VISIBLE
    )
}

/// Reads a list of `n` (string, string) pairs.
fn read_pairs(r: &mut Reader) -> Option<Vec<(String, Option<String>)>> {
    let n = r.int()?;
    if !(0..=LIST_MAX).contains(&n) {
        return None;
    }
    let mut out = Vec::with_capacity(n as usize);
    for _ in 0..n {
        let k = r.string()??;
        out.push((k, r.string()?));
    }
    Some(out)
}

/// A count, then name and type of each account.
fn accounts_reply(accounts: &[&Account]) -> Option<Vec<u8>> {
    let mut w = Writer::new();
    w.int(accounts.len() as i32);
    for a in accounts {
        w.string(Some(&a.name)).string(Some(&a.kind));
    }
    Some(w.data)
}

fn int_reply(v: i32) -> Option<Vec<u8>> {
    Some(Writer::new().int(v).data.clone())
}

impl Broker {
    fn accounts_store(&mut self) -> &mut Store {
        let prefix = self.am.packages.prefix();
        let root = prefix
            .map(|p| p.root.display().to_string())
            .unwrap_or_default();
        let dirs = prefix.map(|p| (p.root.join("data/system"), p.root.join(STORE_DIR)));
        self.am.accounts.store.get_or_insert_with(|| {
            if let Some((old, dir)) = &dirs {
                store::migrate(old, dir);
            }
            Store::new(dirs.map(|(_, dir)| dir), root)
        })
    }

    /// The account `(kind, name)` read from `r`, if it exists and `caller` sees it.
    fn accounts_visible(&mut self, caller: &Caller, kind: &str, name: &str) -> Option<Account> {
        let a = self.accounts_store().find(kind, name)?.clone();
        visible(&self.am.packages, &a, &caller.package, caller.uid).then_some(a)
    }

    /// `ACCOUNTS_GET(type, package)`: the accounts of `type` (every type for null) visible to
    /// the caller; with a package (AOSP `getAccountsByTypeForPackage`), those listed for
    /// `package` when the caller manages `type` or is the system (user-managed hidden ones
    /// included), none for a type the caller doesn't manage. A count, then name and type of
    /// each.
    pub(super) fn am_accounts_get(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let kind = r.string()?;
        let for_package = r.string()?;
        let (package, uid, listed) = match &for_package {
            None => (caller.package.clone(), caller.uid, false),
            Some(p) => {
                let Some(uid) = self.am.packages.get(p).map(|x| x.uid) else {
                    return int_reply(0);
                };
                let system = caller.uid == SYSTEM_UID;
                match &kind {
                    Some(k) if system || manages(&self.am.packages, k, caller.uid) => {
                        (p.clone(), uid, true)
                    }
                    None if system => (p.clone(), uid, true),
                    // Another app's view of a type the caller doesn't manage is not its to read.
                    Some(_) => return int_reply(0),
                    // AOSP: every type, as the caller itself sees them.
                    None => (caller.package.clone(), caller.uid, false),
                }
            }
        };
        let all = self.accounts_store().all().to_vec();
        let found: Vec<&Account> = all
            .iter()
            .filter(|a| kind.as_deref().is_none_or(|k| a.kind == k))
            .filter(|a| match listed {
                true => listed_for(&self.am.packages, a, &package, uid),
                false => visible(&self.am.packages, a, &package, uid),
            })
            .collect();
        accounts_reply(&found)
    }

    /// `ACCOUNT_ADD(name, type, password, user data, visibility)`: 1 when added (the caller
    /// manages the type and no such account exists).
    pub(super) fn am_account_add(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let name = r.string()??;
        let kind = r.string()??;
        let password = r.string()?;
        let data = read_pairs(r)?;
        let n = r.int()?;
        if !(0..=LIST_MAX).contains(&n) {
            return None;
        }
        let mut vis = Vec::with_capacity(n as usize);
        for _ in 0..n {
            let p = r.string()??;
            vis.push((p, r.int()?));
        }
        if name.is_empty() || kind.is_empty() || !manages(&self.am.packages, &kind, caller.uid) {
            return int_reply(0);
        }
        let mut a = Account::new(&kind, &name);
        a.password = password;
        a.user_data = data
            .into_iter()
            .filter_map(|(k, v)| Some((k, v?)))
            .collect();
        a.visibility = vis;
        if !self.accounts_store().add(a) {
            return int_reply(0);
        }
        self.am_accounts_changed(None);
        int_reply(1)
    }

    /// `ACCOUNT_REMOVE(name, type)`: 1 when removed (by its manager or the system).
    pub(super) fn am_account_remove(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let name = r.string()??;
        let kind = r.string()??;
        if !manages(&self.am.packages, &kind, caller.uid) {
            return int_reply(RESULT_DENIED);
        }
        if !self.accounts_store().remove(&kind, &name) {
            return int_reply(0);
        }
        self.am_accounts_changed(Some((&kind, &name)));
        int_reply(1)
    }

    /// `ACCOUNT_RENAME(name, type, new name)`: 1 and the account's name after.
    pub(super) fn am_account_rename(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let name = r.string()??;
        let kind = r.string()??;
        let to = r.string()??;
        if !manages(&self.am.packages, &kind, caller.uid) {
            return int_reply(RESULT_DENIED);
        }
        let renamed = !to.is_empty() && self.accounts_store().rename(&kind, &name, &to);
        if renamed {
            self.am_accounts_changed(None);
        }
        let mut w = Writer::new();
        w.int(i32::from(renamed))
            .string(Some(if renamed { &to } else { &name }));
        Some(w.data)
    }

    /// `ACCOUNT_READ(field, name, type, key)`: 1 and the value (an int for visibility), or 0.
    /// Only the type's manager reads, except an account's previous name, which anyone who
    /// sees it may.
    pub(super) fn am_account_read(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let field = r.int()?;
        let name = r.string()??;
        let kind = r.string()??;
        let key = r.string()?;
        let manager = manages(&self.am.packages, &kind, caller.uid);
        let a = match field {
            FIELD_PREVIOUS_NAME => self.accounts_visible(caller, &kind, &name),
            _ if manager => self.accounts_store().find(&kind, &name).cloned(),
            _ => return int_reply(RESULT_DENIED),
        };
        let Some(a) = a else {
            return int_reply(0);
        };
        let mut w = Writer::new();
        match field {
            FIELD_VISIBILITY => {
                let package = key?;
                let uid = self.am.packages.get(&package).map_or(u32::MAX, |p| p.uid);
                let v = match self.am.packages.get(&package) {
                    Some(_) => visibility(&self.am.packages, &a, &package, uid),
                    // Stored values of packages not installed (and the legacy keys).
                    None => a.visibility(&package).unwrap_or(VISIBILITY_UNDEFINED),
                };
                w.int(1).int(v);
            }
            _ => {
                let v = match field {
                    FIELD_PASSWORD => a.password.as_deref(),
                    FIELD_USER_DATA => key.as_deref().and_then(|k| a.data(k)),
                    FIELD_AUTH_TOKEN => key.as_deref().and_then(|k| a.token(k)),
                    FIELD_PREVIOUS_NAME => a.previous_name.as_deref(),
                    _ => return None,
                };
                w.int(1).string(v);
            }
        }
        Some(w.data)
    }

    /// `ACCOUNT_WRITE(field, name, type, key, value, int value)`: 1 when the account exists
    /// and the caller manages its type. A new password drops the cached tokens (AOSP).
    pub(super) fn am_account_write(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let field = r.int()?;
        let name = r.string()??;
        let kind = r.string()??;
        let key = r.string()?;
        let value = r.string()?;
        let number = r.int()?;
        if !manages(&self.am.packages, &kind, caller.uid) {
            return int_reply(RESULT_DENIED);
        }
        let mut visibility_changed = false;
        let done = self.accounts_store().update(&kind, &name, |a| match field {
            FIELD_PASSWORD => {
                if a.password == value {
                    return (false, false);
                }
                a.password = value;
                a.tokens.clear();
                (false, true)
            }
            FIELD_USER_DATA => match key {
                Some(k) => (set(&mut a.user_data, &k, value.as_deref()), false),
                None => (false, false),
            },
            FIELD_AUTH_TOKEN => match key {
                Some(k) => (false, set(&mut a.tokens, &k, value.as_deref())),
                None => (false, false),
            },
            FIELD_VISIBILITY => match key {
                Some(p) => {
                    let old = a.visibility(&p);
                    a.visibility.retain(|(x, _)| *x != p);
                    if number != VISIBILITY_UNDEFINED {
                        a.visibility.push((p, number));
                    }
                    visibility_changed = old.unwrap_or(VISIBILITY_UNDEFINED) != number;
                    (visibility_changed, false)
                }
                None => (false, false),
            },
            _ => (false, false),
        });
        if visibility_changed {
            self.am_accounts_changed(None);
        }
        int_reply(i32::from(done))
    }

    /// `TOKEN_INVALIDATE(type, token)`: drops `token` from every account of `type` (anyone
    /// may: the token is the proof).
    pub(super) fn am_token_invalidate(&mut self, r: &mut Reader) -> Option<Vec<u8>> {
        let kind = r.string()??;
        let token = r.string()??;
        let store = self.accounts_store();
        let names: Vec<String> = store
            .all()
            .iter()
            .filter(|a| a.kind == kind && a.tokens.iter().any(|(_, v)| *v == token))
            .map(|a| a.name.clone())
            .collect();
        for name in &names {
            store.update(&kind, name, |a| {
                a.tokens.retain(|(_, v)| *v != token);
                (false, true)
            });
        }
        int_reply(names.len() as i32)
    }

    /// `ACCOUNT_VISIBILITIES(name, type)`: the stored visibility of every package (manager
    /// only): a count, then package and value.
    pub(super) fn am_account_visibilities(
        &mut self,
        caller: &Caller,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let name = r.string()??;
        let kind = r.string()??;
        if !manages(&self.am.packages, &kind, caller.uid) {
            return int_reply(0);
        }
        let vis = self
            .accounts_store()
            .find(&kind, &name)
            .map(|a| a.visibility.clone())
            .unwrap_or_default();
        let mut w = Writer::new();
        w.int(vis.len() as i32);
        for (p, v) in &vis {
            w.string(Some(p)).int(*v);
        }
        Some(w.data)
    }

    /// `ACCOUNTS_CHOOSABLE(package)` (the system only): what the account chooser offers
    /// `package` (AOSP `ChooseTypeAndAccountActivity`, which asks as the system for the
    /// caller's accounts and visibility): the accounts it sees and those the user may make
    /// visible to it. A count, then name and type of each, as `ACCOUNTS_GET`; none for anyone
    /// but the system or an unknown package.
    pub(super) fn am_accounts_choosable(
        &mut self,
        caller: &Caller,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let package = r.string()??;
        let Some(uid) = self.chooser_target(caller, &package) else {
            return accounts_reply(&[]);
        };
        let all = self.accounts_store().all().to_vec();
        let found: Vec<&Account> = all
            .iter()
            .filter(|a| listed_for(&self.am.packages, a, &package, uid))
            .collect();
        accounts_reply(&found)
    }

    /// `ACCOUNT_CHOSEN(package, name, type)` (the system only): the user picked this account
    /// for `package` in the chooser, which makes it visible to the package when the user
    /// managed it hidden (AOSP `ChooseTypeAndAccountActivity.setResultAndFinish`). 1 when the
    /// package may have it.
    pub(super) fn am_account_chosen(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let package = r.string()??;
        let name = r.string()??;
        let kind = r.string()??;
        let Some(uid) = self.chooser_target(caller, &package) else {
            return int_reply(0);
        };
        let Some(a) = self.accounts_store().find(&kind, &name).cloned() else {
            return int_reply(0);
        };
        match visibility(&self.am.packages, &a, &package, uid) {
            VISIBILITY_VISIBLE | VISIBILITY_USER_MANAGED_VISIBLE => {}
            VISIBILITY_USER_MANAGED_NOT_VISIBLE => {
                self.accounts_store().update(&kind, &name, |a| {
                    a.visibility.retain(|(p, _)| *p != package);
                    a.visibility
                        .push((package.clone(), VISIBILITY_USER_MANAGED_VISIBLE));
                    (true, false)
                });
                self.am_accounts_changed(None);
            }
            _ => return int_reply(0),
        }
        int_reply(1)
    }

    /// `ACCOUNT_GRANT(package, name, type, tokenType, commit)` (the system only): the user let
    /// `package` have the account's tokens of `tokenType` in the "grant credentials" prompt
    /// (AOSP `grantAppPermission`); with `commit` 0 nothing changes. 1 when the account exists
    /// and the package sees it.
    pub(super) fn am_account_grant(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let package = r.string()??;
        let name = r.string()??;
        let kind = r.string()??;
        let token_type = r.string()??;
        let commit = r.int()? != 0;
        let Some(uid) = self.chooser_target(caller, &package) else {
            return int_reply(0);
        };
        let Some(a) = self.accounts_store().find(&kind, &name).cloned() else {
            return int_reply(0);
        };
        if !visible(&self.am.packages, &a, &package, uid) {
            return int_reply(0);
        }
        if commit && !a.granted(uid, &token_type) {
            self.accounts_store().update(&kind, &name, |a| {
                a.grants.push((uid, token_type));
                (true, false)
            });
        }
        int_reply(1)
    }

    /// The uid of installed `package` when `caller` is the system, which alone speaks for the
    /// account chooser and the "grant credentials" prompt.
    fn chooser_target(&self, caller: &Caller, package: &str) -> Option<u32> {
        if caller.uid != SYSTEM_UID {
            eprintln!(
                "W/droiduin-system: {} (uid {}) is not the account chooser",
                caller.package, caller.uid
            );
            return None;
        }
        self.am.packages.get(package).map(|p| p.uid)
    }

    /// `AUTHENTICATORS()`: a count, then each authenticator's type, package, label, icon,
    /// small icon, preferences (resource ids) and customTokens.
    pub(super) fn am_authenticators(&mut self) -> Option<Vec<u8>> {
        let mut w = Writer::new();
        let all: Vec<_> = self
            .am
            .packages
            .authenticators()
            .filter_map(|(p, c)| Some((p.name.clone(), c.authenticator.clone()?)))
            .collect();
        // One per type: the first registration wins.
        let mut seen: Vec<&str> = Vec::new();
        let unique: Vec<_> = all
            .iter()
            .filter(|(_, a)| {
                let new = !seen.contains(&a.account_type.as_str());
                seen.push(&a.account_type);
                new
            })
            .collect();
        w.int(unique.len() as i32);
        for (p, a) in unique {
            w.string(Some(&a.account_type))
                .string(Some(p))
                .int(a.label as i32)
                .int(a.icon as i32)
                .int(a.small_icon as i32)
                .int(a.preferences as i32)
                .int(i32::from(a.custom_tokens));
        }
        Some(w.data)
    }

    /// `ACCOUNT_SESSION(method, type, name, tokenType, strings, flags)`, then the caller's
    /// response binder and options (forwarded): status (OK: sent to the authenticator;
    /// [`RESULT_CACHED`] and the token; not found; denied).
    pub(super) fn am_account_session(
        &mut self,
        caller: &Caller,
        frame: &Frame,
        r: &mut Reader,
        fds: &mut Vec<OwnedFd>,
    ) -> Option<Vec<u8>> {
        let method = r.int()?;
        let kind = r.string()??;
        let name = r.string()?;
        let token_type = r.string()?;
        let n = r.int()?;
        if !(0..=LIST_MAX).contains(&n) {
            return None;
        }
        let mut strings = Vec::with_capacity(n as usize);
        for _ in 0..n {
            strings.push(r.string()?);
        }
        let flags = r.int()?;
        let at = r.pos();
        let Some((package, _, class, custom)) = owner(&self.am.packages, &kind) else {
            return int_reply(RESULT_NOT_FOUND);
        };
        let manager = manages(&self.am.packages, &kind, caller.uid);
        match method {
            ADD_ACCOUNT => {}
            EDIT_PROPERTIES | REMOVAL_ALLOWED if !manager => return int_reply(RESULT_DENIED),
            EDIT_PROPERTIES => {}
            GET_AUTH_TOKEN
            | CONFIRM_CREDENTIALS
            | UPDATE_CREDENTIALS
            | HAS_FEATURES
            | REMOVAL_ALLOWED
            | IS_CREDENTIALS_UPDATE_SUGGESTED => {
                let name = name.as_deref()?;
                let a = match self.accounts_store().find(&kind, name).cloned() {
                    Some(a) => a,
                    None => return int_reply(RESULT_NOT_FOUND),
                };
                // An authenticator with its own tokens decides who gets them (it is told
                // the caller); otherwise the caller must see the account.
                let sees = visible(&self.am.packages, &a, &caller.package, caller.uid);
                if !sees && !(custom && method == GET_AUTH_TOKEN) {
                    return int_reply(RESULT_NOT_FOUND);
                }
                let token = token_type.as_deref().unwrap_or_default();
                if method == GET_AUTH_TOKEN
                    && !custom
                    && !token_granted(&self.am.packages, &a, &package, caller, token)
                {
                    return int_reply(RESULT_GRANT);
                }
                if method == GET_AUTH_TOKEN
                    && !custom
                    && let Some(token) = token_type.as_deref().and_then(|t| a.token(t))
                {
                    let mut w = Writer::new();
                    w.int(RESULT_CACHED).string(Some(token));
                    return Some(w.data);
                }
            }
            _ => return None,
        }
        let pid = self.conns.get(caller.conn).map_or(0, |c| c.pid);
        let payload = self.am_payload(caller.conn, frame, at, &[], fds)?;
        let mut head = Writer::new();
        head.string(Some(&class))
            .int(method)
            .string(Some(&kind))
            .string(name.as_deref())
            .string(token_type.as_deref())
            .int(n);
        for s in &strings {
            head.string(s.as_deref());
        }
        head.int(flags)
            .int(caller.uid as i32)
            .int(pid as i32)
            .string(Some(&caller.package))
            .int(i32::from(custom));
        if crate::verbose() {
            eprintln!(
                "I/droiduin-system: account session {method} of {} to {package}",
                caller.package
            );
        }
        self.am_schedule_for(
            &package,
            Outgoing {
                code: SCHEDULE_ACCOUNT_SESSION,
                data: head.data,
                payload: Some(payload),
                binding: None,
                display: None,
            },
            caller.conn,
        );
        int_reply(RESULT_OK)
    }

    /// Tells apps the accounts changed; `removed` names a removed account.
    fn am_accounts_changed(&mut self, removed: Option<(&str, &str)>) {
        self.am_system_broadcast(LOGIN_ACCOUNTS_CHANGED, &[]);
        if let Some((kind, name)) = removed {
            self.am_system_broadcast(
                ACCOUNT_REMOVED,
                &[("authAccount", name), ("accountType", kind)],
            );
        }
    }
}

#[cfg(test)]
impl Broker {
    /// Adds account `name` of type `kind`, with no authenticator and no secrets (tests).
    pub(crate) fn add_account(&mut self, kind: &str, name: &str) {
        self.accounts_store().add(Account::new(kind, name));
    }

    /// Adds account `name` of type `kind` with a cached `token` of `token_type`, visible to
    /// `package` (tests).
    pub(crate) fn add_account_with_token(
        &mut self,
        (kind, name): (&str, &str),
        (token_type, token): (&str, &str),
        package: &str,
    ) {
        let mut a = Account::new(kind, name);
        a.tokens.push((token_type.into(), token.into()));
        a.visibility.push((package.into(), VISIBILITY_VISIBLE));
        self.accounts_store().add(a);
    }
}
