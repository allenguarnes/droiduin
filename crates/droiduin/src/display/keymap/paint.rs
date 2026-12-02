//! Drawing the key mapping overlay with Skia: the bound keys as round markers over the app's
//! content, the joystick as a ring with its keys around the center, mouse-look as an anchor
//! inside its dashed reach, a swipe as an arrow from its marker, the pinch as a ring with
//! its two keys either side, and a macro as a square marker on its first step (its steps
//! numbered along their path while it is selected or recorded); faint while the app runs
//! ("Show keys while playing"), and in the editor over a dimmed window with the selected
//! control's ring, remove badge and own buttons, a line of help and the buttons (`editor`
//! has the geometry). The main thread records a [`Look`] into a picture in the content's
//! px; the render thread draws it over each frame (`render`).
//!
//! The markers are dark discs with a light ring and label, which read on any game. Text
//! goes through the caption's shared font setup (`caption::paint`).

use skia_safe::{
    Canvas, Color, Paint, PaintCap, PaintStyle, PathBuilder, PathEffect, Picture, PictureRecorder,
    Rect, font_style::Weight, textlayout::TextAlign,
};

use super::{
    super::caption::paint::{fill, styled, with_alpha},
    editor::{
        Control, END, MARGIN, MARKER, REMOVE, REMOVE_AT, SPEED, SPEED_AT, UNPAD, UNPAD_AT, WHEEL,
        WHEEL_AT, button_rect,
    },
    pinch::NEAR,
};

const DISC: u32 = 0xff_17_17_17;
const LIGHT: u32 = 0xff_ff_ff_ff;
/// The selected control's ring (the Hub's blue-500).
const SELECTED: u32 = 0xff_3b_82_f6;
/// The remove badge (the title bar's Close red).
const DANGER: u32 = 0xff_ef_44_44;
const LABEL_SIZE: f32 = 12.0;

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

/// A swipe: its ends (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Swipe {
    pub from: (f32, f32),
    pub to: (f32, f32),
    /// The trigger's name; empty until one is bound.
    pub label: String,
    pub ms: u32,
    pub selected: bool,
}

/// The pinch: its center and radius (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Pinch {
    pub at: (f32, f32),
    pub radius: f32,
    /// The names of the keys that zoom in and out; empty without a key.
    pub keys: [String; 2],
    /// What the mouse wheel does, on its button.
    pub wheel: &'static str,
    pub selected: bool,
    /// The direction the next key binds, in the editor.
    pub next: Option<usize>,
}

/// A step of a macro with a finger: a tap's point, or a swipe's ends (logical).
#[derive(Debug, Clone, Copy, PartialEq)]
pub(super) enum Mark {
    Tap((f32, f32)),
    Swipe((f32, f32), (f32, f32)),
}

/// A macro: its steps, and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Macro {
    /// The trigger's name; empty until one is bound.
    pub label: String,
    pub steps: Vec<Mark>,
    /// Selected or being recorded: its steps show.
    pub open: bool,
}

/// The editor's own parts.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Chrome {
    /// The buttons along the right edge, and the one held down.
    pub buttons: &'static [(Control, &'static str)],
    pub pressed: Option<Control>,
    pub help: String,
}

