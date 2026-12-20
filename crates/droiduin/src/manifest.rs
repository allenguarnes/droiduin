//! What the launcher and the installer need from an APK's binary `AndroidManifest.xml`:
//! the package, split name, version, launcher activity, theme, label, icons and app category, the
//! desktop handlers its VIEW intent filters ask for and the links they take, its static shortcuts resource, the
//! permissions it requests, the shared libraries it
//! uses (see [`Manifest::library_jars`]), and its `android:localeConfig` resource.
//!
//! An installed app's manifest ([`Manifest::read`] of its `base.apk`, or [`Manifest::read_set`]
//! of a base and its splits) has its feature splits' activities too, as Android merges a
//! split's `<application>` children into the package (AOSP
//! `ParsingPackageUtils.parseSplitApplication`): the launcher activity (Chromium's is in its
//! `chrome` split), the handlers and links of their filters, their processes and the
//! `<uses-library>` a split adds. The rest of a split's manifest is not the package's.
//!
//! Attribute ids are from AOSP `frameworks/base/core/res/res/values/public.xml`; an
//! attribute is found by id first, then by name in the android namespace.

use std::path::{Path, PathBuf};

use apk::{Event, ResourceTable, Typed, XmlParser};

use crate::{
    Result,
    apk_set::read_entry,
    links::{LinkFilter, PathMatcher},
};

const ANDROID_NS: &str = "http://schemas.android.com/apk/res/android";
const ATTR_THEME: u32 = 0x0101_0000;
const ATTR_LABEL: u32 = 0x0101_0001;
const ATTR_ICON: u32 = 0x0101_0002;
pub(crate) const ATTR_NAME: u32 = 0x0101_0003;
const ATTR_ENABLED: u32 = 0x0101_000e;
pub(crate) const ATTR_EXPORTED: u32 = 0x0101_0010;
pub(crate) const ATTR_PROCESS: u32 = 0x0101_0011;
const ATTR_RESOURCE: u32 = 0x0101_0025;
const ATTR_ISOLATED_SPLITS: u32 = 0x0101_054b;
pub(crate) const ATTR_MIME_TYPE: u32 = 0x0101_0026;
pub(crate) const ATTR_SCHEME: u32 = 0x0101_0027;
pub(crate) const ATTR_HOST: u32 = 0x0101_0028;
pub(crate) const ATTR_PORT: u32 = 0x0101_0029;
pub(crate) const ATTR_PATH: u32 = 0x0101_002a;
pub(crate) const ATTR_PATH_PREFIX: u32 = 0x0101_002b;
pub(crate) const ATTR_PATH_PATTERN: u32 = 0x0101_002c;
const ATTR_SSP: u32 = 0x0101_03e3;
const ATTR_SSP_PREFIX: u32 = 0x0101_03e4;
const ATTR_SSP_PATTERN: u32 = 0x0101_03e5;
pub(crate) const ATTR_PATH_SUFFIX: u32 = 0x0101_061e;
const ATTR_SSP_SUFFIX: u32 = 0x0101_061f;
const ATTR_PATH_ADVANCED_PATTERN: u32 = 0x0101_0620;
const ATTR_SSP_ADVANCED_PATTERN: u32 = 0x0101_0621;
pub(crate) const ATTR_TARGET_ACTIVITY: u32 = 0x0101_0202;
const ATTR_VERSION_CODE: u32 = 0x0101_021b;
const ATTR_VERSION_NAME: u32 = 0x0101_021c;
const ATTR_MIN_SDK_VERSION: u32 = 0x0101_020c;
const ATTR_TARGET_SDK_VERSION: u32 = 0x0101_0270;
const ATTR_REQUIRED: u32 = 0x0101_028e;
const ATTR_ROUND_ICON: u32 = 0x0101_052c;
const ATTR_APP_CATEGORY: u32 = 0x0101_0545;
const ATTR_LOCALE_CONFIG: u32 = 0x0101_065b;
const ACTION_MAIN: &str = "android.intent.action.MAIN";
const CATEGORY_LAUNCHER: &str = "android.intent.category.LAUNCHER";
const ACTION_VIEW: &str = "android.intent.action.VIEW";
const CATEGORY_DEFAULT: &str = "android.intent.category.DEFAULT";
const META_SHORTCUTS: &str = "android.app.shortcuts";
/// Web links stay with the user's browser: browser-like apps claim them, and an Android app
/// should not compete for them.
const WEB_SCHEMES: [&str; 2] = ["http", "https"];
/// MIME types an app never claims on the desktop: web pages (the browser's), folders (the
/// file manager's), and what the desktop runs or installs (programs, scripts, desktop
/// entries, packages). A desktop with no default for a type picks a handler itself,
/// preferring the user's own entries (an app's), so claiming one could put an app in
/// charge of it unasked, and these are the ones that matter most.
const RESERVED_TYPES: [&str; 16] = [
    "text/html",
    "application/xhtml+xml",
    "inode/directory",
    "application/x-desktop",
    "application/x-executable",
    "application/x-pie-executable",
    "application/x-sharedlib",
    "application/x-shellscript",
    "text/x-shellscript",
    "application/x-ms-dos-executable",
    "application/x-msdownload",
    "application/vnd.microsoft.portable-executable",
    "application/x-msi",
    "application/vnd.flatpak.ref",
    "application/x-rpm",
    "application/vnd.debian.binary-package",
];
/// The shared library Android kept on the boot class path for apps targeting API < 28.
pub(crate) const APACHE_HTTP: &str = "org.apache.http.legacy";
const APACHE_HTTP_BOOT_BEFORE_SDK: i64 = 28;

