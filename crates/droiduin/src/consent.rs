//! The user's consent to what an app may not decide alone, asked by Droiduin outside the app,
//! as Android asks in its system UI, PermissionController and launcher, never in the app's
//! process: the runtime permission prompt, the account chooser, the "grant credentials"
//! prompt (an app getting auth tokens of an account another app's authenticator owns), an
//! app installing another (Android's install confirmation), adding a shortcut to the app
//! menu (`requestPinShortcut`, which Android's launcher confirms), an app's VPN
//! (`VpnService.prepare`, Android's `ConfirmDialog`), an app's autofill service becoming
//! the one apps fill with (`Settings.ACTION_REQUEST_SET_AUTOFILL_SERVICE`, which Android's
//! Settings confirms), and an app's credential provider being enabled
//! (`Settings.ACTION_CREDENTIAL_PROVIDER` with its package, which Android 14+'s Settings
//! confirms); Credential Manager's selector uses the same dialog (`crate::credential_selector`),
//! and so does Android's resolver, when several of the app's activities take an intent
//! (`choose_activity`).
//! A dialog process of
//! its own draws them (`droiduin system-dialog`, `display::system_dialog`); the code here
//! asks, then acts on the answer: it stores the grant in the prefix's `permissions.toml` (the
//! autofill service and credential providers in its `settings.toml`, which a sandboxed app
//! only reads), has
//! droiduin-system make the picked account visible to the app, speaking as the system
//! (`system::accounts::chosen`, which the broker takes from the system alone), or writes the
//! shortcut's desktop entry (`crate::pinned_shortcuts`).
//!
//! For a sandboxed app the sandbox host runs this (its `ask`, `choose-account`,
//! `account-added`, `grant-credentials`, `pin-shortcut`, `autofill-service`,
//! `autofill-disable` and `credential-provider` requests), outside the sandbox: the app reaches neither the dialog's
//! process, the broker's socket nor the permission store, so only the user answers. An app on
//! the host (Full access, or no user namespaces) runs it in its own process: it has no
//! boundary to keep, since it could write the prefix itself.
//!
//! "Add account" in the chooser has the app add one through the authenticator, from its own
//! activity (the authenticator's screens show there). The account of that type that appears
//! meanwhile, one the chooser did not offer, becomes visible to the app when the app names it
//! (`account-added`), once per "Add account" the user chose.

use std::{
    fs, io,
    path::Path,
    process::{Command, Stdio},
    sync::Mutex,
};

use prefix::Prefix;
use settings::{Grant, Group, Permissions};

use crate::{desktop, pinned_shortcuts, shortcuts::Store};

/// One dialog at a time per process: an app asking again waits for the user's answer.
static DIALOG: Mutex<()> = Mutex::new(());

/// The account add the user chose in the chooser, until the app names the account it added.
static PENDING_ADD: Mutex<Option<PendingAdd>> = Mutex::new(None);

struct PendingAdd {
    package: String,
    kind: String,
    /// The accounts the chooser could offer then, as (type, name).
    before: Vec<(String, String)>,
}

/// What the app's chooser intent allows (`AccountManager.newChooseAccountIntent`).
#[derive(Debug, Clone, Default, PartialEq)]
pub(crate) struct AccountRequest {
    /// `descriptionTextOverride`: the dialog's title in place of the default.
    pub title: Option<String>,
    /// The one allowed type that has an authenticator: offers "Add account".
    pub add_type: Option<String>,
    /// `allowableAccountTypes`; `None` allows every type.
    pub types: Option<Vec<String>>,
    /// `allowableAccounts`, as (type, name); `None` allows every account.
    pub accounts: Option<Vec<(String, String)>>,
}

/// The user's answer in the chooser.
#[derive(Debug, Clone, PartialEq)]
pub(crate) enum Choice {
    Account { kind: String, name: String },
    Add,
    Cancelled,
}

