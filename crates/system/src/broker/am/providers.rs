//! Content providers across apps, and URI permission grants.
//!
//! A client asks for an authority ([`GET_PROVIDER`](super::GET_PROVIDER)); the broker finds
//! the enabled provider in the component indexes and, if the client may reach it (its own;
//! exported and visible to it; or a URI grant on the authority), gets the provider's binder
//! from its process ([`SCHEDULE_GET_PROVIDER`](super::SCHEDULE_GET_PROVIDER), starting it in
//! the background if needed), keeps it while that process lives, and returns it. The client's
//! calls then go straight to the provider's process, whose framework checks each one with the
//! broker ([`CHECK_PROVIDER`](super::CHECK_PROVIDER)): the provider's read or write
//! permission, or a grant, for the calling uid, as Android's `ContentProvider.Transport`
//! does.
//!
//! Each provider the broker returns is a reference the client holds until it gives it back
//! ([`RELEASE_PROVIDER`](super::RELEASE_PROVIDER)) or its connection closes: AOSP's
//! `ContentProviderConnection`. References keep the provider's process from exiting idle as
//! bindings do (`Broker::am_busy`); when its last one goes, the process is told to check
//! whether it is idle ([`SCHEDULE_PROVIDERS_RELEASED`](super::SCHEDULE_PROVIDERS_RELEASED)).
//!
//! Grants: `grantUriPermission`, and `FLAG_GRANT_READ/WRITE_URI_PERMISSION` on an intent's
//! data delivered to another package, by the provider's own package (if the provider allows
//! grants, `android:grantUriPermissions`) or by a holder of the same grant. They last until
//! revoked (every package's, or one package's) or the broker exits (no persistable grants;
//! a broker restart loses them, as a reboot loses Android's non-persistable ones).

use system::{index::GRANT_URIS, intent::Intent, intent::Uri, protocol};

use super::{
    Caller, Outgoing, RESULT_DENIED, RESULT_FAILED, RESULT_NOT_FOUND, RESULT_OK,
    SCHEDULE_GET_PROVIDER, SCHEDULE_PROVIDERS_RELEASED,
    parcel::{Reader, Writer},
    proc_key, read_id, write_id,
};
use crate::broker::{Broker, Id, Refusal};

/// `Intent.FLAG_GRANT_READ_URI_PERMISSION`, `..._WRITE_...`, `..._PREFIX_...`.
const GRANT_READ: u32 = 1;
const GRANT_WRITE: u32 = 2;
const GRANT_PREFIX: u32 = 0x80;
/// Most grants the broker keeps from one granting uid (its oldest go first), so no app can
/// push out the grants other apps made.
const GRANTS_MAX: usize = 4096;

/// A client waiting for a provider's binder.
pub(crate) struct Wait {
    client: Id,
    txn: u64,
    package: String,
    /// The key of the provider's process (`super::proc_key`).
    pub proc: String,
    authority: String,
    class: String,
}

/// The references a client connection holds on one provider (see the module docs).
pub(crate) struct Ref {
    pub client: Id,
    /// The key of the provider's process.
    pub proc: String,
    authority: String,
    count: u32,
}

/// A URI permission one uid has.
pub(crate) struct Grant {
    uid: u32,
    /// The uid that granted it (AOSP `UriPermission.sourceUid`).
    source: u32,
    uri: String,
    mode: u32,
    prefix: bool,
}

impl Grant {
    /// Whether it gives `uid` `mode` on `uri`: its URI, or for a prefix grant a URI below it
    /// by whole path segments (AOSP `Uri.isPathPrefixMatch`: `a/files` never covers
    /// `a/files2`), with no dot segment that would lead back out once the provider resolves
    /// it.
    fn covers(&self, uid: u32, uri: &str, mode: u32) -> bool {
        if self.uid != uid || self.mode & mode != mode {
            return false;
        }
        if self.uri == uri {
            return true;
        }
        let Some(rest) = uri.strip_prefix(self.uri.as_str()).filter(|_| self.prefix) else {
            return false;
        };
        let whole = self.uri.ends_with('/') || rest.starts_with(['/', '?', '#']);
        let path = rest.split(['?', '#']).next().unwrap_or("");
        whole && !path.split('/').any(is_dot_segment)
    }
}

