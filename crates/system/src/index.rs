//! A package's component index, `data/app/<pkg>/components`: what the broker's activity
//! manager needs from its manifest to reach it from other apps, written at install
//! (`droiduin install`, from the binary manifests of its base APK and feature splits) and read by the broker and by package
//! visibility (`crate::visibility`). Its target API, `<queries>` and whether it is
//! force-queryable, the permissions it defines and requests, and its activities, services, receivers and providers with
//! their `exported`, `enabled`, `permission` and process, intent filters and, for
//! providers, authorities and read/write permissions.
//!
//! Text, one record per line, fields separated by tabs (`\t`, `\n` and `\\` escaped as in
//! `packages.list`); a line's first field says what it is, and lines after a component (its
//! filters, their elements) belong to it:
//!
//! ```text
//! droiduin-components 3
//! sdk <targetSdkVersion>
//! force-queryable                  (<application android:forceQueryable="true">)
//! permission <name> <protectionLevel>
//! uses <name>
//! query <package> / query-authority <authority> / query-intent (then its filter elements)
//! <activity|service|receiver|provider> <class> <flags> <permission|-> <process>
//! authority <name>                 (provider)
//! read <permission> / write <permission>   (provider)
//! filter <priority> [verify]       (verify: android:autoVerify)
//! action <a> / category <c> / scheme <s> / type <mime>
//! host <host> <port|-1>
//! path <literal|prefix|glob|suffix> <path>
//! authenticator <type> <label> <icon> <smallIcon> <preferences> <customTokens 0|1>  (service)
//! overlay <target package> <action>    (<application><meta-data android:name="droiduin.overlay">)
//! ```
//!
//! An `authenticator` line is a service's `android.accounts.AccountAuthenticator` meta-data
//! (its `<account-authenticator>` XML, resolved at install): the account type it manages,
//! the resource ids of its label, icons and preferences, and `android:customTokens`.
//!
//! An `overlay` line is one pair of the application's `droiduin.overlay` meta-data: this
//! package (a component, installed by `droiduin component install`) replaces another
//! package's service of that action for every app (`crate::broker`'s activity manager).
//!
//! `<flags>` is a sum of [`EXPORTED`], [`ENABLED`], [`GRANT_URIS`] and [`ISOLATED`]. Unknown
//! lines are skipped (later versions may add some), so a reader never fails on a newer file.

use std::{fs, io, path::Path};

use crate::intent::{Filter, Intent, PathKind};

/// The index's file name in the app dir.
pub const FILE: &str = "components";
const MAGIC: &str = "droiduin-components 7";
/// Older versions are read, and rewritten by `droiduin`: version 1 files lack `sdk` and
/// `authenticator` lines, version 2 files `force-queryable`, version 3 files [`ISOLATED`],
/// version 4 files a filter's `verify`, version 5 files `overlay` lines, version 6 files the
/// components of feature splits (`split_<name>.apk`, whose `<application>` children join the
/// package's, as AOSP `ParsingPackageUtils.parseSplitApplication` merges them).
const MAGIC_V1: &str = "droiduin-components 1";
const MAGIC_V2: &str = "droiduin-components 2";
const MAGIC_V3: &str = "droiduin-components 3";
const MAGIC_V4: &str = "droiduin-components 4";
const MAGIC_V5: &str = "droiduin-components 5";
const MAGIC_V6: &str = "droiduin-components 6";

/// The permission guarding an autofill service, which only the system holds.
pub const BIND_AUTOFILL_SERVICE: &str = "android.permission.BIND_AUTOFILL_SERVICE";
/// `AutofillService.SERVICE_INTERFACE`.
pub const AUTOFILL_SERVICE_ACTION: &str = "android.service.autofill.AutofillService";
/// The permission guarding a credential provider, which only the system holds.
pub const BIND_CREDENTIAL_PROVIDER_SERVICE: &str =
    "android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE";
