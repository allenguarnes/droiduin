//! T2 oracle tests: our parsers against `aapt2 dump resources` and
//! `aapt2 dump xmltree` on `tests/apks/hello` and the SDK's framework
//! resources (android.jar, used as test input only).

mod common;

use std::collections::BTreeMap;
use std::fmt::Write;

use apk::{Config, Entry, EntryData, Event, ResourceTable, Typed, Value, XmlParser};

// ---------------------------------------------------------------- aapt2 text

/// C `%e`: mantissa with `prec` digits, exponent with sign and two digits.
fn fmt_e(v: f64, prec: usize) -> String {
    let s = format!("{v:.prec$e}");
    let (m, e) = s.split_once('e').unwrap();
    let e: i32 = e.parse().unwrap();
    format!("{m}e{}{:02}", if e < 0 { '-' } else { '+' }, e.abs())
}

/// C `%g` (precision 6).
fn fmt_g(v: f64) -> String {
    let strip = |s: String| {
        if s.contains('.') {
            s.trim_end_matches('0').trim_end_matches('.').to_string()
        } else {
            s
        }
    };
    let x: i32 = fmt_e(v, 5).split_once('e').unwrap().1.parse().unwrap();
    if (-4..6).contains(&x) {
        strip(format!("{v:.*}", (5 - x) as usize))
    } else {
        let s = fmt_e(v, 5);
        let (m, e) = s.split_once('e').unwrap();
        format!("{}e{e}", strip(m.to_string()))
    }
}

/// aapt2's `BinaryPrimitive::DecideFormat` for floats.
fn fmt_float(f: f32) -> String {
    let a = f.abs() as f64;
    if a > i64::MAX as f64 || a < 1e-10 {
        fmt_e(f as f64, 6)
    } else if (f as i64) as f32 == f {
        format!("{f:.0}")
    } else {
        fmt_g(f as f64)
    }
}

/// aapt2's `ComplexToString`: the mantissa read as unsigned.
fn fmt_complex(c: u32, fraction: bool) -> String {
    let shift = [23, 16, 8, 0][(c >> 4 & 3) as usize];
    let v = (((c >> 8) & 0xff_ffff) as u64) << shift;
    let mut s = format!("{:.6}", v as f32 * (1.0 / (1 << 23) as f32));
    let units: &[&str] = if fraction {
        &["%", "%p"]
    } else {
        &["px", "dp", "sp", "pt", "in", "mm"]
    };
    s += units.get((c & 0xf) as usize).unwrap_or(&"???");
    s
}

/// A value as aapt2 prints it inside `package`. `names` resolves references.
fn fmt_value(
    v: Value,
    pkg: &str,
    names: Option<&ResourceTable<'_>>,
    entry: Option<&Entry<'_>>,
) -> String {
    let reference = |prefix: char, id: u32| {
        if id == 0 {
            return format!("{prefix}null");
        }
        match names.and_then(|t| t.resource_name(id).unwrap()) {
            Some(n) if n.package == pkg => format!("{prefix}{}/{}", n.type_name, n.entry),
            Some(n) => format!("{prefix}{n}"),
            None => format!("{prefix}0x{id:08x}"),
        }
    };
    match v.typed() {
        Typed::Null => "@null".into(),
        Typed::Empty => "@empty".into(),
        Typed::Reference(id) | Typed::DynamicReference(id) => reference('@', id),
        Typed::Attribute(id) | Typed::DynamicAttribute(id) => reference('?', id),
        Typed::String(_) => format!("\"{}\"", entry.unwrap().string(v).unwrap().unwrap()),
        Typed::Float(f) => fmt_float(f),
        Typed::Dimension(_) => fmt_complex(v.data, false),
        Typed::Fraction(_) => fmt_complex(v.data, true),
        Typed::IntDec(i) => i.to_string(),
        Typed::IntHex(x) => format!("0x{x:08x}"),
        Typed::Boolean(b) => b.to_string(),
        Typed::ColorArgb8(c) | Typed::ColorRgb8(c) | Typed::ColorArgb4(c) | Typed::ColorRgb4(c) => {
            format!("#{c:08x}")
        }
        Typed::Unknown(v) => format!("(unknown 0x{:02x}) 0x{:08x}", v.data_type, v.data),
    }
}

/// What we expect aapt2 to print for a value block.
enum Expect {
    Exact(String),
    /// Formats we do not reproduce in full (file types, attr masks, array wrapping).
    Prefix(String),
}

