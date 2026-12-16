//! The desktop icons of an install, drawn from the APK's resources by the framework
//! (`droiduin.app.AppIcon`): the launcher icon at each of `desktop::ICON_SIZES` and the
//! static shortcuts' icons (`shortcuts::icon_name`); also the app's resolved label.
//!
//! Drawing decodes the APK's bitmaps, vectors and XML, partly in native code (Skia), so
//! `install` doesn't draw in its own process: [`render`] runs `droiduin export-icons`
//! ([`export`]) confined (`sandbox::confine`), reading only the JDK, the framework, this
//! binary and the app dir, and writing PNGs to a staging dir, which `install` takes into the
//! icon theme as plain PNG files of that dir (no links out of it).

use std::{
    fs,
    io::{Read as _, Write as _},
    path::{Path, PathBuf},
    process::Stdio,
};

use apk::{ResourceTable, Typed};
use jni::{
    JNIEnv,
    objects::{JObject, JObjectArray, JString, JValue},
    sys::jsize,
};

use crate::{
    Result, USAGE,
    apk_set::read_entry,
    desktop, jvm,
    manifest::Manifest,
    natives,
    pinned_shortcuts::own_png,
    run::{app_vm, class_path},
    sandbox::confine,
    shortcuts,
};

const ICON_CLASS: &str = "droiduin/app/AppIcon";

/// Draws the icons of `apk` (installed in `app_dir`, with `framework`) into `data_home`'s icon
/// theme, through `stage` (a fresh dir in the app dir); returns the resolved label and which
/// icon was drawn. A package that is no app gets no icons: only its label is resolved.
pub(crate) fn render(
    framework: &Path,
    app_dir: &Path,
    manifest: &Manifest,
    data_home: &Path,
) -> Result<(String, String)> {
    let package = &manifest.package;
    let apk = app_dir.join("base.apk");
    let stage = app_dir.join(".icons");
    let _ = fs::remove_dir_all(&stage);
    fs::create_dir(&stage)?;
    let result = (|| {
        let (label, source) = draw(framework, &apk, &stage)?;
        let take = |staged: &str, to: PathBuf| -> Result<()> {
            let png = own_png(&stage, &stage.join(staged))
                .ok_or_else(|| format!("{staged}: no PNG drawn"))?;
            fs::create_dir_all(to.parent().unwrap())?;
            let tmp = to.with_extension("png.tmp");
            fs::write(&tmp, png)?;
            Ok(fs::rename(&tmp, &to)?)
        };
        if manifest.activity.is_some() {
            for size in desktop::ICON_SIZES {
                take(
                    &icon_file(size),
                    desktop::icon_path(data_home, package, size),
                )?;
            }
        }
        for s in shortcuts_with_icons(&apk, manifest) {
            for size in desktop::ICON_SIZES {
                let name = shortcuts::icon_name(package, &s.id);
                let to = desktop::named_icon_path(data_home, &name, size);
                if let Err(e) = take(&shortcut_file(&s.id, size), to) {
                    eprintln!("W/droiduin: shortcut {}: no icon: {e}", s.id);
                    break;
                }
            }
        }
        Ok((label, source))
    })();
    let _ = fs::remove_dir_all(&stage);
    result
}

/// Draws `apk`'s icons into `stage` (an empty dir) in a confined `export-icons` that reads
/// only the JDK, `framework`, this binary and `apk`'s dir; returns the resolved label and
/// which icon was drawn.
fn draw(framework: &Path, apk: &Path, stage: &Path) -> Result<(String, String)> {
    let exe = crate::self_exe()?;
    let mut ro = vec![
        jvm::find_java_home()?,
        apk.parent().ok_or("no dir of the APK")?.to_owned(),
        exe.parent().ok_or("no dir of this binary")?.to_owned(),
    ];
    // `confine` hides `/home`, so a packaged install unpacked under `/home` (e.g. `~/.local` on
    // SteamOS) also needs its `packaged` marker bound for `prefix::system_install()` to find the
    // bundled JRE.
    if let Some(root) = prefix::system_install() {
        ro.push(root.join(prefix::PACKAGED));
    }
    ro.extend(with_link_targets(framework));
    let out = confine::command(&exe, &ro, &[stage.to_owned()])?
        .arg("export-icons")
        .arg(framework)
        .arg(apk)
        .arg(stage)
        .stdin(Stdio::null())
        .stderr(Stdio::inherit())
        .output()?;
    if !out.status.success() {
        return Err(format!("rendering the icons failed ({})", out.status).into());
    }
    let [label, source]: [String; 2] =
        serde_json::from_slice(&out.stdout).map_err(|e| format!("rendering the icons: {e}"))?;
    Ok((label, source))
}