/// Asks the user whether `package` may have permission `group` (Android's permission
/// dialog), unless it has an answer that needs none (granted, or denied for good), and
/// stores the answer: denied a second time, it is denied for good (Android's "don't ask
/// again"). The stored answer; `None` when the user dismissed the dialog (nothing stored).
pub(crate) fn ask_permission(
    prefix: &Prefix,
    package: &str,
    group: Group,
) -> io::Result<Option<Grant>> {
    let path = settings::permissions_path(&prefix.root);
    let before = Permissions::load(&path)
        .map_err(io::Error::other)?
        .grant(package, group);
    if !matches!(before, None | Some(Grant::Deny)) {
        return Ok(before);
    }
    let app = label(prefix, package);
    let choices = group.choices();
    let options: Vec<String> = choices
        .iter()
        .map(|c| answer_label(*c).to_owned())
        .collect();
    let message = format!("Allow {app} to {}?", action(group));
    let hint = if choices.contains(&Grant::Private) {
        hint(group)
    } else {
        ""
    };
    let Some(answer) = show(
        &format!("{app}: permission"),
        &message,
        &app,
        hint,
        &options,
        None,
    )?
    .and_then(|i| choices.get(i).copied()) else {
        return Ok(None);
    };
    let Some(answer) = confirm_play_services(package, group, answer)? else {
        return Ok(None);
    };
    let stored = match (answer, before) {
        (Grant::Deny, Some(Grant::Deny)) => Grant::DenyFixed,
        _ => answer,
    };
    settings::update_permissions(&path, |p| p.set_grant(package, group, Some(stored)))?;
    if stored == Grant::Allow && group.has_private_store() {
        // The shared store is installed only while an app is allowed it: the app uses it now.
        let framework = std::env::var_os(crate::install::FRAMEWORK_ENV);
        match prefix.framework_dir(framework.as_deref().map(Path::new)) {
            Ok(framework) => crate::preinstalled::ensure(prefix, &framework, &[]),
            Err(e) => eprintln!("W/droiduin: {e}"),
        }
    }
    Ok(Some(stored))
}

/// Asks again before Google Play services (microG's GmsCore) gets the real location: apps
/// asking it for location get what its answer gives, so every app could learn the real
/// location through it. `answer`, or Allow privately; `None` when the user dismissed it.
fn confirm_play_services(package: &str, group: Group, answer: Grant) -> io::Result<Option<Grant>> {
    if package != prefix::microg::PACKAGES[0] || group != Group::Location || answer != Grant::Allow
    {
        return Ok(Some(answer));
    }
    let options = [Grant::Private, Grant::Allow];
    let labels = options.map(|g| answer_label(g).to_owned());
    Ok(show(
        "Google Play services: location",
        prefix::microg::REAL_LOCATION_TITLE,
        "",
        prefix::microg::REAL_LOCATION_BODY,
        &labels,
        None,
    )?
    .map(|i| options[i]))
}

/// The account chooser for `package`: the accounts it sees or the user may make visible to
/// it that `request` allows, and "Add account" when the request names a type to add. With
/// nothing to offer but an add, the add without asking (as Android's chooser). A picked
/// account becomes visible to the package.
pub(crate) fn choose_account(
    prefix: &Prefix,
    package: &str,
    request: &AccountRequest,
) -> io::Result<Choice> {
    let conn = crate::broker::open_system(prefix)?;
    let all = system::accounts::choosable(&conn, package)?;
    let offered: Vec<&(String, String)> = all
        .iter()
        .filter(|(kind, name)| {
            request.types.as_ref().is_none_or(|t| t.contains(kind))
                && request
                    .accounts
                    .as_ref()
                    .is_none_or(|a| a.iter().any(|(k, n)| k == kind && n == name))
        })
        .collect();
    let add = |kind: &str| {
        *PENDING_ADD.lock().unwrap_or_else(|e| e.into_inner()) = Some(PendingAdd {
            package: package.to_owned(),
            kind: kind.to_owned(),
            before: all.clone(),
        });
        Choice::Add
    };
    if offered.is_empty()
        && let Some(kind) = &request.add_type
    {
        return Ok(add(kind));
    }
    let mut options: Vec<String> = offered.iter().map(|(_, name)| name.clone()).collect();
    if request.add_type.is_some() {
        options.push("Add account".to_owned());
    }
    options.push("Cancel".to_owned());
    let app = label(prefix, package);
    let title = request.title.as_deref().unwrap_or("Choose an account");
    eprintln!("I/droiduin: choosing an account among {}", offered.len());
    let picked = show(
        &format!("{app}: choose an account"),
        title,
        "",
        &format!("For {app}"),
        &options,
        None,
    )?;
    Ok(match picked {
        Some(i) if i < offered.len() => {
            let (kind, name) = offered[i];
            match system::accounts::chosen(&conn, package, kind, name)? {
                true => Choice::Account {
                    kind: kind.clone(),
                    name: name.clone(),
                },
                false => Choice::Cancelled,
            }
        }
        Some(i) if i == offered.len() && request.add_type.is_some() => {
            add(request.add_type.as_deref().unwrap_or_default())
        }
        _ => Choice::Cancelled,
    })
}