/// Class names are fully qualified.
#[derive(Debug, PartialEq)]
pub struct Manifest {
    pub package: String,
    /// `<manifest split>`: the split's name, `None` for a base APK.
    pub split: Option<String>,
    /// `<manifest android:versionCode>`, 0 if unset.
    pub version_code: i64,
    /// `<manifest android:versionName>`, empty if unset or a resource reference.
    pub version_name: String,
    /// `<application android:name>`, if set.
    pub application: Option<String>,
    /// The first enabled `<activity>` with a MAIN/LAUNCHER intent filter, or the
    /// `targetActivity` of such an `<activity-alias>`; `None` for an APK without one (a
    /// library or an app's plugin), which can't be launched and gets no desktop entry.
    pub activity: Option<String>,
    /// `android:theme` style id of that activity, else of the application; 0 if neither.
    pub theme: u32,
    /// `android:label` of that activity, else of the application, as the Launcher takes it:
    /// `@0x<id>` for a string resource, else the literal text (empty if none).
    pub label: String,
    /// `android:icon` / `android:roundIcon` drawable ids of that activity, else of the
    /// application; 0 if neither.
    pub icon: u32,
    pub round_icon: u32,
    /// `<application android:appCategory>` (`ApplicationInfo.CATEGORY_*`), if set.
    pub category: Option<i32>,
    /// Desktop `MimeType=` values for the VIEW intent filters of enabled, exported
    /// activities, sorted: `x-scheme-handler/<scheme>` and MIME types (see [`filter_handlers`]).
    pub handlers: Vec<String>,
    /// What those filters asked for that is not a handler (web schemes, wildcard types).
    pub skipped_handlers: Vec<String>,
    /// Those of these filters that take links (schemes and no MIME types), with their
    /// authorities and paths: which links the app takes (see `crate::links`).
    pub links: Vec<LinkFilter>,
    /// The `android.app.shortcuts` XML resource of the launcher activity, 0 if none.
    pub shortcuts: u32,
    /// `<uses-permission>` (and `-sdk-23`) names, in manifest order.
    pub permissions: Vec<String>,
    /// `android:process` names of `<activity>` elements other than the package's own, in
    /// manifest order without repeats (`:name` qualified with the package): the app's
    /// processes besides the main one.
    pub processes: Vec<String>,
    /// `<uses-sdk android:targetSdkVersion>`, else `minSdkVersion`, else 1 (as Android reads it).
    pub target_sdk: i64,
    /// `<application><uses-library>`: each name and its `android:required` (default true).
    pub libraries: Vec<(String, bool)>,
    /// `<application android:localeConfig>`: the XML resource listing the languages the app
    /// supports, 0 if none.
    pub locale_config: u32,
    /// The application's looks, the default of the launcher activity's.
    app_looks: Looks,
    /// The launcher activity's own looks (none without one).
    activity_looks: Looks,
}

/// The `<activity>` or `<activity-alias>` being read.
struct Component {
    /// The activity it launches.
    target: String,
    enabled: bool,
    exported: Option<bool>,
    launcher: bool,
    looks: Looks,
    shortcuts: u32,
}

/// The `<intent-filter>` being read.
#[derive(Default)]
struct Filter {
    main: bool,
    launcher: bool,
    view: bool,
    default: bool,
    schemes: Vec<String>,
    types: Vec<String>,
    /// Hosts, ports and paths: `LinkFilter`'s.
    data: LinkFilter,
}

/// `android:theme`, `android:label` and the icons of an `<application>` or `<activity>`.
#[derive(Clone, Debug, Default, PartialEq)]
struct Looks {
    theme: Option<u32>,
    label: Option<String>,
    icon: Option<u32>,
    round_icon: Option<u32>,
}

