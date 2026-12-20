//! An APK's component index (`system::index`), read from its binary manifest at install, so
//! the `droiduin-system` broker can reach the app's components from other apps and package
//! visibility (`system::visibility`) can decide who sees it without parsing APKs: its target
//! API, `<queries>` and `android:forceQueryable`, the permissions it defines and requests, and
//! each activity (and alias),
//! service, receiver and provider with its exported and enabled state, permission, process
//! (and for a service whether it is `android:isolatedProcess`),
//! intent filters (and whether they are `android:autoVerify`) and provider authorities, and
//! the account authenticators its services are (`android.accounts.AccountAuthenticator`
//! meta-data, whose XML is read from the APK).
//!
//! An app installed with splits gets its feature splits' components too: a split's
//! `<application>` children join the package's (AOSP `ParsingPackageUtils.parseSplitApk` and
//! `parseSplitApplication`), with the base's `<application>` defaults and target API. The
//! rest of a split's manifest (`<uses-permission>`, `<queries>`, `<permission>`) is not the
//! package's: Android ignores it (bundletool merges it into the base's manifest).
//!
//! Android's defaults apply: `exported` is true for a component with intent filters (false
//! without), and for a provider of an app targeting API < 17; a component's `permission`
//! defaults to the application's, a provider's read and write permissions to its
//! `permission`; the process to the application's, else the package. Spec: AOSP
//! `ParsingPackageUtils` and `ComponentParseUtils`.

use std::path::{Path, PathBuf};

use apk::{Event, ResourceTable, Typed, XmlParser};
use system::{
    index::{self, Component, Index, Kind, PermissionDef},
    intent::{Filter, PathKind},
};

use crate::{
    Result,
    apk_set::read_entry,
    manifest::{
        ATTR_EXPORTED, ATTR_HOST, ATTR_MIME_TYPE, ATTR_NAME, ATTR_PATH, ATTR_PATH_PATTERN,
        ATTR_PATH_PREFIX, ATTR_PATH_SUFFIX, ATTR_PORT, ATTR_PROCESS, ATTR_SCHEME,
        ATTR_TARGET_ACTIVITY, Resolve, attr_index, attr_string, bool_attr, data_attr, enabled,
        int_attr, qualify, reference_attr, string_attr,
    },
};

const ATTR_PERMISSION: u32 = 0x0101_0006;
const ATTR_READ_PERMISSION: u32 = 0x0101_0007;
const ATTR_WRITE_PERMISSION: u32 = 0x0101_0008;
const ATTR_PROTECTION_LEVEL: u32 = 0x0101_0009;
const ATTR_AUTHORITIES: u32 = 0x0101_0018;
const ATTR_GRANT_URI_PERMISSIONS: u32 = 0x0101_001b;
const ATTR_PRIORITY: u32 = 0x0101_001c;
const ATTR_TARGET_SDK_VERSION: u32 = 0x0101_0270;
const ATTR_RESOURCE: u32 = 0x0101_0025;
const ATTR_LABEL: u32 = 0x0101_0001;
const ATTR_ICON: u32 = 0x0101_0002;
const ATTR_ACCOUNT_TYPE: u32 = 0x0101_028f;
const ATTR_SMALL_ICON: u32 = 0x0101_029e;
const ATTR_ACCOUNT_PREFERENCES: u32 = 0x0101_029f;
const ATTR_CUSTOM_TOKENS: u32 = 0x0101_033b;
const ATTR_FORCE_QUERYABLE: u32 = 0x0101_0608;
const ATTR_ISOLATED_PROCESS: u32 = 0x0101_03a9;
const ATTR_AUTO_VERIFY: u32 = 0x0101_04ee;
const ATTR_VALUE: u32 = 0x0101_0024;
/// The meta-data (and intent action) of an account authenticator service.
const AUTHENTICATOR_META_DATA: &str = "android.accounts.AccountAuthenticator";
/// The `<application>` meta-data naming the services this component replaces:
/// `<package>|<action>` pairs, `;`-separated (see `system::index`).
const OVERLAY_META_DATA: &str = "droiduin.overlay";
/// Providers stopped being exported by default at API 17.
const PROVIDER_EXPORT_DEFAULT_BEFORE_SDK: i64 = 17;