/// What is drawn over a window's content, logical units.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Look {
    pub size: (f32, f32),
    pub markers: Vec<Marker>,
    pub stick: Option<Stick>,
    pub anchor: Option<Anchor>,
    pub swipes: Vec<Swipe>,
    pub pinch: Option<Pinch>,
    pub macros: Vec<Macro>,
    /// The editor is open.
    pub editing: Option<Chrome>,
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
    if let Some(p) = &look.pinch {
        pinch(canvas, p, ink, editing);
    }
    for s in &look.swipes {
        swipe(canvas, s, ink);
    }
    for m in &look.macros {
        macro_(canvas, m, ink);
    }
    for m in &look.markers {
        marker(canvas, m, ink);
    }
    if let Some(chrome) = &look.editing {
        self::chrome(canvas, w, chrome);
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

/// What a control without a trigger shows.
fn or_ask(text: &str) -> &str {
    if text.is_empty() { "?" } else { text }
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

/// A small disc with a ring: a swipe's far end, a macro's step.
fn dot(canvas: &Canvas, at: (f32, f32), selected: bool, ink: Ink) {
    canvas.draw_circle(at, END, &fill(with_alpha(DISC, ink.disc)));
    let (color, width) = ring(selected, ink);
    canvas.draw_circle(at, END - width / 2.0, &stroke(color, width));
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

/// The − and + under the selected control at `at`, with `value` between them.
fn less_more(canvas: &Canvas, at: (f32, f32), value: &str) {
    let y = at.1 + SPEED_AT.1;
    let button = with_alpha(DISC, 0xe6);
    badge(
        canvas,
        (at.0 - SPEED_AT.0, y),
        SPEED,
        button,
        &[[-4.0, 0.0, 4.0, 0.0]],
    );
    badge(
        canvas,
        (at.0 + SPEED_AT.0, y),
        SPEED,
        button,
        &[[-4.0, 0.0, 4.0, 0.0], [0.0, -4.0, 0.0, 4.0]],
    );
    label(canvas, value, (at.0, y), 2.0 * (SPEED_AT.0 - SPEED), LIGHT);
}

fn marker(canvas: &Canvas, m: &Marker, ink: Ink) {
    disc(canvas, m.at, or_ask(&m.label), m.selected, ink);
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
        if !s.pad.is_empty() {
            badge(
                canvas,
                (s.at.0 + UNPAD_AT.0, s.at.1 + UNPAD_AT.1),
                UNPAD,
                with_alpha(DISC, 0xe6),
                &[[-2.5, -2.5, 2.5, 2.5], [2.5, -2.5, -2.5, 2.5]],
            );
        }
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
    if a.selected {
        remove_badge(canvas, a.at);
        less_more(canvas, a.at, &format!("×{:.1}", a.sensitivity));
    }
}

/// A line from `from` to `to` with an arrowhead at `to`.
fn arrow(canvas: &Canvas, from: (f32, f32), to: (f32, f32), paint: &Paint) {
    let (dx, dy) = (to.0 - from.0, to.1 - from.1);
    let far = dx.hypot(dy);
    let mut path = PathBuilder::new();
    path.move_to(from).line_to(to);
    if far > 1.0 {
        let (ux, uy) = (dx / far, dy / far);
        // Two barbs, 7 long, 30° either side of the line.
        for (c, s) in [(0.866, 0.5), (0.866, -0.5)] {
            let barb = (-(ux * c - uy * s) * 7.0, -(uy * c + ux * s) * 7.0);
            path.move_to(to).line_to((to.0 + barb.0, to.1 + barb.1));
        }
    }
    canvas.draw_path(&path.detach(), paint);
}

fn swipe(canvas: &Canvas, s: &Swipe, ink: Ink) {
    let (color, width) = ring(s.selected, ink);
    arrow(canvas, s.from, s.to, &stroke(color, width + 1.0));
    dot(canvas, s.to, s.selected, ink);
    disc(canvas, s.from, or_ask(&s.label), s.selected, ink);
    if s.selected {
        remove_badge(canvas, s.from);
        less_more(canvas, s.from, &format!("{} ms", s.ms));
    }
}

fn pinch(canvas: &Canvas, p: &Pinch, ink: Ink, editing: bool) {
    let (color, width) = ring(p.selected, ink);
    canvas.draw_circle(p.at, p.radius - width / 2.0, &stroke(color, width));
    // Where the fingers start and end, either side.
    let faint = stroke(with_alpha(LIGHT, ink.ring / 2), 1.5);
    for side in [-1.0, 1.0] {
        let (near, far) = (p.radius * NEAR * side, (p.radius - 4.0) * side);
        arrow(
            canvas,
            (p.at.0 + near, p.at.1),
            (p.at.0 + far, p.at.1),
            &faint,
        );
    }
    disc(canvas, p.at, "Pinch", p.selected, ink);
    // The zoom-in key above the center, the zoom-out key under it.
    let out = MARKER + 12.0;
    for (i, (sign, dy)) in [("+", -out), ("−", out)].into_iter().enumerate() {
        let key = match p.keys[i].as_str() {
            "" if editing => "?",
            key => key,
        };
        if key.is_empty() {
            continue;
        }
        let color = if p.next == Some(i) {
            SELECTED
        } else {
            with_alpha(LIGHT, ink.text)
        };
        let text = format!("{sign} {key}");
        label(canvas, &text, (p.at.0, p.at.1 + dy), 80.0, color);
    }
    if p.selected {
        remove_badge(canvas, p.at);
        let (x, y) = (p.at.0 + WHEEL_AT.0, p.at.1 + WHEEL_AT.1);
        let rect = Rect::from_xywh(x - WHEEL.0 / 2.0, y - WHEEL.1 / 2.0, WHEEL.0, WHEEL.1);
        canvas.draw_round_rect(rect, 6.0, 6.0, &fill(with_alpha(DISC, 0xe6)));
        label(canvas, p.wheel, (x, y), WHEEL.0 - 8.0, LIGHT);
    }
}

fn macro_(canvas: &Canvas, m: &Macro, ink: Ink) {
    let start = |mark: &Mark| match *mark {
        Mark::Tap(at) | Mark::Swipe(at, _) => at,
    };
    let Some(first) = m.steps.first().map(start) else {
        return;
    };
    let (color, width) = ring(m.open, ink);
    if m.open {
        // The finger's path: each swipe an arrow, a faint dashed line from each step to
        // the next, and the steps' numbers.
        let mut hop = stroke(with_alpha(LIGHT, ink.ring / 2), 1.0);
        hop.set_path_effect(PathEffect::dash(&[3.0, 5.0], 0.0));
        let mut last = first;
        for (i, mark) in m.steps.iter().enumerate() {
            let from = start(mark);
            if i > 0 && from != last {
                canvas.draw_line(last, from, &hop);
            }
            last = from;
            if let Mark::Swipe(_, to) = *mark {
                arrow(canvas, from, to, &stroke(color, width));
                last = to;
            }
            if i > 0 {
                dot(canvas, from, false, ink);
                let n = (i + 1).to_string();
                label(canvas, &n, from, 2.0 * END, with_alpha(LIGHT, ink.text));
            }
        }
    }
    // A square, to tell it from a key that taps.
    let side = 2.0 * MARKER;
    let rect = Rect::from_xywh(first.0 - MARKER, first.1 - MARKER, side, side);
    canvas.draw_round_rect(rect, 7.0, 7.0, &fill(with_alpha(DISC, ink.disc)));
    let inset = width / 2.0;
    canvas.draw_round_rect(
        rect.with_inset((inset, inset)),
        7.0 - inset,
        7.0 - inset,
        &stroke(color, width),
    );
    label(
        canvas,
        or_ask(&m.label),
        first,
        side - 6.0,
        with_alpha(LIGHT, ink.text),
    );
    if m.open {
        remove_badge(canvas, first);
    }
}

/// The editor's help line and buttons, along the top of a content area `width` wide.
fn chrome(canvas: &Canvas, width: f32, chrome: &Chrome) {
    for (i, (control, text)) in chrome.buttons.iter().enumerate() {
        let [x, y, w, h] = button_rect(*control, width);
        let color = if chrome.pressed == Some(*control) {
            0xff_d4_d4_d4
        } else {
            LIGHT
        };
        canvas.draw_round_rect(Rect::from_xywh(x, y, w, h), 8.0, 8.0, &fill(color));
        // The first one (Done, Stop) is the larger.
        let size = if i == 0 { 14.0 } else { LABEL_SIZE };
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
        &[(&chrome.help, Weight::NORMAL)],
        LABEL_SIZE,
        LIGHT,
        help_w,
        8,
        TextAlign::Left,
    );
    let card = Rect::from_xywh(MARGIN, MARGIN, help_w + 20.0, p.height() + 14.0);
    canvas.draw_round_rect(card, 8.0, 8.0, &fill(with_alpha(DISC, 0xcc)));
    p.paint(canvas, (MARGIN + 10.0, MARGIN + 7.0));
}