impl Looks {
    fn read(p: &XmlParser) -> Result<Looks> {
        let label = match attr_index(p, ATTR_LABEL, "label")?.and_then(|i| p.attribute(i)) {
            Some(a) => match a.value.typed() {
                Typed::Reference(id) if id != 0 => Some(format!("@0x{id:08x}")),
                _ => string_attr(p, ATTR_LABEL, "label")?,
            },
            None => None,
        };
        Ok(Looks {
            theme: reference_attr(p, ATTR_THEME, "theme")?,
            label,
            icon: reference_attr(p, ATTR_ICON, "icon")?,
            round_icon: reference_attr(p, ATTR_ROUND_ICON, "roundIcon")?,
        })
    }

    /// `self`, with what it lacks taken from `fallback`.
    fn or(self, fallback: Looks) -> Looks {
        Looks {
            theme: self.theme.or(fallback.theme),
            label: self.label.or(fallback.label),
            icon: self.icon.or(fallback.icon),
            round_icon: self.round_icon.or(fallback.round_icon),
        }
    }
}

impl Manifest {
    /// The manifest of `apk` and, when it is an installed app's `base.apk`, of its installed
    /// splits ([`crate::apk_set::app_apks`]), merged as [`Manifest::read_set`] does.
    pub fn read(apk: &Path) -> Result<Manifest> {
        Manifest::read_set(&crate::apk_set::app_apks(apk)?)
    }

    /// The manifest of base APK `apks[0]` with its splits `apks[1..]` merged in (see the
    /// module docs), in that order: the launcher activity is the first one of the base, else
    /// of the splits.
    pub(crate) fn read_set(apks: &[PathBuf]) -> Result<Manifest> {
        let (base, splits) = apks.split_first().ok_or("no APK")?;
        let mut zip = crate::apk_set::zip(base)?;
        let mut manifest = Manifest::read_zip(base, &mut zip, None)?;
        for split in splits {
            let mut split_zip = crate::apk_set::zip(split)?;
            manifest.merge_split(Manifest::read_zip(split, &mut split_zip, Some(&mut zip))?);
        }
        Ok(manifest)
    }

    /// The manifest of `apk` alone.
    pub fn read_apk(apk: &Path) -> Result<Manifest> {
        Manifest::read_zip(apk, &mut crate::apk_set::zip(apk)?, None)
    }