/// Writes the component index of `apk` and its installed splits
/// ([`crate::apk_set::app_apks`]) to `app_dir`.
pub(crate) fn store(apk: &Path, app_dir: &Path) -> Result<()> {
    read(&crate::apk_set::app_apks(apk)?)?.write(app_dir)?;
    Ok(())
}

/// Writes the index of an app installed before indexes (or their current version) existed
/// (`run` and `setup` call this), and adds the App Link domains it declares that its
/// `domains` file lacks, unchecked (`crate::app_links` checks them at install, else when a
/// link first finds the app): an older index may have missed some (a feature split's).
pub(crate) fn ensure(apk: &Path, app_dir: &Path) {
    if Index::current(app_dir) {
        return;
    }
    if let Err(e) = store(apk, app_dir) {
        eprintln!("W/droiduin: {}: no component index: {e}", apk.display());
        return;
    }
    let declared = system::domains::declared(&Index::read(app_dir));
    let mut domains = system::domains::Domains::read(app_dir);
    let known = domains.entries.len();
    let missing: Vec<String> = declared
        .into_iter()
        .filter(|h| !domains.entries.iter().any(|e| e.host == *h))
        .collect();
    domains
        .entries
        .extend(system::domains::Domains::new(missing).entries);
    let exists = app_dir.join(system::domains::FILE).exists();
    if (!exists || domains.entries.len() > known)
        && let Err(e) = domains.write(app_dir)
    {
        eprintln!(
            "W/droiduin: {}: no App Link domains: {e}",
            app_dir.display()
        );
    }
}

/// Refuses to install `apk` as `package` when a provider authority it declares is another
/// installed package's, as AOSP's `INSTALL_FAILED_CONFLICTING_PROVIDER`: the other app's
/// clients would otherwise depend on which one the broker picks (the first registration,
/// `system::permissions::registration_rank`), and an app installed first could take the
/// queries meant for another. microG's packages from the hub and the preinstalled ones
/// (`installer`) are exempt: they win their authorities, as Android's system image does. The
/// preinstalled ones' authorities stay theirs while they aren't installed (installed when an
/// app needs them): their APKs in `framework` count as installed.
pub(crate) fn check_authorities(
    prefix: &prefix::Prefix,
    framework: &Path,
    package: &str,
    installer: Option<&str>,
    apks: &[PathBuf],
) -> Result<()> {
    if installer == Some(prefix::microg::INSTALLER)
        || installer == Some(prefix::preinstalled::INSTALLER)
    {
        return Ok(());
    }
    let mine = read(apks)?;
    if authorities(&mine).next().is_none() {
        return Ok(());
    }
    let installed = prefix::packages::read(&prefix.packages_list())?;
    let others = installed
        .iter()
        .filter(|p| p.name != package)
        .map(|p| (p.name.as_str(), Index::read(&prefix.app_dir(&p.name))));
    let reserved = prefix::preinstalled::PACKAGES
        .iter()
        .filter_map(|(name, apk)| Some((*name, read(&[framework.join(apk)]).ok()?)));
    match conflict(&mine, others.chain(reserved)) {
        Some((authority, owner)) => Err(format!(
            "{package}: provider authority {authority} belongs to {owner}, installed already"
        )
        .into()),
        None => Ok(()),
    }
}

/// The provider authorities `index` declares.
fn authorities(index: &Index) -> impl Iterator<Item = &str> {
    index
        .components
        .iter()
        .filter(|c| c.kind == Kind::Provider)
        .flat_map(|c| c.authorities.iter().map(String::as_str))
}

