//! The Droiduin logos (`assets/`), embedded in the binary, in the variant that suits the
//! current theme: dark artwork on a light theme, light artwork on a dark one.
//!
//! Each is rasterized at exactly the device pixels it covers (its logical size times the
//! window's scale factor) and cached per size. GPUI's own SVG images are rasterized from the
//! SVG's intrinsic size and then scaled down on the GPU without mipmaps, which leaves jagged
//! edges at small sizes.

use std::{cell::RefCell, collections::HashMap, sync::Arc};

use gpui::{
    App, DevicePixels, ImageSource, Img, Pixels, RenderImage, Size, Styled as _, SvgSize, Window,
    img, size,
};
use gpui_component::ActiveTheme as _;

#[derive(Clone, Copy, PartialEq, Eq, Hash)]
pub enum Logo {
    /// Wordmark with the mascot on its right: the sidebar header.
    Horizontal,
    /// Mascot above the wordmark: the About page.
    Vertical,
    /// The mascot alone: the sidebar header of a narrow window.
    Mascot,
}

fn svg(logo: Logo, dark: bool) -> &'static [u8] {
    match (logo, dark) {
        (Logo::Horizontal, false) => include_bytes!("../../../assets/full-logo-horizontal.svg"),
        (Logo::Horizontal, true) => include_bytes!("../../../assets/full-logo-horizontal-dark.svg"),
        (Logo::Vertical, false) => include_bytes!("../../../assets/full-logo-vertical.svg"),
        (Logo::Vertical, true) => include_bytes!("../../../assets/full-logo-vertical-dark.svg"),
        (Logo::Mascot, false) => include_bytes!("../../../assets/logo-mascot.svg"),
        (Logo::Mascot, true) => include_bytes!("../../../assets/logo-mascot-dark.svg"),
    }
}

/// A rasterized logo's key: variant, dark theme, device-pixel width and height.
type Key = (Logo, bool, i32, i32);

thread_local! {
    /// Rasterized logos by key.
    static CACHE: RefCell<HashMap<Key, Arc<RenderImage>>> = RefCell::new(HashMap::new());
}

/// `logo` for the current theme as an image element of `logical` size; the artwork keeps its
/// aspect ratio inside it.
pub fn logo(logo: Logo, logical: Size<Pixels>, window: &Window, cx: &App) -> Img {
    let scale = window.scale_factor();
    let device = |p: Pixels| (f32::from(p) * scale).ceil() as i32;
    let (w, h) = (device(logical.width), device(logical.height));
    let dark = cx.theme().is_dark();
    let image = CACHE.with_borrow_mut(|cache| {
        cache
            .entry((logo, dark, w, h))
            .or_insert_with(|| {
                rasterize(cx, svg(logo, dark), size(DevicePixels(w), DevicePixels(h)))
            })
            .clone()
    });
    img(ImageSource::Render(image))
        .w(logical.width)
        .h(logical.height)
}

/// Rasterizes an embedded SVG to fit `size` device pixels.
fn rasterize(cx: &App, bytes: &[u8], size: Size<DevicePixels>) -> Arc<RenderImage> {
    let renderer = cx.svg_renderer();
    let svg = renderer
        .parse_svg(bytes)
        .expect("embedded logo is valid SVG");
    renderer
        .render_parsed(&svg, SvgSize::Size(size))
        .expect("embedded logo rasterizes")
}