    /// The manifest in `zip` (of `apk`); a split's names resources of its base's `base_zip`.
    fn read_zip(
        apk: &Path,
        zip: &mut crate::apk_set::Zip,
        base_zip: Option<&mut crate::apk_set::Zip>,
    ) -> Result<Manifest> {
        let mut entry = zip
            .by_name("AndroidManifest.xml")
            .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()))?;
        let axml = read_entry(&mut entry)?;
        drop(entry);
        Manifest::parse(&axml, &mut string_resolver(base_zip.unwrap_or(zip)))
            .map_err(|e| format!("{}: AndroidManifest.xml: {e}", apk.display()).into())
    }

    /// Adds what a split's manifest gives the package (see the module docs): its activities'
    /// launcher (when the package has none yet), handlers, links and processes, and its
    /// `<uses-library>`.
    pub(crate) fn merge_split(&mut self, split: Manifest) {
        if self.activity.is_none() && split.activity.is_some() {
            self.activity = split.activity;
            self.shortcuts = split.shortcuts;
            self.activity_looks = split.activity_looks;
            let looks = self.activity_looks.clone().or(self.app_looks.clone());
            self.theme = looks.theme.unwrap_or(0);
            self.label = looks.label.unwrap_or_default();
            self.icon = looks.icon.unwrap_or(0);
            self.round_icon = looks.round_icon.unwrap_or(0);
        }
        self.handlers.extend(split.handlers);
        self.skipped_handlers.extend(split.skipped_handlers);
        for list in [&mut self.handlers, &mut self.skipped_handlers] {
            list.sort();
            list.dedup();
        }
        self.links.extend(split.links);
        for process in split.processes {
            if process != self.package && !self.processes.contains(&process) {
                self.processes.push(process);
            }
        }
        for (name, required) in split.libraries {
            match self.libraries.iter_mut().find(|(n, _)| *n == name) {
                Some(known) => known.1 |= required,
                None => self.libraries.push((name, required)),
            }
        }
    }

    /// `resolve` gives the string resource an intent filter's `<data>` attribute names.
    fn parse(axml: &[u8], resolve: &mut Resolve) -> Result<Manifest> {
        let mut p = XmlParser::new(axml)?;
        let mut package = None;
        let mut split = None;
        let (mut version_code, mut version_name) = (0, String::new());
        let mut application = None;
        let mut category = None;
        let mut locale_config = 0;
        let mut app_looks = Looks::default();
        let mut activity: Option<(String, Looks, u32)> = None;
        let mut component: Option<Component> = None;
        let mut filter = Filter::default();
        let (mut handlers, mut skipped) = (Vec::new(), Vec::new());
        let mut links = Vec::new();
        let mut permissions = Vec::new();
        let mut processes: Vec<String> = Vec::new();
        let (mut min_sdk, mut target_sdk) = (None, None);
        let mut libraries = Vec::new();
        loop {
            match p.next()? {
                Event::EndDocument => break,
                Event::StartTag => {
                    let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                    match (p.depth(), name.as_str()) {
                        (1, "manifest") => {
                            package = p
                                .find_attribute(None, "package")?
                                .map(|i| attr_string(&p, i))
                                .transpose()?
                                .flatten();
                            split = p
                                .find_attribute(None, "split")?
                                .map(|i| attr_string(&p, i))
                                .transpose()?
                                .flatten();
                            version_code =
                                int_attr(&p, ATTR_VERSION_CODE, "versionCode")?.unwrap_or(0);
                            version_name = string_attr(&p, ATTR_VERSION_NAME, "versionName")?
                                .unwrap_or_default();
                        }
                        (
                            2,
                            "uses-permission" | "uses-permission-sdk-23" | "uses-permission-sdk-m",
                        ) => {
                            permissions.extend(string_attr(&p, ATTR_NAME, "name")?);
                        }
                        (2, "uses-sdk") => {
                            min_sdk = int_attr(&p, ATTR_MIN_SDK_VERSION, "minSdkVersion")?;
                            target_sdk = int_attr(&p, ATTR_TARGET_SDK_VERSION, "targetSdkVersion")?;
                        }
                        (3, "uses-library") => {
                            if let Some(name) = string_attr(&p, ATTR_NAME, "name")? {
                                let required = bool_attr(&p, ATTR_REQUIRED, "required")?;
                                libraries.push((name, required.unwrap_or(true)));
                            }
                        }
                        (2, "application") => {
                            application = string_attr(&p, ATTR_NAME, "name")?;
                            category =
                                int_attr(&p, ATTR_APP_CATEGORY, "appCategory")?.map(|c| c as i32);
                            app_looks = Looks::read(&p)?;
                            locale_config = reference_attr(&p, ATTR_LOCALE_CONFIG, "localeConfig")?
                                .unwrap_or(0);
                        }
                        (3, "activity" | "activity-alias") => {
                            let pkg = package.as_deref().ok_or("<manifest> has no package")?;
                            let attr = if name == "activity" {
                                (ATTR_NAME, "name")
                            } else {
                                (ATTR_TARGET_ACTIVITY, "targetActivity")
                            };
                            let target = string_attr(&p, attr.0, attr.1)?
                                .ok_or_else(|| format!("<{name}> without android:{}", attr.1))?;
                            if name == "activity"
                                && let Some(process) = string_attr(&p, ATTR_PROCESS, "process")?
                            {
                                let process = match process.starts_with(':') {
                                    true => format!("{pkg}{process}"),
                                    false => process,
                                };
                                if process != pkg && !processes.contains(&process) {
                                    processes.push(process);
                                }
                            }
                            component = Some(Component {
                                target: qualify(pkg, &target),
                                enabled: enabled(&p)?,
                                exported: bool_attr(&p, ATTR_EXPORTED, "exported")?,
                                launcher: false,
                                looks: Looks::read(&p)?,
                                shortcuts: 0,
                            });
                        }
                        (4, "meta-data") => {
                            if string_attr(&p, ATTR_NAME, "name")?.as_deref()
                                == Some(META_SHORTCUTS)
                                && let Some(c) = component.as_mut()
                            {
                                c.shortcuts =
                                    reference_attr(&p, ATTR_RESOURCE, "resource")?.unwrap_or(0);
                            }
                        }
                        (4, "intent-filter") => filter = Filter::default(),
                        (5, "action") => {
                            let action = string_attr(&p, ATTR_NAME, "name")?;
                            filter.main |= action.as_deref() == Some(ACTION_MAIN);
                            filter.view |= action.as_deref() == Some(ACTION_VIEW);
                        }
                        (5, "category") => {
                            let category = string_attr(&p, ATTR_NAME, "name")?;
                            filter.launcher |= category.as_deref() == Some(CATEGORY_LAUNCHER);
                            filter.default |= category.as_deref() == Some(CATEGORY_DEFAULT);
                        }
                        (5, "data") => {
                            if let Some(scheme) = data_attr(&p, resolve, ATTR_SCHEME, "scheme")? {
                                filter.schemes.push(scheme.to_ascii_lowercase());
                            }
                            if let Some(t) = data_attr(&p, resolve, ATTR_MIME_TYPE, "mimeType")? {
                                filter.types.push(t.to_ascii_lowercase());
                            }
                            read_link_data(&p, resolve, &mut filter.data)?;
                        }
                        _ => {}
                    }
                }
                Event::EndTag => match (p.depth(), p.name()?.map(|n| n.to_string()).as_deref()) {
                    (4, Some("intent-filter")) => {
                        let Some(c) = component.as_mut() else {
                            continue;
                        };
                        c.launcher |= filter.main && filter.launcher;
                        // A component with filters is exported unless it says otherwise.
                        if filter.view && filter.default && c.enabled && c.exported != Some(false) {
                            filter_handlers(&filter, &mut handlers, &mut skipped);
                            if filter.types.is_empty() && !filter.schemes.is_empty() {
                                let mut link = std::mem::take(&mut filter.data);
                                link.schemes = std::mem::take(&mut filter.schemes);
                                links.push(link);
                            }
                        }
                    }
                    (3, Some("activity" | "activity-alias")) => {
                        if let Some(c) = component.take()
                            && c.enabled
                            && c.launcher
                            && activity.is_none()
                        {
                            activity = Some((c.target, c.looks, c.shortcuts));
                        }
                    }
                    _ => {}
                },
                _ => {}
            }
        }
        for list in [&mut handlers, &mut skipped] {
            list.sort();
            list.dedup();
        }
        let package = package.ok_or("<manifest> has no package")?;
        if !is_valid_package(&package) {
            return Err(format!("invalid package name {package:?}").into());
        }
        let (activity, activity_looks, shortcuts) = match activity {
            Some((a, looks, shortcuts)) => (Some(a), looks, shortcuts),
            None => (None, Looks::default(), 0),
        };
        let looks = activity_looks.clone().or(app_looks.clone());
        Ok(Manifest {
            split,
            version_code,
            version_name,
            application: application.map(|a| qualify(&package, &a)),
            activity,
            theme: looks.theme.unwrap_or(0),
            label: looks.label.unwrap_or_default(),
            icon: looks.icon.unwrap_or(0),
            round_icon: looks.round_icon.unwrap_or(0),
            category,
            handlers,
            skipped_handlers: skipped,
            links,
            shortcuts,
            permissions,
            processes,
            target_sdk: target_sdk.or(min_sdk).unwrap_or(1),
            libraries,
            locale_config,
            package,
            app_looks,
            activity_looks,
        })
    }

    /// The jars of the shared libraries the app gets on its class path, in `framework`: each
    /// library is `<name>.jar` beside framework.jar. Those its `<uses-library>` name, and
    /// org.apache.http.legacy for an app targeting API < 28 (Android had it on the boot class
    /// path then). An optional library we lack is left out; a required one fails, as Android's
    /// INSTALL_FAILED_MISSING_SHARED_LIBRARY. A preinstalled package's own code comes first:
    /// its APK has no dex ([`prefix::preinstalled::code_jar`]).
    pub fn library_jars(&self, framework: &Path) -> Result<Vec<PathBuf>> {
        let implicit =
            (self.target_sdk < APACHE_HTTP_BOOT_BEFORE_SDK).then_some((APACHE_HTTP, false));
        let names = self.libraries.iter().map(|(n, r)| (n.as_str(), *r));
        let mut jars: Vec<PathBuf> = prefix::preinstalled::code_jar(&self.package)
            .map(|jar| framework.join(jar))
            .into_iter()
            .collect();
        for (name, required) in names.chain(implicit) {
            // A package-like name only, so it never reaches outside `framework`.
            let jar = framework.join(format!("{name}.jar"));
            let shipped = is_valid_package(name) && name != "framework" && jar.is_file();
            if shipped && !jars.contains(&jar) {
                jars.push(jar);
            } else if !shipped && required {
                return Err(format!(
                    "{}: INSTALL_FAILED_MISSING_SHARED_LIBRARY: it requires the shared library \
                     {name}, which is not available",
                    self.package
                )
                .into());
            }
        }
        Ok(jars)
    }
}

