//! Droiduin's credential selector: where the user picks which saved password or passkey an
//! app gets, or where a new one is saved, as Android 14+'s CredentialSelector (a system UI
//! the app can't read or click). It is the system dialog (`crate::consent`'s dialog process,
//! `display::system_dialog`), one row per entry with its title and subtitle, then Cancel.
//!
//! The entries come from the enabled credential providers, never through the app: each
//! provider's framework host (`droiduin.credentials.ProviderHost`, in the provider's process)
//! writes its entries' text into its own cache dir, `cache/credential-selector/<token>`, and
//! the app passes only the providers' packages and tokens. Each package must be a provider
//! the user enabled (the prefix's settings), each token a fresh random name, and each file a
//! regular file inside that provider's data dir. The answer is the provider's index and the
//! entry's: the app then has that provider start the entry.
//!
//! For a sandboxed app the sandbox host runs this (its `credential-select` request), outside
//! the sandbox; an app on the host runs it in its own process, as the other consent dialogs.

use std::{
    fs::{self, File},
    io::{self, Read as _},
    os::unix::fs::OpenOptionsExt as _,
    path::Path,
};

use prefix::Prefix;

use crate::consent;

/// What the request is, which words the selector's question.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum Kind {
    Get,
    CreatePasskey,
    CreatePassword,
    CreateOther,
}

impl Kind {
    /// `droiduin.credentials.CredentialProviders.SELECT_*`.
    pub(crate) fn from_code(code: i32) -> Option<Kind> {
        Some(match code {
            0 => Kind::Get,
            1 => Kind::CreatePasskey,
            2 => Kind::CreatePassword,
            3 => Kind::CreateOther,
            _ => return None,
        })
    }

    pub(crate) fn code(self) -> i32 {
        match self {
            Kind::Get => 0,
            Kind::CreatePasskey => 1,
            Kind::CreatePassword => 2,
            Kind::CreateOther => 3,
        }
    }
}

/// One entry as its provider wrote it.
#[derive(Debug, Clone, PartialEq)]
struct Entry {
    /// `credential`, `unlock`, `action` or `create`.
    kind: String,
    title: String,
    subtitle: String,
}

const MAGIC: &str = "droiduin-credentials 1";
/// The most entries one provider shows, and the largest file read.
const MAX_ENTRIES: usize = 12;
const MAX_FILE: u64 = 16 * 1024;

/// Shows the selector for `package` with the entries `providers` (package, token) wrote:
/// the picked (provider index, entry index), or `None` when the user cancelled or nothing
/// could be shown.
pub(crate) fn select(
    prefix: &Prefix,
    package: &str,
    kind: Kind,
    providers: &[(String, String)],
) -> io::Result<Option<(usize, usize)>> {
    let store = settings::Store::load(&settings::store_path(&prefix.root))?;
    let enabled = store.credential_providers();
    // (provider index, entry index) of each row.
    let mut rows: Vec<(usize, usize)> = Vec::new();
    let mut options: Vec<String> = Vec::new();
    let mut credentials = 0;
    for (i, (provider, token)) in providers.iter().enumerate() {
        if provider == package
            || (!enabled.iter().any(|(p, _)| p == provider)
                && !is_system_provider(prefix, provider))
        {
            eprintln!("W/droiduin: {provider} is not an enabled credential provider");
            continue;
        }
        let entries = match read(&prefix.data_dir(provider), token) {
            Ok(e) => e,
            Err(e) => {
                eprintln!("W/droiduin: {provider}'s credential entries: {e}");
                continue;
            }
        };
        for (j, e) in entries.into_iter().enumerate() {
            credentials += usize::from(e.kind == "credential");
            rows.push((i, j));
            options.push(if e.subtitle.is_empty() {
                e.title
            } else {
                format!("{}\n{}", e.title, e.subtitle)
            });
        }
    }
    if rows.is_empty() {
        return Ok(None);
    }
    options.push("Cancel".to_owned());
    let app = consent::label(prefix, package);
    let (message, hint) = match kind {
        Kind::Get if credentials == 1 && rows.len() == 1 => {
            (format!("Use your saved sign-in for {app}?"), "")
        }
        Kind::Get => (format!("Choose a saved sign-in for {app}"), ""),
        Kind::CreatePasskey => (
            format!("Create passkey to sign in to {app}?"),
            "Choose where to save your passkey",
        ),
        Kind::CreatePassword => (
            format!("Save password to sign in to {app}?"),
            "Choose where to save your password",
        ),
        Kind::CreateOther => (
            format!("Save sign-in info for {app}?"),
            "Choose where to save your sign-in info",
        ),
    };
    eprintln!(
        "I/droiduin: credential selector for {package}: {} entries",
        rows.len()
    );
    let answer = consent::show(
        &format!("{app}: sign-in"),
        &message,
        &app,
        hint,
        &options,
        None,
    )?;
    Ok(answer.and_then(|i| rows.get(i).copied()))
}

