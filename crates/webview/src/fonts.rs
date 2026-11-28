//! The fontconfig configuration Chromium resolves font families with, so that pages get
//! Android's fonts: Chromium on Linux asks fontconfig for every family name (the
//! `WebSettings` families, `sans-serif` and so on, and the page's own), where Android's
//! WebView asks Android's font manager, which knows only the system fonts of AOSP
//! `frameworks/base/data/fonts/fonts.xml`.
//!
//! The configuration (written to `<data dir>/fonts.conf`, named by `FONTCONFIG_FILE` for the
//! helper and the processes it starts) adds the bundled fonts' directory (`DROIDUIN_FONTS_DIR`,
//! `framework/fonts/build.sh`) and, before the system configuration, replaces each of
//! fonts.xml's family names and aliases (`sans-serif`, `serif-bold`, `arial`, `courier new`,
//! ...) with the bundled font's own family, at the alias's weight, as Android resolves them;
//! a name whose font is not bundled is left to the system's fontconfig. The system's copies
//! of the bundled families (a desktop's Roboto) are hidden, so they never stand in for ours.
//! Glyphs render as Android draws text: grayscale antialiasing, slight hinting. Fonts the
//! bundle lacks (other scripts, emoji) still come from the system's fonts as fallbacks.
//!
//! Without `DROIDUIN_FONTS_DIR` (no bundled fonts) Chromium keeps the system configuration.

use std::{
    fmt::Write as _,
    path::{Path, PathBuf},
};

/// The bundled fonts' directory, from the app (`droiduin.fonts`).
const ENV: &str = "DROIDUIN_FONTS_DIR";

/// fonts.xml's families: name, font file, and that file's fontconfig family.
const FAMILIES: [(&str, &str, &str); 7] = [
    ("sans-serif", "Roboto-Regular.ttf", "Roboto"),
    ("serif", "NotoSerif-Regular.ttf", "Noto Serif"),
    ("monospace", "DroidSansMono.ttf", "Droid Sans Mono"),
    ("serif-monospace", "CutiveMono.ttf", "Cutive Mono"),
    ("casual", "ComingSoon.ttf", "Coming Soon"),
    ("cursive", "DancingScript-Regular.ttf", "Dancing Script"),
    (
        "sans-serif-smallcaps",
        "CarroisGothicSC-Regular.ttf",
        "Carrois Gothic SC",
    ),
];

/// fonts.xml's aliases: name, family, and weight (0 for the request's own).
const ALIASES: [(&str, &str, u32); 21] = [
    ("sans-serif-thin", "sans-serif", 100),
    ("sans-serif-light", "sans-serif", 300),
    ("sans-serif-medium", "sans-serif", 500),
    ("sans-serif-black", "sans-serif", 900),
    ("arial", "sans-serif", 0),
    ("helvetica", "sans-serif", 0),
    ("tahoma", "sans-serif", 0),
    ("verdana", "sans-serif", 0),
    ("serif-bold", "serif", 700),
    ("times", "serif", 0),
    ("times new roman", "serif", 0),
    ("palatino", "serif", 0),
    ("georgia", "serif", 0),
    ("baskerville", "serif", 0),
    ("goudy", "serif", 0),
    ("fantasy", "serif", 0),
    ("ITC Stone Serif", "serif", 0),
    ("sans-serif-monospace", "monospace", 0),
    ("monaco", "monospace", 0),
    ("courier", "serif-monospace", 0),
    ("courier new", "serif-monospace", 0),
];

/// Writes the configuration into `data_dir` and points fontconfig at it, if the app named
/// the bundled fonts. Must run before any thread starts (it sets an environment variable).
pub fn configure(data_dir: &Path) {
    let Some(fonts) = std::env::var_os(ENV)
        .filter(|d| !d.is_empty())
        .map(PathBuf::from)
    else {
        return;
    };
    // fontconfig names the files by the directory's canonical path, without `..`.
    let fonts = fonts.canonicalize().unwrap_or(fonts);
    let system = std::env::var_os("FONTCONFIG_FILE")
        .filter(|f| !f.is_empty())
        .map_or_else(|| PathBuf::from("/etc/fonts/fonts.conf"), PathBuf::from);
    let (path, names) = (
        data_dir.join("fonts.conf"),
        data_dir.join("android-fonts.conf"),
    );
    let written = std::fs::create_dir_all(data_dir)
        .and_then(|()| std::fs::write(&names, family_names(&fonts)))
        .and_then(|()| {
            let cache = data_dir.join("fontconfig");
            std::fs::write(&path, config(&fonts, &names, &system, &cache))
        });
    match written {
        // SAFETY: the caller runs this before any thread starts.
        Ok(()) => unsafe { std::env::set_var("FONTCONFIG_FILE", &path) },
        Err(e) => eprintln!(
            "webview: {}: {e}; pages use the system's fonts",
            path.display()
        ),
    }
}

/// The families of [`FAMILIES`] whose font is in `fonts`.
fn bundled(
    fonts: &Path,
) -> impl Iterator<Item = &'static (&'static str, &'static str, &'static str)> {
    FAMILIES
        .iter()
        .filter(|(_, file, _)| fonts.join(file).is_file())
}