/// `package` added account `name` of type `kind` after the user chose "Add account": it
/// becomes visible to the package when it is new since the chooser and of the type the add
/// was for. Whether it did.
pub(crate) fn account_added(
    prefix: &Prefix,
    package: &str,
    kind: &str,
    name: &str,
) -> io::Result<bool> {
    let pending = PENDING_ADD.lock().unwrap_or_else(|e| e.into_inner()).take();
    let Some(p) = pending.filter(|p| p.package == package && p.kind == kind) else {
        return Ok(false);
    };
    if p.before.iter().any(|(k, n)| k == kind && n == name) {
        return Ok(false);
    }
    let conn = crate::broker::open_system(prefix)?;
    system::accounts::chosen(&conn, package, kind, name)
}

/// Asks the user whether `package` may have account `name`'s (type `kind`) auth tokens of
/// `token_type` (AOSP `GrantCredentialsPermissionActivity`), when the account exists and the
/// package sees it, and has the system record the grant on Allow. Whether it is granted.
pub(crate) fn grant_credentials(
    prefix: &Prefix,
    package: &str,
    kind: &str,
    name: &str,
    token_type: &str,
) -> io::Result<bool> {
    let conn = crate::broker::open_system(prefix)?;
    // The app names the account: nothing shows for one it doesn't see.
    if !system::accounts::grant(&conn, package, kind, name, token_type, false)? {
        return Ok(false);
    }
    let app = label(prefix, package);
    let account = safe_label(name, kind);
    let token = safe_label(token_type, "");
    eprintln!("I/droiduin: asking to grant {package} an account's tokens");
    let answer = show(
        &format!("{app}: account access"),
        &format!("Allow {app} to access your account {account} ({token})?"),
        &account,
        "Only if you trust the app with this account.",
        &["Allow".to_owned(), "Don't allow".to_owned()],
        None,
    )?;
    if answer != Some(0) {
        return Ok(false);
    }
    system::accounts::grant(&conn, package, kind, name, token_type, true)
}

/// Asks the user whether app `installer` may install `package` (Android's
/// `PackageInstallerActivity`), showing its label, its launcher icon (`icon`, a PNG drawn by
/// `crate::icons::preview`) and who installs it; an `update` over an installed version asks
/// as Android's does for one. Whether the user chose Install.
pub(crate) fn install_app(
    prefix: &Prefix,
    installer: &str,
    package: &str,
    label: &str,
    icon: Option<&Path>,
    update: bool,
) -> io::Result<bool> {
    let name = safe_label(label, package);
    let from = self::label(prefix, installer);
    eprintln!("I/droiduin: asking to install {package} for {installer}");
    let question = match update {
        true => format!(
            "Do you want to install an update to {name}? Your existing data will not be lost."
        ),
        false => format!("Do you want to install {name}?"),
    };
    let answer = show(
        &format!("{from}: install app"),
        &question,
        &name,
        &format!("{package}, from {from}"),
        &["Install".to_owned(), "Cancel".to_owned()],
        icon,
    )?;
    Ok(answer == Some(0))
}

/// Asks the user whether `package` may set up a VPN (AOSP's `com.android.vpndialogs`
/// `ConfirmDialog`, worded for Droiduin: the VPN carries Droiduin apps' traffic only).
/// Whether the user chose OK.
pub(crate) fn vpn(prefix: &Prefix, package: &str) -> io::Result<bool> {
    let app = label(prefix, package);
    eprintln!("I/droiduin: asking to allow {package}'s VPN");
    let answer = show(
        &format!("{app}: VPN"),
        &format!(
            "{app} wants to set up a VPN connection that allows it to monitor the network \
             traffic of your Droiduin apps."
        ),
        &app,
        "Only accept if you trust the source. Your computer's own traffic doesn't go through it.",
        &["OK".to_owned(), "Cancel".to_owned()],
        None,
    )?;
    Ok(answer == Some(0))
}