/// The desktop handlers of one VIEW + DEFAULT intent filter. Desktop launches deliver a
/// `file://` URI (with its MIME type) or a URI of the handled scheme (without one), so: MIME
/// types for filters that take `file:` data (no scheme, or `file`), and
/// `x-scheme-handler/<scheme>` for filters without MIME types. Web schemes are never claimed
/// (see [`WEB_SCHEMES`]), nor [`RESERVED_TYPES`]; `file` and `content` are no scheme
/// handlers; wildcard types (`image/*`) are not in the desktop's MIME database, so they are
/// skipped too, as is anything that is no plain type or scheme name.
fn filter_handlers(filter: &Filter, out: &mut Vec<String>, skipped: &mut Vec<String>) {
    let plain = |s: &str| {
        !s.is_empty()
            && s.bytes()
                .all(|b| b.is_ascii_alphanumeric() || b"+-./_".contains(&b))
    };
    let takes_files = filter.schemes.is_empty() || filter.schemes.iter().any(|s| s == "file");
    if takes_files {
        for t in &filter.types {
            if !plain(t) || t.matches('/').count() != 1 || RESERVED_TYPES.contains(&t.as_str()) {
                skipped.push(t.clone());
            } else {
                out.push(t.clone());
            }
        }
    }
    if !filter.types.is_empty() {
        return;
    }
    for scheme in &filter.schemes {
        if WEB_SCHEMES.contains(&scheme.as_str()) || !plain(scheme) || scheme.contains('/') {
            skipped.push(scheme.clone());
        } else if !matches!(scheme.as_str(), "file" | "content") {
            out.push(format!("x-scheme-handler/{scheme}"));
        }
    }
}