/// `.` or `..`, also percent-encoded (providers decode path segments).
fn is_dot_segment(segment: &str) -> bool {
    let s = segment.to_ascii_lowercase().replace("%2e", ".");
    s == "." || s == ".."
}

impl Broker {
    /// `GET_PROVIDER(authority)`: status, the provider's package and class, and its binder.
    pub(super) fn am_get_provider(
        &mut self,
        caller: &Caller,
        txn: u64,
        r: &mut Reader,
    ) -> Result<(), Refusal> {
        let Some(Some(authority)) = r.string() else {
            self.result(caller.conn, txn, protocol::BAD_FRAME, None, &[]);
            return Ok(());
        };
        let packages = &self.am.packages;
        let found = packages
            .provider(&authority)
            .map(|(p, c)| (proc_key(p, c), p.name.clone(), c.name.clone(), c.exported()));
        let Some((proc, package, class, exported)) = found else {
            return self.am_provider_status(caller, txn, RESULT_NOT_FOUND);
        };
        let granted =
            self.am.grants.iter().any(|g| {
                g.uid == caller.uid && Uri::parse(&g.uri).host == Some(authority.as_str())
            });
        let own = package == caller.package;
        if !own && !granted {
            if !packages.sees(&caller.package, &package) {
                return self.am_provider_status(caller, txn, RESULT_NOT_FOUND);
            }
            if !exported {
                return self.am_provider_status(caller, txn, RESULT_DENIED);
            }
        }
        self.am.packages.interacted(&package, &caller.package);
        // A process granted its exit gets no new references: the ask waits for the next one.
        let cached = self.am.procs.get(&proc).and_then(|p| {
            p.conn.filter(|_| !p.detaching)?;
            p.providers.get(&authority).copied()
        });
        if let Some(node) = cached {
            self.am_provider_ref(caller.conn, &proc, &authority);
            self.am_provider_reply(caller.conn, txn, &package, &class, node);
            return Ok(());
        }
        if !own
            && !granted
            && !self.am_in_use(&package)
            && self.am_is_background_restricted(&package)
        {
            return self.am_provider_status(caller, txn, RESULT_NOT_FOUND);
        }
        let id = self.am.provider_waits.insert(Wait {
            client: caller.conn,
            txn,
            package,
            proc: proc.clone(),
            authority: authority.clone(),
            class,
        });
        let mut head = Writer::new();
        write_id(&mut head, id);
        head.string(Some(&authority));
        self.am_schedule_for(
            &proc,
            Outgoing {
                code: SCHEDULE_GET_PROVIDER,
                data: head.data,
                payload: None,
                binding: None,
                display: None,
            },
            caller.conn,
        );
        Ok(())
    }

    fn am_provider_status(
        &mut self,
        caller: &Caller,
        txn: u64,
        status: i32,
    ) -> Result<(), Refusal> {
        let data = Writer::new().int(status).data.clone();
        self.result(caller.conn, txn, protocol::OK, None, &data);
        Ok(())
    }

    fn am_provider_reply(&mut self, client: Id, txn: u64, package: &str, class: &str, node: Id) {
        let mut w = Writer::new();
        w.int(RESULT_OK)
            .string(Some(package))
            .string(Some(class))
            .object(Some(0));
        let object = self.object_for(client, node);
        self.result(client, txn, protocol::OK, Some(object), &w.data);
    }