/// The configuration for the bundled fonts in `fonts`: their family names' rules
/// (`names`, [`family_names`]), then the system configuration file `system`; caching in
/// `cache`.
///
/// The rules sit in a file of their own because fontconfig runs a file's rules after those
/// of the files it includes: these must run before the system's, which would put their own
/// preferences ahead of a generic name (`sans-serif` -> DejaVu Sans, ...). The rendering
/// rules here, after the system's, override those.
fn config(fonts: &Path, names: &Path, system: &Path, cache: &Path) -> String {
    let mut out = String::from(HEADER);
    // Ahead of the system's: fontconfig caches in the first writable directory.
    _ = writeln!(out, "  <cachedir>{}</cachedir>", path(cache));
    _ = writeln!(out, "  <dir>{}</dir>", path(fonts));
    _ = writeln!(out, "  <include>{}</include>", path(names));
    _ = writeln!(
        out,
        "  <include ignore_missing=\"yes\">{}</include>",
        path(system)
    );
    // The families of [`FAMILIES`] come from the bundle only: the system's copies are
    // rejected, every bundled file (other weights and styles too) accepted. (Accepting by a
    // file name glob would not override rejecting by family, a pattern.)
    out.push_str("  <selectfont>\n    <acceptfont>\n");
    for file in font_files(fonts) {
        _ = writeln!(
            out,
            "      <pattern><patelt name=\"file\"><string>{}</string></patelt></pattern>",
            path(&file)
        );
    }
    out.push_str("    </acceptfont>\n    <rejectfont>\n");
    for (_, _, family) in bundled(fonts) {
        _ = writeln!(
            out,
            "      <pattern><patelt name=\"family\"><string>{}</string></patelt></pattern>",
            escape(family)
        );
    }
    out.push_str(concat!(
        "    </rejectfont>\n  </selectfont>\n",
        "  <match target=\"font\">\n",
        "    <edit name=\"antialias\" mode=\"assign\"><bool>true</bool></edit>\n",
        "    <edit name=\"rgba\" mode=\"assign\"><const>none</const></edit>\n",
        "    <edit name=\"hinting\" mode=\"assign\"><bool>true</bool></edit>\n",
        "    <edit name=\"hintstyle\" mode=\"assign\"><const>hintslight</const></edit>\n",
        "  </match>\n",
        "</fontconfig>\n",
    ));
    out
}

/// The rules giving fonts.xml's family names and aliases the bundled fonts in `fonts`.
fn family_names(fonts: &Path) -> String {
    let mut out = String::from(HEADER);
    for &(name, _, family) in bundled(fonts) {
        rule(&mut out, name, family, 0);
    }
    for &(name, to, weight) in &ALIASES {
        if let Some((_, _, family)) = bundled(fonts).find(|(n, _, _)| *n == to) {
            rule(&mut out, name, family, weight);
        }
    }
    out.push_str("</fontconfig>\n");
    out
}

/// The font files in `fonts`, in name order.
fn font_files(fonts: &Path) -> Vec<PathBuf> {
    let mut files: Vec<PathBuf> = std::fs::read_dir(fonts)
        .into_iter()
        .flatten()
        .flatten()
        .map(|e| e.path())
        .filter(|p| {
            p.extension().is_some_and(|e| {
                ["ttf", "otf", "ttc"]
                    .iter()
                    .any(|x| e.eq_ignore_ascii_case(x))
            })
        })
        .collect();
    files.sort();
    files
}

const HEADER: &str = "<?xml version=\"1.0\"?>\n<!DOCTYPE fontconfig SYSTEM \"urn:fontconfig:fonts.dtd\">\n<fontconfig>\n";

fn path(p: &Path) -> String {
    escape(&p.to_string_lossy())
}

/// A rule replacing family name `name` with `family`, at OpenType weight `weight` if not 0.
fn rule(out: &mut String, name: &str, family: &str, weight: u32) {
    _ = writeln!(
        out,
        "  <match target=\"pattern\">\n    <test name=\"family\"><string>{}</string></test>\n    <edit name=\"family\" mode=\"assign\" binding=\"strong\"><string>{}</string></edit>",
        escape(name),
        escape(family)
    );
    if weight != 0 {
        _ = writeln!(
            out,
            "    <edit name=\"weight\" mode=\"assign\" binding=\"strong\"><int>{}</int></edit>",
            fc_weight(weight)
        );
    }
    out.push_str("  </match>\n");
}

/// fontconfig's weight for one of [`ALIASES`]' OpenType weights (`FcWeightFromOpenType`).
fn fc_weight(weight: u32) -> u32 {
    match weight {
        100 => 0,
        300 => 50,
        500 => 100,
        700 => 200,
        900 => 210,
        _ => 80,
    }
}