/// `CredentialProviderService.SERVICE_INTERFACE`.
pub const CREDENTIAL_PROVIDER_ACTION: &str =
    "android.service.credentials.CredentialProviderService";
/// `CredentialProviderService.SYSTEM_SERVICE_INTERFACE`: a provider the system binds without
/// the user enabling it, when its package is a system one (microG's `GoogleIdService`).
pub const SYSTEM_CREDENTIAL_PROVIDER_ACTION: &str =
    "android.service.credentials.system.CredentialProviderService";

/// Most processes an app gets: the main one and [`Index::processes`].
pub const MAX_PROCESSES: usize = 16;

/// `android:exported` (with Android's default: true when the component has filters).
pub const EXPORTED: u32 = 1;
/// `android:enabled` (and the application's).
pub const ENABLED: u32 = 2;
/// `<provider android:grantUriPermissions>`.
pub const GRANT_URIS: u32 = 4;
/// `<service android:isolatedProcess>`: each binding instance runs in an isolated process of
/// its own, never in the process its `android:process` names.
pub const ISOLATED: u32 = 8;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum Kind {
    Activity,
    Service,
    Receiver,
    Provider,
}

impl Kind {
    fn name(self) -> &'static str {
        match self {
            Kind::Activity => "activity",
            Kind::Service => "service",
            Kind::Receiver => "receiver",
            Kind::Provider => "provider",
        }
    }

    fn parse(s: &str) -> Option<Kind> {
        Some(match s {
            "activity" => Kind::Activity,
            "service" => Kind::Service,
            "receiver" => Kind::Receiver,
            "provider" => Kind::Provider,
            _ => return None,
        })
    }
}

/// `<permission>`: a permission the package defines.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct PermissionDef {
    pub name: String,
    /// `android:protectionLevel` (`PermissionInfo.PROTECTION_*` base and flags).
    pub protection: u32,
}

/// A service's `<account-authenticator>`.
#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Authenticator {
    pub account_type: String,
    /// Resource ids (0 when not set).
    pub label: u32,
    pub icon: u32,
    pub small_icon: u32,
    pub preferences: u32,
    /// `android:customTokens`: the authenticator caches tokens itself.
    pub custom_tokens: bool,
}

#[derive(Clone, Debug, PartialEq, Eq)]
pub struct Component {
    pub kind: Kind,
    /// Fully qualified class name.
    pub name: String,
    pub flags: u32,
    /// `android:permission`: what a caller needs.
    pub permission: Option<String>,
    /// Its process name (the package's own when not set).
    pub process: String,
    pub filters: Vec<Filter>,
    /// Providers: authorities, `android:readPermission`, `android:writePermission`.
    pub authorities: Vec<String>,
    pub read_permission: Option<String>,
    pub write_permission: Option<String>,
    /// Services: the account authenticator it is.
    pub authenticator: Option<Authenticator>,
}

impl Component {
    pub fn exported(&self) -> bool {
        self.flags & EXPORTED != 0
    }

    pub fn enabled(&self) -> bool {
        self.flags & ENABLED != 0
    }