/// A `<data>` element's authority, paths and scheme-specific parts, into `link`. A port
/// without a host is ignored, as `IntentFilter` does.
fn read_link_data(p: &XmlParser, resolve: &mut Resolve, link: &mut LinkFilter) -> Result<()> {
    if let Some(host) = data_attr(p, resolve, ATTR_HOST, "host")? {
        let port = int_attr(p, ATTR_PORT, "port")?.map(|n| n as i32);
        link.authorities.push((host, port));
    }
    for (id, name) in [
        (ATTR_PATH, "path"),
        (ATTR_PATH_PREFIX, "pathPrefix"),
        (ATTR_PATH_SUFFIX, "pathSuffix"),
        (ATTR_PATH_PATTERN, "pathPattern"),
        (ATTR_PATH_ADVANCED_PATTERN, "pathAdvancedPattern"),
    ] {
        if let Some(path) = data_attr(p, resolve, id, name)? {
            link.paths.push(match id {
                ATTR_PATH => PathMatcher::Literal(path),
                ATTR_PATH_PREFIX => PathMatcher::Prefix(path),
                ATTR_PATH_SUFFIX => PathMatcher::Suffix(path),
                ATTR_PATH_PATTERN => PathMatcher::Glob(path),
                _ => PathMatcher::Advanced,
            });
        }
    }
    for (id, name) in [
        (ATTR_SSP, "ssp"),
        (ATTR_SSP_PREFIX, "sspPrefix"),
        (ATTR_SSP_SUFFIX, "sspSuffix"),
        (ATTR_SSP_PATTERN, "sspPattern"),
        (ATTR_SSP_ADVANCED_PATTERN, "sspAdvancedPattern"),
    ] {
        link.opaque |= attr_index(p, id, name)?.is_some();
    }
    Ok(())
}

/// The index of `android:<name>` (found by resource id, else by name).
pub(crate) fn attr_index(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<usize>> {
    Ok(match p.find_attribute_by_id(res_id) {
        Some(i) => Some(i),
        None => p.find_attribute(Some(ANDROID_NS), name)?,
    })
}

/// The string value of `android:<name>`.
pub(crate) fn string_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<String>> {
    Ok(attr_index(p, res_id, name)?
        .map(|i| attr_string(p, i))
        .transpose()?
        .flatten())
}

/// Gives the string a resource id names, if it is a string resource.
pub(crate) type Resolve<'a> = dyn FnMut(u32) -> Result<Option<String>> + 'a;

/// A [`Resolve`] over `zip`'s `resources.arsc`, which it reads on first use (most manifests
/// name no resource where it is needed).
pub(crate) fn string_resolver(
    zip: &mut crate::apk_set::Zip,
) -> impl FnMut(u32) -> Result<Option<String>> + '_ {
    let mut arsc: Option<Vec<u8>> = None;
    move |id| {
        let arsc = match &mut arsc {
            Some(bytes) => bytes,
            None => {
                let bytes = match zip.by_name("resources.arsc") {
                    Ok(mut e) => read_entry(&mut e)?,
                    Err(_) => Vec::new(),
                };
                arsc.insert(bytes)
            }
        };
        if arsc.is_empty() {
            return Ok(None);
        }
        crate::shortcuts::resource_string(&ResourceTable::new(&[arsc])?, id)
    }
}