    /// `PUBLISH_PROVIDER(wait, binder)` (one-way), from the provider's process.
    pub(super) fn am_publish_provider(
        &mut self,
        caller: &Caller,
        frame: &protocol::Frame,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let id = read_id(r)?;
        let index = r.object()?;
        let ours = self
            .am
            .provider_waits
            .get(id)
            .is_some_and(|w| w.package == caller.package);
        if !ours {
            return Some(Vec::new());
        }
        let wait = self.am.provider_waits.get(id)?;
        let (key, authority) = (wait.proc.clone(), wait.authority.clone());
        let node = self.am_node(caller.conn, frame, index);
        let waits: Vec<Id> = self
            .am
            .provider_waits
            .iter()
            .filter(|(_, w)| w.proc == key && w.authority == authority)
            .map(|(id, _)| id)
            .collect();
        if let Some(node) = node {
            self.am_hold(node);
            let proc = self.am.procs.entry(key).or_default();
            if let Some(old) = proc.providers.insert(authority, node) {
                self.unref(old);
            }
        }
        for id in waits {
            let Some(w) = self.am.provider_waits.remove(id) else {
                continue;
            };
            match node {
                Some(node) => {
                    self.am_provider_ref(w.client, &w.proc, &w.authority);
                    self.am_provider_reply(w.client, w.txn, &w.package, &w.class, node);
                }
                None => {
                    let data = Writer::new().int(RESULT_NOT_FOUND).data.clone();
                    self.result(w.client, w.txn, protocol::OK, None, &data);
                }
            }
        }
        Some(Vec::new())
    }

