//! The "not responding" prompt's look: a dimmed window with a card in its middle, the app's
//! name in its title, a line of explanation, and two buttons, Wait and Force quit (the danger
//! red of the title bar's Close), in the caption bar's visual language (`paint`). `hang`
//! shows it; it hit-tests the same [`layout`].
//!
//! Everything is in logical units of the window (the prompt covers the window geometry);
//! [`rasterize`] draws it into premultiplied BGRA pixels (`wl_shm` `ARGB8888`) at a scale.
//! Over a window that is hidden (closed, its app still tearing down), the prompt is a window
//! of its own instead: the card alone, in a window of [`ALONE_SIZE`], undimmed.

use skia_safe::{
    BlurStyle, Color, ImageInfo, MaskFilter, Paint, PaintStyle, RRect, Rect, font_style::Weight,
};

use super::paint::{self, Theme};

/// Why the prompt shows.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::display) enum Reason {
    /// The main thread has been busy past the ANR threshold and the user clicked the window.
    Busy,
    /// The user closed the window and the app is still there.
    Close,
}

/// Where the card and its buttons are, logical, in a window of a given size.
#[derive(Debug, Clone, Copy, PartialEq)]
pub(in crate::display) struct Layout {
    pub card: Rect,
    pub wait: Rect,
    pub quit: Rect,
}

/// What a click at a point of the prompt hits.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::display) enum Hit {
    Wait,
    Quit,
    Nothing,
}

const CARD_MAX_W: f32 = 360.0;
const MARGIN: f32 = 16.0;
const PAD: f32 = 20.0;
const TITLE_SIZE: f32 = 16.0;
const BODY_SIZE: f32 = 14.0;
const TITLE_H: f32 = 22.0;
const BODY_H: f32 = 40.0;
const GAP: f32 = 8.0;
const BUTTON_H: f32 = 34.0;
const BUTTON_GAP: f32 = 8.0;
const RADIUS: f32 = 12.0;
const BUTTON_RADIUS: f32 = 8.0;
const WAIT_W: f32 = 84.0;
const QUIT_W: f32 = 108.0;

const CARD_H: f32 = PAD + TITLE_H + GAP + BODY_H + PAD + BUTTON_H + PAD;

/// The size of a prompt window of its own (logical): the widest card and its margins, so its
/// [`layout`] centers the card where a window's would be.
pub(in crate::display) const ALONE_SIZE: (i32, i32) = (
    (CARD_MAX_W + 2.0 * MARGIN) as i32,
    (CARD_H + 2.0 * MARGIN) as i32,
);

/// The prompt's layout in a window `w` x `h` logical: a card at most [`CARD_MAX_W`] wide (the
/// window less margins when narrower), centered, the buttons at its bottom right.
pub(in crate::display) fn layout(w: f32, h: f32) -> Layout {
    let card_w = (w - 2.0 * MARGIN).clamp(1.0, CARD_MAX_W);
    let card_h = CARD_H;
    let x = ((w - card_w) / 2.0).round();
    let y = ((h - card_h) / 2.0).max(0.0).round();
    let card = Rect::from_xywh(x, y, card_w, card_h);
    let by = card.bottom - PAD - BUTTON_H;
    let quit = Rect::from_xywh(card.right - PAD - QUIT_W, by, QUIT_W, BUTTON_H);
    let wait = Rect::from_xywh(quit.left - BUTTON_GAP - WAIT_W, by, WAIT_W, BUTTON_H);
    Layout { card, wait, quit }
}

impl Layout {
    /// The button at `(x, y)` (logical, in the window).
    pub(in crate::display) fn hit(&self, (x, y): (f32, f32)) -> Hit {
        let inside = |r: &Rect| x >= r.left && x < r.right && y >= r.top && y < r.bottom;
        if inside(&self.quit) {
            Hit::Quit
        } else if inside(&self.wait) {
            Hit::Wait
        } else {
            Hit::Nothing
        }
    }
}

/// The title and the explanation for app `label`.
pub(in crate::display) fn text(label: &str, reason: Reason) -> (String, &'static str) {
    let title = format!("{label} isn't responding");
    let body = match reason {
        Reason::Busy => "You can wait for it to respond, or force it to quit.",
        Reason::Close => "It hasn't closed yet. You can wait for it, or force it to quit.",
    };
    (title, body)
}