/// For the install prompt (`crate::consent::install_app`): `apk`'s resolved label and its
/// launcher icon as a PNG file in `stage` (none for a package that is no app), drawn as an
/// install draws them ([`draw`]), from the APK before it is installed.
pub(crate) fn preview(
    framework: &Path,
    apk: &Path,
    stage: &Path,
) -> Result<(String, Option<PathBuf>)> {
    let _ = fs::remove_dir_all(stage);
    fs::create_dir_all(stage)?;
    let (label, _) = draw(framework, apk, stage)?;
    let largest = desktop::ICON_SIZES.iter().max().copied().unwrap_or(256);
    let icon = own_png(stage, &stage.join(icon_file(largest))).and_then(|png| {
        let path = stage.join("icon.png");
        fs::write(&path, png).ok()?;
        Some(path)
    });
    Ok((label, icon))
}

/// `dir` and, for each symlink in it (a `--framework` dir of links), what it leads to.
fn with_link_targets(dir: &Path) -> Vec<PathBuf> {
    let mut paths = vec![dir.to_owned()];
    for entry in fs::read_dir(dir).into_iter().flatten().flatten() {
        if entry.file_type().is_ok_and(|t| t.is_symlink())
            && let Ok(target) = fs::canonicalize(entry.path())
        {
            paths.push(target);
        }
    }
    paths
}

fn icon_file(size: u32) -> String {
    format!("icon-{size}.png")
}

fn shortcut_file(id: &str, size: u32) -> String {
    format!("shortcut-{}-{size}.png", shortcuts::action_id(id))
}

/// The static shortcuts of `apk` that have an icon.
fn shortcuts_with_icons(apk: &Path, manifest: &Manifest) -> Vec<shortcuts::Shortcut> {
    let found = shortcuts::static_shortcuts(apk, manifest).unwrap_or_else(|e| {
        eprintln!("W/droiduin: {}: no shortcuts: {e}", manifest.package);
        Vec::new()
    });
    found.into_iter().filter(|s| s.icon != 0).collect()
}

/// `droiduin export-icons <framework-dir> <apk> <out-dir>` (internal, confined: see the module
/// docs): draws the icons into `out-dir` and prints the resolved label and the icon drawn, as
/// a JSON array of two strings.
pub fn export(args: &[String]) -> Result<()> {
    let [framework, apk, out] = args else {
        return Err(USAGE.into());
    };
    let (framework, apk, out) = (Path::new(framework), Path::new(apk), Path::new(out));
    let manifest = Manifest::read(apk)?;
    let libraries = manifest.library_jars(framework)?;
    let vm = app_vm(
        framework,
        &class_path(framework, &libraries),
        None,
        Vec::new(),
    )?;
    let mut env = vm.get_env()?;
    let sizes: &[u32] = match manifest.activity {
        Some(_) => &desktop::ICON_SIZES,
        None => &[],
    };
    let paths: Vec<PathBuf> = sizes.iter().map(|&s| out.join(icon_file(s))).collect();
    let legacy = legacy_icon(apk, &[manifest.icon, manifest.round_icon])
        .unwrap_or_else(|e| {
            eprintln!("W/droiduin: {}: no legacy icon: {e}", apk.display());
            None
        })
        .unwrap_or_default();
    let looks = Icon {
        package: &manifest.package,
        label: &manifest.label,
        icon: manifest.icon,
        round_icon: manifest.round_icon,
    };
    let (label, source) = export_icons(&mut env, &looks, apk, &legacy, sizes, &paths)?;
    for s in shortcuts_with_icons(apk, &manifest) {
        let paths: Vec<PathBuf> = desktop::ICON_SIZES
            .iter()
            .map(|&size| out.join(shortcut_file(&s.id, size)))
            .collect();
        let looks = Icon {
            package: &manifest.package,
            label: &s.label,
            icon: s.icon,
            round_icon: 0,
        };
        if let Err(e) = export_icons(&mut env, &looks, apk, &[], &desktop::ICON_SIZES, &paths) {
            eprintln!("W/droiduin: shortcut {}: no icon: {e}", s.id);
        }
    }
    println!("{}", serde_json::Value::from(vec![label, source]));
    Ok(())
}