    /// Provider process `key` won't answer: its waiting clients get a failure.
    pub(super) fn am_provider_waits_failed(&mut self, key: &str) {
        let ids: Vec<Id> = self
            .am
            .provider_waits
            .iter()
            .filter(|(_, w)| w.proc == key)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            if let Some(w) = self.am.provider_waits.remove(id) {
                let data = Writer::new().int(RESULT_FAILED).data.clone();
                self.result(w.client, w.txn, protocol::OK, None, &data);
            }
        }
    }

    pub(super) fn am_provider_waits_client_died(&mut self, conn: Id) {
        let ids: Vec<Id> = self
            .am
            .provider_waits
            .iter()
            .filter(|(_, w)| w.client == conn)
            .map(|(id, _)| id)
            .collect();
        for id in ids {
            self.am.provider_waits.remove(id);
        }
    }

    /// `client` holds one more reference on the provider of `authority` in process `proc`.
    fn am_provider_ref(&mut self, client: Id, proc: &str, authority: &str) {
        let refs = &mut self.am.provider_refs;
        match refs
            .iter_mut()
            .find(|r| r.client == client && r.authority == authority)
        {
            Some(r) => r.count += 1,
            None => refs.push(Ref {
                client,
                proc: proc.to_owned(),
                authority: authority.to_owned(),
                count: 1,
            }),
        }
    }

    /// `RELEASE_PROVIDER(authority)` (one-way): the caller gives back one reference.
    pub(super) fn am_release_provider(
        &mut self,
        caller: &Caller,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let authority = r.string()??;
        let refs = &mut self.am.provider_refs;
        let i = refs
            .iter()
            .position(|r| r.client == caller.conn && r.authority == authority)?;
        refs[i].count -= 1;
        if refs[i].count == 0 {
            let gone = refs.swap_remove(i);
            self.am_providers_released(&gone.proc);
        }
        Some(Vec::new())
    }

    /// `conn` closed: its references go, and so do those on the providers of its process
    /// (`key`, when it was attached), whose binders died with it.
    pub(super) fn am_provider_refs_closed(&mut self, conn: Id, key: Option<&str>) {
        let mut released = Vec::new();
        self.am.provider_refs.retain(|r| {
            let held = r.client != conn && key.is_none_or(|k| r.proc != k);
            if !held && r.client == conn {
                released.push(r.proc.clone());
            }
            held
        });
        for proc in released {
            self.am_providers_released(&proc);
        }
    }

    /// A reference on a provider of process `proc` went: with none left, the process is told
    /// to check whether it is idle.
    fn am_providers_released(&mut self, proc: &str) {
        if self.am.provider_refs.iter().any(|r| r.proc == proc) {
            return;
        }
        let Some((conn, thread)) = self
            .am
            .procs
            .get(proc)
            .filter(|p| !p.detaching)
            .and_then(|p| Some((p.conn?, p.thread?)))
        else {
            return;
        };
        self.am_send(conn, thread, SCHEDULE_PROVIDERS_RELEASED, &[], &[], None);
    }

    /// `CHECK_PROVIDER(uid, uri, write)`, from a provider's process about a call it got: 0
    /// when `uid` may read (or write) `uri` of the caller's provider, -1 otherwise.
    pub(super) fn am_check_provider(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let uid = r.int()? as u32;
        let uri = r.string()?.unwrap_or_default();
        let write = r.int()? != 0;
        let authority = Uri::parse(&uri).host.unwrap_or("").to_owned();
        let own = self
            .am
            .packages
            .provider(&authority)
            .is_some_and(|(p, _)| p.name == caller.package);
        let allowed = own && self.am_may_access(uid, &uri, write);
        Some(Writer::new().int(if allowed { 0 } else { -1 }).data.clone())
    }

    /// Whether `uid` may read (or write) `uri` of the provider of its authority: its own
    /// package's provider, the provider's permission when it is exported, or a grant.
    pub(super) fn am_may_access(&self, uid: u32, uri: &str, write: bool) -> bool {
        let packages = &self.am.packages;
        let authority = Uri::parse(uri).host.unwrap_or("");
        let Some((p, c)) = packages.provider(authority) else {
            return false;
        };
        let permission = match write {
            true => c.write_permission.as_deref(),
            false => c.read_permission.as_deref(),
        };
        uid == p.uid
            || (c.exported() && packages.holds(uid, permission, Some(&p.name)))
            || self.am_has_grant(uid, uri, if write { GRANT_WRITE } else { GRANT_READ })
    }

    fn am_has_grant(&self, uid: u32, uri: &str, mode: u32) -> bool {
        self.am.grants.iter().any(|g| g.covers(uid, uri, mode))
    }

    /// `GRANT_URI(package, uri, modeFlags)`: status.
    pub(super) fn am_grant_uri(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let package = r.string()??;
        let uri = r.string()??;
        let mode = r.int()? as u32;
        let status = match self.am_grant(caller, &package, &uri, mode) {
            true => RESULT_OK,
            false => RESULT_DENIED,
        };
        Some(Writer::new().int(status).data.clone())
    }

    /// `REVOKE_URI(uri, modeFlags, package)`: the provider's package ends grants on `uri`
    /// (and below), every package's (`package` null) or only `package`'s.
    pub(super) fn am_revoke_uri(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let uri = r.string()??;
        let mode = r.int()? as u32 & (GRANT_READ | GRANT_WRITE);
        let package = r.string()?;
        let authority = Uri::parse(&uri).host.unwrap_or("").to_owned();
        let packages = &self.am.packages;
        let owns = packages
            .provider(&authority)
            .is_some_and(|(p, _)| p.name == caller.package);
        // Only that package's uid; an unknown package has no grants.
        let target = match package {
            Some(p) => match packages.get(&p) {
                Some(p) => Some(p.uid),
                None => return Some(Writer::new().int(i32::from(owns)).data.clone()),
            },
            None => None,
        };
        if owns {
            self.am.grants.retain_mut(|g| {
                if g.uri.starts_with(&uri) && target.is_none_or(|uid| g.uid == uid) {
                    g.mode &= !mode;
                }
                g.mode != 0
            });
        }
        Some(Writer::new().int(i32::from(owns)).data.clone())
    }

    /// Grants `package` `mode` on `uri` for `caller`, if `caller` may: the provider's own
    /// package when it allows grants, or a holder of that grant.
    fn am_grant(&mut self, caller: &Caller, package: &str, uri: &str, mode: u32) -> bool {
        let access = mode & (GRANT_READ | GRANT_WRITE);
        if access == 0 {
            return false;
        }
        let packages = &self.am.packages;
        let Some(target) = packages.get(package).map(|p| p.uid) else {
            return false;
        };
        let authority = Uri::parse(uri).host.unwrap_or("");
        let owner = packages
            .provider(authority)
            .is_some_and(|(p, c)| p.name == caller.package && c.flags & GRANT_URIS != 0);
        let prefix = mode & GRANT_PREFIX != 0;
        // A holder passes on only what it holds: a prefix grant only from a prefix grant (an
        // exact one would widen to everything below the URI).
        let has = |uid| {
            self.am
                .grants
                .iter()
                .any(|g| g.covers(uid, uri, access) && (g.prefix || !prefix))
        };
        if !owner && !has(caller.uid) {
            return false;
        }
        if has(target) {
            return true;
        }
        push(
            &mut self.am.grants,
            Grant {
                uid: target,
                source: caller.uid,
                uri: uri.to_owned(),
                mode: access,
                prefix,
            },
        );
        true
    }

    /// The grant flags of `intent` for its data URI, given to `package` it is delivered to.
    pub(super) fn am_grant_intent(&mut self, caller: &Caller, package: &str, intent: &Intent) {
        let mode = intent.flags & (GRANT_READ | GRANT_WRITE | GRANT_PREFIX);
        if mode & (GRANT_READ | GRANT_WRITE) == 0 || package == caller.package {
            return;
        }
        if let Some(uri) = intent.data.as_deref().filter(|d| d.starts_with("content:")) {
            self.am_grant(caller, package, uri, mode);
        }
    }
}