fn render(t: &ResourceTable<'_>, pkg: &str, type_name: &str, e: &Entry<'_>) -> Expect {
    match e.data() {
        EntryData::Value(v) => {
            if type_name == "id" && v.data_type == Value::TYPE_INT_BOOLEAN {
                return Expect::Exact("(id)".into());
            }
            if let Some(s) = e.string(v).unwrap() {
                let spans: Vec<_> = e
                    .strings()
                    .spans(v.data)
                    .unwrap()
                    .map(|s| s.unwrap())
                    .collect();
                if !spans.is_empty() {
                    let mut out = format!("(styled string) \"{s}\"");
                    for sp in spans {
                        write!(
                            out,
                            " {}:{},{}",
                            e.strings().get(sp.name).unwrap(),
                            sp.first_char,
                            sp.last_char
                        )
                        .unwrap();
                    }
                    return Expect::Exact(out);
                }
                if s.to_string().starts_with("res/") && type_name != "string" {
                    return Expect::Prefix(format!("(file) {s}"));
                }
            }
            Expect::Exact(fmt_value(v, pkg, Some(t), Some(e)))
        }
        EntryData::Bag(b) => match type_name {
            "style" => {
                let mut out = format!("(style) size={}", b.len());
                if b.parent != 0 {
                    let p = fmt_value(
                        Value {
                            data_type: Value::TYPE_REFERENCE,
                            data: b.parent,
                        },
                        pkg,
                        Some(t),
                        None,
                    );
                    write!(out, " parent={} (0x{:08x})", &p[1..], b.parent).unwrap();
                }
                for it in b.iter() {
                    let name = t
                        .resource_name(it.name)
                        .unwrap()
                        .map(|n| n.entry.to_string())
                        .unwrap_or("???".into());
                    write!(
                        out,
                        "\n  {name}(0x{:08x})={}",
                        it.name,
                        fmt_value(it.value, pkg, Some(t), Some(e))
                    )
                    .unwrap();
                }
                Expect::Exact(out)
            }
            "plurals" => {
                let mut out = format!("(plurals) size={}", b.len());
                for it in b.iter() {
                    let q = ["other", "zero", "one", "two", "few", "many"]
                        .get(it.name.wrapping_sub(0x0100_0004) as usize);
                    write!(
                        out,
                        "\n  {}={}",
                        q.unwrap_or(&"???"),
                        fmt_value(it.value, pkg, Some(t), Some(e))
                    )
                    .unwrap();
                }
                Expect::Exact(out)
            }
            "array" | "integer-array" | "string-array" => {
                Expect::Prefix(format!("(array) size={}", b.len()))
            }
            _ => Expect::Prefix(format!(
                "({}",
                type_name.trim_start_matches('^').split('-').next().unwrap()
            )),
        },
    }
}

#[derive(Default)]
struct DumpRes {
    name: String,
    public: bool,
    /// (config, value text) in dump order.
    values: Vec<(String, String)>,
}

/// Parses `aapt2 dump resources` into resource id -> entry.
fn parse_dump(text: &str) -> BTreeMap<u32, DumpRes> {
    let mut out: BTreeMap<u32, DumpRes> = BTreeMap::new();
    let mut cur: Option<u32> = None;
    for line in text.lines() {
        if let Some(rest) = line.strip_prefix("    resource 0x") {
            let mut parts = rest.split(' ');
            let id = u32::from_str_radix(parts.next().unwrap(), 16).unwrap();
            let r = out.entry(id).or_default();
            r.name = parts.next().unwrap().to_string();
            r.public = parts.any(|p| p == "PUBLIC");
            cur = Some(id);
        } else if let Some(rest) = line.strip_prefix("      (")
            && let Some(id) = cur
        {
            let (config, value) = rest
                .split_once(") ")
                .unwrap_or((rest.trim_end_matches(')'), ""));
            out.get_mut(&id)
                .unwrap()
                .values
                .push((config.to_string(), value.to_string()));
        } else if let Some(rest) = line
            .strip_prefix("      ")
            .or(line.is_empty().then_some(""))
            && let Some(id) = cur
            && let Some(last) = out.get_mut(&id).unwrap().values.last_mut()
        {
            // Bag items and continuation lines of multi-line strings, minus
            // the printer's indent.
            last.1.push('\n');
            last.1.push_str(rest);
        } else if !line.starts_with("    ") {
            cur = None;
        }
    }
    out
}

#[derive(Default, Debug)]
struct Diff {
    ids_missing: Vec<u32>,
    ids_extra: Vec<u32>,
    /// Ids (or configurations) aapt2 omits because an earlier resource has the same name.
    duplicates: usize,
    names: usize,
    public: usize,
    configs: usize,
    values_exact: usize,
    values_prefix: usize,
    mismatches: Vec<String>,
}

