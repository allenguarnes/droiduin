//! POSIX locale environment to BCP-47 tags.
//!
//! The message locale is `LC_ALL`, else `LC_MESSAGES`, else `LANG` (POSIX precedence). When it
//! is not `C`/`POSIX`, GNU `LANGUAGE` (a `:`-separated priority list) overrides it, as gettext
//! does. Each name `language[_territory][.codeset][@modifier]` becomes `language[-Script]
//! [-TERRITORY][-variant]`; the `@latin`/`@cyrillic` modifiers become scripts and `@valencia`
//! a variant, other modifiers (e.g. `@euro`) are dropped.

use crate::store::is_language_tag;

pub(super) fn from_env(var: impl Fn(&str) -> Option<String>) -> Vec<String> {
    let set = |name: &str| var(name).filter(|v| !v.is_empty());
    let Some(primary) = set("LC_ALL")
        .or_else(|| set("LC_MESSAGES"))
        .or_else(|| set("LANG"))
    else {
        return Vec::new();
    };
    let Some(primary_tag) = to_bcp47(&primary) else {
        return Vec::new(); // C, POSIX or unparseable: no preference
    };
    let mut tags = Vec::new();
    if let Some(list) = set("LANGUAGE") {
        for tag in list.split(':').filter_map(to_bcp47) {
            if !tags.contains(&tag) {
                tags.push(tag);
            }
        }
    }
    if tags.is_empty() {
        tags.push(primary_tag);
    }
    tags
}

fn to_bcp47(name: &str) -> Option<String> {
    let (name, modifier) = name
        .split_once('@')
        .map_or((name, None), |(n, m)| (n, Some(m)));
    let name = name.split('.').next().unwrap_or(name);
    let (lang, territory) = name
        .split_once('_')
        .map_or((name, None), |(l, t)| (l, Some(t)));
    if lang == "C" || lang == "POSIX" {
        return None;
    }
    let mut tag = lang.to_ascii_lowercase();
    match modifier {
        Some("latin") => tag.push_str("-Latn"),
        Some("cyrillic") => tag.push_str("-Cyrl"),
        _ => {}
    }
    if let Some(t) = territory {
        tag.push('-');
        tag.push_str(&t.to_ascii_uppercase());
    }
    if modifier == Some("valencia") {
        tag.push_str("-valencia");
    }
    is_language_tag(&tag).then_some(tag)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn env<'a>(vars: &'a [(&str, &str)]) -> impl Fn(&str) -> Option<String> + 'a {
        |name| {
            vars.iter()
                .find(|(k, _)| *k == name)
                .map(|(_, v)| v.to_string())
        }
    }

    #[test]
    fn converts_posix_names() {
        assert_eq!(to_bcp47("en_US.UTF-8").as_deref(), Some("en-US"));
        assert_eq!(to_bcp47("de").as_deref(), Some("de"));
        assert_eq!(to_bcp47("sr_RS@latin").as_deref(), Some("sr-Latn-RS"));
        assert_eq!(
            to_bcp47("ca_ES.UTF-8@valencia").as_deref(),
            Some("ca-ES-valencia")
        );
        assert_eq!(to_bcp47("fr_FR@euro").as_deref(), Some("fr-FR"));
        assert_eq!(to_bcp47("C.UTF-8"), None);
        assert_eq!(to_bcp47("POSIX"), None);
    }

    #[test]
    fn follows_posix_and_gettext_precedence() {
        assert_eq!(from_env(env(&[("LANG", "en_US.UTF-8")])), ["en-US"]);
        assert_eq!(
            from_env(env(&[
                ("LANG", "en_US.UTF-8"),
                ("LC_MESSAGES", "de_DE.UTF-8")
            ])),
            ["de-DE"]
        );
        assert_eq!(
            from_env(env(&[
                ("LC_ALL", "fr_CA.UTF-8"),
                ("LANGUAGE", "fr_CA:fr:en_US:fr")
            ])),
            ["fr-CA", "fr", "en-US"]
        );
        // LANGUAGE is ignored under the C locale.
        assert!(from_env(env(&[("LANG", "C"), ("LANGUAGE", "de")])).is_empty());
        assert!(from_env(env(&[])).is_empty());
    }
}
