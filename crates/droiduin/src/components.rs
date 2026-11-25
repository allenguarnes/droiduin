//! An APK's component index (`system::index`), read from its binary manifest at install, so
//! the `droiduin-system` broker can reach the app's components from other apps without
//! parsing APKs: the permissions it defines and requests, and each activity (and alias),
//! service, receiver and provider with its exported and enabled state, permission, process,
//! intent filters and provider authorities.
//!
//! Android's defaults apply: `exported` is true for a component with intent filters (false
//! without), and for a provider of an app targeting API < 17; a component's `permission`
//! defaults to the application's, a provider's read and write permissions to its
//! `permission`; the process to the application's, else the package. Spec: AOSP
//! `ParsingPackageUtils` and `ComponentParseUtils`.

use std::{fs::File, io::Read as _, path::Path};

use apk::{Event, XmlParser};
use system::{
    index::{self, Component, Index, Kind, PermissionDef},
    intent::{Filter, PathKind},
};
use zip::ZipArchive;

use crate::{
    Result,
    manifest::{
        ATTR_EXPORTED, ATTR_HOST, ATTR_MIME_TYPE, ATTR_NAME, ATTR_PATH, ATTR_PATH_PATTERN,
        ATTR_PATH_PREFIX, ATTR_PATH_SUFFIX, ATTR_PORT, ATTR_PROCESS, ATTR_SCHEME,
        ATTR_TARGET_ACTIVITY, bool_attr, enabled, int_attr, qualify, string_attr,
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
/// Providers stopped being exported by default at API 17.
const PROVIDER_EXPORT_DEFAULT_BEFORE_SDK: i64 = 17;

/// Writes `apk`'s component index to `app_dir`.
pub(crate) fn store(apk: &Path, app_dir: &Path) -> Result<()> {
    read(apk)?.write(app_dir)?;
    Ok(())
}

/// Writes the index of an app installed before indexes existed (`run` and `setup` call this).
pub(crate) fn ensure(apk: &Path, app_dir: &Path) {
    if app_dir.join(index::FILE).exists() {
        return;
    }
    if let Err(e) = store(apk, app_dir) {
        eprintln!("W/droiduin: {}: no component index: {e}", apk.display());
    }
}

/// `apk`'s component index.
pub(crate) fn read(apk: &Path) -> Result<Index> {
    let mut zip = ZipArchive::new(File::open(apk)?)?;
    let mut entry = zip.by_name("AndroidManifest.xml")?;
    let mut axml = Vec::with_capacity(entry.size() as usize);
    entry.read_to_end(&mut axml)?;
    parse(&axml).map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()).into())
}

/// The `<application>` attributes components inherit.
#[derive(Default)]
struct App {
    enabled: bool,
    permission: Option<String>,
    process: Option<String>,
}

fn parse(axml: &[u8]) -> Result<Index> {
    let mut p = XmlParser::new(axml)?;
    let mut index = Index::default();
    let mut package = String::new();
    let mut target_sdk = 1;
    let mut app = App::default();
    // The component being read, and whether its exported state was explicit.
    let mut current: Option<(Component, Option<bool>)> = None;
    let mut in_queries = false;
    loop {
        match p.next()? {
            Event::EndDocument => break,
            Event::StartTag => {
                let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                match (p.depth(), name.as_str()) {
                    (1, "manifest") => {
                        package = p
                            .find_attribute(None, "package")?
                            .map(|i| crate::manifest::attr_string(&p, i))
                            .transpose()?
                            .flatten()
                            .unwrap_or_default();
                    }
                    (2, "uses-sdk") => {
                        if let Some(t) = int_attr(&p, ATTR_TARGET_SDK_VERSION, "targetSdkVersion")?
                        {
                            target_sdk = t;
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
                            filter_element(&p, element, f)?;
                        }
                    }
                    (2, "application") => {
                        app = App {
                            enabled: enabled(&p)?,
                            permission: string_attr(&p, ATTR_PERMISSION, "permission")?,
                            process: string_attr(&p, ATTR_PROCESS, "process")?,
                        };
                    }
                    (3, "activity" | "activity-alias" | "service" | "receiver" | "provider") => {
                        current = component(&p, &name, &package, &app)?;
                    }
                    (4, "intent-filter") => {
                        if let Some((c, _)) = current.as_mut() {
                            let priority = int_attr(&p, ATTR_PRIORITY, "priority")?;
                            c.filters.push(Filter {
                                priority: priority.unwrap_or(0) as i32,
                                ..Filter::default()
                            });
                        }
                    }
                    (5, element @ ("action" | "category" | "data")) => {
                        let Some(f) = current.as_mut().and_then(|(c, _)| c.filters.last_mut())
                        else {
                            continue;
                        };
                        filter_element(&p, element, f)?;
                    }
                    _ => {}
                }
            }
            Event::EndTag => {
                if p.depth() == 2 && p.name()?.is_some_and(|n| n == "queries") {
                    in_queries = false;
                }
                if p.depth() == 3
                    && !in_queries
                    && let Some((mut c, exported)) = current.take()
                {
                    let default = match c.kind {
                        Kind::Provider => target_sdk < PROVIDER_EXPORT_DEFAULT_BEFORE_SDK,
                        _ => !c.filters.is_empty(),
                    };
                    if exported.unwrap_or(default) {
                        c.flags |= index::EXPORTED;
                    }
                    index.components.push(c);
                }
            }
            _ => {}
        }
    }
    Ok(index)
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
    };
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

/// An `<action>`, `<category>` or `<data>` element of a filter.
fn filter_element(p: &XmlParser, element: &str, f: &mut Filter) -> Result<()> {
    match element {
        "action" => f.actions.extend(string_attr(p, ATTR_NAME, "name")?),
        "category" => f.categories.extend(string_attr(p, ATTR_NAME, "name")?),
        _ => read_data(p, f)?,
    }
    Ok(())
}

/// A `<data>` element's scheme, authority, paths and MIME type.
fn read_data(p: &XmlParser, f: &mut Filter) -> Result<()> {
    if let Some(scheme) = string_attr(p, ATTR_SCHEME, "scheme")? {
        f.schemes.push(scheme.to_ascii_lowercase());
    }
    if let Some(host) = string_attr(p, ATTR_HOST, "host")? {
        let port = int_attr(p, ATTR_PORT, "port")?.map_or(-1, |n| n as i32);
        f.hosts.push((host, port));
    }
    for (id, name, kind) in [
        (ATTR_PATH, "path", PathKind::Literal),
        (ATTR_PATH_PREFIX, "pathPrefix", PathKind::Prefix),
        (ATTR_PATH_SUFFIX, "pathSuffix", PathKind::Suffix),
        (ATTR_PATH_PATTERN, "pathPattern", PathKind::Glob),
    ] {
        if let Some(path) = string_attr(p, id, name)? {
            f.paths.push((kind, path));
        }
    }
    if let Some(t) = string_attr(p, ATTR_MIME_TYPE, "mimeType")? {
        f.types.push(t.to_ascii_lowercase());
    }
    Ok(())
}