/// The first authority of `mine` that a package of `others` declares, and that package.
fn conflict<'a>(
    mine: &Index,
    others: impl Iterator<Item = (&'a str, Index)>,
) -> Option<(String, &'a str)> {
    for (name, index) in others {
        if let Some(a) = authorities(&index).find(|a| authorities(mine).any(|m| m == *a)) {
            return Some((a.to_owned(), name));
        }
    }
    None
}

/// The component index of `apks`: a base APK and its splits, whose components join the
/// base's (see the module docs).
pub(crate) fn read(apks: &[PathBuf]) -> Result<Index> {
    let (base_apk, splits) = apks.split_first().ok_or("no APK")?;
    let mut index = Index::default();
    let mut base = Base::default();
    let mut base_zip = crate::apk_set::zip(base_apk)?;
    // Read when an authenticator needs it.
    let mut base_arsc = None;
    read_one(
        base_apk,
        &mut base_zip,
        None,
        &mut base_arsc,
        &mut base,
        &mut index,
    )?;
    for split in splits {
        let mut zip = crate::apk_set::zip(split)?;
        read_one(
            split,
            &mut zip,
            Some(&mut base_zip),
            &mut base_arsc,
            &mut base,
            &mut index,
        )?;
    }
    Ok(index)
}

/// Adds `apk`'s components to `index`: a base APK's (`base_zip` `None`, which fills `base`),
/// else a split's, with `base`'s defaults. An authenticator's XML is the split's, else the
/// base's, as are its resources.
fn read_one(
    apk: &Path,
    zip: &mut crate::apk_set::Zip,
    mut base_zip: Option<&mut crate::apk_set::Zip>,
    base_arsc: &mut Option<Vec<u8>>,
    base: &mut Base,
    index: &mut Index,
) -> Result<()> {
    let axml = read_entry(&mut zip.by_name("AndroidManifest.xml")?)?;
    let split = base_zip.is_some();
    // A split's filters name the base's string resources.
    let strings = match base_zip.as_deref_mut() {
        Some(b) => b,
        None => &mut *zip,
    };
    let authenticators = parse(
        &axml,
        &mut crate::manifest::string_resolver(strings),
        base,
        split,
        index,
    )
    .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()))?;
    if authenticators.is_empty() {
        return Ok(());
    }
    let arsc = |zip: &mut crate::apk_set::Zip| -> Result<Vec<u8>> {
        match zip.by_name("resources.arsc") {
            Ok(mut e) => Ok(read_entry(&mut e)?),
            Err(_) => Ok(Vec::new()),
        }
    };
    if base_arsc.is_none() {
        let bytes = match base_zip.as_deref_mut() {
            Some(b) => arsc(b)?,
            None => arsc(zip)?,
        };
        *base_arsc = Some(bytes);
    }
    let own_arsc = match split {
        true => Some(arsc(zip)?),
        false => None,
    };
    let tables: Vec<&[u8]> = base_arsc
        .as_deref()
        .into_iter()
        .chain(own_arsc.as_deref())
        .filter(|t| !t.is_empty())
        .collect();
    let table = ResourceTable::new(&tables)?;
    for (i, id) in authenticators {
        let found = authenticator(zip, &table, id).or_else(|e| match base_zip.as_deref_mut() {
            Some(base) => authenticator(base, &table, id),
            None => Err(e),
        });
        match found {
            Ok(a) => index.components[i].authenticator = a,
            Err(e) => eprintln!(
                "W/droiduin: {}: authenticator {}: {e}",
                apk.display(),
                index.components[i].name
            ),
        }
    }
    Ok(())
}

