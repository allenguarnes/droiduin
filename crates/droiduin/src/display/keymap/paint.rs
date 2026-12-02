//! Drawing the key mapping overlay with Skia: the bound keys as round markers over the app's
//! content, the joystick as a ring with its keys around the center, and mouse-look as an
//! anchor inside its dashed reach; faint while the app runs ("Show keys while playing"), and
//! in the editor over a dimmed window with the selected control's ring and remove badge,
//! mouse-look's sensitivity buttons, a line of help and the buttons (`editor` has the
//! geometry). The main thread records a [`Look`] into a picture in the content's px; the
//! render thread draws it over each frame (`render`).
//!
//! The markers are dark discs with a light ring and label, which read on any game. Text
//! goes through the caption's shared font setup (`caption::paint`).

use skia_safe::{
    Canvas, Color, Paint, PaintCap, PaintStyle, PathBuilder, PathEffect, Picture, PictureRecorder,
    Rect, font_style::Weight, textlayout::TextAlign,
};

use super::{
    super::caption::paint::{fill, styled, with_alpha},
    editor::{Control, MARGIN, MARKER, REMOVE, REMOVE_AT, SPEED, SPEED_AT, button_rect},
};

const DISC: u32 = 0xff_17_17_17;
const LIGHT: u32 = 0xff_ff_ff_ff;
/// The selected control's ring (the Hub's blue-500).
const SELECTED: u32 = 0xff_3b_82_f6;
/// The remove badge (the title bar's Close red).
const DANGER: u32 = 0xff_ef_44_44;
const LABEL_SIZE: f32 = 12.0;
const HELP: &str = "Click to add a key, then press the key or controller button, or click it \
                    again for the mouse button. Drag to move, a ring to resize. Delete \
                    removes. Esc saves.";

/// One marker: its center in the content (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Marker {
    pub at: (f32, f32),
    /// The key's name; empty until a key is bound.
    pub label: String,
    pub selected: bool,
}

/// The joystick: its center and radius (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Stick {
    pub at: (f32, f32),
    pub radius: f32,
    /// The keys' names for up, left, down and right; empty without a key.
    pub keys: [String; 4],
    /// The controller stick that drives it; empty: none.
    pub pad: &'static str,
    pub selected: bool,
    /// The direction the next key binds, in the editor.
    pub next: Option<usize>,
}

/// Mouse-look: its anchor and reach (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Anchor {
    pub at: (f32, f32),
    pub reach: f32,
    /// The toggle key's name; empty without one.
    pub key: String,
    pub sensitivity: f32,
    pub selected: bool,
}

/// What is drawn over a window's content, logical units.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Look {
    pub size: (f32, f32),
    pub markers: Vec<Marker>,
    pub stick: Option<Stick>,
    pub anchor: Option<Anchor>,
    /// The editor is open: `Some(pressed)` with its button held.
    pub editing: Option<Option<Control>>,
}

