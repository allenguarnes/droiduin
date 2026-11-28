//! The account store, as AOSP's `AccountManagerService` databases keep it for one user:
//! accounts (type and name, in the order they were added) with their previous name, user
//! data and per-package visibility in `data/system_ce/0/accounts` (0600 text, rewritten
//! through a rename on every change), and their secrets (password, cached auth tokens) in
//! the keyring ([`Keyring`]; its fallback file beside it). Read on first use, and again
//! whenever the file is no longer the one this store last read or wrote: two brokers can serve
//! one prefix (apps started with different runtime dirs, a test's cage beside the desktop),
//! and each must build on what the other wrote rather than overwrite it. Every change rewrites
//! the file, secrets-only ones too, so the other broker notices those as well.
//!
//! Never in `data/system`, which every app's sandbox sees (the settings and the package
//! list are read there): the directory is the prefix's alone, as AOSP's `system_ce`. A
//! store an older Droiduin kept in `data/system` moves here when it is first read
//! ([`migrate`]).
//!
//! Text format (fields tab-separated and escaped as the component index):
//!
//! ```text
//! droiduin-accounts 1
//! account <type> <name>
//! previous <name>
//! data <key> <value>
//! visible <package> <visibility>
//! grant <uid> <tokenType>
//! ```
//!
//! A `grant` is the user's answer to Android's "grant credentials" prompt: that uid may get
//! the account's tokens of that type (AOSP's `grants` table).
//!
//! Secrets (a keyring item's value, or a section of the fallback file): `password <p>` and
//! `token <tokenType> <token>` lines.

use std::{
    fs,
    os::unix::fs::DirBuilderExt as _,
    path::{Path, PathBuf},
};

use system::index::{escape, unescape};

use super::keyring::{self, Keyring};

const MAGIC: &str = "droiduin-accounts 1";

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub(crate) struct Account {
    pub kind: String,
    pub name: String,
    pub previous_name: Option<String>,
    pub user_data: Vec<(String, String)>,
    pub visibility: Vec<(String, i32)>,
    /// The uids the user let have tokens of a type, as (uid, token type).
    pub grants: Vec<(u32, String)>,
    pub password: Option<String>,
    pub tokens: Vec<(String, String)>,
}

impl Account {
    pub fn new(kind: &str, name: &str) -> Account {
        Account {
            kind: kind.to_owned(),
            name: name.to_owned(),
            ..Account::default()
        }
    }

    pub fn is(&self, kind: &str, name: &str) -> bool {
        self.kind == kind && self.name == name
    }

    pub fn data(&self, key: &str) -> Option<&str> {
        lookup(&self.user_data, key)
    }

    pub fn token(&self, token_type: &str) -> Option<&str> {
        lookup(&self.tokens, token_type)
    }

    pub fn visibility(&self, package: &str) -> Option<i32> {
        self.visibility
            .iter()
            .find(|(p, _)| p == package)
            .map(|(_, v)| *v)
    }

    /// Whether the user let `uid` have this account's tokens of type `token_type`.
    pub fn granted(&self, uid: u32, token_type: &str) -> bool {
        self.grants
            .iter()
            .any(|(u, t)| *u == uid && t == token_type)
    }

    /// The secrets as text (empty: none).
    fn secrets(&self) -> String {
        let mut out = String::new();
        if let Some(p) = &self.password {
            line(&mut out, &["password", p]);
        }
        for (t, v) in &self.tokens {
            line(&mut out, &["token", t, v]);
        }
        out
    }

    fn set_secrets(&mut self, text: &str) {
        for l in text.lines() {
            let f: Vec<String> = l.split('\t').map(unescape).collect();
            match f.as_slice() {
                [k, p] if k == "password" => self.password = Some(p.clone()),
                [k, t, v] if k == "token" => {
                    set(&mut self.tokens, t, Some(v));
                }
                _ => {}
            }
        }
    }
}

