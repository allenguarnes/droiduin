//! CEF's build index (`https://cef-builds.spotifycdn.com/index.json`, or `DROIDUIN_CEF_INDEX`):
//! per platform, a list of versions with their channel and files (name, type, `sha1`, size).
//! We want the newest `stable` Linux x86_64 `minimal` distribution whose CEF major supports
//! our Stable API version (`XXXYY` needs CEF `XXX` or newer). The list is in publication
//! order, not version order.

use serde_json::Value;

pub const DEFAULT_URL: &str = "https://cef-builds.spotifycdn.com/index.json";

/// The index URL: `DROIDUIN_CEF_INDEX` (tests), else CEF's.
pub fn url() -> String {
    std::env::var("DROIDUIN_CEF_INDEX")
        .ok()
        .filter(|u| !u.is_empty())
        .unwrap_or_else(|| DEFAULT_URL.to_owned())
}

/// One downloadable distribution.
#[derive(Debug, Clone, PartialEq)]
pub struct Build {
    /// `158.0.3+g8c29be2+chromium-158.0.8127.18`: also the install directory's name.
    pub version: String,
    pub chromium: String,
    /// The file name, relative to the index URL's directory.
    pub file: String,
    pub sha1: String,
    pub size: u64,
}

impl Build {
    /// The download URL: the file next to the index.
    pub fn url(&self, index_url: &str) -> String {
        let base = index_url.rsplit_once('/').map_or(index_url, |(b, _)| b);
        format!("{base}/{}", self.file.replace('+', "%2B"))
    }
}

/// `major.minor.patch` of a CEF version, for ordering.
pub fn numbers(version: &str) -> Option<(u32, u32, u32)> {
    let mut it = version.split(['+', '.']).map(str::parse::<u32>);
    Some((it.next()?.ok()?, it.next()?.ok()?, it.next()?.ok()?))
}

/// The newest stable minimal Linux x86_64 build supporting `api_version`.
pub fn newest(index: &str, api_version: u32) -> Result<Build, String> {
    let json: Value = serde_json::from_str(index).map_err(|e| format!("bad CEF index: {e}"))?;
    let versions = json["linux64"]["versions"]
        .as_array()
        .ok_or("CEF index has no linux64 versions")?;
    versions
        .iter()
        .filter(|v| v["channel"] == "stable")
        .filter_map(|v| {
            let version = v["cef_version"].as_str()?;
            let (major, ..) = numbers(version)?;
            if major < api_version / 100 {
                return None;
            }
            let file = v["files"]
                .as_array()?
                .iter()
                .find(|f| f["type"] == "minimal")?;
            Some(Build {
                version: version.to_owned(),
                chromium: v["chromium_version"]
                    .as_str()
                    .unwrap_or_default()
                    .to_owned(),
                file: file["name"].as_str()?.to_owned(),
                sha1: file["sha1"].as_str()?.to_ascii_lowercase(),
                size: file["size"].as_u64()?,
            })
        })
        .filter(|b| prefix::components::valid_version(&b.version))
        .max_by_key(|b| numbers(&b.version))
        .ok_or_else(|| format!("CEF index has no stable Linux build for API version {api_version}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    const INDEX: &str = r#"{"linux64":{"versions":[
        {"cef_version":"158.0.3+gaaa+chromium-158.0.1.2","channel":"stable","chromium_version":"158.0.1.2",
         "files":[{"name":"cef_binary_158.0.3+gaaa+chromium-158.0.1.2_linux64_minimal.tar.bz2","sha1":"AB12","size":7,"type":"minimal"},
                  {"name":"x_client.tar.bz2","sha1":"cd","size":9,"type":"client"}]},
        {"cef_version":"150.0.24+gbbb+chromium-150.0.1.1","channel":"stable","chromium_version":"150.0.1.1",
         "files":[{"name":"old_minimal.tar.bz2","sha1":"ef","size":5,"type":"minimal"}]},
        {"cef_version":"159.0.1+gccc+chromium-159.0.1.1","channel":"beta","chromium_version":"159.0.1.1",
         "files":[{"name":"beta_minimal.tar.bz2","sha1":"01","size":5,"type":"minimal"}]},
        {"cef_version":"158.0.10+gddd+chromium-158.0.1.3","channel":"stable","chromium_version":"158.0.1.3",
         "files":[{"name":"no_minimal.tar.bz2","sha1":"02","size":5,"type":"standard"}]}
    ]},"windows64":{"versions":[]}}"#;

    #[test]
    fn picks_the_newest_compatible_stable_minimal_build() {
        let b = newest(INDEX, 15800).unwrap();
        assert_eq!(b.version, "158.0.3+gaaa+chromium-158.0.1.2");
        assert_eq!(b.chromium, "158.0.1.2");
        assert_eq!(b.sha1, "ab12");
        assert_eq!(b.size, 7);
        assert_eq!(
            b.url("https://cdn.example/dir/index.json"),
            "https://cdn.example/dir/cef_binary_158.0.3%2Bgaaa%2Bchromium-158.0.1.2_linux64_minimal.tar.bz2"
        );
        // Older majors don't support a newer API version; 15000 takes 150 too.
        assert!(newest(INDEX, 15900).is_err());
        assert_eq!(newest(INDEX, 15000).unwrap().version, b.version);
        assert!(newest("{}", 15800).is_err());
        assert!(newest("not json", 15800).is_err());
    }

    #[test]
    fn orders_versions_numerically() {
        assert!(numbers("158.0.10+g") > numbers("158.0.3+g"));
        assert_eq!(numbers("158.0.3+gaaa+chromium-1.2"), Some((158, 0, 3)));
        assert_eq!(numbers("x"), None);
    }
}