/// How solid the overlay is: faint over a running game, solid in the editor. The alphas of
/// a disc, a ring and a label.
#[derive(Clone, Copy)]
struct Ink {
    disc: u32,
    ring: u32,
    text: u32,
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
    let ink = if editing {
        Ink {
            disc: 0xb8,
            ring: 0xe6,
            text: 0xff,
        }
    } else {
        Ink {
            disc: 0x47,
            ring: 0x73,
            text: 0xb3,
        }
    };
    if let Some(s) = &look.stick {
        stick(canvas, s, ink, editing);
    }
    if let Some(a) = &look.anchor {
        anchor(canvas, a, ink, editing);
    }
    for m in &look.markers {
        marker(canvas, m, ink);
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

/// A ring's color and width: the selected control's is blue and heavier.
fn ring(selected: bool, ink: Ink) -> (u32, f32) {
    if selected {
        (SELECTED, 2.5)
    } else {
        (with_alpha(LIGHT, ink.ring), 1.5)
    }
}

/// `text` centered on `at`, at most `width` wide and two lines.
fn label(canvas: &Canvas, text: &str, at: (f32, f32), width: f32, color: u32) {
    let p = styled(
        &[(text, Weight::SEMI_BOLD)],
        LABEL_SIZE,
        color,
        width,
        2,
        TextAlign::Center,
    );
    p.paint(canvas, (at.0 - width / 2.0, at.1 - p.height() / 2.0));
}

/// A disc with a ring and a label: a marker's and mouse-look's anchor.
fn disc(canvas: &Canvas, at: (f32, f32), text: &str, selected: bool, ink: Ink) {
    canvas.draw_circle(at, MARKER, &fill(with_alpha(DISC, ink.disc)));
    let (color, width) = ring(selected, ink);
    canvas.draw_circle(at, MARKER - width / 2.0, &stroke(color, width));
    label(
        canvas,
        text,
        at,
        2.0 * MARKER - 6.0,
        with_alpha(LIGHT, ink.text),
    );
}

/// A small round button on `at` with a glyph of strokes (each from, to; from the center).
fn badge(canvas: &Canvas, at: (f32, f32), radius: f32, color: u32, glyph: &[[f32; 4]]) {
    canvas.draw_circle(at, radius, &fill(color));
    let mut path = PathBuilder::new();
    for [x0, y0, x1, y1] in glyph {
        path.move_to((at.0 + x0, at.1 + y0))
            .line_to((at.0 + x1, at.1 + y1));
    }
    canvas.draw_path(&path.detach(), &stroke(LIGHT, 1.5));
}

fn remove_badge(canvas: &Canvas, at: (f32, f32)) {
    badge(
        canvas,
        (at.0 + REMOVE_AT.0, at.1 + REMOVE_AT.1),
        REMOVE,
        DANGER,
        &[[-3.5, -3.5, 3.5, 3.5], [3.5, -3.5, -3.5, 3.5]],
    );
}

fn marker(canvas: &Canvas, m: &Marker, ink: Ink) {
    let text = if m.label.is_empty() { "?" } else { &m.label };
    disc(canvas, m.at, text, m.selected, ink);
    if m.selected {
        remove_badge(canvas, m.at);
    }
}

fn stick(canvas: &Canvas, s: &Stick, ink: Ink, editing: bool) {
    canvas.draw_circle(s.at, s.radius, &fill(with_alpha(DISC, ink.disc / 2)));
    let (color, width) = ring(s.selected, ink);
    canvas.draw_circle(s.at, s.radius - width / 2.0, &stroke(color, width));
    // The keys around the center, apart enough to read on a small ring.
    let out = (s.radius * 0.62).max(MARKER);
    let places = [(0.0, -out), (-out, 0.0), (0.0, out), (out, 0.0)];
    for (i, (key, (dx, dy))) in s.keys.iter().zip(places).enumerate() {
        let next = s.next == Some(i);
        let text = match key.as_str() {
            "" if editing => "?",
            key => key,
        };
        let color = if next {
            SELECTED
        } else {
            with_alpha(LIGHT, ink.text)
        };
        label(canvas, text, (s.at.0 + dx, s.at.1 + dy), 44.0, color);
    }
    label(canvas, s.pad, s.at, 44.0, with_alpha(LIGHT, ink.text));
    if s.selected {
        remove_badge(canvas, s.at);
    }
}

fn anchor(canvas: &Canvas, a: &Anchor, ink: Ink, editing: bool) {
    let (color, width) = ring(a.selected, ink);
    let mut dashed = stroke(color, width);
    dashed.set_path_effect(PathEffect::dash(&[6.0, 6.0], 0.0));
    canvas.draw_circle(a.at, a.reach - width / 2.0, &dashed);
    let text = match a.key.as_str() {
        "" if editing => "Look ?".to_owned(),
        "" => "Look".to_owned(),
        key => format!("Look {key}"),
    };
    disc(canvas, a.at, &text, a.selected, ink);
    if !a.selected {
        return;
    }
    remove_badge(canvas, a.at);
    let y = a.at.1 + SPEED_AT.1;
    let button = with_alpha(DISC, 0xe6);
    badge(
        canvas,
        (a.at.0 - SPEED_AT.0, y),
        SPEED,
        button,
        &[[-4.0, 0.0, 4.0, 0.0]],
    );
    badge(
        canvas,
        (a.at.0 + SPEED_AT.0, y),
        SPEED,
        button,
        &[[-4.0, 0.0, 4.0, 0.0], [0.0, -4.0, 0.0, 4.0]],
    );
    let speed = format!("×{:.1}", a.sensitivity);
    label(
        canvas,
        &speed,
        (a.at.0, y),
        2.0 * (SPEED_AT.0 - SPEED),
        LIGHT,
    );
}

/// The editor's help line and buttons, along the top of a content area `width` wide.
fn chrome(canvas: &Canvas, width: f32, pressed: Option<Control>) {
    for (control, text, size) in [
        (Control::Done, "Done", 14.0),
        (Control::AddStick, "Joystick", LABEL_SIZE),
        (Control::AddLook, "Mouse look", LABEL_SIZE),
    ] {
        let [x, y, w, h] = button_rect(control, width);
        let color = if pressed == Some(control) {
            0xff_d4_d4_d4
        } else {
            LIGHT
        };
        canvas.draw_round_rect(Rect::from_xywh(x, y, w, h), 8.0, 8.0, &fill(color));
        let p = styled(
            &[(text, Weight::SEMI_BOLD)],
            size,
            DISC,
            w,
            1,
            TextAlign::Center,
        );
        p.paint(canvas, (x, y + ((h - p.height()) / 2.0).round()));
    }
    let help_w = button_rect(Control::AddStick, width)[0] - 2.0 * MARGIN - 20.0;
    if help_w < 80.0 {
        return;
    }
    let p = styled(
        &[(HELP, Weight::NORMAL)],
        LABEL_SIZE,
        LIGHT,
        help_w,
        6,
        TextAlign::Left,
    );
    let card = Rect::from_xywh(MARGIN, MARGIN, help_w + 20.0, p.height() + 14.0);
    canvas.draw_round_rect(card, 8.0, 8.0, &fill(with_alpha(DISC, 0xcc)));
    p.paint(canvas, (MARGIN + 10.0, MARGIN + 7.0));
}
