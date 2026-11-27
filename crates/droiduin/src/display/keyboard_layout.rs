//! The desktop keyboard's layouts: the groups of the seat's `wl_keyboard` keymap and the
//! active one (`wl_keyboard.modifiers`' group), which the framework reports as its input
//! method's subtypes, one per layout, as Android keyboards report their languages.
//!
//! The seat handler records the keymap's text and the active group ([`set_keymap`],
//! [`set_active`]); [`layouts`] reads them from any thread, compiling the keymap with
//! xkbcommon only then (most apps never ask). A layout's short name (`us`, `de`,
//! `fr(azerty)`), language and country come from xkeyboard-config's layout registry
//! (`rules/evdev.xml`: a variant's `languageList` and `countryList`, else its layout's),
//! matched by the xkb symbols the keymap was compiled from when its `xkb_symbols` name still
//! lists them (`pc+us+de:2+inet(evdev)`; newer libxkbcommon (1.13) writes
//! `pc_us_de_2_inet(evdev)`, which is ambiguous), else by the group's description
//! (`name[2]="German"`). Without the registry, the language and country of common layouts
//! come from a small table ([`FALLBACK`]).

use std::sync::Mutex;

use xkbcommon::xkb;

/// One configured layout (xkb group).
#[derive(Debug, Clone, PartialEq)]
pub struct Layout {
    /// xkb layout and variant: `us`, `fr(azerty)`; empty when unknown.
    pub name: String,
    /// Its description (`English (US)`).
    pub description: String,
    /// ISO 639 language code (639-2/T or 639-1), empty when unknown.
    pub language: String,
    /// ISO 3166 country code when the layout is for one country, else empty.
    pub country: String,
    /// It types ASCII letters (its `AC01` key, Latin A/Q, is a Latin letter).
    pub ascii: bool,
}

struct Seat {
    /// The keymap's text, as received.
    keymap: Option<String>,
    /// The active group.
    active: u32,
    /// The keymap's layouts, once read.
    layouts: Option<Vec<Layout>>,
}

static SEAT: Mutex<Seat> = Mutex::new(Seat {
    keymap: None,
    active: 0,
    layouts: None,
});

fn seat() -> std::sync::MutexGuard<'static, Seat> {
    SEAT.lock().unwrap_or_else(|e| e.into_inner())
}

/// Records a new keymap. True when it differs from the last one.
pub(super) fn set_keymap(text: String) -> bool {
    let mut s = seat();
    if s.keymap.as_deref() == Some(text.as_str()) {
        return false;
    }
    s.keymap = Some(text);
    s.layouts = None;
    true
}

/// Records the active group. True when it changed.
pub(super) fn set_active(group: u32) -> bool {
    let mut s = seat();
    let changed = s.active != group;
    s.active = group;
    changed
}

/// The keymap's layouts and the active one's index; empty before a keymap arrived (or
/// when it does not compile).
pub fn layouts() -> (Vec<Layout>, u32) {
    let mut s = seat();
    if s.layouts.is_none() {
        let layouts = s.keymap.as_deref().map(read).unwrap_or_default();
        s.layouts = Some(layouts);
    }
    let layouts = s.layouts.clone().unwrap_or_default();
    let active = s.active.min(layouts.len().saturating_sub(1) as u32);
    (layouts, active)
}

/// xkb keycode of `AC01` (evdev `KEY_A` + 8).
const AC01: u32 = 30 + 8;