/// The string value of an intent filter's `<data android:<name>>`: literal, or a string
/// resource (`mimeType="@string/..."`), which Android's parser resolves
/// (`getNonConfigurationString`). An unresolvable reference counts as unset.
pub(crate) fn data_attr(
    p: &XmlParser,
    resolve: &mut Resolve,
    res_id: u32,
    name: &str,
) -> Result<Option<String>> {
    match reference_attr(p, res_id, name)? {
        Some(id) => resolve(id),
        None => string_attr(p, res_id, name),
    }
}

/// `android:<name>` as a nonzero resource reference.
pub(crate) fn reference_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<u32>> {
    Ok(attr_index(p, res_id, name)?
        .and_then(|i| p.attribute(i))
        .and_then(|a| match a.value.typed() {
            Typed::Reference(id) if id != 0 => Some(id),
            _ => None,
        }))
}

/// `android:<name>` as an integer (decimal, hex, or a decimal string).
pub(crate) fn int_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<i64>> {
    let Some(i) = attr_index(p, res_id, name)? else {
        return Ok(None);
    };
    Ok(match p.attribute(i).map(|a| a.value.typed()) {
        Some(Typed::IntDec(v)) => Some(v.into()),
        Some(Typed::IntHex(v)) => Some(v.into()),
        _ => attr_string(p, i)?.and_then(|s| s.trim().parse().ok()),
    })
}

pub(crate) fn attr_string(p: &XmlParser, i: usize) -> Result<Option<String>> {
    let Some(attr) = p.attribute(i) else {
        return Ok(None);
    };
    if let Some(raw) = attr.raw_value()? {
        return Ok(Some(raw.to_string()));
    }
    Ok(match attr.value.typed() {
        Typed::String(idx) => Some(p.strings().get(idx)?.to_string()),
        _ => None,
    })
}

/// `<manifest android:isolatedSplits>` of base APK `apk`: whether its feature splits load
/// their code through class loaders of their own (AOSP
/// `ApplicationInfo.requestsIsolatedSplitLoading`), not the app's one.
pub(crate) fn isolated_splits(apk: &Path) -> Result<bool> {
    let mut zip = crate::apk_set::zip(apk)?;
    let axml = read_entry(&mut zip.by_name("AndroidManifest.xml")?)?;
    let mut p = XmlParser::new(&axml)?;
    loop {
        match p.next()? {
            Event::EndDocument => return Ok(false),
            Event::StartTag => {
                return Ok(bool_attr(&p, ATTR_ISOLATED_SPLITS, "isolatedSplits")?.unwrap_or(false));
            }
            _ => {}
        }
    }
}

/// `android:<name>` as a literal boolean.
pub(crate) fn bool_attr(p: &XmlParser, res_id: u32, name: &str) -> Result<Option<bool>> {
    Ok(attr_index(p, res_id, name)?
        .and_then(|i| p.attribute(i))
        .and_then(|a| match a.value.typed() {
            Typed::Boolean(b) => Some(b),
            _ => None,
        }))
}

/// `android:enabled`: false only for a literal `false` (a resource reference counts as enabled).
pub(crate) fn enabled(p: &XmlParser) -> Result<bool> {
    Ok(!attr_index(p, ATTR_ENABLED, "enabled")?
        .and_then(|i| p.attribute(i))
        .is_some_and(|a| a.value.typed() == Typed::Boolean(false)))
}