/// Compares every resource of `t` with aapt2's dump of the same file.
fn compare_table(t: &ResourceTable<'_>, dump: &str) -> Diff {
    let expected = parse_dump(dump);
    let mut d = Diff::default();
    let mut seen = 0;
    let bad = |d: &mut Diff, what: String| {
        if d.mismatches.len() < 40 {
            d.mismatches.push(what);
        }
    };
    for p in t.packages() {
        for ty in t.types(p.id) {
            let ty = ty.unwrap();
            let type_name = ty.name.to_string();
            for idx in 0..ty.entry_count {
                let id = (p.id as u32) << 24 | (ty.id as u32) << 16 | idx;
                let cands: Vec<Entry<'_>> = t.candidates(id).map(|e| e.unwrap()).collect();
                if cands.is_empty() {
                    continue;
                }
                let Some(exp) = expected.get(&id) else {
                    // aapt2 drops staged-API duplicates of finalized resources
                    // (android.jar); the runtime still resolves both ids.
                    let name = t.resource_name(id).unwrap().unwrap();
                    let full = format!("{}/{}", name.type_name, name.entry);
                    if expected.values().any(|r| r.name == full) {
                        d.duplicates += 1;
                    } else {
                        d.ids_extra.push(id);
                    }
                    continue;
                };
                seen += 1;
                let name = t.resource_name(id).unwrap().unwrap();
                if format!("{}/{}", name.type_name, name.entry) != exp.name {
                    bad(&mut d, format!("{id:#010x}: name {name} vs {}", exp.name));
                } else {
                    d.names += 1;
                }
                let public = t.spec_flags(id).unwrap_or(0) & 0x4000_0000 != 0;
                if public != exp.public {
                    bad(&mut d, format!("{id:#010x}: public {public}"));
                } else {
                    d.public += 1;
                }
                let mut configs: Vec<String> =
                    cands.iter().map(|e| e.config().to_string()).collect();
                let exp_configs: Vec<&str> = exp.values.iter().map(|(c, _)| c.as_str()).collect();
                let mut cands = cands;
                if configs != exp_configs
                    && expected
                        .iter()
                        .any(|(&other, r)| other != id && r.name == exp.name)
                {
                    // A staged duplicate: aapt2 keeps only the configurations
                    // the finalized resource of the same name lacks.
                    cands.retain(|e| exp_configs.contains(&e.config().to_string().as_str()));
                    configs.retain(|c| exp_configs.contains(&c.as_str()));
                    d.duplicates += 1;
                }
                if configs != exp_configs {
                    bad(
                        &mut d,
                        format!(
                            "{id:#010x} {}: configs {configs:?} vs {exp_configs:?}",
                            exp.name
                        ),
                    );
                    continue;
                }
                d.configs += 1;
                for (e, (config, text)) in cands.iter().zip(&exp.values) {
                    match render(t, p.name, &type_name, e) {
                        Expect::Exact(s) if s == *text => d.values_exact += 1,
                        Expect::Prefix(s) if text.starts_with(&s) => d.values_prefix += 1,
                        Expect::Exact(s) | Expect::Prefix(s) => bad(
                            &mut d,
                            format!(
                                "{id:#010x} {} ({config}):\n  ours:  {s}\n  aapt2: {text}",
                                exp.name
                            ),
                        ),
                    }
                }
            }
        }
    }
    if seen != expected.len() {
        d.ids_missing = expected
            .keys()
            .copied()
            .filter(|&id| t.candidates(id).next().is_none())
            .collect();
    }
    d
}

fn assert_clean(d: &Diff, total: usize) {
    eprintln!(
        "resources {total} (+{} staged duplicates): names {} public {} config-sets {} values exact {} prefix {}",
        d.duplicates, d.names, d.public, d.configs, d.values_exact, d.values_prefix
    );
    assert!(
        d.ids_missing.is_empty() && d.ids_extra.is_empty(),
        "ids: {d:?}"
    );
    assert!(
        d.mismatches.is_empty(),
        "{} mismatches:\n{}",
        d.mismatches.len(),
        d.mismatches.join("\n")
    );
    assert_eq!((d.names, d.public, d.configs), (total, total, total));
}