/// The `<account-authenticator>` of XML resource `id`; `None` without an account type.
fn authenticator(
    zip: &mut crate::apk_set::Zip,
    table: &ResourceTable,
    id: u32,
) -> Result<Option<index::Authenticator>> {
    let file = table
        .entry(id)?
        .and_then(|e| {
            let v = e.value()?;
            e.string(v).ok().flatten().map(|s| s.to_string())
        })
        .ok_or("no XML file")?;
    let xml = read_entry(&mut zip.by_name(&file)?)?;
    let mut p = XmlParser::new(&xml)?;
    loop {
        match p.next()? {
            Event::EndDocument => return Ok(None),
            Event::StartTag => break,
            _ => {}
        }
    }
    if p.name()?.is_none_or(|n| n != "account-authenticator") {
        return Ok(None);
    }
    let account_type = match attr_index(&p, ATTR_ACCOUNT_TYPE, "accountType")? {
        Some(i) => match p.attribute(i).map(|a| a.value.typed()) {
            Some(Typed::Reference(r)) => table.entry(r)?.and_then(|e| {
                let v = e.value()?;
                e.string(v).ok().flatten().map(|s| s.to_string())
            }),
            _ => attr_string(&p, i)?,
        },
        None => None,
    };
    let Some(account_type) = account_type.filter(|t| !t.is_empty()) else {
        return Ok(None);
    };
    let reference = |id, name| reference_attr(&p, id, name).map(|r| r.unwrap_or(0));
    Ok(Some(index::Authenticator {
        account_type,
        label: reference(ATTR_LABEL, "label")?,
        icon: reference(ATTR_ICON, "icon")?,
        small_icon: reference(ATTR_SMALL_ICON, "smallIcon")?,
        preferences: reference(ATTR_ACCOUNT_PREFERENCES, "accountPreferences")?,
        custom_tokens: bool_attr(&p, ATTR_CUSTOM_TOKENS, "customTokens")? == Some(true),
    }))
}

/// The `<application>` attributes components inherit.
#[derive(Default)]
struct App {
    enabled: bool,
    permission: Option<String>,
    process: Option<String>,
}

/// What a split's components take from the base APK's manifest.
struct Base {
    package: String,
    target_sdk: i64,
    app: App,
}

impl Default for Base {
    fn default() -> Base {
        Base {
            package: String::new(),
            // As Android reads a manifest without `<uses-sdk>`.
            target_sdk: 1,
            app: App::default(),
        }
    }
}