/// The app's side of [`select`]: through the sandbox host when sandboxed.
pub(crate) fn request(
    kind: Kind,
    providers: &[(String, String)],
) -> io::Result<Option<(usize, usize)>> {
    if crate::sandbox::host_socket().is_some() {
        let mut args = vec!["credential-select".to_owned(), kind.code().to_string()];
        for (p, t) in providers {
            args.push(p.clone());
            args.push(t.clone());
        }
        let args: Vec<&str> = args.iter().map(String::as_str).collect();
        let values = crate::sandbox::request_values(&args, true)?;
        return Ok(match values.as_slice() {
            [p, e] => p.parse().ok().zip(e.parse().ok()),
            _ => None,
        });
    }
    let (prefix, package) = consent::own()?;
    select(&prefix, package, kind, providers)
}

/// The sandbox host's `credential-select <kind> (<package> <token>)...` arguments.
pub(crate) fn parse_request(args: &[&str]) -> Option<(Kind, Vec<(String, String)>)> {
    let (kind, rest) = args.split_first()?;
    let kind = Kind::from_code(kind.parse().ok()?)?;
    if rest.len() % 2 != 0 {
        return None;
    }
    let providers = rest
        .chunks(2)
        .map(|c| (c[0].to_owned(), c[1].to_owned()))
        .collect();
    Some((kind, providers))
}

/// The entries provider data dir `data_dir` wrote under `token`.
fn read(data_dir: &Path, token: &str) -> io::Result<Vec<Entry>> {
    if token.len() != 32 || !token.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(io::Error::other("bad token"));
    }
    let path = data_dir.join("cache/credential-selector").join(token);
    // The provider owns the directories on the way: the file must still be inside its data.
    let real = fs::canonicalize(&path)?;
    if !real.starts_with(fs::canonicalize(data_dir)?) {
        return Err(io::Error::other("outside the provider's data"));
    }
    let file = File::options()
        .read(true)
        .custom_flags(rustix::fs::OFlags::NOFOLLOW.bits() as i32)
        .open(&real)?;
    if !file.metadata()?.is_file() {
        return Err(io::Error::other("not a file"));
    }
    let mut text = String::new();
    file.take(MAX_FILE).read_to_string(&mut text)?;
    parse(&text).ok_or_else(|| io::Error::other("unreadable entries"))
}

/// `droiduin-credentials 1`, then `<kind>\t<title>\t<subtitle>` lines.
fn parse(text: &str) -> Option<Vec<Entry>> {
    let mut lines = text.lines();
    if lines.next()? != MAGIC {
        return None;
    }
    let mut out = Vec::new();
    for line in lines.take(MAX_ENTRIES) {
        let mut parts = line.split('\t');
        let kind = parts.next()?;
        if !matches!(kind, "credential" | "unlock" | "action" | "create") {
            return None;
        }
        let title = clean(parts.next().unwrap_or(""));
        let subtitle = clean(parts.next().unwrap_or(""));
        out.push(Entry {
            kind: kind.to_owned(),
            title: if title.is_empty() {
                "Sign-in".to_owned()
            } else {
                title
            },
            subtitle,
        });
    }
    Some(out)
}

/// A provider's text as one row shows it: no control or direction characters, at most
/// 80 characters.
fn clean(s: &str) -> String {
    let kept: String = s
        .chars()
        .filter(|&c| {
            !c.is_control()
                && !matches!(c, '\u{200e}' | '\u{200f}' | '\u{061c}')
                && !('\u{202a}'..='\u{202e}').contains(&c)
                && !('\u{2066}'..='\u{2069}').contains(&c)
        })
        .take(80)
        .collect();
    kept.trim().to_owned()
}