/// The app's side of [`grant_credentials`].
pub(crate) fn grant(kind: &str, name: &str, token_type: &str) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let request = ["grant-credentials", kind, name, token_type];
        let values = crate::sandbox::request_values(&request, true)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, package) = own()?;
    grant_credentials(&prefix, package, kind, name, token_type)
}

/// Asks the user whether to add `package`'s shortcut `id` to the app menu (Android's
/// launcher confirming `requestPinShortcut`), showing it as the app's store has it (its
/// pinned record's label, the icons the framework staged), and adds it on Add. One pinned
/// already is updated without asking, as Android answers it at once. Whether it is pinned.
pub(crate) fn pin_shortcut(prefix: &Prefix, package: &str, id: &str) -> io::Result<bool> {
    let data_home = desktop::data_home().map_err(|e| io::Error::other(e.to_string()))?;
    let data_dir = prefix.data_dir(package);
    if pinned_shortcuts::ids(&data_home, package)
        .iter()
        .any(|p| p == id)
    {
        // The request may bring a new label or icon.
        pinned_shortcuts::sync(&data_home, package, &data_dir)
            .map_err(|e| io::Error::other(e.to_string()))?;
        return Ok(true);
    }
    let store = Store::read(&data_dir).map_err(|e| io::Error::other(e.to_string()))?;
    let shortcut = store
        .pinned
        .into_iter()
        .find(|s| s.id == id)
        .ok_or_else(|| io::Error::other("no such shortcut to pin"))?;
    let icons = pinned_shortcuts::staged_icons(&data_dir, id);
    // Re-encoded: shown from a file of the host's, which the app can't swap.
    let preview = icons
        .as_deref()
        .and_then(pinned_shortcuts::preview)
        .and_then(|png| {
            let path = prefix.root.join(format!(
                "data/system/.shortcut-preview-{}.png",
                std::process::id()
            ));
            fs::write(&path, png).ok().map(|()| path)
        });
    let app = label(prefix, package);
    let name = safe_label(&shortcut.label, &shortcut.id);
    eprintln!("I/droiduin: asking to pin a shortcut of {package}");
    let answer = show(
        &format!("{app}: add to app menu"),
        &format!("Add {name} to your app menu?"),
        &name,
        &format!("A shortcut from {app}"),
        &["Add".to_owned(), "Cancel".to_owned()],
        preview.as_deref(),
    );
    if let Some(path) = &preview {
        let _ = fs::remove_file(path);
    }
    let added = matches!(answer, Ok(Some(0)));
    if added {
        pinned_shortcuts::write(&data_home, package, &shortcut, false, icons.as_deref())
            .map_err(|e| io::Error::other(e.to_string()))?;
        desktop::refresh(&data_home);
    }
    pinned_shortcuts::remove_staged(&data_dir, id);
    answer.map(|_| added)
}

/// Asks the user whether `package`'s autofill service `class` becomes the one apps fill with
/// (Android Settings' confirmation of `ACTION_REQUEST_SET_AUTOFILL_SERVICE`), when the
/// package declares it (its component index) and it isn't the one already, and sets it on OK.
/// Whether it is the service now.
pub(crate) fn set_autofill_service(
    prefix: &Prefix,
    package: &str,
    class: &str,
) -> io::Result<bool> {
    let index = system::index::Index::read(&prefix.app_dir(package));
    if !index.autofill_services().any(|c| c.name == class) {
        eprintln!("W/droiduin: {package} has no autofill service {class}");
        return Ok(false);
    }
    let path = settings::store_path(&prefix.root);
    if settings::Store::load(&path)?.autofill_service() == Some((package, class)) {
        return Ok(true);
    }
    let app = label(prefix, package);
    eprintln!("I/droiduin: asking to make {package} the autofill service");
    let answer = show(
        &format!("{app}: autofill"),
        &format!("Use {app} for autofill? Make sure you trust this app."),
        &app,
        &format!("{app} uses what's on your screen to determine what can be autofilled."),
        &["OK".to_owned(), "Cancel".to_owned()],
        None,
    )?;
    if answer != Some(0) {
        return Ok(false);
    }
    // Load, modify, save: what changed meanwhile stays.
    let mut store = settings::Store::load(&path)?;
    store.set_autofill_service(Some((package, class)));
    store.save(&path)?;
    Ok(true)
}