/// Adds the manifest's components to `index`, and returns the authenticator meta-data
/// resources of its services (index in `components`, XML resource id). A base APK's
/// manifest (`split` false) also gives the package's own entries and fills `base`; a split's
/// gives only its `<application>`'s components and overlays, with `base`'s defaults.
/// `resolve` gives the string resource a filter's `<data>` attribute names.
fn parse(
    axml: &[u8],
    resolve: &mut Resolve,
    base: &mut Base,
    split: bool,
    index: &mut Index,
) -> Result<Vec<(usize, u32)>> {
    let mut p = XmlParser::new(axml)?;
    let mut authenticators = Vec::new();
    let mut authenticator_xml = None;
    // Inside `<application>`.
    let mut in_app = false;
    // The component being read, and whether its exported state was explicit.
    let mut current: Option<(Component, Option<bool>)> = None;
    let mut in_queries = false;
    loop {
        match p.next()? {
            Event::EndDocument => break,
            Event::StartTag => {
                let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                if p.depth() == 2 {
                    in_app = name == "application";
                }
                // A split adds its `<application>`'s children alone.
                if split && (p.depth() < 3 || !in_app) {
                    continue;
                }
                match (p.depth(), name.as_str()) {
                    (1, "manifest") => {
                        base.package = p
                            .find_attribute(None, "package")?
                            .map(|i| crate::manifest::attr_string(&p, i))
                            .transpose()?
                            .flatten()
                            .unwrap_or_default();
                    }
                    (2, "uses-sdk") => {
                        if let Some(t) = int_attr(&p, ATTR_TARGET_SDK_VERSION, "targetSdkVersion")?
                        {
                            base.target_sdk = t;
                        }
                    }
                    (2, "permission") => {
                        if let Some(name) = string_attr(&p, ATTR_NAME, "name")? {
                            let protection =
                                int_attr(&p, ATTR_PROTECTION_LEVEL, "protectionLevel")?;
                            index.permissions.push(PermissionDef {
                                name,
                                protection: protection.unwrap_or(0) as u32,
                            });
                        }
                    }
                    (2, "uses-permission" | "uses-permission-sdk-23" | "uses-permission-sdk-m") => {
                        index.uses.extend(string_attr(&p, ATTR_NAME, "name")?);
                    }
                    (2, "queries") => in_queries = true,
                    (3, "package") if in_queries => {
                        index.queries.extend(string_attr(&p, ATTR_NAME, "name")?);
                    }
                    (3, "provider") if in_queries => {
                        let authorities = string_attr(&p, ATTR_AUTHORITIES, "authorities")?;
                        index.query_authorities.extend(
                            authorities
                                .iter()
                                .flat_map(|a| a.split(';'))
                                .map(|a| a.trim().to_owned()),
                        );
                    }
                    (3, "intent") if in_queries => index.query_intents.push(Filter::default()),
                    (4, element @ ("action" | "category" | "data")) if in_queries => {
                        if let Some(f) = index.query_intents.last_mut() {
                            filter_element(&p, resolve, element, f)?;
                        }
                    }
                    (2, "application") => {
                        base.app = App {
                            enabled: enabled(&p)?,
                            permission: string_attr(&p, ATTR_PERMISSION, "permission")?,
                            process: string_attr(&p, ATTR_PROCESS, "process")?,
                        };
                        index.force_queryable =
                            bool_attr(&p, ATTR_FORCE_QUERYABLE, "forceQueryable")? == Some(true);
                    }
                    (3, "meta-data")
                        if in_app
                            && string_attr(&p, ATTR_NAME, "name")?.as_deref()
                                == Some(OVERLAY_META_DATA) =>
                    {
                        if let Some(value) = string_attr(&p, ATTR_VALUE, "value")? {
                            index.overlays.extend(overlay_pairs(&value));
                        }
                    }
                    (3, "activity" | "activity-alias" | "service" | "receiver" | "provider")
                        if in_app =>
                    {
                        current = component(&p, &name, &base.package, &base.app)?;
                        authenticator_xml = None;
                    }
                    (4, "intent-filter") => {
                        if let Some((c, _)) = current.as_mut() {
                            let priority = int_attr(&p, ATTR_PRIORITY, "priority")?;
                            c.filters.push(Filter {
                                priority: priority.unwrap_or(0) as i32,
                                auto_verify: bool_attr(&p, ATTR_AUTO_VERIFY, "autoVerify")?
                                    == Some(true),
                                ..Filter::default()
                            });
                        }
                    }
                    (4, "meta-data")
                        if current
                            .as_ref()
                            .is_some_and(|(c, _)| c.kind == Kind::Service)
                            && string_attr(&p, ATTR_NAME, "name")?.as_deref()
                                == Some(AUTHENTICATOR_META_DATA) =>
                    {
                        authenticator_xml = reference_attr(&p, ATTR_RESOURCE, "resource")?;
                    }
                    (5, element @ ("action" | "category" | "data")) => {
                        let Some(f) = current.as_mut().and_then(|(c, _)| c.filters.last_mut())
                        else {
                            continue;
                        };
                        filter_element(&p, resolve, element, f)?;
                    }
                    _ => {}
                }
            }
            Event::EndTag => {
                if p.depth() == 2 && p.name()?.is_some_and(|n| n == "queries") {
                    in_queries = false;
                }
                if p.depth() == 2 {
                    in_app = false;
                }
                if p.depth() == 3
                    && !in_queries
                    && let Some((mut c, exported)) = current.take()
                {
                    let default = match c.kind {
                        Kind::Provider => base.target_sdk < PROVIDER_EXPORT_DEFAULT_BEFORE_SDK,
                        _ => !c.filters.is_empty(),
                    };
                    if exported.unwrap_or(default) {
                        c.flags |= index::EXPORTED;
                    }
                    // Android binds an authenticator only through its filter's action.
                    if let Some(id) = authenticator_xml.take()
                        && c.filters
                            .iter()
                            .any(|f| f.actions.iter().any(|a| a == AUTHENTICATOR_META_DATA))
                    {
                        authenticators.push((index.components.len(), id));
                    }
                    index.components.push(c);
                }
            }
            _ => {}
        }
    }
    if !split {
        index.target_sdk = u32::try_from(base.target_sdk).unwrap_or(0);
    }
    Ok(authenticators)
}

