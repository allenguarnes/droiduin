//! A package's component index, `data/app/<pkg>/components`: what the broker's activity
//! manager needs from its manifest to reach it from other apps, written at install
//! (`droiduin install`, from the binary manifest) and read by the broker. The permissions
//! it defines and requests, and its activities, services, receivers and providers with
//! their `exported`, `enabled`, `permission` and process, intent filters and, for
//! providers, authorities and read/write permissions.
//!
//! Text, one record per line, fields separated by tabs (`\t`, `\n` and `\\` escaped as in
//! `packages.list`); a line's first field says what it is, and lines after a component (its
//! filters, their elements) belong to it:
//!
//! ```text
//! droiduin-components 1
//! permission <name> <protectionLevel>
//! uses <name>
//! query <package> / query-authority <authority> / query-intent (then its filter elements)
//! <activity|service|receiver|provider> <class> <flags> <permission|-> <process>
//! authority <name>                 (provider)
//! read <permission> / write <permission>   (provider)
//! filter <priority>
//! action <a> / category <c> / scheme <s> / type <mime>
//! host <host> <port|-1>
//! path <literal|prefix|glob|suffix> <path>
//! ```
//!
//! `<flags>` is a sum of [`EXPORTED`], [`ENABLED`] and [`GRANT_URIS`]. Unknown lines are
//! skipped (later versions may add some), so a reader never fails on a newer file.

use std::{fs, io, path::Path};

use crate::intent::{Filter, PathKind};

/// The index's file name in the app dir.
pub const FILE: &str = "components";
const MAGIC: &str = "droiduin-components 1";

/// `android:exported` (with Android's default: true when the component has filters).
pub const EXPORTED: u32 = 1;
/// `android:enabled` (and the application's).
pub const ENABLED: u32 = 2;
/// `<provider android:grantUriPermissions>`.
pub const GRANT_URIS: u32 = 4;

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
}

impl Component {
    pub fn exported(&self) -> bool {
        self.flags & EXPORTED != 0
    }

    pub fn enabled(&self) -> bool {
        self.flags & ENABLED != 0
    }
}

#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct Index {
    pub permissions: Vec<PermissionDef>,
    /// `<uses-permission>` names.
    pub uses: Vec<String>,
    /// `<queries>`: `<package>` names, `<provider>` authorities, and `<intent>`s (as filters).
    pub queries: Vec<String>,
    pub query_authorities: Vec<String>,
    pub query_intents: Vec<Filter>,
    pub components: Vec<Component>,
}

impl Index {
    /// The component of `kind` named `name`.
    pub fn component(&self, kind: Kind, name: &str) -> Option<&Component> {
        self.components
            .iter()
            .find(|c| c.kind == kind && c.name == name)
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
            for f in &c.filters {
                line(&["filter", &f.priority.to_string()]);
                filter_lines(f, &mut line);
            }
        }
        out
    }

    /// Reads index text; `None` when it is not one.
    pub fn parse(text: &str) -> Option<Index> {
        let mut lines = text.lines();
        if lines.next()? != MAGIC {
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
                ("uses", Some(name)) => index.uses.push(name.to_owned()),
                ("query", Some(name)) => index.queries.push(name.to_owned()),
                ("query-authority", Some(name)) => index.query_authorities.push(name.to_owned()),
                ("query-intent", _) => {
                    in_query = true;
                    index.query_intents.push(Filter::default());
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
                    })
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

fn escape(s: &str, out: &mut String) {
    for c in s.chars() {
        match c {
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\\' => out.push_str("\\\\"),
            c => out.push(c),
        }
    }
}

fn unescape(s: &str) -> String {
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

    #[test]
    fn round_trips() {
        let index = Index {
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
                    }],
                    authorities: Vec::new(),
                    read_permission: None,
                    write_permission: None,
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
                },
            ],
        };
        assert_eq!(Index::parse(&index.to_text()), Some(index));
        assert_eq!(Index::parse("not an index"), None);
        // Unknown lines are skipped.
        let newer = format!("{MAGIC}\nshiny\tthing\nuses\tx\n");
        assert_eq!(Index::parse(&newer).unwrap().uses, ["x"]);
    }
}