/// Adds `grant`, first dropping its granter's oldest when that one has [`GRANTS_MAX`].
fn push(grants: &mut Vec<Grant>, grant: Grant) {
    let mut from_source = grants
        .iter()
        .enumerate()
        .filter(|(_, g)| g.source == grant.source);
    if let Some((oldest, _)) = from_source.next()
        && from_source.count() + 1 >= GRANTS_MAX
    {
        grants.remove(oldest);
    }
    grants.push(grant);
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn a_granter_at_its_cap_drops_only_its_own_oldest_grant() {
        let grant = |source, n: usize| Grant {
            uid: 10_003,
            source,
            uri: format!("content://a/{n}"),
            mode: GRANT_READ,
            prefix: false,
        };
        let mut grants = vec![grant(10_001, 0)];
        for n in 0..GRANTS_MAX + 5 {
            push(&mut grants, grant(10_002, n));
        }
        assert_eq!(grants.len(), GRANTS_MAX + 1);
        assert_eq!(grants[0].source, 10_001, "another app's grant stays");
        assert_eq!(grants[1].uri, "content://a/5");
    }

    #[test]
    fn grants_cover_their_uris() {
        let g = Grant {
            uid: 10001,
            source: 10002,
            uri: "content://a/files/".into(),
            mode: GRANT_READ,
            prefix: true,
        };
        assert!(g.covers(10001, "content://a/files/x", GRANT_READ));
        assert!(!g.covers(10001, "content://a/files/x", GRANT_WRITE));
        assert!(!g.covers(10002, "content://a/files/x", GRANT_READ));
        // Whole segments only, and nothing that leads back out.
        assert!(!g.covers(10001, "content://a/files/../secret", GRANT_READ));
        assert!(!g.covers(10001, "content://a/files/x/%2E%2e/y", GRANT_READ));
        let dir = Grant {
            uri: "content://a/files".into(),
            ..g
        };
        assert!(dir.covers(10001, "content://a/files/x", GRANT_READ));
        assert!(dir.covers(10001, "content://a/files?q", GRANT_READ));
        assert!(!dir.covers(10001, "content://a/files2/x", GRANT_READ));
        let g = Grant {
            uri: "content://a/files/".into(),
            ..dir
        };
        let exact = Grant { prefix: false, ..g };
        assert!(!exact.covers(10001, "content://a/files/x", GRANT_READ));
        assert!(exact.covers(10001, "content://a/files/", GRANT_READ));
    }
}