/// The component an element at depth 3 starts, with its explicit `exported` value.
fn component(
    p: &XmlParser,
    element: &str,
    package: &str,
    app: &App,
) -> Result<Option<(Component, Option<bool>)>> {
    let kind = match element {
        "activity" | "activity-alias" => Kind::Activity,
        "service" => Kind::Service,
        "receiver" => Kind::Receiver,
        _ => Kind::Provider,
    };
    let Some(name) = string_attr(p, ATTR_NAME, "name")? else {
        return Ok(None);
    };
    let alias_target = match element {
        "activity-alias" => string_attr(p, ATTR_TARGET_ACTIVITY, "targetActivity")?,
        _ => None,
    };
    if element == "activity-alias" && alias_target.is_none() {
        return Ok(None);
    }
    let enabled_here = enabled(p)?;
    let process = string_attr(p, ATTR_PROCESS, "process")?
        .or_else(|| app.process.clone())
        .map(|p| match p.starts_with(':') {
            true => format!("{package}{p}"),
            false => p,
        })
        .unwrap_or_else(|| package.to_owned());
    let permission = string_attr(p, ATTR_PERMISSION, "permission")?.or(app.permission.clone());
    let mut flags = 0;
    if app.enabled && enabled_here {
        flags |= index::ENABLED;
    }
    let mut c = Component {
        kind,
        name: qualify(package, &name),
        flags,
        permission: permission.clone(),
        process,
        filters: Vec::new(),
        authorities: Vec::new(),
        read_permission: None,
        write_permission: None,
        authenticator: None,
    };
    if kind == Kind::Service
        && bool_attr(p, ATTR_ISOLATED_PROCESS, "isolatedProcess")? == Some(true)
    {
        c.flags |= index::ISOLATED;
    }
    if kind == Kind::Provider {
        c.permission = string_attr(p, ATTR_PERMISSION, "permission")?;
        c.authorities = string_attr(p, ATTR_AUTHORITIES, "authorities")?
            .map(|a| a.split(';').map(|s| s.trim().to_owned()).collect())
            .unwrap_or_default();
        c.read_permission =
            string_attr(p, ATTR_READ_PERMISSION, "readPermission")?.or(c.permission.clone());
        c.write_permission =
            string_attr(p, ATTR_WRITE_PERMISSION, "writePermission")?.or(c.permission.clone());
        if bool_attr(p, ATTR_GRANT_URI_PERMISSIONS, "grantUriPermissions")? == Some(true) {
            c.flags |= index::GRANT_URIS;
        }
    }
    Ok(Some((c, bool_attr(p, ATTR_EXPORTED, "exported")?)))
}

/// The pairs of a `droiduin.overlay` meta-data value: `<package>|<action>` entries,
/// `;`-separated. Whitespace around an entry or its two parts is trimmed; an entry without
/// `|`, or with an empty part, says nothing and is skipped.
fn overlay_pairs(value: &str) -> Vec<(String, String)> {
    value
        .split(';')
        .filter_map(|entry| {
            let (target, action) = entry.trim().split_once('|')?;
            let (target, action) = (target.trim(), action.trim());
            (!target.is_empty() && !action.is_empty())
                .then(|| (target.to_owned(), action.to_owned()))
        })
        .collect()
}