/// Reads the layouts of keymap `text`.
fn read(text: &str) -> Vec<Layout> {
    let ctx =
        xkb::Context::new(xkb::CONTEXT_NO_DEFAULT_INCLUDES | xkb::CONTEXT_NO_ENVIRONMENT_NAMES);
    let Some(keymap) = xkb::Keymap::new_from_string(
        &ctx,
        text.trim_end_matches('\0').to_string(),
        xkb::KEYMAP_FORMAT_TEXT_V1,
        xkb::KEYMAP_COMPILE_NO_FLAGS,
    ) else {
        return Vec::new();
    };
    let count = keymap.num_layouts();
    let names = symbols(text, count as usize);
    let registry = Registry::load();
    (0..count)
        .map(|i| {
            let description = keymap.layout_get_name(i).to_string();
            let ascii = keymap
                .key_get_syms_by_level(AC01.into(), i, 0)
                .iter()
                .any(|&k| (u32::from('a')..=u32::from('z')).contains(&xkb::keysym_to_utf32(k)));
            let entry = names
                .as_ref()
                .and_then(|n| registry.by_name(&n[i as usize]))
                .or_else(|| registry.by_description(&description));
            let name = match (&names, entry) {
                (Some(n), _) => n[i as usize].clone(),
                (None, Some(e)) => e.name.clone(),
                (None, None) => String::new(),
            };
            let (language, country) = match entry {
                Some(e) => (e.language.clone(), e.country.clone()),
                None => fallback(&name),
            };
            Layout {
                name,
                description,
                language,
                country,
                ascii,
            }
        })
        .collect()
}

/// The layout names of the keymap's groups from its symbols' name, as xkb rules write it
/// (`pc+us+de:2+inet(evdev)`: the first layout after the model's symbols, the others
/// with their group); `None` unless it names exactly `count` groups (always for a name
/// without `+`).
fn symbols(text: &str, count: usize) -> Option<Vec<String>> {
    let start = text.find("xkb_symbols \"")? + "xkb_symbols \"".len();
    let header = &text[start..start + text[start..].find('"')?];
    let mut names = vec![String::new(); count];
    for (i, part) in header.split('+').enumerate().skip(1) {
        let (part, group) = match part.rsplit_once(':') {
            Some((p, g)) => (p, g.parse::<usize>().ok()?),
            None if i == 1 => (part, 1),
            None => continue,
        };
        // A vendor's model may prefix its layouts (`macintosh_vndr/us`).
        let part = part.rsplit('/').next().unwrap_or(part);
        let slot = names.get_mut(group.checked_sub(1)?)?;
        *slot = part.to_string();
    }
    names.iter().all(|n| !n.is_empty()).then_some(names)
}

/// A layout or variant of xkeyboard-config's registry.
#[derive(Debug, Default, PartialEq)]
struct Entry {
    /// `de`, `fr(azerty)`.
    name: String,
    description: String,
    language: String,
    country: String,
}

/// xkeyboard-config's layout registry, or none when it is not installed.
#[derive(Default)]
struct Registry(Vec<Entry>);

/// Where distributions install it (xkeyboard-config 2.45 and later, and before).
const REGISTRY: [&str; 2] = [
    "/usr/share/xkeyboard-config-2/rules/evdev.xml",
    "/usr/share/X11/xkb/rules/evdev.xml",
];

impl Registry {
    fn load() -> Registry {
        REGISTRY
            .iter()
            .find_map(|p| std::fs::read_to_string(p).ok())
            .map(|xml| Registry::parse(&xml))
            .unwrap_or_default()
    }

    /// Reads `<layoutList>`: each layout's first language and its country (when it lists
    /// one), and its variants', which inherit the layout's when they list none.
    fn parse(xml: &str) -> Registry {
        let mut out = Vec::new();
        let list = xml.split_once("<layoutList>").map_or("", |(_, l)| {
            l.split_once("</layoutList>").map_or(l, |(l, _)| l)
        });
        for layout in list.split("<layout>").skip(1) {
            let (head, variants) = layout.split_once("<variantList").unwrap_or((layout, ""));
            let Some(base) = Entry::parse(head, "", None) else {
                continue;
            };
            for variant in variants.split("<variant>").skip(1) {
                if let Some(v) = Entry::parse(variant, &base.name, Some(&base)) {
                    out.push(v);
                }
            }
            out.push(base);
        }
        Registry(out)
    }

    fn by_name(&self, name: &str) -> Option<&Entry> {
        self.0.iter().find(|e| e.name == name)
    }

    fn by_description(&self, description: &str) -> Option<&Entry> {
        self.0.iter().find(|e| e.description == description)
    }
}

