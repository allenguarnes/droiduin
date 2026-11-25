//! The user-agent client hints Android's WebView gives pages (`navigator.userAgentData` and
//! the `Sec-CH-UA*` request headers) for a view's user agent string. Chromium on Linux would
//! report Linux, a desktop, and no brands at all under a user agent override.
//!
//! As Android's WebView decides (`AwSettings::UpdateUserAgentLocked`): a user agent that
//! contains the WebView's default one (`Mozilla/5.0 (Linux; Android <release>; <model>; wv)
//! AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/<version> Mobile
//! Safari/537.36`, `WebSettings.getDefaultUserAgent`) gets every hint, from that default
//! one; any other gets only the low-entropy ones (brands, mobile, platform). The brands are
//! Chromium's (`embedder_support::GenerateBrandVersionList`): "Chromium", a GREASE brand and
//! "Android WebView", in an order seeded by the major version. Architecture and bitness are
//! empty and the platform version has three numbers, as on an Android phone.

/// What `Emulation.setUserAgentOverride`'s `userAgentMetadata` takes (see `devtools`).
#[derive(Debug, PartialEq)]
pub struct ClientHints {
    /// Brand and major version, in order.
    pub brands: [(String, String); 3],
    /// Brand and full version, in order; empty with only low-entropy hints.
    pub full_versions: Vec<(String, String)>,
    pub full_version: String,
    pub platform_version: String,
    pub model: String,
}

const PREFIX: &str = "Mozilla/5.0 (Linux; Android ";
const MIDDLE: &str = "; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/";
const SUFFIX: &str = " Mobile Safari/537.36";

/// The hints for `user_agent`; `chromium` is the running Chromium's version, for the brands
/// of a user agent without the default one. None if no version is known.
pub fn client_hints(user_agent: &str, chromium: &str) -> Option<ClientHints> {
    if let Some((release, model, version)) = default_user_agent_in(user_agent) {
        let major = major(version)?;
        let platform_version = {
            let mut parts: Vec<&str> = release.split('.').take(3).collect();
            parts.resize(3, "0");
            parts.join(".")
        };
        return Some(ClientHints {
            brands: brands(major, &major.to_string()),
            full_versions: brands(major, version).into(),
            full_version: version.to_owned(),
            platform_version,
            model: model.to_owned(),
        });
    }
    let major = major(chromium)?;
    Some(ClientHints {
        brands: brands(major, &major.to_string()),
        full_versions: Vec::new(),
        full_version: String::new(),
        platform_version: String::new(),
        model: String::new(),
    })
}

/// The Chromium version of the CEF component (`DROIDUIN_CEF_DIR`, named
/// `<cef version>+chromium-<version>`); empty if it does not say.
pub fn chromium_version() -> String {
    std::env::var("DROIDUIN_CEF_DIR")
        .ok()
        .and_then(|dir| {
            let name = std::path::Path::new(&dir).file_name()?.to_str()?.to_owned();
            Some(name.rsplit_once("+chromium-")?.1.to_owned())
        })
        .unwrap_or_default()
}

/// The release, model and Chromium version of the WebView default user agent inside `ua`.
fn default_user_agent_in(ua: &str) -> Option<(&str, &str, &str)> {
    let rest = &ua[ua.find(PREFIX)? + PREFIX.len()..];
    let (release, rest) = rest.split_once("; ")?;
    let (model, rest) = rest.split_once(MIDDLE)?;
    let end = rest
        .find(|c: char| !c.is_ascii_digit() && c != '.')
        .unwrap_or(rest.len());
    let (version, rest) = rest.split_at(end);
    let numeric = |s: &str| !s.is_empty() && s.split('.').all(|n| n.parse::<u32>().is_ok());
    (numeric(release) && rest.starts_with(SUFFIX) && major(version).is_some())
        .then_some((release, model, version))
}

fn major(version: &str) -> Option<u32> {
    version.split('.').next()?.parse().ok()
}

