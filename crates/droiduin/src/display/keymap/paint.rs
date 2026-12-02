//! Drawing the key mapping overlay with Skia: the bound keys as round markers over the app's
//! content, faint while the app runs ("Show keys while playing"), and in the editor over a
//! dimmed window with the selected marker's ring and remove badge, a line of help and the
//! Done button (`editor` has the geometry). The main thread records a [`Look`] into a picture
//! in the content's px; the render thread draws it over each frame (`render`).
//!
//! The markers are dark discs with a light ring and label, which read on any game. Text
//! goes through the caption's shared font setup (`caption::paint`).

use skia_safe::{
    Canvas, Color, Paint, PaintCap, PaintStyle, PathBuilder, Picture, PictureRecorder, Rect,
    font_style::Weight, textlayout::TextAlign,
};

use super::{
    super::caption::paint::{fill, styled, with_alpha},
    editor::{MARGIN, MARKER, REMOVE, REMOVE_AT, done_rect},
};

const DISC: u32 = 0xff_17_17_17;
const LIGHT: u32 = 0xff_ff_ff_ff;
/// The selected marker's ring (the Hub's blue-500).
const SELECTED: u32 = 0xff_3b_82_f6;
/// The remove badge (the title bar's Close red).
const DANGER: u32 = 0xff_ef_44_44;
const LABEL_SIZE: f32 = 12.0;
const HELP: &str = "Click to add a key, then press the key or controller button. Drag to \
                    move. Delete removes. Esc saves.";

/// One marker: its center in the content (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Marker {
    pub at: (f32, f32),
    /// The key's name; empty until a key is bound.
    pub label: String,
    pub selected: bool,
}

/// What is drawn over a window's content, logical units.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Look {
    pub size: (f32, f32),
    pub markers: Vec<Marker>,
    /// The editor is open: `Some(pressed)` with whether its Done button is held.
    pub editing: Option<bool>,
}

/// `look` recorded at `scale` (px per logical unit).
pub(super) fn picture(look: &Look, scale: f32) -> Option<Picture> {
    let (w, h) = look.size;
    let mut rec = PictureRecorder::new();
    let canvas = rec.begin_recording(Rect::from_wh(w * scale, h * scale), false);
    canvas.scale((scale, scale));
    let editing = look.editing.is_some();
    if editing {
        canvas.draw_rect(Rect::from_wh(w, h), &fill(0x66_00_00_00));
    }
    for m in &look.markers {
        marker(canvas, m, editing);
    }
    if let Some(pressed) = look.editing {
        chrome(canvas, w, pressed);
    }
    rec.finish_recording_as_picture(None)
}

fn stroke(color: u32, width: f32) -> Paint {
    let mut p = Paint::default();
    p.set_anti_alias(true);
    p.set_style(PaintStyle::Stroke);
    p.set_stroke_width(width);
    p.set_stroke_cap(PaintCap::Round);
    p.set_color(Color::new(color));
    p
}

fn marker(canvas: &Canvas, m: &Marker, editing: bool) {
    // Faint over a running game; solid in the editor.
    let (disc, ring, text) = if editing {
        (0xb8, 0xe6, 0xff)
    } else {
        (0x47, 0x73, 0xb3)
    };
    canvas.draw_circle(m.at, MARKER, &fill(with_alpha(DISC, disc)));
    let (color, width) = if m.selected {
        (SELECTED, 2.5)
    } else {
        (with_alpha(LIGHT, ring), 1.5)
    };
    canvas.draw_circle(m.at, MARKER - width / 2.0, &stroke(color, width));
    let label = if m.label.is_empty() { "?" } else { &m.label };
    let width = 2.0 * MARKER - 6.0;
    let p = styled(
        &[(label, Weight::SEMI_BOLD)],
        LABEL_SIZE,
        with_alpha(LIGHT, text),
        width,
        2,
        TextAlign::Center,
    );
    p.paint(canvas, (m.at.0 - width / 2.0, m.at.1 - p.height() / 2.0));
    if m.selected {
        let (cx, cy) = (m.at.0 + REMOVE_AT.0, m.at.1 + REMOVE_AT.1);
        canvas.draw_circle((cx, cy), REMOVE, &fill(DANGER));
        let mut path = PathBuilder::new();
        path.move_to((cx - 3.5, cy - 3.5))
            .line_to((cx + 3.5, cy + 3.5))
            .move_to((cx + 3.5, cy - 3.5))
            .line_to((cx - 3.5, cy + 3.5));
        canvas.draw_path(&path.detach(), &stroke(LIGHT, 1.5));
    }
}

/// The editor's help line and Done button, along the top of a content area `width` wide.
fn chrome(canvas: &Canvas, width: f32, done_pressed: bool) {
    let [dx, dy, dw, dh] = done_rect(width);
    let done = Rect::from_xywh(dx, dy, dw, dh);
    let color = if done_pressed { 0xff_d4_d4_d4 } else { LIGHT };
    canvas.draw_round_rect(done, 8.0, 8.0, &fill(color));
    let p = styled(
        &[("Done", Weight::SEMI_BOLD)],
        14.0,
        DISC,
        dw,
        1,
        TextAlign::Center,
    );
    p.paint(canvas, (dx, dy + ((dh - p.height()) / 2.0).round()));
    let help_w = dx - 2.0 * MARGIN - 20.0;
    if help_w < 80.0 {
        return;
    }
    let p = styled(
        &[(HELP, Weight::NORMAL)],
        LABEL_SIZE,
        LIGHT,
        help_w,
        4,
        TextAlign::Left,
    );
    let card = Rect::from_xywh(MARGIN, MARGIN, help_w + 20.0, p.height() + 14.0);
    canvas.draw_round_rect(card, 8.0, 8.0, &fill(with_alpha(DISC, 0xcc)));
    p.paint(canvas, (MARGIN + 10.0, MARGIN + 7.0));
}