/// Whether `provider` is a system package (microG from the hub, or preinstalled) that
/// declares a system credential provider (`system::index::SYSTEM_CREDENTIAL_PROVIDER_ACTION`),
/// matching `system::broker::am::services`.
fn is_system_provider(prefix: &Prefix, provider: &str) -> bool {
    let Ok(list) = prefix::packages::read(&prefix.packages_list()) else {
        return false;
    };
    let Some(pkg) = list.iter().find(|p| p.name == provider) else {
        return false;
    };
    let system = !system::permissions::registration_rank(
        &pkg.name,
        pkg.installer.as_deref(),
        pkg.uid.unwrap_or(u32::MAX),
    )
    .0;
    system
        && system::index::Index::read(&prefix.app_dir(provider))
            .system_credential_providers()
            .next()
            .is_some()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reads_a_providers_entries() {
        let text = "droiduin-credentials 1\n\
            credential\talice\tPassword · Vault\n\
            unlock\tUnlock Vault\t\u{202e}Vault\n\
            create\t\t\n";
        let entries = parse(text).unwrap();
        assert_eq!(entries.len(), 3);
        assert_eq!(entries[0].title, "alice");
        assert_eq!(entries[0].subtitle, "Password · Vault");
        assert_eq!(entries[1].subtitle, "Vault");
        assert_eq!(entries[2].title, "Sign-in");
        assert_eq!(parse("droiduin-credentials 2\n"), None);
        assert_eq!(parse("droiduin-credentials 1\nother\tx\ty\n"), None);
        let many = format!("{MAGIC}\n{}", "credential\tx\ty\n".repeat(40));
        assert_eq!(parse(&many).unwrap().len(), MAX_ENTRIES);
    }

    #[test]
    fn reads_only_files_inside_the_providers_data() {
        let dir = std::env::temp_dir().join(format!("droiduin-cs-{}", std::process::id()));
        let data = dir.join("data");
        let sel = data.join("cache/credential-selector");
        fs::create_dir_all(&sel).unwrap();
        let token = "0123456789abcdef0123456789abcdef";
        fs::write(
            sel.join(token),
            "droiduin-credentials 1\ncredential\ta\tb\n",
        )
        .unwrap();
        assert_eq!(read(&data, token).unwrap().len(), 1);
        assert!(read(&data, "../../etc/passwd").is_err());
        // A link out of the data dir.
        fs::write(dir.join("other"), "droiduin-credentials 1\n").unwrap();
        let out = "fedcba9876543210fedcba9876543210";
        std::os::unix::fs::symlink(dir.join("other"), sel.join(out)).unwrap();
        assert!(read(&data, out).is_err());
        fs::remove_dir_all(&dir).unwrap();
    }

    #[test]
    fn parses_the_hosts_request() {
        assert_eq!(
            parse_request(&["1", "com.v", "abc"]),
            Some((
                Kind::CreatePasskey,
                vec![("com.v".to_owned(), "abc".to_owned())]
            ))
        );
        assert_eq!(parse_request(&["1", "com.v"]), None);
        assert_eq!(parse_request(&["9"]), None);
    }

    #[test]
    fn accepts_only_system_packages_as_system_credential_providers() {
        let dir = std::env::temp_dir().join(format!("droiduin-cs-sys-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let prefix = Prefix { root: dir.clone() };
        fs::create_dir_all(prefix.packages_list().parent().unwrap()).unwrap();
        let pkg = |name: &str, uid: u32, installer: Option<&str>| prefix::packages::Package {
            name: name.to_owned(),
            label: name.to_owned(),
            version_name: String::new(),
            version_code: 1,
            apk: String::new(),
            uid: Some(uid),
            install_time_ms: 0,
            installer: installer.map(str::to_owned),
        };
        prefix::packages::update(&prefix.packages_list(), |list| {
            list.push(pkg(
                "com.google.android.gms",
                10001,
                Some(prefix::microg::INSTALLER),
            ));
            list.push(pkg("com.third.party", 10002, None));
        })
        .unwrap();
        let components = "droiduin-components 5\n\
            service\tcom.p.SysCred\t3\tandroid.permission.BIND_CREDENTIAL_PROVIDER_SERVICE\tcom.p\n\
            filter\t0\n\
            action\tandroid.service.credentials.system.CredentialProviderService\n";
        for name in ["com.google.android.gms", "com.third.party"] {
            let app = prefix.app_dir(name);
            fs::create_dir_all(&app).unwrap();
            fs::write(app.join("components"), components).unwrap();
        }
        assert!(is_system_provider(&prefix, "com.google.android.gms"));
        assert!(!is_system_provider(&prefix, "com.third.party"));
        assert!(!is_system_provider(&prefix, "com.missing"));
        fs::remove_dir_all(&dir).unwrap();
    }
}