/// An `<action>`, `<category>` or `<data>` element of a filter.
fn filter_element(
    p: &XmlParser,
    resolve: &mut Resolve,
    element: &str,
    f: &mut Filter,
) -> Result<()> {
    match element {
        "action" => f.actions.extend(string_attr(p, ATTR_NAME, "name")?),
        "category" => f.categories.extend(string_attr(p, ATTR_NAME, "name")?),
        _ => read_data(p, resolve, f)?,
    }
    Ok(())
}

/// A `<data>` element's scheme, authority, paths and MIME type (each literal or a string
/// resource).
fn read_data(p: &XmlParser, resolve: &mut Resolve, f: &mut Filter) -> Result<()> {
    if let Some(scheme) = data_attr(p, resolve, ATTR_SCHEME, "scheme")? {
        f.schemes.push(scheme.to_ascii_lowercase());
    }
    if let Some(host) = data_attr(p, resolve, ATTR_HOST, "host")? {
        let port = int_attr(p, ATTR_PORT, "port")?.map_or(-1, |n| n as i32);
        f.hosts.push((host, port));
    }
    for (id, name, kind) in [
        (ATTR_PATH, "path", PathKind::Literal),
        (ATTR_PATH_PREFIX, "pathPrefix", PathKind::Prefix),
        (ATTR_PATH_SUFFIX, "pathSuffix", PathKind::Suffix),
        (ATTR_PATH_PATTERN, "pathPattern", PathKind::Glob),
    ] {
        if let Some(path) = data_attr(p, resolve, id, name)? {
            f.paths.push((kind, path));
        }
    }
    if let Some(t) = data_attr(p, resolve, ATTR_MIME_TYPE, "mimeType")? {
        f.types.push(t.to_ascii_lowercase());
    }
    Ok(())
}

#[cfg(test)]
mod tests {
    use system::index::{Component, ENABLED, EXPORTED};

    use super::*;

    fn providers(authorities: &[&str]) -> Index {
        Index {
            components: vec![Component {
                kind: Kind::Provider,
                name: "P".into(),
                flags: ENABLED | EXPORTED,
                permission: None,
                process: String::new(),
                filters: Vec::new(),
                authorities: authorities.iter().map(|a| (*a).to_owned()).collect(),
                read_permission: None,
                write_permission: None,
                authenticator: None,
            }],
            ..Index::default()
        }
    }

    #[test]
    fn another_packages_authority_is_a_conflict() {
        let others = || {
            [
                ("a.b", providers(&["a.b.files"])),
                ("c.d", providers(&["c.d.x", "shared"])),
            ]
            .into_iter()
        };
        let mine = providers(&["mine", "shared"]);
        assert_eq!(conflict(&mine, others()), Some(("shared".into(), "c.d")));
        assert_eq!(conflict(&providers(&["mine"]), others()), None);
        assert_eq!(conflict(&Index::default(), others()), None);
    }

    #[test]
    fn overlay_meta_data_is_a_list_of_pairs() {
        // A pair is `<package>|<action>`; several are `;`-separated, with the space around
        // their parts dropped.
        assert_eq!(
            overlay_pairs("com.google.android.gms|com.google.android.gms.trustagent.StateApi"),
            [(
                "com.google.android.gms".to_owned(),
                "com.google.android.gms.trustagent.StateApi".to_owned()
            )]
        );
        assert_eq!(
            overlay_pairs(" a | x ; b | y "),
            [
                ("a".to_owned(), "x".to_owned()),
                ("b".to_owned(), "y".to_owned())
            ]
        );
        // An empty value, an entry without `|`, and an entry with an empty part say nothing.
        assert_eq!(overlay_pairs(""), []);
        assert_eq!(overlay_pairs("just-a-package"), []);
        assert_eq!(overlay_pairs("a|;|b"), []);
        // A bad entry between two good ones skips only itself.
        assert_eq!(
            overlay_pairs("a|x;junk;b|y"),
            [
                ("a".to_owned(), "x".to_owned()),
                ("b".to_owned(), "y".to_owned())
            ]
        );
    }
}