/// What `AppIcon.export` draws: an app's launcher icon or a shortcut's icon.
struct Icon<'a> {
    package: &'a str,
    /// As `Launcher` takes labels: `@0x<id>`, else literal text.
    label: &'a str,
    icon: u32,
    round_icon: u32,
}

/// Calls `droiduin.app.AppIcon.export`, which writes the icon PNGs to `icons` (one per
/// `sizes` entry; none only resolves the label). Returns the resolved label and which icon
/// it drew.
fn export_icons(
    env: &mut JNIEnv,
    looks: &Icon,
    apk: &Path,
    legacy: &[u8],
    sizes: &[u32],
    icons: &[PathBuf],
) -> Result<(String, String)> {
    let result = (|| -> jni::errors::Result<(String, String)> {
        natives::register(env)?;
        let package = JObject::from(env.new_string(looks.package)?);
        let apk = JObject::from(env.new_string(apk.display().to_string())?);
        let label = JObject::from(env.new_string(looks.label)?);
        let legacy = JObject::from(env.byte_array_from_slice(legacy)?);
        let sizes_vec: Vec<i32> = sizes.iter().map(|&s| s as i32).collect();
        let sizes = env.new_int_array(icons.len() as jsize)?;
        env.set_int_array_region(&sizes, 0, &sizes_vec)?;
        let paths =
            env.new_object_array(icons.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, path) in icons.iter().enumerate() {
            let s = env.new_string(path.display().to_string())?;
            env.set_object_array_element(&paths, i as jsize, s)?;
        }
        let out = env
            .call_static_method(
                ICON_CLASS,
                "export",
                "(Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;II[B[I[Ljava/lang/String;)\
                 [Ljava/lang/String;",
                &[
                    JValue::Object(&package),
                    JValue::Object(&apk),
                    JValue::Object(&label),
                    JValue::Int(looks.icon as i32),
                    JValue::Int(looks.round_icon as i32),
                    JValue::Object(&legacy),
                    JValue::Object(&sizes),
                    JValue::Object(&paths),
                ],
            )?
            .l()?;
        let out = JObjectArray::from(out);
        let mut get = |i| -> jni::errors::Result<String> {
            let s = JString::from(env.get_object_array_element(&out, i)?);
            Ok(env.get_string(&s)?.into())
        };
        Ok((get(0)?, get(1)?))
    })();
    if env.exception_check()? {
        env.exception_describe()?;
        return Err("rendering the icons failed".into());
    }
    Ok(result?)
}

/// The highest-density bitmap (PNG, WebP or JPEG) variant of the first of `ids` that has one:
/// the pre-adaptive launcher icon, used when the current one cannot be drawn.
pub(crate) fn legacy_icon(apk: &Path, ids: &[u32]) -> Result<Option<Vec<u8>>> {
    let mut zip = crate::apk_set::zip(apk)?;
    let arsc = match zip.by_name("resources.arsc") {
        Ok(mut e) => read_entry(&mut e)?,
        Err(_) => return Ok(None),
    };
    let table = ResourceTable::new(&[&arsc])?;
    for &id in ids.iter().filter(|&&id| id != 0) {
        let mut best: Option<(u32, String)> = None;
        for entry in table.candidates(id) {
            let entry = entry?;
            let Some(value) = entry.value() else { continue };
            if !matches!(value.typed(), Typed::String(_)) {
                continue;
            }
            let Some(file) = entry
                .string(value)?
                .and_then(|s| s.as_str().map(str::to_owned))
            else {
                continue;
            };
            let lower = file.to_ascii_lowercase();
            if ![".png", ".webp", ".jpg", ".jpeg"]
                .iter()
                .any(|ext| lower.ends_with(ext))
            {
                continue;
            }
            // Unset density counts as mdpi; nodpi (0xffff) and anydpi rank lowest.
            let density = match entry.config().density {
                0 => 160,
                0xfffe | 0xffff => 1,
                d => d as u32,
            };
            if best.as_ref().is_none_or(|(d, _)| density > *d) {
                best = Some((density, file));
            }
        }
        if let Some((_, file)) = best {
            return Ok(Some(read_entry(&mut zip.by_name(&file)?)?));
        }
    }
    Ok(None)
}

/// The largest image [`reencode`] takes, in pixels per side.
const MAX_SIDE: i32 = 4096;