/// AXML rendered as `aapt2 dump xmltree` lines (trimmed, without namespace lines).
fn xmltree(data: &[u8]) -> Vec<String> {
    let mut p = XmlParser::new(data).unwrap();
    let mut out = Vec::new();
    loop {
        match p.next().unwrap() {
            Event::EndDocument => break,
            Event::StartTag => {
                let ns = p
                    .namespace()
                    .unwrap()
                    .map(|n| format!("{n}:"))
                    .unwrap_or_default();
                out.push(format!(
                    "E: {ns}{} (line={})",
                    p.name().unwrap().unwrap(),
                    p.line_number()
                ));
                for i in 0..p.attribute_count() {
                    let a = p.attribute(i).unwrap();
                    let mut s = String::from("A: ");
                    if let Some(ns) = a.namespace().unwrap() {
                        write!(s, "{ns}:").unwrap();
                    }
                    write!(s, "{}", a.name().unwrap()).unwrap();
                    if let Some(id) = a.resource_id() {
                        write!(s, "(0x{id:08x})").unwrap();
                    }
                    let raw = a.raw_value().unwrap();
                    let v = a.value;
                    if v.data_type == Value::TYPE_STRING {
                        write!(s, "=\"{}\"", p.strings().get(v.data).unwrap()).unwrap();
                    } else if v
                        == (Value {
                            data_type: 0,
                            data: 0,
                        })
                    {
                        write!(s, "=\"{}\"", raw.map(|r| r.to_string()).unwrap_or_default())
                            .unwrap();
                    } else {
                        write!(s, "={}", fmt_value(v, "", None, None)).unwrap();
                    }
                    if let Some(r) = raw.filter(|r| !r.is_empty()) {
                        write!(s, " (Raw: \"{r}\")").unwrap();
                    }
                    out.push(s);
                }
            }
            Event::Text => out.push(format!("T: '{}'", p.text().unwrap().unwrap())),
            _ => {}
        }
    }
    out
}

fn assert_xmltree_matches(data: &[u8], dump: &str) {
    let expected: Vec<&str> = dump
        .lines()
        .map(str::trim)
        .filter(|l| !l.starts_with("N: "))
        .collect();
    let ours = xmltree(data);
    for (i, (a, b)) in ours.iter().zip(&expected).enumerate() {
        assert_eq!(a, b, "xmltree line {i}");
    }
    assert_eq!(ours.len(), expected.len());
}

// ---------------------------------------------------------------- tests

#[test]
fn hello_resources_match_aapt2() {
    if !common::have_sdk() {
        return;
    }
    let apk = common::hello_apk();
    let arsc = common::unzip(apk, "resources.arsc");
    let fw = common::framework_arsc();
    let t = ResourceTable::new(&[fw, &arsc]).unwrap();
    let names: Vec<_> = t.packages().map(|p| (p.id, p.name.to_string())).collect();
    assert_eq!(
        names,
        [(0x01, "android".into()), (0x7f, "com.example.hello".into())]
    );

    let app = ResourceTable::new(&[&arsc]).unwrap();
    let dump = common::aapt2_dump("resources", None, apk);
    let d = compare_table(&app, &dump);
    assert_clean(&d, 3);

    // The app's label resolves through the combined table.
    let id = t
        .find("com.example.hello:string/app_name")
        .unwrap()
        .unwrap();
    assert_eq!(id, 0x7f02_0000);
    let e = t.entry(id).unwrap().unwrap();
    assert!(e.string(e.value().unwrap()).unwrap().unwrap() == "Hello");
    assert_eq!(t.find("@android:string/cancel").unwrap(), Some(0x0104_0000));
}

#[test]
fn hello_xml_matches_aapt2_xmltree() {
    if !common::have_sdk() {
        return;
    }
    let apk = common::hello_apk();
    for file in ["AndroidManifest.xml", "res/layout/activity_main.xml"] {
        let data = common::unzip(apk, file);
        assert_xmltree_matches(&data, &common::aapt2_dump("xmltree", Some(file), apk));
    }
}

#[test]
fn hello_manifest_pull_api() {
    if !common::have_sdk() {
        return;
    }
    let data = common::unzip(common::hello_apk(), "AndroidManifest.xml");
    let mut p = XmlParser::new(&data).unwrap();
    const ANDROID: &str = "http://schemas.android.com/apk/res/android";
    let mut label = None;
    while p.next().unwrap() != Event::EndDocument {
        if p.event() == Event::StartTag && p.name().unwrap().unwrap() == "application" {
            let i = p.find_attribute(Some(ANDROID), "label").unwrap().unwrap();
            label = Some(p.attribute_resource_value(i, 0));
            assert_eq!(p.find_attribute_by_id(0x0101_0001), Some(i));
            assert_eq!(p.depth(), 2);
        }
    }
    assert_eq!(label, Some(0x7f02_0000));
}