    pub fn isolated(&self) -> bool {
        self.flags & ISOLATED != 0
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Index {
    /// `android:targetSdkVersion` (0: unknown, a version 1 file).
    pub target_sdk: u32,
    /// `<application android:forceQueryable>` (it counts only for system packages).
    pub force_queryable: bool,
    pub permissions: Vec<PermissionDef>,
    /// `<uses-permission>` names.
    pub uses: Vec<String>,
    /// `<queries>`: `<package>` names, `<provider>` authorities, and `<intent>`s (as filters).
    pub queries: Vec<String>,
    pub query_authorities: Vec<String>,
    pub query_intents: Vec<Filter>,
    /// The pairs of the application's `droiduin.overlay` meta-data, `<target package>
    /// <action>`: this package's service taking that action replaces the target package's
    /// service for other apps (a component's, `crate::broker`).
    pub overlays: Vec<(String, String)>,
    pub components: Vec<Component>,
}

impl Index {
    /// The component of `kind` named `name`.
    pub fn component(&self, kind: Kind, name: &str) -> Option<&Component> {
        self.components
            .iter()
            .find(|c| c.kind == kind && c.name == name)
    }

    /// The app's autofill services, as Android's `AutofillServiceInfo` finds them: enabled
    /// services guarded by `android.permission.BIND_AUTOFILL_SERVICE` that take the
    /// `android.service.autofill.AutofillService` action.
    pub fn autofill_services(&self) -> impl Iterator<Item = &Component> {
        self.system_bound(BIND_AUTOFILL_SERVICE, AUTOFILL_SERVICE_ACTION)
    }

    /// The app's credential providers, as Android's `CredentialProviderInfoFactory` finds
    /// them: enabled services guarded by `android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE`
    /// that take the `android.service.credentials.CredentialProviderService` action.
    pub fn credential_providers(&self) -> impl Iterator<Item = &Component> {
        self.system_bound(BIND_CREDENTIAL_PROVIDER_SERVICE, CREDENTIAL_PROVIDER_ACTION)
    }

    /// The app's system credential providers, as Android's
    /// `CredentialProviderInfoFactory.getAvailableSystemServices` finds them: enabled services
    /// guarded by `android.permission.BIND_CREDENTIAL_PROVIDER_SERVICE` that take the
    /// `android.service.credentials.system.CredentialProviderService` action. Only a system
    /// package's are bound.
    pub fn system_credential_providers(&self) -> impl Iterator<Item = &Component> {
        self.system_bound(
            BIND_CREDENTIAL_PROVIDER_SERVICE,
            SYSTEM_CREDENTIAL_PROVIDER_ACTION,
        )
    }

    /// The app's pickers: enabled, exported activities that an implicit `ACTION_PICK` of
    /// pictures or videos (`image/*`, `video/*`) or `ACTION_GET_CONTENT` of anything reaches
    /// (a filter with `CATEGORY_DEFAULT` that matches it), as other apps' picks would find
    /// them. The user may choose one app's to pick for every app (`droiduin.picker_app`).
    pub fn pickers(&self) -> impl Iterator<Item = &Component> {
        let ask = |action: &str, mime: &str| Intent {
            action: Some(action.into()),
            mime: Some(mime.into()),
            ..Intent::default()
        };
        let asks = [
            ask("android.intent.action.PICK", "image/*"),
            ask("android.intent.action.PICK", "video/*"),
            ask("android.intent.action.GET_CONTENT", "*/*"),
        ];
        self.components.iter().filter(move |c| {
            c.kind == Kind::Activity
                && c.enabled()
                && c.exported()
                && c.filters
                    .iter()
                    .any(|f| asks.iter().any(|i| f.matches(i, true)))
        })
    }

    /// Enabled services guarded by `permission` that take `action`.
    fn system_bound<'a>(
        &'a self,
        permission: &'a str,
        action: &'a str,
    ) -> impl Iterator<Item = &'a Component> {
        self.components.iter().filter(move |c| {
            c.kind == Kind::Service
                && c.enabled()
                && c.permission.as_deref() == Some(permission)
                && c.filters
                    .iter()
                    .any(|f| f.actions.iter().any(|a| a == action))
        })
    }

