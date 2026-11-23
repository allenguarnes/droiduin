//! The Droiduin logos (`assets/`), embedded in the binary, in the variant that suits the
//! current theme: dark artwork on a light theme, light artwork on a dark one.

use std::sync::{Arc, LazyLock};

use gpui::{App, Image, ImageFormat, Img, img};
use gpui_component::ActiveTheme as _;

#[derive(Clone, Copy)]
pub enum Logo {
    /// Wordmark with the mascot on its right: the sidebar header.
    Horizontal,
    /// Mascot above the wordmark: the About page.
    Vertical,
}

fn svg(bytes: &[u8]) -> Arc<Image> {
    Arc::new(Image::from_bytes(ImageFormat::Svg, bytes.to_vec()))
}

static HORIZONTAL: LazyLock<Arc<Image>> =
    LazyLock::new(|| svg(include_bytes!("../../../assets/full-logo-horizontal.svg")));
static HORIZONTAL_DARK: LazyLock<Arc<Image>> = LazyLock::new(|| {
    svg(include_bytes!(
        "../../../assets/full-logo-horizontal-dark.svg"
    ))
});
static VERTICAL: LazyLock<Arc<Image>> =
    LazyLock::new(|| svg(include_bytes!("../../../assets/full-logo-vertical.svg")));
static VERTICAL_DARK: LazyLock<Arc<Image>> = LazyLock::new(|| {
    svg(include_bytes!(
        "../../../assets/full-logo-vertical-dark.svg"
    ))
});

/// `logo` as an image element for the current theme. Size it with `w`/`h`; the artwork
/// keeps its aspect ratio.
pub fn logo(logo: Logo, cx: &App) -> Img {
    let image = match (logo, cx.theme().is_dark()) {
        (Logo::Horizontal, false) => &HORIZONTAL,
        (Logo::Horizontal, true) => &HORIZONTAL_DARK,
        (Logo::Vertical, false) => &VERTICAL,
        (Logo::Vertical, true) => &VERTICAL_DARK,
    };
    img(Arc::clone(image))
}
