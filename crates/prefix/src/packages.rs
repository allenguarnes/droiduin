//! The installed-package registry, `data/system/packages.list` under the prefix.
//!
//! One package per line, fields separated by tabs (like Android's `packages.list`, which
//! uses spaces; tabs here because labels have spaces):
//!
//! ```text
//! <package> <versionCode> <versionName> <label> <apk path> <install time, ms since epoch>
//! ```
//!
//! Tabs, newlines and backslashes in fields are written as `\t`, `\n` and `\\`. Lines that do
//! not parse are skipped on read and dropped on the next write.

use std::{fs, io, path::Path};

#[derive(Debug, Clone, PartialEq)]
pub struct Package {
    pub name: String,
    pub version_code: i64,
    pub version_name: String,
    /// The resolved label, as shown in menus.
    pub label: String,
    pub apk: String,
    pub install_time_ms: u64,
}

/// Every package listed in `path`; none if the file does not exist.
pub fn read(path: &Path) -> io::Result<Vec<Package>> {
    match fs::read_to_string(path) {
        Ok(text) => Ok(parse(&text)),
        Err(e) if e.kind() == io::ErrorKind::NotFound => Ok(Vec::new()),
        Err(e) => Err(io::Error::new(e.kind(), format!("{}: {e}", path.display()))),
    }
}

/// Writes `packages` to `path` (write then rename, so readers never see a partial file).
pub fn write(path: &Path, packages: &[Package]) -> io::Result<()> {
    if let Some(dir) = path.parent() {
        fs::create_dir_all(dir)?;
    }
    let tmp = path.with_extension(format!("tmp{}", std::process::id()));
    fs::write(&tmp, format(packages))?;
    fs::rename(&tmp, path)?;
    Ok(())
}

fn parse(text: &str) -> Vec<Package> {
    text.lines()
        .filter_map(|line| {
            let mut f = line.split('\t');
            let mut next = || f.next().map(unescape);
            let p = Package {
                name: next()?,
                version_code: next()?.parse().ok()?,
                version_name: next()?,
                label: next()?,
                apk: next()?,
                install_time_ms: next()?.parse().ok()?,
            };
            (f.next().is_none() && !p.name.is_empty()).then_some(p)
        })
        .collect()
}

fn format(packages: &[Package]) -> String {
    let mut out = String::new();
    for p in packages {
        let fields = [
            &p.name[..],
            &p.version_code.to_string(),
            &p.version_name,
            &p.label,
            &p.apk,
            &p.install_time_ms.to_string(),
        ];
        for (i, field) in fields.iter().enumerate() {
            if i > 0 {
                out.push('\t');
            }
            escape(field, &mut out);
        }
        out.push('\n');
    }
    out
}

fn escape(s: &str, out: &mut String) {
    for c in s.chars() {
        match c {
            '\\' => out.push_str("\\\\"),
            '\t' => out.push_str("\\t"),
            '\n' => out.push_str("\\n"),
            '\r' => out.push_str("\\r"),
            c => out.push(c),
        }
    }
}

fn unescape(s: &str) -> String {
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
            Some('r') => out.push('\r'),
            Some(c) => out.push(c),
            None => out.push('\\'),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    fn calc() -> Package {
        Package {
            name: "com.example.calc".into(),
            version_code: 1,
            version_name: "1.0".into(),
            label: "Calc".into(),
            apk: "/p/data/app/com.example.calc/base.apk".into(),
            install_time_ms: 1_700_000_000_000,
        }
    }

    #[test]
    fn round_trips_with_escapes() {
        let odd = Package {
            name: "a.b".into(),
            version_code: -3,
            version_name: String::new(),
            label: "Tab\there\nnew \\ line".into(),
            apk: "/with space/base.apk".into(),
            install_time_ms: 0,
        };
        let text = format(&[calc(), odd.clone()]);
        assert_eq!(text.lines().count(), 2);
        assert_eq!(parse(&text), vec![calc(), odd]);
    }

    #[test]
    fn formats_one_tab_separated_line_per_package() {
        assert_eq!(
            format(&[calc()]),
            "com.example.calc\t1\t1.0\tCalc\t/p/data/app/com.example.calc/base.apk\t1700000000000\n"
        );
    }

    #[test]
    fn skips_malformed_lines() {
        let text = "\nonly\tthree\tfields\nx\tNaN\t1\tl\t/a\t0\n\
                    x\t1\t1\tl\t/a\t0\textra\n\t1\t1\tl\t/a\t0\n\
                    ok\t2\t2.0\tOk\t/a\t5\n";
        let parsed = parse(text);
        assert_eq!(parsed.len(), 1);
        assert_eq!(parsed[0].name, "ok");
        assert_eq!(parsed[0].version_code, 2);
        assert_eq!(parsed[0].install_time_ms, 5);
    }
}