#[test]
fn framework_resources_match_aapt2() {
    if !common::have_sdk() {
        return;
    }
    let t = ResourceTable::new(&[common::framework_arsc()]).unwrap();
    let dump = common::aapt2_dump("resources", None, &common::android_jar());
    let total = dump
        .lines()
        .filter(|l| l.starts_with("    resource 0x"))
        .count();
    let d = compare_table(&t, &dump);
    assert_clean(&d, total);
}

#[test]
fn framework_manifest_matches_aapt2_xmltree() {
    if !common::have_sdk() {
        return;
    }
    let jar = common::android_jar();
    let data = common::unzip(&jar, "AndroidManifest.xml");
    assert_xmltree_matches(
        &data,
        &common::aapt2_dump("xmltree", Some("AndroidManifest.xml"), &jar),
    );
}

/// Best-match lookups on real framework resources.
#[test]
fn framework_lookup_by_config() {
    if !common::have_sdk() {
        return;
    }
    let mut t = ResourceTable::new(&[common::framework_arsc()]).unwrap();
    let text = |t: &ResourceTable<'_>, id| {
        let e = t.entry(id).unwrap().unwrap();
        e.string(e.value().unwrap()).unwrap().unwrap().to_string()
    };
    let cancel = t.find("android:string/cancel").unwrap().unwrap();
    let thumb = t.find("android:dimen/thumbnail_height").unwrap().unwrap();
    let dimen =
        |t: &ResourceTable<'_>, id| match t.entry(id).unwrap().unwrap().value().unwrap().typed() {
            Typed::Dimension(d) => d.value,
            v => panic!("{v:?}"),
        };

    let mut dev = Config {
        sdk_version: 35,
        density: Config::DENSITY_XXHIGH,
        ..Config::default()
    };
    dev.set_locale("de-DE");
    t.set_config(&dev);
    assert_eq!(text(&t, cancel), "Abbrechen");
    assert_eq!(dimen(&t, thumb), 192.0);

    dev.set_locale("pt-BR");
    dev.smallest_screen_width_dp = 600;
    dev.screen_width_dp = 960;
    dev.screen_height_dp = 600;
    t.set_config(&dev);
    assert_eq!(text(&t, cancel), "Cancelar");
    assert_eq!(dimen(&t, thumb), 360.0);

    dev.set_locale("xx-YY");
    dev.smallest_screen_width_dp = 720;
    t.set_config(&dev);
    assert_eq!(text(&t, cancel), "Cancel");
    assert_eq!(dimen(&t, thumb), 420.0);

    // Every density-qualified drawable resolves to its exact density when
    // the device has it, and night variants win in night mode.
    for (density, q) in [
        (Config::DENSITY_HIGH, "hdpi"),
        (Config::DENSITY_XXHIGH, "xxhdpi"),
    ] {
        dev.density = density;
        t.set_config(&dev);
        let drawables = t
            .types(0x01)
            .map(|ty| ty.unwrap())
            .find(|ty| ty.name == "drawable")
            .unwrap();
        let mut checked = 0;
        for idx in 0..drawables.entry_count {
            let id = 0x0100_0000 | (drawables.id as u32) << 16 | idx;
            let has_exact = t
                .candidates(id)
                .any(|e| e.unwrap().config().to_string() == q);
            let all_plain_density = t.candidates(id).all(|e| {
                let c = *e.unwrap().config();
                Config {
                    density: 0,
                    sdk_version: 0,
                    ..c
                } == Config::default()
            });
            if has_exact && all_plain_density {
                assert_eq!(
                    t.entry(id).unwrap().unwrap().config().to_string(),
                    q,
                    "{id:#x}"
                );
                checked += 1;
            }
        }
        assert!(checked > 50, "{checked}");
    }
}

#[test]
fn framework_names_round_trip() {
    if !common::have_sdk() {
        return;
    }
    let t = ResourceTable::new(&[common::framework_arsc()]).unwrap();
    let mut n = 0;
    for ty in t.types(0x01) {
        let ty = ty.unwrap();
        for idx in (0..ty.entry_count).step_by(53) {
            let id = 0x0100_0000 | (ty.id as u32) << 16 | idx;
            if let Some(name) = t.resource_name(id).unwrap() {
                // Staged duplicates resolve to the first (finalized) id of that name.
                let found = t.find(&name.to_string()).unwrap().unwrap();
                assert_eq!(
                    t.resource_name(found).unwrap().unwrap().to_string(),
                    name.to_string()
                );
                assert!(found <= id, "{name}");
                n += 1;
            }
        }
    }
    assert!(n > 200, "{n}");
    assert_eq!(t.find("android:string/no_such_thing").unwrap(), None);
    assert_eq!(t.find("nope:string/cancel").unwrap(), None);
    assert_eq!(t.find("string/cancel").unwrap(), None);
}