/// `package` gives up autofill (`AutofillManager.disableAutofillServices`): no service is
/// chosen any more when its own was.
pub(crate) fn disable_autofill_service(prefix: &Prefix, package: &str) -> io::Result<()> {
    let path = settings::store_path(&prefix.root);
    let mut store = settings::Store::load(&path)?;
    if store.autofill_service().is_some_and(|(p, _)| p == package) {
        store.set_autofill_service(None);
        store.save(&path)?;
        eprintln!("I/droiduin: {package} disabled autofill");
    }
    Ok(())
}

/// Asks the user whether `package`'s credential provider `class` is enabled (Android 14+
/// Settings' confirmation of `ACTION_CREDENTIAL_PROVIDER` with the app's package), when the
/// package declares it (its component index) and it isn't enabled already, and enables it on
/// OK (the first one enabled becomes the primary). Whether it is enabled now.
pub(crate) fn enable_credential_provider(
    prefix: &Prefix,
    package: &str,
    class: &str,
) -> io::Result<bool> {
    let index = system::index::Index::read(&prefix.app_dir(package));
    if !index.credential_providers().any(|c| c.name == class) {
        eprintln!("W/droiduin: {package} has no credential provider {class}");
        return Ok(false);
    }
    let path = settings::store_path(&prefix.root);
    if settings::Store::load(&path)?
        .credential_providers()
        .contains(&(package, class))
    {
        return Ok(true);
    }
    let app = label(prefix, package);
    eprintln!("I/droiduin: asking to enable {package}'s credential provider");
    let answer = show(
        &format!("{app}: passwords & passkeys"),
        &format!("Use {app} to save and fill passwords and passkeys?"),
        &app,
        &format!("Apps can offer your saved sign-ins from {app}, and save new ones to it."),
        &["OK".to_owned(), "Cancel".to_owned()],
        None,
    )?;
    if answer != Some(0) {
        return Ok(false);
    }
    let mut store = settings::Store::load(&path)?;
    if store.credential_primary().is_none() {
        store.set_credential_primary(Some((package, class)));
    } else {
        store.set_credential_provider((package, class), true);
    }
    store.save(&path)?;
    Ok(true)
}

/// The app's side of [`enable_credential_provider`].
pub(crate) fn request_credential_provider(class: &str) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["credential-provider", class], true)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, package) = own()?;
    enable_credential_provider(&prefix, package, class)
}

/// The app's side of [`set_autofill_service`].
pub(crate) fn request_autofill_service(class: &str) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["autofill-service", class], true)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, package) = own()?;
    set_autofill_service(&prefix, package, class)
}

/// The app's side of [`disable_autofill_service`].
pub(crate) fn disable_autofill() -> io::Result<()> {
    if crate::sandbox::host_socket().is_some() {
        crate::sandbox::request_values(&["autofill-disable"], false)?;
        return Ok(());
    }
    let (prefix, package) = own()?;
    disable_autofill_service(&prefix, package)
}

/// The app's side of [`pin_shortcut`].
pub(crate) fn request_pin(id: &str) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["pin-shortcut", id], true)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, package) = own()?;
    pin_shortcut(&prefix, package, id)
}

/// The ids of the app's pinned shortcuts.
pub(crate) fn pinned() -> io::Result<Vec<String>> {
    if crate::sandbox::host_socket().is_some() {
        return crate::sandbox::request_values(&["pinned-shortcuts"], false);
    }
    let (_, package) = own()?;
    let data_home = desktop::data_home().map_err(|e| io::Error::other(e.to_string()))?;
    Ok(pinned_shortcuts::ids(&data_home, package))
}

