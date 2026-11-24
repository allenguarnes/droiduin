//! The languages an installed app supports, for the hub's per-app Language setting:
//! `data/app/<pkg>/locales`, one BCP-47 tag per line, sorted.
//!
//! They come from the `<locale android:name>` elements of the XML resource the manifest's
//! `<application android:localeConfig>` names (Android 13's per-app language support, as
//! `android.app.LocaleConfig` reads it), else from the locales the app's resources have
//! values for (as `AssetManager.getLocales`, over the app's APKs only: base and splits),
//! plus `en` when no English is among them: the unqualified resources, whose language the
//! APK doesn't say, are English in most apps, and choosing `en` shows them in any case.
//! The file is written at install, and at launch for apps installed before it existed.
//! What the app sets at run time (`LocaleManager.setOverrideLocaleConfig`) is kept in the
//! permissions file instead (`settings::Permissions::locale_config`).

use std::{
    fs::{self, File},
    io::Read,
    path::{Path, PathBuf},
};

use apk::{Config, Event, ResourceTable, XmlParser};
use zip::ZipArchive;

use crate::{
    Result,
    apk_set::app_apks,
    manifest::{Manifest, string_attr},
    natives::resources::{bcp47, resource_locales},
    shortcuts::resource_string,
};

const ATTR_NAME: u32 = 0x0101_0003;

/// `<app dir>/locales`.
fn path(app_dir: &Path) -> PathBuf {
    app_dir.join("locales")
}

/// Writes the supported languages of the app whose base APK is `base` to `app_dir`.
pub(crate) fn record(base: &Path, manifest: &Manifest, app_dir: &Path) -> Result<()> {
    let mut text = String::new();
    for tag in supported(base, manifest)? {
        text.push_str(&tag);
        text.push('\n');
    }
    let path = path(app_dir);
    if fs::read_to_string(&path).ok().as_deref() != Some(text.as_str()) {
        fs::write(&path, text)?;
    }
    Ok(())
}

/// [`record`], unless `app_dir` already has the file (apps installed before it existed get
/// it at their next launch). Failures are only logged: the hub then offers no languages.
pub(crate) fn ensure(base: &Path, manifest: &Manifest, app_dir: &Path) {
    if path(app_dir).exists() {
        return;
    }
    if let Err(e) = record(base, manifest, app_dir) {
        eprintln!(
            "W/droiduin: supported languages of {}: {e}",
            manifest.package
        );
    }
}

/// The app's supported languages, sorted: its `localeConfig`'s when it names one that
/// parses, else its resources'.
fn supported(base: &Path, manifest: &Manifest) -> Result<Vec<String>> {
    let mut arscs = Vec::new();
    let mut zips = Vec::new();
    for apk in app_apks(base)? {
        let mut zip = ZipArchive::new(File::open(&apk)?)?;
        let mut arsc = Vec::new();
        if let Ok(mut e) = zip.by_name("resources.arsc") {
            e.read_to_end(&mut arsc)?;
            arscs.push(arsc);
        }
        zips.push(zip);
    }
    if arscs.is_empty() {
        return Ok(Vec::new());
    }
    let slices: Vec<&[u8]> = arscs.iter().map(Vec::as_slice).collect();
    let mut table = ResourceTable::new(&slices)?;
    if manifest.locale_config != 0 {
        table.set_config(&Config {
            sdk_version: 35,
            ..Config::default()
        });
        if let Some(file) = resource_string(&table, manifest.locale_config)? {
            for zip in &mut zips {
                let Ok(mut entry) = zip.by_name(&file) else {
                    continue;
                };
                let mut xml = Vec::new();
                entry.read_to_end(&mut xml)?;
                match config_locales(&xml) {
                    Ok(tags) => return Ok(tags),
                    // As LocaleConfig's STATUS_PARSING_FAILED: fall back to the resources.
                    Err(e) => eprintln!("W/droiduin: {}: {file}: {e}", manifest.package),
                }
                break;
            }
        }
    }
    Ok(with_english(resource_locales(&table).into_iter().collect()))
}

/// `tags` (sorted), with `en` added unless some tag is English.
fn with_english(mut tags: Vec<String>) -> Vec<String> {
    if !tags.iter().any(|t| t == "en" || t.starts_with("en-")) {
        tags.push("en".to_owned());
        tags.sort();
    }
    tags
}

/// The `<locale android:name>` tags of a `<locale-config>` document, sorted, canonical as
/// resource qualifiers have them (`tl` as `fil`).
fn config_locales(xml: &[u8]) -> Result<Vec<String>> {
    let mut p = XmlParser::new(xml)?;
    let mut tags = Vec::new();
    let mut root = false;
    loop {
        match p.next()? {
            Event::EndDocument => break,
            Event::StartTag => {
                let name = p.name()?.map(|n| n.to_string()).unwrap_or_default();
                match (p.depth(), name.as_str()) {
                    (1, "locale-config") => root = true,
                    (1, other) => return Err(format!("<{other}> is not <locale-config>").into()),
                    (2, "locale") => {
                        if let Some(tag) = string_attr(&p, ATTR_NAME, "name")? {
                            let mut config = Config::default();
                            config.set_locale(&tag);
                            tags.extend(bcp47(&config));
                        }
                    }
                    _ => {}
                }
            }
            _ => {}
        }
    }
    if !root {
        return Err("no <locale-config>".into());
    }
    tags.sort();
    tags.dedup();
    Ok(tags)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unqualified_resources_count_as_english() {
        let tags = |t: &[&str]| t.iter().map(|s| s.to_string()).collect::<Vec<_>>();
        assert_eq!(with_english(tags(&["de", "fr"])), ["de", "en", "fr"]);
        assert_eq!(with_english(tags(&["de", "en-GB"])), ["de", "en-GB"]);
        assert_eq!(with_english(Vec::new()), ["en"]);
    }
}