fn lookup<'a>(pairs: &'a [(String, String)], key: &str) -> Option<&'a str> {
    pairs
        .iter()
        .find(|(k, _)| k == key)
        .map(|(_, v)| v.as_str())
}

/// Sets (or with `None` removes) `key` in `pairs`; whether it changed.
pub(crate) fn set(pairs: &mut Vec<(String, String)>, key: &str, value: Option<&str>) -> bool {
    let at = pairs.iter().position(|(k, _)| k == key);
    match (at, value) {
        (Some(i), Some(v)) if pairs[i].1 == v => false,
        (Some(i), Some(v)) => {
            pairs[i].1 = v.to_owned();
            true
        }
        (None, Some(v)) => {
            pairs.push((key.to_owned(), v.to_owned()));
            true
        }
        (Some(i), None) => {
            pairs.remove(i);
            true
        }
        (None, None) => false,
    }
}

fn line(out: &mut String, fields: &[&str]) {
    for (i, f) in fields.iter().enumerate() {
        if i > 0 {
            out.push('\t');
        }
        escape(f, out);
    }
    out.push('\n');
}

/// The files of a store.
const FILES: [&str; 2] = ["accounts", keyring::FILE];

/// Creates `dir` (0700) and the directories above it that are missing.
fn private_dir(dir: &Path) -> std::io::Result<()> {
    fs::DirBuilder::new()
        .recursive(true)
        .mode(0o700)
        .create(dir)
}

/// Moves a store an older Droiduin kept in `old` (`data/system`) to `dir`, unless `dir` has
/// one already.
pub(crate) fn migrate(old: &Path, dir: &Path) {
    if FILES.iter().any(|f| dir.join(f).exists()) {
        return;
    }
    for f in FILES {
        let from = old.join(f);
        if !from.exists() {
            continue;
        }
        if let Err(e) = private_dir(dir).and_then(|()| fs::rename(&from, dir.join(f))) {
            eprintln!("W/droiduin-system: {} not moved: {e}", from.display());
        }
    }
}

pub(crate) struct Store {
    /// `data/system_ce/0` of the prefix (`None`: nothing is written).
    dir: Option<PathBuf>,
    prefix: String,
    loaded: bool,
    /// Opened once there is an account (listing an empty store never touches D-Bus).
    keyring: Option<Keyring>,
    accounts: Vec<Account>,
    /// The accounts file as this store last read or wrote it.
    stamp: Option<Stamp>,
}

/// What tells one version of the accounts file from another: each write is a new file
/// (written beside it, then renamed over it), so a new inode.
#[derive(Clone, Copy, PartialEq, Eq)]
struct Stamp {
    dev: u64,
    ino: u64,
    mtime: i64,
    mtime_nsec: i64,
    len: u64,
}

impl Store {
    pub fn new(dir: Option<PathBuf>, prefix: String) -> Store {
        Store {
            dir,
            prefix,
            loaded: false,
            keyring: None,
            accounts: Vec::new(),
            stamp: None,
        }
    }

    /// The accounts file's current stamp; `None` when there is none.
    fn file_stamp(&self) -> Option<Stamp> {
        use std::os::unix::fs::MetadataExt as _;
        let m = fs::metadata(self.dir.as_ref()?.join("accounts")).ok()?;
        Some(Stamp {
            dev: m.dev(),
            ino: m.ino(),
            mtime: m.mtime(),
            mtime_nsec: m.mtime_nsec(),
            len: m.len(),
        })
    }

    /// The accounts, read on first use.
    pub fn all(&mut self) -> &[Account] {
        self.load();
        &self.accounts
    }

    pub fn find(&mut self, kind: &str, name: &str) -> Option<&Account> {
        self.load();
        self.accounts.iter().find(|a| a.is(kind, name))
    }