/// The app's side of [`choose_account`]: through the sandbox host when sandboxed.
pub(crate) fn choose(request: &AccountRequest) -> io::Result<Choice> {
    if crate::sandbox::host_socket().is_some() {
        let mut args = vec!["choose-account".to_owned()];
        args.extend(request.to_args());
        let args: Vec<&str> = args.iter().map(String::as_str).collect();
        let values = crate::sandbox::request_values(&args, true)?;
        return Choice::from_values(&values).ok_or_else(|| io::Error::other("bad choice"));
    }
    let (prefix, package) = own()?;
    choose_account(&prefix, package, request)
}

/// The app's side of [`account_added`].
pub(crate) fn added(kind: &str, name: &str) -> io::Result<bool> {
    if crate::sandbox::host_socket().is_some() {
        let values = crate::sandbox::request_values(&["account-added", kind, name], false)?;
        return Ok(values.first().is_some_and(|v| v == "yes"));
    }
    let (prefix, package) = own()?;
    account_added(&prefix, package, kind, name)
}

/// This app's prefix and package, for an app on the host.
pub(crate) fn own() -> io::Result<(Prefix, &'static str)> {
    let package = crate::live_settings::package().ok_or_else(|| io::Error::other("no package"))?;
    let prefix = Prefix::from_env().map_err(|e| io::Error::other(e.to_string()))?;
    Ok((prefix, package))
}

impl AccountRequest {
    /// As the sandbox host's `choose-account` request takes it: the title and the add type
    /// (empty for none), then each list as `-` (none) or its length and items.
    pub(crate) fn to_args(&self) -> Vec<String> {
        let mut out = vec![
            self.title.clone().unwrap_or_default(),
            self.add_type.clone().unwrap_or_default(),
        ];
        match &self.types {
            None => out.push("-".into()),
            Some(t) => {
                out.push(t.len().to_string());
                out.extend(t.iter().cloned());
            }
        }
        match &self.accounts {
            None => out.push("-".into()),
            Some(a) => {
                out.push(a.len().to_string());
                for (kind, name) in a {
                    out.extend([kind.clone(), name.clone()]);
                }
            }
        }
        out
    }

    pub(crate) fn from_args(args: &[&str]) -> Option<AccountRequest> {
        let some = |s: &str| (!s.is_empty()).then(|| s.to_owned());
        let [title, add_type, rest @ ..] = args else {
            return None;
        };
        let (types, rest) = list(rest, 1)?;
        let (accounts, rest) = list(rest, 2)?;
        if !rest.is_empty() {
            return None;
        }
        Some(AccountRequest {
            title: some(title),
            add_type: some(add_type),
            types: types.map(|t| t.iter().map(|s| (*s).to_owned()).collect()),
            accounts: accounts.map(|a| {
                a.chunks(2)
                    .map(|p| (p[0].to_owned(), p[1].to_owned()))
                    .collect()
            }),
        })
    }
}