/// PNGs an app hands the host (its pinned shortcuts' icons), decoded and encoded again by
/// `droiduin reencode-png` ([`reencode_main`]), confined: the desktop and Droiduin's trusted
/// dialogs then only decode PNGs Droiduin wrote. `None` when one does not decode.
pub(crate) fn reencode(pngs: &[Vec<u8>]) -> Option<Vec<Vec<u8>>> {
    let exe = crate::self_exe().ok()?;
    let ro = [exe.parent()?.to_owned()];
    let mut child = confine::command(&exe, &ro, &[])
        .ok()?
        .arg("reencode-png")
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::inherit())
        .spawn()
        .ok()?;
    let mut stdin = child.stdin.take()?;
    let input = frames(pngs);
    let writer = std::thread::spawn(move || stdin.write_all(&input));
    let out = child.wait_with_output().ok()?;
    writer.join().ok()?.ok()?;
    let pngs_out = unframe(&out.stdout)?;
    (out.status.success() && pngs_out.len() == pngs.len()).then_some(pngs_out)
}

/// `droiduin reencode-png` (internal, confined): reads length-prefixed (u32, little-endian)
/// images on stdin and writes each again as a PNG, the same way, on stdout.
pub fn reencode_main(args: &[String]) -> Result<()> {
    if !args.is_empty() {
        return Err(USAGE.into());
    }
    let mut input = Vec::new();
    std::io::stdin().take(64 << 20).read_to_end(&mut input)?;
    let images = unframe(&input).ok_or("malformed input")?;
    let pngs = images
        .iter()
        .map(|bytes| reencode_one(bytes).ok_or("an image does not decode"))
        .collect::<std::result::Result<Vec<_>, _>>()?;
    std::io::stdout().write_all(&frames(&pngs))?;
    Ok(())
}

/// `bytes` decoded to pixels and encoded as a PNG.
fn reencode_one(bytes: &[u8]) -> Option<Vec<u8>> {
    use skia_safe::{Data, EncodedImageFormat, Image, ImageInfo, image::CachingHint, images};
    let image = Image::from_encoded(Data::new_copy(bytes))?;
    let (w, h) = (image.width(), image.height());
    if !(1..=MAX_SIDE).contains(&w) || !(1..=MAX_SIDE).contains(&h) {
        return None;
    }
    let info = ImageInfo::new_n32_premul((w, h), None);
    let row = w as usize * 4;
    let mut pixels = vec![0; row * h as usize];
    if !image.read_pixels(&info, &mut pixels, row, (0, 0), CachingHint::Disallow) {
        return None;
    }
    let decoded = images::raster_from_data(&info, Data::new_copy(&pixels), row)?;
    Some(
        decoded
            .encode(None, EncodedImageFormat::PNG, None)?
            .as_bytes()
            .to_vec(),
    )
}

fn frames(items: &[Vec<u8>]) -> Vec<u8> {
    let mut out = Vec::new();
    for item in items {
        out.extend((item.len() as u32).to_le_bytes());
        out.extend(item);
    }
    out
}

fn unframe(mut data: &[u8]) -> Option<Vec<Vec<u8>>> {
    let mut out = Vec::new();
    while !data.is_empty() {
        let len = u32::from_le_bytes(data.get(..4)?.try_into().ok()?) as usize;
        out.push(data.get(4..4 + len)?.to_vec());
        data = &data[4 + len..];
    }
    Some(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reencodes_images_and_refuses_the_rest() {
        use skia_safe::{Color, surfaces};
        let mut surface = surfaces::raster_n32_premul((3, 2)).unwrap();
        surface.canvas().clear(Color::RED);
        let png = surface
            .image_snapshot()
            .encode(None, skia_safe::EncodedImageFormat::PNG, None)
            .unwrap()
            .as_bytes()
            .to_vec();
        let again = reencode_one(&png).unwrap();
        let image = skia_safe::Image::from_encoded(skia_safe::Data::new_copy(&again)).unwrap();
        assert_eq!((image.width(), image.height()), (3, 2));
        assert_eq!(reencode_one(b"\x89PNG\r\n\x1a\nnot really"), None);
        let items = vec![png, Vec::new(), b"x".to_vec()];
        assert_eq!(unframe(&frames(&items)).unwrap(), items);
        assert_eq!(unframe(&[5, 0, 0, 0, 1]), None);
    }
}