impl Entry {
    /// One `<configItem>`; a variant (of layout `base`) is named `base(variant)`.
    fn parse(item: &str, layout: &str, base: Option<&Entry>) -> Option<Entry> {
        let name = tag(item, "name")?;
        let countries: Vec<&str> = tags(item, "iso3166Id").collect();
        let language = tags(item, "iso639Id").next();
        Some(Entry {
            name: if layout.is_empty() {
                name.to_string()
            } else {
                format!("{layout}({name})")
            },
            description: unescape(tag(item, "description").unwrap_or_default()),
            language: language
                .map(str::to_string)
                .or_else(|| base.map(|b| b.language.clone()))
                .unwrap_or_default(),
            country: match countries.as_slice() {
                [one] => one.to_string(),
                [] => base.map(|b| b.country.clone()).unwrap_or_default(),
                _ => String::new(),
            },
        })
    }
}

/// The text of the first `<name>…</name>` in `xml`.
fn tag<'a>(xml: &'a str, name: &str) -> Option<&'a str> {
    tags(xml, name).next()
}

/// The texts of every `<name>…</name>` in `xml`.
fn tags<'a>(xml: &'a str, name: &str) -> impl Iterator<Item = &'a str> {
    let open = format!("<{name}>");
    let close = format!("</{name}>");
    let mut rest = xml;
    std::iter::from_fn(move || {
        let start = rest.find(open.as_str())? + open.len();
        let len = rest[start..].find(close.as_str())?;
        let text = rest[start..start + len].trim();
        rest = &rest[start + len + close.len()..];
        Some(text)
    })
}

/// The registry's only entities.
fn unescape(s: &str) -> String {
    s.replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")
}

/// Language and country of common layouts, for systems without the registry.
const FALLBACK: &[(&str, &str, &str)] = &[
    ("ara", "ar", ""),
    ("be", "nl", "BE"),
    ("br", "pt", "BR"),
    ("ca", "fr", "CA"),
    ("ch", "de", "CH"),
    ("cn", "zh", "CN"),
    ("cz", "cs", "CZ"),
    ("de", "de", "DE"),
    ("dk", "da", "DK"),
    ("es", "es", "ES"),
    ("fi", "fi", "FI"),
    ("fr", "fr", "FR"),
    ("gb", "en", "GB"),
    ("gr", "el", "GR"),
    ("hu", "hu", "HU"),
    ("il", "he", "IL"),
    ("in", "hi", "IN"),
    ("it", "it", "IT"),
    ("jp", "ja", "JP"),
    ("kr", "ko", "KR"),
    ("latam", "es", ""),
    ("nl", "nl", "NL"),
    ("no", "nb", "NO"),
    ("pl", "pl", "PL"),
    ("pt", "pt", "PT"),
    ("ro", "ro", "RO"),
    ("ru", "ru", "RU"),
    ("se", "sv", "SE"),
    ("tr", "tr", "TR"),
    ("ua", "uk", "UA"),
    ("us", "en", "US"),
];

/// [`FALLBACK`]'s language and country of layout `name` (its variant ignored).
fn fallback(name: &str) -> (String, String) {
    let layout = name.split('(').next().unwrap_or(name);
    FALLBACK
        .iter()
        .find(|(l, ..)| *l == layout)
        .map(|(_, lang, country)| (lang.to_string(), country.to_string()))
        .unwrap_or_default()
}

#[cfg(test)]
mod tests {
    use super::*;