/// A list of `-` or a length and that many items of `width` strings each, and what follows.
#[allow(clippy::type_complexity)]
fn list<'a>(args: &'a [&'a str], width: usize) -> Option<(Option<&'a [&'a str]>, &'a [&'a str])> {
    let (head, rest) = args.split_first()?;
    if *head == "-" {
        return Some((None, rest));
    }
    let n = head.parse::<usize>().ok()?.checked_mul(width)?;
    (rest.len() >= n).then(|| (Some(&rest[..n]), &rest[n..]))
}

impl Choice {
    /// The sandbox host's answer: `account <type> <name>`, `add`, or nothing.
    pub(crate) fn values(&self) -> Vec<String> {
        match self {
            Choice::Account { kind, name } => vec!["account".into(), kind.clone(), name.clone()],
            Choice::Add => vec!["add".into()],
            Choice::Cancelled => Vec::new(),
        }
    }

    fn from_values(values: &[String]) -> Option<Choice> {
        match values {
            [] => Some(Choice::Cancelled),
            [add] if add == "add" => Some(Choice::Add),
            [account, kind, name] if account == "account" => Some(Choice::Account {
                kind: kind.clone(),
                name: name.clone(),
            }),
            _ => None,
        }
    }
}

/// Starts `droiduin system-dialog` and waits for the user: the index of the option picked,
/// `None` when dismissed. `icon`: a PNG shown above the message.
pub(crate) fn show(
    title: &str,
    message: &str,
    emphasis: &str,
    hint: &str,
    options: &[String],
    icon: Option<&std::path::Path>,
) -> io::Result<Option<usize>> {
    let _one = DIALOG.lock().unwrap_or_else(|e| e.into_inner());
    let mut dialog = Command::new(crate::self_exe()?);
    // A sandboxed app's environment names no prefix (`app_env`): the dialog's settings.
    if let Ok(prefix) = prefix::Prefix::from_env() {
        dialog.env("DROIDUIN_ROOT", prefix.root);
    }
    dialog.arg("system-dialog");
    // Shown as a modal child of the app's window, as Android shows it over the app.
    if let Some(parent) = crate::parent_window::get() {
        dialog.arg("--parent").arg(parent);
    }
    if let Some(icon) = icon {
        dialog.arg("--icon").arg(icon);
    }
    let out = dialog
        .args([title, message, emphasis, hint])
        .args(options)
        .stdin(Stdio::null())
        .stdout(Stdio::piped())
        .stderr(Stdio::inherit())
        .output()?;
    if !out.status.success() {
        return Err(io::Error::other(format!("system dialog: {}", out.status)));
    }
    Ok(String::from_utf8_lossy(&out.stdout)
        .trim()
        .parse::<usize>()
        .ok()
        .filter(|i| *i < options.len()))
}

/// Android's resolver ("Open with") for an intent of `action` that several of `package`'s
/// own activities take: the dialog, one row per label (`title\nsubtitle` for two lines; the
/// app's text, made safe as its label is); the index picked, `None` when dismissed. Not a
/// consent: the app could pick itself, but Android asks the user in its own UI.
pub(crate) fn choose_activity(
    prefix: &Prefix,
    package: &str,
    action: &str,
    labels: &[String],
) -> io::Result<Option<usize>> {
    // AOSP ResolverActivity's titles.
    let what = match action {
        "android.intent.action.VIEW" => "Open with",
        "android.intent.action.EDIT" => "Edit with",
        "android.intent.action.SEND" | "android.intent.action.SEND_MULTIPLE" => "Share with",
        "android.intent.action.SENDTO" => "Send with",
        _ => "Complete action using",
    };
    let options: Vec<String> = labels
        .iter()
        .map(|l| match l.split_once('\n') {
            Some((title, sub)) => format!("{}\n{}", safe_label(title, "?"), safe_label(sub, "")),
            None => safe_label(l, "?"),
        })
        .map(|o| o.trim_end_matches('\n').to_owned())
        .collect();
    if options.is_empty() {
        return Ok(None);
    }
    let app = label(prefix, package);
    show(&format!("{app}: {what}"), what, "", "", &options, None)
}

/// The label of installed `package`, else its name, as the dialogs show it
/// ([`safe_label`]).
pub(crate) fn label(prefix: &Prefix, package: &str) -> String {
    let label = prefix::packages::read(&prefix.packages_list())
        .ok()
        .and_then(|all| all.into_iter().find(|p| p.name == package))
        .map(|p| p.label)
        .unwrap_or_default();
    safe_label(&label, package)
}

/// The longest app or shortcut label a dialog shows, in characters (AOSP ellipsizes labels
/// in its system dialogs).
const LABEL_MAX: usize = 50;

/// An app's label as a dialog shows it, so the app can't write the dialog's text: its first
/// line, without control and text-direction characters (which could move the rest of the
/// sentence), trimmed and cut to [`LABEL_MAX`] (AOSP `PackageItemInfo.loadSafeLabel`);
/// `fallback` when nothing is left.
fn safe_label(label: &str, fallback: &str) -> String {
    let first = label
        .split(['\n', '\r', '\u{2028}', '\u{2029}'])
        .next()
        .unwrap_or("");
    let kept: String = first
        .chars()
        .filter(|&c| {
            !c.is_control()
                && !matches!(c, '\u{200e}' | '\u{200f}' | '\u{061c}')
                && !('\u{202a}'..='\u{202e}').contains(&c)
                && !('\u{2066}'..='\u{2069}').contains(&c)
        })
        .collect();
    let kept = kept.trim();
    if kept.is_empty() {
        return fallback.to_owned();
    }
    match kept.char_indices().nth(LABEL_MAX) {
        Some((cut, _)) => format!("{}…", kept[..cut].trim_end()),
        None => kept.to_owned(),
    }
}

/// PermissionController's request messages, after "Allow <app> to ".
fn action(group: Group) -> &'static str {
    match group {
        Group::Location => "access this device’s location",
        Group::Contacts => "access your contacts",
        Group::Calendar => "access your calendar",
        Group::CallLog => "access your phone call logs",
        Group::Phone => "make and manage phone calls",
        Group::Sms => "send and view SMS messages",
        Group::Camera => "take pictures and record video",
        Group::Microphone => "record audio",
        Group::NearbyDevices => {
            "find, connect to, and determine the relative position of nearby devices"
        }
        Group::BodySensors => "access sensor data about your vital signs",
        Group::PhysicalActivity => "access your physical activity",
        Group::Notifications => "send you notifications",
        Group::Storage => "access photos, media, and files on this device",
    }
}

/// What "Allow privately" (and, for a group with a store of Droiduin's own, "Allow") gives
/// the app, under the message.
fn hint(group: Group) -> &'static str {
    match group {
        Group::Calendar => {
            "Allow: it shares Droiduin’s calendar with your other allowed apps, never your \
             desktop’s.\nAllow privately: a calendar of its own that no other app sees."
        }
        Group::Contacts => {
            "Allow: it shares Droiduin’s contacts with your other allowed apps, never your \
             desktop’s.\nAllow privately: contacts of its own that no other app sees."
        }
        Group::CallLog => {
            "Allow: it shares Droiduin’s call log with your other allowed apps.\nAllow \
             privately: a call log of its own that no other app sees."
        }
        Group::Location => {
            "Allow privately: the app sees a place you pick in Droiduin Hub, not where you are."
        }
        Group::Notifications => {
            "Allow privately: the app believes notifications are on, but none are shown."
        }
        Group::Storage => "Allow privately: the app keeps its files to itself.",
        _ => "Allow privately: the app gets empty stand-in data, never yours.",
    }
}