fn escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len());
    for c in s.chars() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '"' => out.push_str("&quot;"),
            c => out.push(c),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A directory under target/ holding `files` (empty ones unless they are the bundled
    /// fonts' own, from `framework/fonts/build.sh`).
    fn dir(name: &str, files: &[&str]) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/webview-fonts-test")
            .join(format!("{name}-{}", std::process::id()));
        std::fs::create_dir_all(&dir).unwrap();
        for f in files {
            std::fs::write(dir.join(f), b"").unwrap();
        }
        std::path::absolute(dir).unwrap()
    }

    fn rule(name: &str, family: &str) -> String {
        format!(
            "<test name=\"family\"><string>{name}</string></test>\n    <edit name=\"family\" mode=\"assign\" binding=\"strong\"><string>{family}</string></edit>"
        )
    }

    #[test]
    fn rules_only_for_bundled_fonts() {
        let fonts = dir(
            "rules",
            &[
                "Roboto-Regular.ttf",
                "DroidSansMono.ttf",
                "NotoSansCJK-Regular.ttc",
                "NOTICE",
            ],
        );
        let names = family_names(&fonts);
        let conf = config(
            &fonts,
            Path::new("/d/names.conf"),
            Path::new("/etc/fonts/fonts.conf"),
            Path::new("/c&d"),
        );
        std::fs::remove_dir_all(&fonts).unwrap();
        assert!(names.contains(&rule("sans-serif", "Roboto")));
        assert!(names.contains(&rule("arial", "Roboto")));
        assert!(names.contains(&rule("monaco", "Droid Sans Mono")));
        assert!(names.contains(&format!(
            "{}\n    <edit name=\"weight\" mode=\"assign\" binding=\"strong\"><int>100</int></edit>",
            rule("sans-serif-medium", "Roboto")
        )));
        // Noto Serif and Cutive Mono are not bundled: the system resolves those names.
        assert!(!names.contains("<string>serif</string>"));
        assert!(!names.contains("<string>fantasy</string>"));
        assert!(!names.contains("<string>courier new</string>"));
        assert!(conf.contains("  <cachedir>/c&amp;d</cachedir>\n  <dir>"));
        // The names' rules before the system's configuration.
        assert!(conf.contains(
            "  <include>/d/names.conf</include>\n  <include ignore_missing=\"yes\">/etc/fonts/fonts.conf</include>\n"
        ));
        let accept = |file: &str| {
            format!(
                "      <pattern><patelt name=\"file\"><string>{}/{file}</string></patelt></pattern>\n",
                fonts.display()
            )
        };
        assert!(conf.contains(&format!(
            "<acceptfont>\n{}{}{}    </acceptfont>",
            accept("DroidSansMono.ttf"),
            accept("NotoSansCJK-Regular.ttc"),
            accept("Roboto-Regular.ttf")
        )));
        assert!(conf.contains(
            "<rejectfont>\n      <pattern><patelt name=\"family\"><string>Roboto</string></patelt></pattern>\n      <pattern><patelt name=\"family\"><string>Droid Sans Mono</string></patelt></pattern>\n    </rejectfont>"
        ));
    }

    /// What fontconfig itself makes of the configuration, with the fonts
    /// `framework/fonts/build.sh` fetched and `fc-match` installed (skipped otherwise).
    #[test]
    fn fontconfig_resolves_android_names_to_the_bundled_fonts() {
        let fonts = Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/framework/fonts");
        let fonts = fonts.canonicalize().unwrap_or(fonts);
        let fc_match = std::process::Command::new("fc-match")
            .arg("--version")
            .output();
        if !fonts.join("Roboto-Regular.ttf").is_file() || fc_match.is_err() {
            eprintln!("skipped: no bundled fonts or no fc-match");
            return;
        }
        let data = dir("fc-match", &[]);
        // SAFETY: tests that read the environment don't run in this module.
        unsafe { std::env::set_var(ENV, &fonts) };
        configure(&data);
        let conf = std::env::var_os("FONTCONFIG_FILE").unwrap();
        let fc_match = |pattern: &str| {
            let out = std::process::Command::new("fc-match")
                .args(["--format", "%{family[0]}:%{weight}:%{file}", pattern])
                .env("FONTCONFIG_FILE", &conf)
                .output()
                .unwrap();
            String::from_utf8(out.stdout).unwrap()
        };
        let roboto = format!("{}", fonts.join("Roboto-Regular.ttf").display());
        let mono = format!("{}", fonts.join("DroidSansMono.ttf").display());
        // (`fc-match` patterns escape the hyphen, which would start a size.)
        assert_eq!(fc_match("sans\\-serif"), format!("Roboto:80:{roboto}"));
        assert_eq!(
            fc_match("sans\\-serif:bold"),
            format!("Roboto:200:{roboto}")
        );
        assert_eq!(
            fc_match("sans\\-serif\\-medium"),
            format!("Roboto:100:{roboto}")
        );
        assert_eq!(fc_match("Arial"), format!("Roboto:80:{roboto}"));
        assert_eq!(fc_match("Roboto"), format!("Roboto:80:{roboto}"));
        assert_eq!(fc_match("monospace"), format!("Droid Sans Mono:80:{mono}"));
        std::fs::remove_dir_all(&data).unwrap();
    }
}