    const XML: &str = r#"<xkbConfigRegistry><modelList/><layoutList>
    <layout><configItem><name>us</name><description>English (US)</description>
      <countryList><iso3166Id>US</iso3166Id></countryList>
      <languageList><iso639Id>eng</iso639Id></languageList></configItem>
      <variantList><variant><configItem><name>intl</name>
        <description>English (US, intl., with dead keys)</description></configItem></variant>
      </variantList></layout>
    <layout><configItem><name>fr</name><description>French</description>
      <countryList><iso3166Id>FR</iso3166Id></countryList>
      <languageList><iso639Id>fra</iso639Id></languageList></configItem>
      <variantList><variant><configItem><name>azerty</name>
        <description>French (AZERTY)</description></configItem></variant></variantList></layout>
    <layout><configItem><name>ca</name><description>French (Canada)</description>
      <countryList><iso3166Id>CA</iso3166Id></countryList>
      <languageList><iso639Id>fra</iso639Id></languageList></configItem>
      <variantList><variant><configItem><name>eng</name>
        <description>English (Canada)</description>
        <languageList><iso639Id>eng</iso639Id></languageList></configItem></variant>
      </variantList></layout>
    <layout><configItem><name>latam</name><description>Spanish (Latin American)</description>
      <countryList><iso3166Id>AR</iso3166Id><iso3166Id>MX</iso3166Id></countryList>
      <languageList><iso639Id>spa</iso639Id></languageList></configItem><variantList/></layout>
    </layoutList><optionList/></xkbConfigRegistry>"#;

    fn entry(name: &str, description: &str, language: &str, country: &str) -> Entry {
        Entry {
            name: name.into(),
            description: description.into(),
            language: language.into(),
            country: country.into(),
        }
    }

    #[test]
    fn registry_variants_inherit_their_layouts_language_and_country() {
        let r = Registry::parse(XML);
        assert_eq!(
            r.by_name("us"),
            Some(&entry("us", "English (US)", "eng", "US"))
        );
        assert_eq!(
            r.by_name("fr(azerty)"),
            Some(&entry("fr(azerty)", "French (AZERTY)", "fra", "FR"))
        );
        assert_eq!(
            r.by_name("ca(eng)"),
            Some(&entry("ca(eng)", "English (Canada)", "eng", "CA"))
        );
        // Several countries: none.
        assert_eq!(r.by_name("latam").unwrap().country, "");
        assert_eq!(
            r.by_description("English (US, intl., with dead keys)")
                .unwrap()
                .name,
            "us(intl)"
        );
    }

    #[test]
    fn symbols_name_each_group() {
        let km = |s: &str| format!("xkb_keymap {{\nxkb_symbols \"{s}\" {{\n");
        assert_eq!(
            symbols(&km("pc+us+de:2+fr(azerty):3+inet(evdev)"), 3),
            Some(vec!["us".into(), "de".into(), "fr(azerty)".into()])
        );
        assert_eq!(
            symbols(&km("pc+us+inet(evdev)+group(alt_shift_toggle)"), 1),
            Some(vec!["us".into()])
        );
        assert_eq!(
            symbols(&km("macintosh_vndr/apple(alukbd)+macintosh_vndr/de"), 1),
            Some(vec!["de".into()])
        );
        // A group the name doesn't cover: unknown.
        assert_eq!(symbols(&km("pc+us+inet(evdev)"), 2), None);
        assert_eq!(symbols("xkb_keymap {}", 1), None);
    }

    #[test]
    fn fallback_maps_common_layouts() {
        assert_eq!(fallback("de(nodeadkeys)"), ("de".into(), "DE".into()));
        assert_eq!(fallback("xx"), (String::new(), String::new()));
    }

    /// A keymap compiled from rules, as compositors make them (needs xkeyboard-config).
    #[test]
    fn reads_a_two_layout_keymap() {
        let ctx = xkb::Context::new(xkb::CONTEXT_NO_FLAGS);
        let Some(keymap) = xkb::Keymap::new_from_names(
            &ctx,
            "evdev",
            "pc105",
            "us,ru",
            "",
            Some(String::new()),
            xkb::KEYMAP_COMPILE_NO_FLAGS,
        ) else {
            return; // no xkeyboard-config here
        };
        let layouts = read(&keymap.get_as_string(xkb::KEYMAP_FORMAT_TEXT_V1));
        let got: Vec<_> = layouts
            .iter()
            .map(|l| (l.name.as_str(), l.ascii, l.country.as_str()))
            .collect();
        assert_eq!(got, [("us", true, "US"), ("ru", false, "RU")]);
        assert!(["eng", "en"].contains(&layouts[0].language.as_str()));
        assert!(["rus", "ru"].contains(&layouts[1].language.as_str()));
    }
}