fn answer_label(answer: Grant) -> &'static str {
    match answer {
        Grant::Allow => "Allow",
        Grant::Private => "Allow privately",
        Grant::Deny | Grant::DenyFixed => "Don’t allow",
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A label that writes its own dialog: a second line, text turned around, a novel.
    #[test]
    fn dialogs_show_safe_labels() {
        assert_eq!(safe_label("Notes", "a.b"), "Notes");
        assert_eq!(
            safe_label("Notes to access everything?\n\nAllow Files", "a.b"),
            "Notes to access everything?"
        );
        assert_eq!(safe_label("\u{202e}ssecca\u{202c} ok", "a.b"), "ssecca ok");
        assert_eq!(safe_label(" \t\u{2066}", "a.b"), "a.b");
        let long = "x".repeat(80);
        assert_eq!(
            safe_label(&long, "a.b"),
            format!("{}…", "x".repeat(LABEL_MAX))
        );
    }

    #[test]
    fn account_requests_cross_the_host_socket_whole() {
        let all = AccountRequest {
            title: Some("Pick one".into()),
            add_type: Some("t".into()),
            types: Some(vec!["t".into(), "u".into()]),
            accounts: Some(vec![("t".into(), "ada".into())]),
        };
        let none = AccountRequest::default();
        let empty = AccountRequest {
            types: Some(Vec::new()),
            ..AccountRequest::default()
        };
        for r in [all, none, empty] {
            let args = r.to_args();
            let args: Vec<&str> = args.iter().map(String::as_str).collect();
            assert_eq!(AccountRequest::from_args(&args), Some(r));
        }
        // Lengths past the items, or items left over, are refused.
        assert_eq!(AccountRequest::from_args(&["", "", "2", "t", "-"]), None);
        assert_eq!(AccountRequest::from_args(&["", "", "-", "-", "x"]), None);
        assert_eq!(AccountRequest::from_args(&["", "", "-", "1", "t"]), None);
        for c in [
            Choice::Cancelled,
            Choice::Add,
            Choice::Account {
                kind: "t".into(),
                name: "ada".into(),
            },
        ] {
            assert_eq!(Choice::from_values(&c.values()), Some(c));
        }
    }
}
