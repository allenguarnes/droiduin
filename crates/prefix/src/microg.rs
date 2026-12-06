//! microG's identity, shared by `droiduin install` (which reserves its package names) and the
//! hub (which installs it as a component): the package names only the hub's Components page
//! may install, the installer it records for them in `packages.list`, and the SHA-256 of
//! microG's APK signing certificate, which their signer must equal. The framework's
//! PackageManager presents Google's certificate for these packages only when all of that
//! holds (see `droiduin.app.PackageSigners`).
//!
//! `DROIDUIN_MICROG_CERT_PIN` (64 hex digits) replaces the pinned certificate, for tests that
//! install test-signed stand-ins.

/// GmsCore (Google Play services) and its Companion (the Play Store's package name).
pub const PACKAGES: [&str; 2] = ["com.google.android.gms", "com.android.vending"];

/// The question asked before Google Play services' own location answer becomes Allow: it
/// then holds the real location and gives it to apps allowed it.
pub const REAL_LOCATION_TITLE: &str = "Give Google Play services your real location?";
pub const REAL_LOCATION_BODY: &str = "Google Play services then knows your real location, and \
    may send it to Google. It gives it only to apps you set to Allow. An app you set to Allow \
    privately then gets no location from Google Play services. Keep Allow privately and such \
    apps get the stand-in place from it.";

/// The installer `packages.list` records for a package the Components page installed. Not a
/// package name (it has no dot), so no app can be it.
pub const INSTALLER: &str = "droiduin-component";

/// SHA-256 of microG's APK signing certificate (`O=NOGAPPS Project, C=DE`).
pub const CERT_SHA256: &str = "9bd06727e62796c0130eb6dab39b73157451582cbd138e86c468acc395d14165";

/// Whether `package` is one of microG's.
pub fn is_reserved(package: &str) -> bool {
    PACKAGES.contains(&package)
}

/// The certificate SHA-256 (lowercase hex) microG's packages must be signed with:
/// `DROIDUIN_MICROG_CERT_PIN` when set, else [`CERT_SHA256`].
pub fn cert_pin() -> String {
    std::env::var("DROIDUIN_MICROG_CERT_PIN")
        .ok()
        .filter(|p| !p.is_empty())
        .map_or_else(|| CERT_SHA256.to_owned(), |p| p.to_ascii_lowercase())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reserves_microg_packages_only() {
        assert!(is_reserved("com.google.android.gms"));
        assert!(is_reserved("com.android.vending"));
        assert!(!is_reserved("com.google.android.gms.extra"));
        assert!(!INSTALLER.contains('.'));
        assert_eq!(CERT_SHA256.len(), 64);
    }
}