    /// The app's processes besides the main one: the `android:process` names of its
    /// activities, services and providers, without repeats, in index order, at most
    /// [`MAX_PROCESSES`]` - 1`. Components of any further name, and receivers of a name
    /// nothing else has, run in the main process; isolated services name no process (each
    /// instance gets one of its own). The main process has the package's name;
    /// when nothing runs under that name (`<application android:process>` renamed it), it is
    /// the process most components name.
    pub fn processes(&self, package: &str) -> Vec<&str> {
        let mut names: Vec<(&str, usize)> = Vec::new();
        for c in &self.components {
            if c.kind == Kind::Receiver || c.process.is_empty() || c.isolated() {
                continue;
            }
            match names.iter_mut().find(|(n, _)| *n == c.process) {
                Some(n) => n.1 += 1,
                None => names.push((&c.process, 1)),
            }
        }
        let main = match names.iter().any(|(n, _)| *n == package) {
            true => package,
            false => names
                .iter()
                .max_by_key(|(_, count)| *count)
                .map_or(package, |(n, _)| n),
        };
        names
            .iter()
            .map(|(n, _)| *n)
            .filter(|n| *n != main)
            .take(MAX_PROCESSES - 1)
            .collect()
    }

    /// The index as file text.
    pub fn to_text(&self) -> String {
        let mut out = String::with_capacity(256 + self.components.len() * 128);
        out.push_str(MAGIC);
        out.push('\n');
        let mut line = |fields: &[&str]| {
            for (i, f) in fields.iter().enumerate() {
                if i > 0 {
                    out.push('\t');
                }
                escape(f, &mut out);
            }
            out.push('\n');
        };
        line(&["sdk", &self.target_sdk.to_string()]);
        if self.force_queryable {
            line(&["force-queryable"]);
        }
        for p in &self.permissions {
            line(&["permission", &p.name, &p.protection.to_string()]);
        }
        for u in &self.uses {
            line(&["uses", u]);
        }
        for q in &self.queries {
            line(&["query", q]);
        }
        for q in &self.query_authorities {
            line(&["query-authority", q]);
        }
        for f in &self.query_intents {
            line(&["query-intent"]);
            filter_lines(f, &mut line);
        }
        for (target, action) in &self.overlays {
            line(&["overlay", target, action]);
        }
        for c in &self.components {
            line(&[
                c.kind.name(),
                &c.name,
                &c.flags.to_string(),
                c.permission.as_deref().unwrap_or("-"),
                &c.process,
            ]);
            for a in &c.authorities {
                line(&["authority", a]);
            }
            if let Some(p) = &c.read_permission {
                line(&["read", p]);
            }
            if let Some(p) = &c.write_permission {
                line(&["write", p]);
            }
            if let Some(a) = &c.authenticator {
                line(&[
                    "authenticator",
                    &a.account_type,
                    &a.label.to_string(),
                    &a.icon.to_string(),
                    &a.small_icon.to_string(),
                    &a.preferences.to_string(),
                    if a.custom_tokens { "1" } else { "0" },
                ]);
            }
            for f in &c.filters {
                let priority = f.priority.to_string();
                match f.auto_verify {
                    true => line(&["filter", &priority, "verify"]),
                    false => line(&["filter", &priority]),
                }
                filter_lines(f, &mut line);
            }
        }
        out
    }