/// The prompt for app `label` over a window `w` x `h` logical (dimmed when `dim`, else
/// transparent around the card: a prompt window of its own), at `scale` (buffer px per
/// logical unit): `(pixels, width px, height px)`, premultiplied BGRA rows.
pub(in crate::display) fn rasterize(
    label: &str,
    reason: Reason,
    dark: bool,
    (w, h): (f32, f32),
    scale: f32,
    dim: bool,
) -> Option<(Vec<u8>, i32, i32)> {
    let (pw, ph) = ((w * scale).round() as i32, (h * scale).round() as i32);
    if pw <= 0 || ph <= 0 {
        return None;
    }
    let info = ImageInfo::new(
        (pw, ph),
        skia_safe::ColorType::BGRA8888,
        skia_safe::AlphaType::Premul,
        None,
    );
    let stride = pw as usize * 4;
    let mut pixels = vec![0u8; stride * ph as usize];
    let mut surface = skia_safe::surfaces::wrap_pixels(&info, &mut pixels, stride, None)?;
    let canvas = surface.canvas();
    canvas.clear(Color::TRANSPARENT);
    canvas.scale((scale, scale));
    let t = Theme::new(dark, None);
    if dim {
        // The window behind, dimmed.
        canvas.draw_rect(
            Rect::from_wh(w, h),
            &paint::fill(if dark { 0x99_00_00_00 } else { 0x66_00_00_00 }),
        );
    }
    let l = layout(w, h);
    let card = RRect::new_rect_xy(l.card, RADIUS, RADIUS);
    let mut shade = paint::fill(if dark { 0x99_00_00_00 } else { 0x40_00_00_00 });
    shade.set_mask_filter(MaskFilter::blur(BlurStyle::Normal, 12.0, None));
    let mut lifted = card;
    lifted.offset((0.0, 4.0));
    canvas.draw_rrect(lifted, &shade);
    canvas.draw_rrect(card, &paint::fill(t.popover));
    canvas.draw_rrect(card, &outline(t.line, 1.0 / scale));
    let (title, body) = text(label, reason);
    let text_w = l.card.width() - 2.0 * PAD;
    let p = paint::lines(
        &title,
        TITLE_SIZE,
        Weight::SEMI_BOLD,
        t.popover_fg,
        text_w,
        1,
    );
    p.paint(canvas, (l.card.left + PAD, l.card.top + PAD));
    let p = paint::lines(body, BODY_SIZE, Weight::NORMAL, t.popover_muted, text_w, 2);
    p.paint(
        canvas,
        (l.card.left + PAD, l.card.top + PAD + TITLE_H + GAP),
    );
    // Wait: outlined, neutral. Force quit: filled red, white text.
    let wait = RRect::new_rect_xy(l.wait, BUTTON_RADIUS, BUTTON_RADIUS);
    canvas.draw_rrect(wait, &paint::fill(t.accent));
    canvas.draw_rrect(wait, &outline(t.line, 1.0 / scale));
    label_in(canvas, "Wait", l.wait, t.popover_fg);
    let quit = RRect::new_rect_xy(l.quit, BUTTON_RADIUS, BUTTON_RADIUS);
    canvas.draw_rrect(quit, &paint::fill(paint::DANGER));
    label_in(canvas, "Force quit", l.quit, 0xff_ff_ff_ff);
    drop(surface);
    Some((pixels, pw, ph))
}

fn outline(color: u32, width: f32) -> Paint {
    let mut p = paint::fill(color);
    p.set_style(PaintStyle::Stroke);
    p.set_stroke_width(width);
    p
}

/// `text` centered in `r`, in the bar's medium label weight.
fn label_in(canvas: &skia_safe::Canvas, text: &str, r: Rect, color: u32) {
    let p = paint::lines(text, BODY_SIZE, Weight::MEDIUM, color, r.width(), 1);
    let tw = p.max_intrinsic_width().min(r.width());
    p.paint(
        canvas,
        (
            (r.left + (r.width() - tw) / 2.0).round(),
            (r.top + (r.height() - p.height()) / 2.0).round(),
        ),
    );
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn card_is_centered_with_buttons_at_its_bottom_right() {
        let l = layout(420.0, 900.0);
        assert_eq!(l.card.width(), CARD_MAX_W);
        assert_eq!(l.card.left, 30.0);
        assert!((l.card.center_y() - 450.0).abs() <= 1.0);
        assert_eq!(l.quit.right, l.card.right - PAD);
        assert!(l.wait.right < l.quit.left);
        assert_eq!(l.hit((l.quit.center_x(), l.quit.center_y())), Hit::Quit);
        assert_eq!(l.hit((l.wait.center_x(), l.wait.center_y())), Hit::Wait);
        assert_eq!(l.hit((5.0, 5.0)), Hit::Nothing);
        // A narrow window: the card keeps margins.
        let l = layout(300.0, 500.0);
        assert_eq!(l.card.width(), 300.0 - 2.0 * MARGIN);
    }

    #[test]
    fn rasterizes_at_the_scale() {
        let (px, w, h) = rasterize("App", Reason::Close, false, (200.0, 300.0), 2.0, true).unwrap();
        assert_eq!((w, h), (400, 600));
        assert_eq!(px.len(), 400 * 600 * 4);
        // The dim corner: translucent black (premultiplied: zero color, alpha 0x66).
        assert_eq!(&px[..4], &[0, 0, 0, 0x66]);
    }

    #[test]
    fn a_window_of_its_own_holds_the_card_undimmed() {
        let (w, h) = ALONE_SIZE;
        let l = layout(w as f32, h as f32);
        assert_eq!(l.card.width(), CARD_MAX_W);
        assert_eq!((l.card.left, l.card.top), (MARGIN, MARGIN));
        // Centered on a 420x900 screen, the card is where it is over a 420x900 window.
        let over = layout(420.0, 900.0);
        let x = ((420 - w) / 2) as f32;
        let y = ((900 - h) / 2) as f32;
        assert_eq!(
            (l.card.left + x, l.card.top + y),
            (over.card.left, over.card.top)
        );
        let (px, pw, _) = rasterize(
            "App",
            Reason::Close,
            false,
            (w as f32, h as f32),
            1.0,
            false,
        )
        .unwrap();
        assert_eq!(pw, w);
        // The corner: nothing.
        assert_eq!(&px[..4], &[0, 0, 0, 0]);
    }
}