/// Chromium's brand list for `major`, each brand at `version` (the GREASE brand at its own).
fn brands(major: u32, version: &str) -> [(String, String); 3] {
    const GREASEY_CHARS: [&str; 11] = [" ", "(", ":", "-", ".", "/", ")", ";", "=", "?", "_"];
    const GREASED_VERSIONS: [&str; 3] = ["8", "99", "24"];
    const ORDERS: [[usize; 3]; 6] = [
        [0, 1, 2],
        [0, 2, 1],
        [1, 0, 2],
        [1, 2, 0],
        [2, 0, 1],
        [2, 1, 0],
    ];
    let seed = major as usize;
    let grease = format!(
        "Not{}A{}Brand",
        GREASEY_CHARS[seed % 11],
        GREASEY_CHARS[(seed + 1) % 11]
    );
    let mut grease_version = GREASED_VERSIONS[seed % 3].to_owned();
    if version.contains('.') {
        grease_version.push_str(".0.0.0");
    }
    let list = [
        (grease, grease_version),
        ("Chromium".to_owned(), version.to_owned()),
        ("Android WebView".to_owned(), version.to_owned()),
    ];
    let mut out: [(String, String); 3] = Default::default();
    for (brand, &at) in list.into_iter().zip(&ORDERS[seed % 6]) {
        out[at] = brand;
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    const UA: &str = "Mozilla/5.0 (Linux; Android 15; Pixel 9; wv) AppleWebKit/537.36 \
                      (KHTML, like Gecko) Version/4.0 Chrome/158.0.8127.18 Mobile Safari/537.36";

    fn pairs(list: &[(String, String)]) -> Vec<(&str, &str)> {
        list.iter().map(|(b, v)| (b.as_str(), v.as_str())).collect()
    }

    #[test]
    fn default_user_agent_gets_every_hint() {
        let h = client_hints(UA, "1.0").unwrap();
        // Chrome 158's order and GREASE brand (seed 158: order [1, 0, 2], "Not.A/Brand", 24).
        assert_eq!(
            pairs(&h.brands),
            [
                ("Chromium", "158"),
                ("Not.A/Brand", "24"),
                ("Android WebView", "158")
            ]
        );
        assert_eq!(
            pairs(&h.full_versions),
            [
                ("Chromium", "158.0.8127.18"),
                ("Not.A/Brand", "24.0.0.0"),
                ("Android WebView", "158.0.8127.18")
            ]
        );
        assert_eq!(h.full_version, "158.0.8127.18");
        assert_eq!(h.platform_version, "15.0.0");
        assert_eq!(h.model, "Pixel 9");
        // An app's user agent that contains the default one, as Android checks.
        let extended = client_hints(&format!("{UA} MyApp/2.1"), "1.0").unwrap();
        assert_eq!(extended, h);
    }

    #[test]
    fn brands_match_chromium() {
        // Chrome 116 sent "Chromium";v="116", "Not)A;Brand";v="24", then the browser brand.
        assert_eq!(
            pairs(&brands(116, "116")),
            [
                ("Chromium", "116"),
                ("Not)A;Brand", "24"),
                ("Android WebView", "116")
            ]
        );
    }

    #[test]
    fn other_user_agents_get_low_entropy_hints() {
        let h = client_hints("MyBrowser/1.0", "158.0.8127.18").unwrap();
        assert_eq!(h.brands[2], ("Android WebView".into(), "158".into()));
        assert!(h.full_versions.is_empty());
        assert_eq!(
            (&*h.platform_version, &*h.model, &*h.full_version),
            ("", "", "")
        );
        // A WebView-like user agent that is not one (no "Mobile Safari" after the version).
        let odd = UA.replace(" Mobile Safari", " Safari");
        assert!(client_hints(&odd, "158").unwrap().full_versions.is_empty());
        assert_eq!(client_hints("MyBrowser/1.0", ""), None);
    }
}