    /// Reads index text; `None` when it is not one.
    pub fn parse(text: &str) -> Option<Index> {
        let mut lines = text.lines();
        if !matches!(
            lines.next()?,
            MAGIC | MAGIC_V6 | MAGIC_V5 | MAGIC_V4 | MAGIC_V3 | MAGIC_V2 | MAGIC_V1
        ) {
            return None;
        }
        let mut index = Index::default();
        let mut fields = Vec::with_capacity(5);
        // Whether filter elements go to the last `<queries><intent>` (else the last component's
        // last filter).
        let mut in_query = false;
        for line in lines {
            fields.clear();
            fields.extend(line.split('\t').map(unescape));
            let f = |i: usize| fields.get(i).map(String::as_str);
            match (f(0).unwrap_or(""), f(1)) {
                ("permission", Some(name)) => index.permissions.push(PermissionDef {
                    name: name.to_owned(),
                    protection: f(2).and_then(|p| p.parse().ok()).unwrap_or(0),
                }),
                ("sdk", Some(v)) => index.target_sdk = v.parse().unwrap_or(0),
                ("force-queryable", _) => index.force_queryable = true,
                ("uses", Some(name)) => index.uses.push(name.to_owned()),
                ("query", Some(name)) => index.queries.push(name.to_owned()),
                ("query-authority", Some(name)) => index.query_authorities.push(name.to_owned()),
                ("query-intent", _) => {
                    in_query = true;
                    index.query_intents.push(Filter::default());
                }
                ("overlay", Some(target)) => {
                    match f(2) {
                        Some(action) if !action.is_empty() && !target.is_empty() => {
                            index.overlays.push((target.to_owned(), action.to_owned()))
                        }
                        // A malformed pair (no action, no target) says nothing: ignore it.
                        _ => {}
                    }
                }
                (kind, Some(name)) if Kind::parse(kind).is_some() => {
                    in_query = false;
                    index.components.push(Component {
                        kind: Kind::parse(kind)?,
                        name: name.to_owned(),
                        flags: f(2).and_then(|v| v.parse().ok()).unwrap_or(0),
                        permission: f(3).filter(|p| *p != "-").map(str::to_owned),
                        process: f(4).unwrap_or("").to_owned(),
                        filters: Vec::new(),
                        authorities: Vec::new(),
                        read_permission: None,
                        write_permission: None,
                        authenticator: None,
                    })
                }
                ("authenticator", Some(t)) => {
                    let id = |i| f(i).and_then(|v| v.parse().ok()).unwrap_or(0);
                    let a = Authenticator {
                        account_type: t.to_owned(),
                        label: id(2),
                        icon: id(3),
                        small_icon: id(4),
                        preferences: id(5),
                        custom_tokens: f(6) == Some("1"),
                    };
                    if let Some(c) = index.components.last_mut() {
                        c.authenticator = Some(a);
                    }
                }
                ("authority", Some(a)) => {
                    if let Some(c) = index.components.last_mut() {
                        c.authorities.push(a.to_owned());
                    }
                }
                ("read", Some(p)) => {
                    if let Some(c) = index.components.last_mut() {
                        c.read_permission = Some(p.to_owned());
                    }
                }
                ("write", Some(p)) => {
                    if let Some(c) = index.components.last_mut() {
                        c.write_permission = Some(p.to_owned());
                    }
                }
                ("filter", priority) => {
                    in_query = false;
                    if let Some(c) = index.components.last_mut() {
                        c.filters.push(Filter {
                            priority: priority.and_then(|p| p.parse().ok()).unwrap_or(0),
                            auto_verify: f(2) == Some("verify"),
                            ..Filter::default()
                        });
                    }
                }
                (key, Some(v)) => {
                    let filter = match in_query {
                        true => index.query_intents.last_mut(),
                        false => index
                            .components
                            .last_mut()
                            .and_then(|c| c.filters.last_mut()),
                    };
                    let Some(filter) = filter else { continue };
                    match key {
                        "action" => filter.actions.push(v.to_owned()),
                        "category" => filter.categories.push(v.to_owned()),
                        "scheme" => filter.schemes.push(v.to_owned()),
                        "type" => filter.types.push(v.to_owned()),
                        "host" => filter.hosts.push((
                            v.to_owned(),
                            f(2).and_then(|p| p.parse().ok()).unwrap_or(-1),
                        )),
                        "path" => {
                            if let (Some(kind), Some(path)) = (PathKind::parse(v), f(2)) {
                                filter.paths.push((kind, path.to_owned()));
                            }
                        }
                        _ => {}
                    }
                }
                _ => {}
            }
        }
        Some(index)
    }

    /// Whether `app_dir`'s index file is of the current version.
    pub fn current(app_dir: &Path) -> bool {
        use io::BufRead as _;
        let Ok(file) = fs::File::open(app_dir.join(FILE)) else {
            return false;
        };
        let mut first = String::new();
        io::BufReader::new(file).read_line(&mut first).is_ok() && first.trim_end() == MAGIC
    }