/// Whether `name` is a package name (dot-separated segments of ASCII letters, digits and
/// `_`), so it is safe as a file name and in a `.desktop` file.
pub fn is_valid_package(name: &str) -> bool {
    !name.is_empty()
        && name
            .split('.')
            .all(|s| !s.is_empty() && s.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_'))
}

/// Manifest class names: `.Foo` and `Foo` (no dot) are relative to the package.
pub(crate) fn qualify(package: &str, name: &str) -> String {
    if name.starts_with('.') {
        format!("{package}{name}")
    } else if !name.contains('.') {
        format!("{package}.{name}")
    } else {
        name.to_owned()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn handlers(schemes: &[&str], types: &[&str]) -> (Vec<String>, Vec<String>) {
        let filter = Filter {
            schemes: schemes.iter().map(|s| s.to_string()).collect(),
            types: types.iter().map(|s| s.to_string()).collect(),
            ..Filter::default()
        };
        let (mut out, mut skipped) = (Vec::new(), Vec::new());
        filter_handlers(&filter, &mut out, &mut skipped);
        (out, skipped)
    }

    #[test]
    fn maps_view_filters_to_handlers() {
        let none: Vec<String> = Vec::new();
        assert_eq!(
            handlers(&["myscheme", "https", "http"], &[]),
            (
                vec!["x-scheme-handler/myscheme".into()],
                vec!["https".into(), "http".into()]
            )
        );
        assert_eq!(
            handlers(&[], &["text/plain", "image/*"]),
            (vec!["text/plain".into()], vec!["image/*".into()])
        );
        assert_eq!(
            handlers(&["file"], &["application/pdf"]).0,
            ["application/pdf"]
        );
        // content: only: desktop files arrive as file:// URIs, which would not match.
        assert_eq!(
            handlers(&["content"], &["application/pdf"]),
            (none.clone(), none.clone())
        );
        // A scheme with a type needs a typed intent, which scheme launches lack.
        assert_eq!(
            handlers(&["geo"], &["text/plain"]),
            (none.clone(), none.clone())
        );
        // Web pages, folders and programs stay the desktop's; odd names are no handlers.
        assert_eq!(
            handlers(
                &[],
                &["text/html", "inode/directory", "application/x-desktop"]
            )
            .0,
            none
        );
        assert_eq!(handlers(&["a;b", "c\nd", "e f"], &[]).0, none);
        assert_eq!(handlers(&[], &["text/plain;x", "a/b/c"]).0, none);
    }

    /// A manifest of `split` (`None`: a base) with launcher activity `activity`.
    fn manifest(split: Option<&str>, activity: Option<&str>) -> Manifest {
        let looks = |label: &str| Looks {
            label: Some(label.to_owned()),
            icon: Some(1),
            ..Looks::default()
        };
        Manifest {
            package: "com.ex".into(),
            split: split.map(str::to_owned),
            version_code: 1,
            version_name: String::new(),
            application: None,
            activity: activity.map(str::to_owned),
            theme: 0,
            label: "App".into(),
            icon: 1,
            round_icon: 0,
            category: None,
            handlers: vec!["x-scheme-handler/b".into()],
            skipped_handlers: Vec::new(),
            links: Vec::new(),
            shortcuts: 0,
            permissions: vec![format!("{split:?}")],
            processes: vec![format!("com.ex:{}", split.unwrap_or("base"))],
            target_sdk: 35,
            libraries: vec![("lib.a".into(), false)],
            locale_config: 0,
            app_looks: looks("App"),
            activity_looks: activity.map_or_else(Looks::default, |_| Looks {
                theme: Some(7),
                ..looks("Activity")
            }),
        }
    }

    #[test]
    fn a_feature_split_adds_its_activities() {
        let mut base = manifest(None, None);
        let mut split = manifest(Some("chrome"), Some("com.ex.Main"));
        split.shortcuts = 9;
        split.handlers = vec!["x-scheme-handler/a".into(), "x-scheme-handler/b".into()];
        split.libraries = vec![("lib.a".into(), true), ("lib.b".into(), false)];
        base.merge_split(split);
        // Its launcher, with its looks over the application's, and its shortcuts.
        assert_eq!(base.activity.as_deref(), Some("com.ex.Main"));
        assert_eq!(
            (base.label.as_str(), base.theme, base.icon, base.shortcuts),
            ("Activity", 7, 1, 9)
        );
        assert_eq!(base.handlers, ["x-scheme-handler/a", "x-scheme-handler/b"]);
        assert_eq!(base.processes, ["com.ex:base", "com.ex:chrome"]);
        assert_eq!(
            base.libraries,
            [("lib.a".to_owned(), true), ("lib.b".to_owned(), false)]
        );
        // Its permissions are not the package's (Android ignores them), nor is its target API.
        assert_eq!(base.permissions, ["None"]);
        // The base's launcher comes first; a later split's doesn't replace it.
        base.merge_split(manifest(Some("other"), Some("com.ex.Other")));
        assert_eq!(base.activity.as_deref(), Some("com.ex.Main"));
    }

    #[test]
    fn qualifies_relative_class_names() {
        assert_eq!(qualify("com.ex", ".Main"), "com.ex.Main");
        assert_eq!(qualify("com.ex", "Main"), "com.ex.Main");
        assert_eq!(qualify("com.ex", "org.other.Main"), "org.other.Main");
    }

    #[test]
    fn validates_package_names() {
        assert!(is_valid_package("com.example.calc"));
        assert!(is_valid_package("a_b.C9"));
        for bad in ["", ".", "a..b", "a/b", "..", "a.b.", "a b", "é"] {
            assert!(!is_valid_package(bad), "{bad:?}");
        }
    }
}