    /// Adds `account`; false if one of its type and name exists.
    pub fn add(&mut self, account: Account) -> bool {
        if self.find(&account.kind, &account.name).is_some() {
            return false;
        }
        let secrets = !account.secrets().is_empty();
        if secrets {
            // Before the account exists: what the keyring holds is read into the others only.
            self.open_keyring();
        }
        self.accounts.push(account);
        self.save();
        if secrets {
            self.save_secrets(self.accounts.len() - 1);
        }
        true
    }

    pub fn remove(&mut self, kind: &str, name: &str) -> bool {
        self.load();
        let Some(i) = self.accounts.iter().position(|a| a.is(kind, name)) else {
            return false;
        };
        let gone = self.accounts.remove(i);
        self.save();
        if !gone.secrets().is_empty() {
            self.put_secrets(&gone.kind, &gone.name, "");
        }
        true
    }

    /// Changes `account` with `change`, which says what it changed: (metadata, secrets).
    /// False when there is no such account.
    pub fn update(
        &mut self,
        kind: &str,
        name: &str,
        change: impl FnOnce(&mut Account) -> (bool, bool),
    ) -> bool {
        self.load();
        let Some(i) = self.accounts.iter().position(|a| a.is(kind, name)) else {
            return false;
        };
        let (meta, secrets) = change(&mut self.accounts[i]);
        // Secrets alone too: another broker of the prefix sees the file change.
        if meta || secrets {
            self.save();
        }
        if secrets {
            self.save_secrets(i);
        }
        true
    }

    /// Renames an account (its secrets move to the new name).
    pub fn rename(&mut self, kind: &str, name: &str, to: &str) -> bool {
        self.load();
        if self.accounts.iter().any(|a| a.is(kind, to)) {
            return false;
        }
        let Some(i) = self.accounts.iter().position(|a| a.is(kind, name)) else {
            return false;
        };
        let a = &mut self.accounts[i];
        a.previous_name = Some(std::mem::replace(&mut a.name, to.to_owned()));
        let had = !a.secrets().is_empty();
        self.save();
        if had {
            self.put_secrets(kind, name, "");
            self.save_secrets(i);
        }
        true
    }

    /// Reads the store, unless this store read or wrote the file as it is now.
    fn load(&mut self) {
        let stamp = self.file_stamp();
        if self.loaded && stamp == self.stamp {
            return;
        }
        self.loaded = true;
        self.stamp = stamp;
        if let Some(dir) = &self.dir {
            self.accounts = read(&dir.join("accounts"));
        }
        // The secrets as the keyring has them now (another broker may have written some).
        if let Some(keyring) = &mut self.keyring {
            for ((kind, name), text) in keyring.load() {
                if let Some(a) = self.accounts.iter_mut().find(|a| a.is(&kind, &name)) {
                    a.set_secrets(&text);
                }
            }
        } else if !self.accounts.is_empty() {
            self.open_keyring();
        }
    }

    /// Opens the keyring and reads every account's secrets from it.
    fn open_keyring(&mut self) -> &mut Keyring {
        if self.keyring.is_none() {
            let mut keyring = Keyring::open(self.dir.as_deref(), &self.prefix);
            for ((kind, name), text) in keyring.load() {
                if let Some(a) = self.accounts.iter_mut().find(|a| a.is(&kind, &name)) {
                    a.set_secrets(&text);
                }
            }
            self.keyring = Some(keyring);
        }
        self.keyring.as_mut().expect("opened")
    }

    fn save(&mut self) {
        let Some(dir) = &self.dir else { return };
        let mut text = String::from(MAGIC);
        text.push('\n');
        for a in &self.accounts {
            line(&mut text, &["account", &a.kind, &a.name]);
            if let Some(p) = &a.previous_name {
                line(&mut text, &["previous", p]);
            }
            for (k, v) in &a.user_data {
                line(&mut text, &["data", k, v]);
            }
            for (p, v) in &a.visibility {
                line(&mut text, &["visible", p, &v.to_string()]);
            }
            for (uid, t) in &a.grants {
                line(&mut text, &["grant", &uid.to_string(), t]);
            }
        }
        let r = private_dir(dir)
            .and_then(|()| keyring::write_private(&dir.join("accounts"), text.as_bytes()));
        if let Err(e) = r {
            eprintln!("W/droiduin-system: accounts not stored: {e}");
        }
        self.stamp = self.file_stamp();
    }

