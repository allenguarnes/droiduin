//! How the Speech page names engines' voices: Kokoro's ids (`af_heart`: American, female,
//! "heart") as "Heart (US, female)"; other engines' names as they give them, with their
//! language's region. Only English voices are offered for now.

use speech::protocol::VoiceInfo;

/// Whether the page offers `voice` (English).
pub fn offered(voice: &VoiceInfo) -> bool {
    primary(&voice.locale) == "en"
}

/// A voice's name for people.
pub fn label(engine: &str, voice: &VoiceInfo) -> String {
    if engine == speech::engine::kokoro::ID
        && let Some(label) = kokoro(&voice.name)
    {
        return label;
    }
    match region(&voice.locale) {
        Some(r) if !voice.name.contains(r) => format!("{} ({r})", voice.name),
        _ => voice.name.clone(),
    }
}

/// `af_heart` → "Heart (US, female)"; `None` for an id not of that shape.
fn kokoro(id: &str) -> Option<String> {
    let (kind, name) = id.split_once('_')?;
    let mut kind = kind.chars();
    let accent = match kind.next()? {
        'a' => "US",
        'b' => "UK",
        _ => return None,
    };
    let gender = match kind.next()? {
        'f' => "female",
        'm' => "male",
        _ => return None,
    };
    let mut chars = name.chars();
    let first = chars.next()?;
    if kind.next().is_some() {
        return None;
    }
    Some(format!(
        "{}{} ({accent}, {gender})",
        first.to_uppercase(),
        chars.as_str()
    ))
}

fn primary(locale: &str) -> String {
    locale
        .split(['-', '_'])
        .next()
        .unwrap_or("")
        .to_ascii_lowercase()
}

/// "US" for `en-US` ("UK" for `GB`, as people say it).
fn region(locale: &str) -> Option<&str> {
    let region = locale.split(['-', '_']).nth(1)?;
    Some(match region {
        r if r.eq_ignore_ascii_case("GB") => "UK",
        r if r.len() == 2 => r,
        _ => return None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn voice(name: &str, locale: &str) -> VoiceInfo {
        VoiceInfo {
            name: name.into(),
            locale: locale.into(),
            ..Default::default()
        }
    }

    #[test]
    fn names_kokoro_voices_by_accent_and_gender() {
        let l = |id: &str| label("kokoro", &voice(id, "en-US"));
        assert_eq!(l("af_heart"), "Heart (US, female)");
        assert_eq!(l("bm_george"), "George (UK, male)");
        assert_eq!(l("am_santa"), "Santa (US, male)");
        // Not Kokoro's shape: as given, with the region.
        assert_eq!(l("zf_xiaoxiao"), "zf_xiaoxiao (US)");
        assert_eq!(l("heart"), "heart (US)");
    }

    #[test]
    fn other_engines_keep_their_names() {
        assert_eq!(
            label("speechd", &voice("english-us", "en-US")),
            "english-us (US)"
        );
        assert_eq!(label("speechd", &voice("Alan", "en-GB")), "Alan (UK)");
        assert_eq!(label("speechd", &voice("Bob (US)", "en-US")), "Bob (US)");
        assert_eq!(label("speechd", &voice("x", "en")), "x");
        assert!(offered(&voice("x", "en_GB")));
        assert!(!offered(&voice("x", "de-DE")));
    }
}