    /// Reads `app_dir`'s index; an empty one when there is none (or it is unreadable).
    pub fn read(app_dir: &Path) -> Index {
        fs::read_to_string(app_dir.join(FILE))
            .ok()
            .and_then(|t| Index::parse(&t))
            .unwrap_or_default()
    }

    /// Writes the index to `app_dir` (replaced by rename: readers never see half a file).
    pub fn write(&self, app_dir: &Path) -> io::Result<()> {
        let tmp = app_dir.join(".components.tmp");
        fs::write(&tmp, self.to_text())?;
        fs::rename(tmp, app_dir.join(FILE))
    }
}

/// A filter's element lines.
fn filter_lines(f: &Filter, line: &mut impl FnMut(&[&str])) {
    for a in &f.actions {
        line(&["action", a]);
    }
    for a in &f.categories {
        line(&["category", a]);
    }
    for a in &f.schemes {
        line(&["scheme", a]);
    }
    for (host, port) in &f.hosts {
        line(&["host", host, &port.to_string()]);
    }
    for (kind, path) in &f.paths {
        line(&["path", kind.name(), path]);
    }
    for a in &f.types {
        line(&["type", a]);
    }
}

/// Appends `s` to `out` as a tab-separated field (`\t`, `\n`, `\\` escaped); also the
/// format of the broker's account files.
pub fn escape(s: &str, out: &mut String) {
    for c in s.chars() {
        match c {
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\\' => out.push_str("\\\\"),
            c => out.push(c),
        }
    }
}