    fn save_secrets(&mut self, i: usize) {
        let a = &self.accounts[i];
        let (kind, name, text) = (a.kind.clone(), a.name.clone(), a.secrets());
        self.put_secrets(&kind, &name, &text);
    }

    fn put_secrets(&mut self, kind: &str, name: &str, text: &str) {
        let all: Vec<(keyring::Key, String)> = self
            .accounts
            .iter()
            .map(|a| ((a.kind.clone(), a.name.clone()), a.secrets()))
            .collect();
        self.open_keyring()
            .put(&(kind.to_owned(), name.to_owned()), text, &all);
    }
}

fn read(path: &Path) -> Vec<Account> {
    let Ok(text) = fs::read_to_string(path) else {
        return Vec::new();
    };
    let mut lines = text.lines();
    if lines.next() != Some(MAGIC) {
        eprintln!(
            "W/droiduin-system: {} is not an account store",
            path.display()
        );
        return Vec::new();
    }
    let mut out: Vec<Account> = Vec::new();
    for l in lines {
        let f: Vec<String> = l.split('\t').map(unescape).collect();
        match f.as_slice() {
            [k, t, n] if k == "account" => out.push(Account::new(t, n)),
            [k, p] if k == "previous" => {
                if let Some(a) = out.last_mut() {
                    a.previous_name = Some(p.clone());
                }
            }
            [k, key, v] if k == "data" => {
                if let Some(a) = out.last_mut() {
                    a.user_data.push((key.clone(), v.clone()));
                }
            }
            [k, p, v] if k == "visible" => {
                if let (Some(a), Ok(v)) = (out.last_mut(), v.parse()) {
                    a.visibility.push((p.clone(), v));
                }
            }
            [k, uid, t] if k == "grant" => {
                if let (Some(a), Ok(uid)) = (out.last_mut(), uid.parse()) {
                    a.grants.push((uid, t.clone()));
                }
            }
            _ => {}
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn persists_metadata_and_secrets() {
        let dir = std::env::temp_dir().join(format!("droiduin-accounts-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        // SAFETY: tests of this module are the only ones reading it.
        unsafe { std::env::set_var("DROIDUIN_KEYRING", "file") };
        let mut s = Store::new(Some(dir.clone()), "/p".into());
        let mut a = Account::new("t", "ada\tx");
        a.password = Some("secret".into());
        a.user_data.push(("k".into(), "v".into()));
        assert!(s.add(a));
        assert!(!s.add(Account::new("t", "ada\tx")));
        assert!(s.update("t", "ada\tx", |a| {
            set(&mut a.tokens, "scope", Some("tok"));
            a.visibility.push(("com.x".into(), 1));
            a.grants.push((10_002, "scope".into()));
            (true, true)
        }));
        assert!(s.rename("t", "ada\tx", "bob"));
        let mut again = Store::new(Some(dir.clone()), "/p".into());
        let b = again.find("t", "bob").unwrap().clone();
        assert_eq!(b.previous_name.as_deref(), Some("ada\tx"));
        assert_eq!(b.password.as_deref(), Some("secret"));
        assert_eq!(b.token("scope"), Some("tok"));
        assert_eq!(b.data("k"), Some("v"));
        assert_eq!(b.visibility("com.x"), Some(1));
        assert!(b.granted(10_002, "scope") && !b.granted(10_003, "scope"));
        // Secrets never land in the metadata file.
        let meta = fs::read_to_string(dir.join("accounts")).unwrap();
        assert!(!meta.contains("secret") && !meta.contains("tok"));
        assert!(again.remove("t", "bob"));
        assert!(Store::new(Some(dir.clone()), "/p".into()).all().is_empty());
        fs::remove_dir_all(&dir).unwrap();
    }

    /// Two brokers serving one prefix: each builds on the other's changes, never overwrites
    /// them with the store it read first.
    #[test]
    fn two_stores_of_one_prefix_see_each_others_changes() {
        let dir = std::env::temp_dir().join(format!("droiduin-accounts-2-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        // SAFETY: tests of this module are the only ones reading it.
        unsafe { std::env::set_var("DROIDUIN_KEYRING", "file") };
        let mut a = Store::new(Some(dir.clone()), "/p".into());
        let mut b = Store::new(Some(dir.clone()), "/p".into());
        assert!(a.add(Account::new("t", "ada")));
        assert!(b.all().len() == 1 && b.add(Account::new("t", "bob")));
        assert!(a.add(Account::new("t", "carol")));
        let names =
            |s: &mut Store| -> Vec<String> { s.all().iter().map(|a| a.name.clone()).collect() };
        assert_eq!(names(&mut b), ["ada", "bob", "carol"]);
        // A secret alone (a cached token) reaches the other, and its next write keeps it.
        assert!(a.update("t", "ada", |a| {
            set(&mut a.tokens, "scope", Some("tok"));
            (false, true)
        }));
        assert_eq!(
            b.find("t", "ada").and_then(|a| a.token("scope")),
            Some("tok")
        );
        assert!(b.update("t", "bob", |a| {
            a.password = Some("pw".into());
            (false, true)
        }));
        let mut fresh = Store::new(Some(dir.clone()), "/p".into());
        assert_eq!(
            fresh.find("t", "ada").and_then(|a| a.token("scope")),
            Some("tok")
        );
        assert_eq!(
            fresh
                .find("t", "bob")
                .and_then(|a| a.password.clone())
                .as_deref(),
            Some("pw")
        );
        assert!(b.remove("t", "carol"));
        assert_eq!(names(&mut a), ["ada", "bob"]);
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn an_old_store_leaves_the_directory_apps_see() {
        use std::os::unix::fs::PermissionsExt as _;
        let root =
            std::env::temp_dir().join(format!("droiduin-accounts-mv-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        // SAFETY: tests of this module are the only ones reading it.
        unsafe { std::env::set_var("DROIDUIN_KEYRING", "file") };
        let (old, dir) = (root.join("data/system"), root.join("data/system_ce/0"));
        fs::create_dir_all(&old).unwrap();
        fs::write(
            old.join("accounts"),
            "droiduin-accounts 1\naccount\tt\tada\n",
        )
        .unwrap();
        fs::write(old.join(keyring::FILE), "secrets").unwrap();
        fs::write(old.join("settings.toml"), "").unwrap();
        migrate(&old, &dir);
        assert!(!old.join("accounts").exists() && !old.join(keyring::FILE).exists());
        assert!(old.join("settings.toml").exists());
        assert_eq!(
            fs::read_to_string(dir.join(keyring::FILE)).unwrap(),
            "secrets"
        );
        let mode = fs::metadata(root.join("data/system_ce"))
            .unwrap()
            .permissions()
            .mode();
        assert_eq!(mode & 0o777, 0o700);
        let mut s = Store::new(Some(dir.clone()), "/p".into());
        assert!(s.find("t", "ada").is_some());
        // A store there already is never replaced by an old one.
        fs::write(old.join("accounts"), "droiduin-accounts 1\n").unwrap();
        migrate(&old, &dir);
        assert!(old.join("accounts").exists());
        assert!(
            Store::new(Some(dir), "/p".into())
                .find("t", "ada")
                .is_some()
        );
        fs::remove_dir_all(&root).unwrap();
    }
}