/// A field [`escape`] wrote.
pub fn unescape(s: &str) -> String {
    if !s.contains('\\') {
        return s.to_owned();
    }
    let mut out = String::with_capacity(s.len());
    let mut chars = s.chars();
    while let Some(c) = chars.next() {
        if c != '\\' {
            out.push(c);
            continue;
        }
        match chars.next() {
            Some('t') => out.push('\t'),
            Some('n') => out.push('\n'),
            Some(c) => out.push(c),
            None => {}
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn in_process(kind: Kind, process: &str) -> Component {
        Component {
            kind,
            name: "C".into(),
            flags: ENABLED,
            permission: None,
            process: process.into(),
            filters: Vec::new(),
            authorities: Vec::new(),
            read_permission: None,
            write_permission: None,
            authenticator: None,
        }
    }

    #[test]
    fn finds_autofill_services() {
        let filter = |action: &str| Filter {
            actions: vec![action.into()],
            ..Filter::default()
        };
        let service = |name: &str, permission: Option<&str>, flags: u32, action: &str| Component {
            name: name.into(),
            permission: permission.map(Into::into),
            flags,
            filters: vec![filter(action)],
            ..in_process(Kind::Service, "p")
        };
        let index = Index {
            components: vec![
                service(
                    "p.Fill",
                    Some(BIND_AUTOFILL_SERVICE),
                    ENABLED,
                    AUTOFILL_SERVICE_ACTION,
                ),
                service("p.Open", None, ENABLED, AUTOFILL_SERVICE_ACTION),
                service(
                    "p.Off",
                    Some(BIND_AUTOFILL_SERVICE),
                    0,
                    AUTOFILL_SERVICE_ACTION,
                ),
                service("p.Ime", Some(BIND_AUTOFILL_SERVICE), ENABLED, "x.Y"),
            ],
            ..Index::default()
        };
        let names: Vec<&str> = index.autofill_services().map(|c| c.name.as_str()).collect();
        assert_eq!(names, ["p.Fill"]);
    }

    #[test]
    fn finds_credential_providers() {
        let service = |name: &str, permission: Option<&str>, action: &str| Component {
            name: name.into(),
            permission: permission.map(Into::into),
            flags: ENABLED,
            filters: vec![Filter {
                actions: vec![action.into()],
                ..Filter::default()
            }],
            ..in_process(Kind::Service, "p")
        };
        let bind = Some(BIND_CREDENTIAL_PROVIDER_SERVICE);
        let index = Index {
            components: vec![
                service("p.Keys", bind, CREDENTIAL_PROVIDER_ACTION),
                service("p.Open", None, CREDENTIAL_PROVIDER_ACTION),
                service(
                    "p.Fill",
                    Some(BIND_AUTOFILL_SERVICE),
                    CREDENTIAL_PROVIDER_ACTION,
                ),
                service("p.Id", bind, SYSTEM_CREDENTIAL_PROVIDER_ACTION),
                service("p.OpenId", None, SYSTEM_CREDENTIAL_PROVIDER_ACTION),
            ],
            ..Index::default()
        };
        let names = |found: &mut dyn Iterator<Item = &Component>| -> Vec<String> {
            found.map(|c| c.name.clone()).collect()
        };
        assert_eq!(names(&mut index.credential_providers()), ["p.Keys"]);
        assert_eq!(names(&mut index.system_credential_providers()), ["p.Id"]);
    }

    #[test]
    fn finds_pickers() {
        let filter = |action: &str, default: bool, types: &[&str]| Filter {
            actions: vec![action.into()],
            categories: match default {
                true => vec!["android.intent.category.DEFAULT".into()],
                false => Vec::new(),
            },
            types: types.iter().map(|t| (*t).into()).collect(),
            ..Filter::default()
        };
        let activity = |name: &str, flags: u32, f: Filter| Component {
            name: name.into(),
            flags,
            filters: vec![f],
            ..in_process(Kind::Activity, "p")
        };
        let pick = "android.intent.action.PICK";
        let get = "android.intent.action.GET_CONTENT";
        let on = ENABLED | EXPORTED;
        let index = Index {
            components: vec![
                activity("p.Gallery", on, filter(pick, true, &["image/*"])),
                activity("p.Clips", on, filter(pick, true, &["video/mp4"])),
                activity("p.Files", on, filter(get, true, &["*/*"])),
                activity(
                    "p.Contacts",
                    on,
                    filter(pick, true, &["vnd.android.cursor.dir/contact"]),
                ),
                activity("p.NoDefault", on, filter(pick, false, &["image/*"])),
                activity("p.Private", ENABLED, filter(pick, true, &["image/*"])),
                activity("p.Off", EXPORTED, filter(get, true, &["image/*"])),
            ],
            ..Index::default()
        };
        let names: Vec<&str> = index.pickers().map(|c| c.name.as_str()).collect();
        assert_eq!(names, ["p.Gallery", "p.Clips", "p.Files"]);
    }

    #[test]
    fn lists_processes() {
        let mut index = Index {
            components: vec![
                in_process(Kind::Activity, "p"),
                in_process(Kind::Service, "p:work"),
                in_process(Kind::Activity, "p:ui"),
                in_process(Kind::Provider, "p:work"),
                in_process(Kind::Receiver, "p:push"),
                in_process(Kind::Provider, "other.name"),
            ],
            ..Index::default()
        };
        assert_eq!(index.processes("p"), ["p:work", "p:ui", "other.name"]);
        // An application-wide process name is the main process.
        for c in &mut index.components {
            if c.process == "p" || c.process == "p:work" {
                c.process = "renamed".into();
            }
        }
        assert_eq!(index.processes("p"), ["p:ui", "other.name"]);
        index.components = (0..40)
            .map(|i| in_process(Kind::Service, &format!("p:{i}")))
            .collect();
        index.components.push(in_process(Kind::Activity, "p"));
        assert_eq!(index.processes("p").len(), MAX_PROCESSES - 1);
        // An isolated service's process name is no process of the app's.
        let mut isolated = in_process(Kind::Service, "p:sandboxed");
        isolated.flags |= ISOLATED;
        index.components = vec![in_process(Kind::Activity, "p"), isolated];
        assert!(index.processes("p").is_empty());
    }

    #[test]
    fn round_trips() {
        let index = Index {
            target_sdk: 35,
            force_queryable: true,
            permissions: vec![PermissionDef {
                name: "com.example.READ".into(),
                protection: 2,
            }],
            uses: vec!["android.permission.INTERNET".into()],
            queries: vec!["com.other".into()],
            query_authorities: vec!["com.other.files".into()],
            query_intents: vec![Filter {
                actions: vec!["q.ACTION".into()],
                ..Filter::default()
            }],
            overlays: vec![("com.other".into(), "x.Service".into())],
            components: vec![
                Component {
                    kind: Kind::Service,
                    name: "com.example.S".into(),
                    flags: EXPORTED | ENABLED,
                    permission: Some("com.example.BIND".into()),
                    process: "com.example".into(),
                    filters: vec![Filter {
                        priority: 5,
                        actions: vec!["a.b\tc".into()],
                        categories: vec!["d".into()],
                        schemes: vec!["content".into()],
                        hosts: vec![("h".into(), 80)],
                        paths: vec![(PathKind::Prefix, "/x".into())],
                        types: vec!["image/*".into()],
                        auto_verify: true,
                    }],
                    authorities: Vec::new(),
                    read_permission: None,
                    write_permission: None,
                    authenticator: Some(Authenticator {
                        account_type: "com.example".into(),
                        label: 0x7f01_0001,
                        icon: 0x7f02_0001,
                        small_icon: 0,
                        preferences: 0,
                        custom_tokens: true,
                    }),
                },
                Component {
                    kind: Kind::Provider,
                    name: "com.example.P".into(),
                    flags: ENABLED | GRANT_URIS,
                    permission: None,
                    process: "com.example".into(),
                    filters: Vec::new(),
                    authorities: vec!["a1".into(), "a2".into()],
                    read_permission: Some("r".into()),
                    write_permission: Some("w".into()),
                    authenticator: None,
                },
            ],
        };
        assert_eq!(Index::parse(&index.to_text()), Some(index));
        assert_eq!(Index::parse("not an index"), None);
        // Unknown lines are skipped.
        let newer = format!("{MAGIC}\nshiny\tthing\nuses\tx\n");
        assert_eq!(Index::parse(&newer).unwrap().uses, ["x"]);
        // Version 1 files are read.
        assert_eq!(
            Index::parse(&format!("{MAGIC_V1}\nuses\tx\n"))
                .unwrap()
                .uses,
            ["x"]
        );
        // Version 5 files are read, without `overlay` lines.
        assert_eq!(
            Index::parse(&format!("{MAGIC_V5}\noverlay\tt\ta\n"))
                .unwrap()
                .overlays,
            [("t".to_owned(), "a".to_owned())]
        );
    }

    #[test]
    fn overlay_lines_are_the_meta_data_pairs() {
        let parse = |value: &str| {
            Index::parse(&format!("{MAGIC}\noverlay\t{value}\n"))
                .unwrap()
                .overlays
        };
        // A pair is target and action; a line without an action, or an empty part, is none.
        assert_eq!(parse("t\ta"), [("t".to_owned(), "a".to_owned())]);
        assert_eq!(parse("t\t"), []);
        assert_eq!(parse("\ta"), []);
        assert_eq!(
            Index::parse(&format!("{MAGIC}\noverlay\n"))
                .unwrap()
                .overlays,
            []
        );
        // Several pairs, and a tab or newline in one of them, stay apart.
        let index = Index {
            overlays: vec![("a".into(), "x".into()), ("b\tc".into(), "y\nz".into())],
            ..Index::default()
        };
        assert_eq!(Index::parse(&index.to_text()), Some(index));
    }
}
