//! Drawing the key mapping overlay with Skia: the bound keys as round chips over the app's
//! content, a joystick as a ring around its cap with its keys as tags around it,
//! the look as a chip in a crosshair inside its dashed reach, a swipe as an arrow from its
//! chip to a hollow end, the pinch as a ring with its two fingers' paths and its keys as
//! tags above and under it, and a macro as a rounded square on its first step (its steps
//! numbered along their path while it is selected or recorded). They are faint while the
//! app runs ("Show keys while playing"); in the editor they are solid over a dimmed
//! window, the selected one outlined in Droiduin's orange with a glow, handles on its ring
//! where it resizes, its remove badge and its own buttons (a joystick's and the look's row
//! of options: the controller stick that drives it and its inverted axes, lit while they
//! are on), under the editor's toolbar and help (`editor::chrome`; `editor::geometry` has
//! the numbers). The main thread records a [`Look`] into a picture in the content's px; the
//! render thread draws it over each frame (`render`).
//!
//! Everything over the game is a translucent dark fill with a light outline and label
//! inside a thin dark edge, which reads on any game, light or dark. Text goes through the
//! caption's shared font setup (`caption::paint`).
//!
//! The orange says two things, told apart by outline and fill. An orange outline is the
//! editor's: the selected control, the direction the next key binds. An orange fill with
//! ink text is the user's input as it happens (`editor::live`): the chip or tag of a held
//! key, a joystick's knob where it is pushed, the dot where the look is turned.

use skia_safe::{
    Canvas, Color, Paint, PaintCap, PaintStyle, PathBuilder, PathEffect, Picture, PictureRecorder,
    Rect,
    font_style::Weight,
    textlayout::{Paragraph, TextAlign},
};

use super::{
    super::caption::paint::{BRAND, DANGER, INK, fill, styled, with_alpha},
    editor::{
        self, END, LOOK_OPTIONS_AT, MARKER, REMOVE, REMOVE_AT, SPEED, SPEED_AT, WHEEL, WHEEL_AT,
        option_cells, options_rect, stick_parts,
    },
    pinch::NEAR,
};

const DISC: u32 = 0xff_17_17_17;
const LIGHT: u32 = 0xff_ff_ff_ff;
/// A key's name in a chip: the largest of these that fits on one line.
const LABEL_SIZES: [f32; 3] = [14.0, 12.0, 10.0];
/// A key's name in a tag, and a control's own buttons.
const TAG_SIZE: f32 = 11.5;
/// What a control says of itself: a controller stick's name, a step's number.
const SMALL_SIZE: f32 = 10.0;
/// The radius of the dot that shows where the look is turned.
const TURN: f32 = 6.0;

/// One marker: its center in the content (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Marker {
    pub at: (f32, f32),
    /// The key's name; empty until a key is bound.
    pub label: String,
    pub selected: bool,
    /// Its key is held.
    pub lit: bool,
}

/// A joystick: its center and radius (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Stick {
    pub at: (f32, f32),
    pub radius: f32,
    /// The keys' names for up, left, down and right; empty without a key.
    pub keys: [String; 4],
    /// The controller stick that drives it; empty: none.
    pub pad: &'static str,
    /// Whether that stick's x and y axes are inverted.
    pub invert: (bool, bool),
    pub selected: bool,
    /// The direction the next key binds, in the editor.
    pub next: Option<usize>,
    /// The directions whose keys are held.
    pub held: [bool; 4],
    /// Where it is pushed now, in radii from its center.
    pub push: Option<(f32, f32)>,
}

/// The look: its anchor and reach (logical), and what it shows.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Anchor {
    pub at: (f32, f32),
    pub reach: f32,
    /// The toggle key's name; empty without one.
    pub key: String,
    pub sensitivity: f32,
    /// The controller stick that turns it; empty: none.
    pub pad: &'static str,
    /// Whether its x and y directions are inverted.
    pub invert: (bool, bool),
    pub selected: bool,
    /// Its toggle key is held.
    pub lit: bool,
    /// Mouse look is on over the editor.
    pub looking: bool,
    /// Where it is turned now, inside a unit circle.
    pub turn: Option<(f32, f32)>,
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
    /// Its trigger is held.
    pub lit: bool,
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
    /// The directions (in, out) whose keys are held.
    pub held: [bool; 2],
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
    /// Selected: its remove badge shows.
    pub removable: bool,
    /// Its trigger is held.
    pub lit: bool,
}

/// What is drawn over a window's content, logical units.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Look {
    pub size: (f32, f32),
    pub markers: Vec<Marker>,
    pub sticks: Vec<Stick>,
    pub anchor: Option<Anchor>,
    pub swipes: Vec<Swipe>,
    pub pinch: Option<Pinch>,
    pub macros: Vec<Macro>,
    /// The editor is open: its toolbar and help.
    pub editing: Option<editor::Chrome>,
}

/// How solid the overlay is: faint over a running game, solid in the editor. The alphas of
/// a chip's fill, of its outline, of its text, and of the dark edge around light lines.
#[derive(Clone, Copy)]
struct Ink {
    fill: u32,
    line: u32,
    text: u32,
    halo: u32,
}

const EDITING: Ink = Ink {
    fill: 0xd9,
    line: 0xf2,
    text: 0xff,
    halo: 0x59,
};
const PLAYING: Ink = Ink {
    fill: 0x59,
    line: 0x8c,
    text: 0xd9,
    halo: 0x2e,
};

/// `look` recorded at `scale` (px per logical unit).
pub(super) fn picture(look: &Look, scale: f32) -> Option<Picture> {
    let (w, h) = look.size;
    let mut rec = PictureRecorder::new();
    let canvas = rec.begin_recording(Rect::from_wh(w * scale, h * scale), false);
    canvas.scale((scale, scale));
    let editing = look.editing.is_some();
    if editing {
        canvas.draw_rect(Rect::from_wh(w, h), &fill(0x73_00_00_00));
    }
    let ink = if editing { EDITING } else { PLAYING };
    for s in &look.sticks {
        stick(canvas, s, ink, editing, look.size);
    }
    if let Some(a) = &look.anchor {
        anchor(canvas, a, ink, editing, look.size);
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
        editor::draw_chrome(canvas, w, chrome, scale);
    }
    rec.finish_recording_as_picture(None)
}

pub(super) fn stroke(color: u32, width: f32) -> Paint {
    let mut p = Paint::default();
    p.set_anti_alias(true);
    p.set_style(PaintStyle::Stroke);
    p.set_stroke_width(width);
    p.set_stroke_cap(PaintCap::Round);
    p.set_color(Color::new(color));
    p
}

fn light(alpha: u32) -> u32 {
    with_alpha(LIGHT, alpha)
}

fn dark(alpha: u32) -> u32 {
    with_alpha(0xff_00_00_00, alpha)
}

/// `text` on one line in `size`, centered on `at`.
fn text(canvas: &Canvas, text: &str, at: (f32, f32), size: f32, color: u32) {
    let p = one_line(text, size, color);
    p.paint(
        canvas,
        (
            at.0 - p.max_intrinsic_width() / 2.0,
            at.1 - p.height() / 2.0,
        ),
    );
}

fn one_line(text: &str, size: f32, color: u32) -> Paragraph {
    styled(
        &[(text, Weight::SEMI_BOLD)],
        size,
        color,
        f32::MAX,
        1,
        TextAlign::Left,
    )
}

/// A key's name centered on `at` in a chip with `room` across: on one line in the largest
/// of the label sizes that fits, else on two lines in the smallest.
fn key_name(canvas: &Canvas, name: &str, at: (f32, f32), room: f32, color: u32) {
    key_name_from(canvas, name, at, room, color, LABEL_SIZES[0]);
}

/// As [`key_name`], in no larger a size than `largest`.
fn key_name_from(canvas: &Canvas, name: &str, at: (f32, f32), room: f32, color: u32, largest: f32) {
    for size in LABEL_SIZES.into_iter().filter(|s| *s <= largest) {
        let p = one_line(name, size, color);
        let w = p.max_intrinsic_width();
        if w <= room {
            p.paint(canvas, (at.0 - w / 2.0, at.1 - p.height() / 2.0));
            return;
        }
    }
    let small = LABEL_SIZES[LABEL_SIZES.len() - 1];
    let p = styled(
        &[(name, Weight::SEMI_BOLD)],
        small,
        color,
        room,
        2,
        TextAlign::Center,
    );
    p.paint(canvas, (at.0 - room / 2.0, at.1 - p.height() / 2.0));
}

/// What a control without a trigger shows.
fn or_ask(text: &str) -> &str {
    if text.is_empty() { "?" } else { text }
}

/// A circle's outline that reads on any game: light (orange and heavier when `selected`,
/// with a glow) inside a thin dark edge.
fn ring(canvas: &Canvas, at: (f32, f32), radius: f32, selected: bool, ink: Ink) {
    canvas.draw_circle(at, radius + 0.5, &stroke(dark(ink.halo), 1.0));
    if selected {
        canvas.draw_circle(at, radius + 2.0, &stroke(with_alpha(BRAND, 0x52), 4.0));
        canvas.draw_circle(at, radius - 1.0, &stroke(BRAND, 2.0));
    } else {
        canvas.draw_circle(at, radius - 0.75, &stroke(light(ink.line), 1.5));
    }
}

/// The four handles on the selected control's ring, which sets its radius: between the
/// directions its keys are in.
fn handles(canvas: &Canvas, at: (f32, f32), radius: f32) {
    let d = radius * std::f32::consts::FRAC_1_SQRT_2;
    for (sx, sy) in [(-1.0, -1.0), (1.0, -1.0), (1.0, 1.0), (-1.0, 1.0)] {
        let c = (at.0 + sx * d, at.1 + sy * d);
        canvas.draw_circle(c, 5.0, &fill(LIGHT));
        canvas.draw_circle(c, 4.25, &stroke(BRAND, 1.5));
    }
}

/// How a chip or a tag shows what is done with it.
#[derive(Clone, Copy, PartialEq)]
enum Shown {
    Plain,
    /// The editor's: selected, or the one the next key binds. An orange outline.
    Picked,
    /// Its key is held. An orange fill.
    Lit,
}

impl Shown {
    /// `lit` before `picked`: what the user does shows over what the editor waits for.
    fn of(picked: bool, lit: bool) -> Shown {
        match (lit, picked) {
            (true, _) => Shown::Lit,
            (false, true) => Shown::Picked,
            (false, false) => Shown::Plain,
        }
    }
}

/// The glow around something lit: its input is live.
fn glow(canvas: &Canvas, at: (f32, f32), radius: f32) {
    canvas.draw_circle(at, radius + 3.0, &stroke(with_alpha(BRAND, 0x59), 5.0));
}

/// A chip: a translucent dark disc with an outline, of a marker's size; lit, an orange
/// disc in a glow.
fn chip(canvas: &Canvas, at: (f32, f32), radius: f32, shown: Shown, ink: Ink) {
    if shown == Shown::Lit {
        glow(canvas, at, radius);
        canvas.draw_circle(at, radius, &fill(BRAND));
        canvas.draw_circle(at, radius + 0.5, &stroke(dark(ink.halo), 1.0));
        return;
    }
    canvas.draw_circle(at, radius, &fill(with_alpha(DISC, ink.fill)));
    ring(canvas, at, radius, shown == Shown::Picked, ink);
}

/// The color of text on a chip or a tag shown so.
fn text_on(shown: Shown, ink: Ink) -> u32 {
    match shown {
        Shown::Plain => light(ink.text),
        Shown::Picked => BRAND,
        Shown::Lit => INK,
    }
}

/// A chip with a key's name: a marker, a swipe's start.
fn key_chip(canvas: &Canvas, at: (f32, f32), name: &str, shown: Shown, ink: Ink) {
    chip(canvas, at, MARKER, shown, ink);
    let color = if shown == Shown::Lit {
        INK
    } else {
        light(ink.text)
    };
    key_name(canvas, name, at, 2.0 * MARKER - 9.0, color);
}

/// A small tag with a key's name, centered on `at`: one of a control's several keys.
/// Outlined in orange when it is the one the next key binds, filled while its key is held.
fn tag(canvas: &Canvas, name: &str, at: (f32, f32), shown: Shown, ink: Ink) {
    let p = one_line(name, TAG_SIZE, text_on(shown, ink));
    let (w, h) = ((p.max_intrinsic_width() + 12.0).max(22.0), 20.0);
    let rect = Rect::from_xywh(at.0 - w / 2.0, at.1 - h / 2.0, w, h);
    let edge = rect.with_inset((0.5, 0.5));
    match shown {
        Shown::Plain => {
            canvas.draw_round_rect(rect, 6.0, 6.0, &fill(with_alpha(DISC, ink.fill)));
            canvas.draw_round_rect(edge, 5.5, 5.5, &stroke(light(ink.line / 3), 1.0));
        }
        Shown::Picked => {
            canvas.draw_round_rect(rect, 6.0, 6.0, &fill(with_alpha(DISC, 0xf2)));
            canvas.draw_round_rect(edge, 5.5, 5.5, &stroke(BRAND, 1.5));
        }
        Shown::Lit => {
            // A dark edge: it may lie on the joystick's knob, which is orange too.
            let around = rect.with_outset((1.0, 1.0));
            canvas.draw_round_rect(around, 7.0, 7.0, &fill(dark(0xb3)));
            canvas.draw_round_rect(rect, 6.0, 6.0, &fill(BRAND));
        }
    }
    p.paint(
        canvas,
        (
            at.0 - p.max_intrinsic_width() / 2.0,
            at.1 - p.height() / 2.0,
        ),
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

/// The selected control's remove badge: the Close red, edged in white.
fn remove_badge(canvas: &Canvas, at: (f32, f32)) {
    let at = (at.0 + REMOVE_AT.0, at.1 + REMOVE_AT.1);
    canvas.draw_circle(at, REMOVE + 1.5, &fill(LIGHT));
    badge(
        canvas,
        at,
        REMOVE,
        DANGER,
        &[[-3.0, -3.0, 3.0, 3.0], [3.0, -3.0, -3.0, 3.0]],
    );
}

/// A panel under the selected control for its own buttons: dark, with a faint edge.
fn tray(canvas: &Canvas, rect: Rect) {
    let r = rect.height() / 2.0;
    canvas.draw_round_rect(rect, r, r, &fill(with_alpha(DISC, 0xf2)));
    let edge = rect.with_inset((0.5, 0.5));
    canvas.draw_round_rect(edge, r - 0.5, r - 0.5, &stroke(light(0x4d), 1.0));
}

/// The − and + under the selected control at `at`, with `value` between them.
fn less_more(canvas: &Canvas, at: (f32, f32), value: &str) {
    let y = at.1 + SPEED_AT.1;
    let reach = SPEED_AT.0 + SPEED + 2.0;
    tray(
        canvas,
        Rect::from_ltrb(at.0 - reach, y - SPEED - 2.0, at.0 + reach, y + SPEED + 2.0),
    );
    let button = light(0x29);
    badge(
        canvas,
        (at.0 - SPEED_AT.0, y),
        SPEED,
        button,
        &[[-3.5, 0.0, 3.5, 0.0]],
    );
    badge(
        canvas,
        (at.0 + SPEED_AT.0, y),
        SPEED,
        button,
        &[[-3.5, 0.0, 3.5, 0.0], [0.0, -3.5, 0.0, 3.5]],
    );
    text(canvas, value, (at.0, y), TAG_SIZE, LIGHT);
}

/// The row of options under the selected joystick or look, in `row`: the controller stick
/// that drives it (`pad`; empty: none) and its two inverted axes, each lit while it is on.
fn options(canvas: &Canvas, row: [f32; 4], pad: &str, invert: (bool, bool)) {
    let [x, y, w, h] = row;
    tray(canvas, Rect::from_xywh(x, y, w, h));
    let cells = [
        (
            if pad.is_empty() { "No stick" } else { pad },
            !pad.is_empty(),
        ),
        ("Invert X", invert.0),
        ("Invert Y", invert.1),
    ];
    for ((label, on), [cx, cy, cw, ch]) in cells.into_iter().zip(option_cells(row)) {
        let (color, ink) = if on {
            (BRAND, INK)
        } else {
            (light(0x29), LIGHT)
        };
        let cell = Rect::from_xywh(cx, cy, cw, ch);
        canvas.draw_round_rect(cell, ch / 2.0, ch / 2.0, &fill(color));
        text(
            canvas,
            label,
            (cx + cw / 2.0, cy + ch / 2.0),
            SMALL_SIZE,
            ink,
        );
    }
}

fn marker(canvas: &Canvas, m: &Marker, ink: Ink) {
    let shown = Shown::of(m.selected, m.lit);
    key_chip(canvas, m.at, or_ask(&m.label), shown, ink);
    if m.selected {
        remove_badge(canvas, m.at);
    }
}

fn stick(canvas: &Canvas, s: &Stick, ink: Ink, editing: bool, size: (f32, f32)) {
    canvas.draw_circle(s.at, s.radius, &fill(with_alpha(DISC, ink.fill / 2)));
    ring(canvas, s.at, s.radius, s.selected, ink);
    // The stick's cap, with the controller stick that drives it: at rest on the center,
    // and pushed, an orange knob as far toward the ring as the push is strong (the
    // finger goes to the ring; the knob stays inside it).
    let (cap, out, below) = stick_parts(s.radius);
    match s.push {
        Some((x, y)) => {
            canvas.draw_circle(s.at, cap - 0.5, &stroke(light(ink.line / 3), 1.0));
            let travel = s.radius - cap - 2.0;
            let knob = (s.at.0 + x * travel, s.at.1 + y * travel);
            canvas.draw_line(s.at, knob, &stroke(with_alpha(BRAND, 0x80), 3.0));
            glow(canvas, knob, cap);
            canvas.draw_circle(knob, cap, &fill(BRAND));
            canvas.draw_circle(knob, cap + 0.5, &stroke(dark(ink.halo), 1.0));
            if !s.pad.is_empty() {
                text(canvas, s.pad, knob, SMALL_SIZE, INK);
            }
        }
        None => {
            canvas.draw_circle(s.at, cap, &fill(light(ink.line / 6)));
            canvas.draw_circle(s.at, cap - 0.5, &stroke(light(ink.line / 2), 1.0));
            if !s.pad.is_empty() {
                text(canvas, s.pad, s.at, SMALL_SIZE, light(ink.text));
            }
        }
    }
    // The keys around it.
    let places = [(0.0, -out), (-out, 0.0), (0.0, out), (out, 0.0)];
    for (i, (key, (dx, dy))) in s.keys.iter().zip(places).enumerate() {
        let name = match key.as_str() {
            "" if editing => "?",
            "" => continue,
            key => key,
        };
        let shown = Shown::of(s.next == Some(i), s.held[i]);
        tag(canvas, name, (s.at.0 + dx, s.at.1 + dy), shown, ink);
    }
    if s.selected {
        handles(canvas, s.at, s.radius);
        remove_badge(canvas, s.at);
        options(canvas, options_rect(s.at, below, size), s.pad, s.invert);
    }
}

fn anchor(canvas: &Canvas, a: &Anchor, ink: Ink, editing: bool, size: (f32, f32)) {
    // The reach: dashed, as nothing is there to touch. Orange while it is selected, and
    // while mouse look is tried out.
    let color = if a.selected || a.looking {
        BRAND
    } else {
        light(ink.line)
    };
    let dashes = PathEffect::dash(&[6.0, 6.0], 0.0);
    let mut edge = stroke(dark(ink.halo), 3.5);
    edge.set_path_effect(dashes.clone());
    canvas.draw_circle(a.at, a.reach - 1.0, &edge);
    let mut dashed = stroke(color, if a.selected { 2.0 } else { 1.5 });
    dashed.set_path_effect(dashes);
    canvas.draw_circle(a.at, a.reach - 1.0, &dashed);
    // The anchor: a chip in a crosshair, with the key that toggles it.
    let mut ticks = PathBuilder::new();
    for (dx, dy) in [(0.0, -1.0), (1.0, 0.0), (0.0, 1.0), (-1.0, 0.0)] {
        ticks
            .move_to((a.at.0 + dx * (MARKER + 3.0), a.at.1 + dy * (MARKER + 3.0)))
            .line_to((a.at.0 + dx * (MARKER + 9.0), a.at.1 + dy * (MARKER + 9.0)));
    }
    let ticks = ticks.detach();
    canvas.draw_path(&ticks, &stroke(dark(ink.halo), 4.0));
    canvas.draw_path(&ticks, &stroke(color, 2.0));
    let shown = Shown::of(a.selected, a.lit);
    chip(canvas, a.at, MARKER, shown, ink);
    let room = 2.0 * MARKER - 9.0;
    let (label, faint) = if a.lit {
        (INK, INK)
    } else {
        (light(ink.text), light(ink.text * 3 / 4))
    };
    // Its toggle key; without one, the controller stick that turns it.
    let by = if a.key.is_empty() { a.pad } else { &a.key };
    match by {
        "" if !editing => text(canvas, "Look", a.at, SMALL_SIZE, label),
        by => {
            let caption = (a.at.0, a.at.1 - 9.0);
            text(canvas, "LOOK", caption, 8.0, faint);
            let size = if a.key.is_empty() { SMALL_SIZE } else { 14.0 };
            let name = (a.at.0, a.at.1 + 5.0);
            key_name_from(canvas, or_ask(by), name, room, label, size);
        }
    }
    // Where it is turned: a dot from the chip's edge toward the reach, as far as the push
    // is strong.
    if let Some((x, y)) = a.turn {
        let strength = x.hypot(y);
        if strength > 0.0 {
            let (ux, uy) = (x / strength, y / strength);
            let near = MARKER + 9.0;
            let far = near + strength.min(1.0) * (a.reach - near - TURN).max(0.0);
            let from = (a.at.0 + ux * MARKER, a.at.1 + uy * MARKER);
            let dot = (a.at.0 + ux * far, a.at.1 + uy * far);
            canvas.draw_line(from, dot, &stroke(with_alpha(BRAND, 0x80), 3.0));
            glow(canvas, dot, TURN);
            canvas.draw_circle(dot, TURN, &fill(BRAND));
            canvas.draw_circle(dot, TURN + 0.5, &stroke(dark(ink.halo), 1.0));
        }
    }
    if a.selected {
        handles(canvas, a.at, a.reach);
        remove_badge(canvas, a.at);
        less_more(canvas, a.at, &format!("×{:.1}", a.sensitivity));
        let row = options_rect(a.at, LOOK_OPTIONS_AT, size);
        options(canvas, row, a.pad, a.invert);
    } else if editing && !a.key.is_empty() && !a.pad.is_empty() {
        // The stick that turns it too, under the chip with its key.
        let under = (a.at.0, a.at.1 + MARKER + 14.0);
        tag(canvas, a.pad, under, Shown::Plain, ink);
    }
}

/// A line from `from` to `to` with an arrowhead at `to`, its barbs `barb` long.
pub(super) fn arrow(canvas: &Canvas, from: (f32, f32), to: (f32, f32), barb: f32, paint: &Paint) {
    let (dx, dy) = (to.0 - from.0, to.1 - from.1);
    let far = dx.hypot(dy);
    let mut path = PathBuilder::new();
    path.move_to(from).line_to(to);
    if far > 1.0 {
        let (ux, uy) = (dx / far, dy / far);
        // Two barbs, 30° either side of the line.
        for (c, s) in [(0.866, 0.5), (0.866, -0.5)] {
            let (bx, by) = (-(ux * c - uy * s) * barb, -(uy * c + ux * s) * barb);
            path.move_to(to).line_to((to.0 + bx, to.1 + by));
        }
    }
    canvas.draw_path(&path.detach(), paint);
}

/// A finger's path from `from` to `to`: a light arrow (orange when `selected`, or while
/// its trigger is held) on a dark edge.
fn path(canvas: &Canvas, from: (f32, f32), to: (f32, f32), selected: bool, ink: Ink) {
    let color = if selected { BRAND } else { light(ink.line) };
    arrow(canvas, from, to, 7.0, &stroke(dark(ink.halo), 5.0));
    arrow(canvas, from, to, 7.0, &stroke(color, 2.5));
}

fn swipe(canvas: &Canvas, s: &Swipe, ink: Ink) {
    // The arrow stops at the far end's handle, which is hollow: where the finger lifts.
    let (dx, dy) = (s.to.0 - s.from.0, s.to.1 - s.from.1);
    let far = dx.hypot(dy);
    if far > END + 2.0 {
        let short = (far - END - 1.0) / far;
        let tip = (s.from.0 + dx * short, s.from.1 + dy * short);
        path(canvas, s.from, tip, s.selected || s.lit, ink);
    }
    canvas.draw_circle(s.to, END, &fill(with_alpha(DISC, ink.fill / 2)));
    ring(canvas, s.to, END, s.selected || s.lit, ink);
    let shown = Shown::of(s.selected, s.lit);
    key_chip(canvas, s.from, or_ask(&s.label), shown, ink);
    if s.selected {
        remove_badge(canvas, s.from);
        less_more(canvas, s.from, &format!("{} ms", s.ms));
    }
}

fn pinch(canvas: &Canvas, p: &Pinch, ink: Ink, editing: bool) {
    ring(canvas, p.at, p.radius, p.selected, ink);
    // Where the two fingers start and how far they part, either side.
    let live = p.held.contains(&true);
    for side in [-1.0, 1.0] {
        let (near, far) = (p.radius * NEAR * side, (p.radius - 6.0) * side);
        let start = (p.at.0 + near, p.at.1);
        path(canvas, start, (p.at.0 + far, p.at.1), live, ink);
        let color = if live { BRAND } else { light(ink.line) };
        canvas.draw_circle(start, 4.0, &fill(color));
    }
    chip(canvas, p.at, MARKER, Shown::of(p.selected, false), ink);
    // Two fingers apart, as the toolbar's icon.
    let glyph = stroke(light(ink.text), 2.0);
    for d in [-1.0, 1.0] {
        let from = (p.at.0 + 2.5 * d, p.at.1 - 2.5 * d);
        arrow(
            canvas,
            from,
            (p.at.0 + 10.0 * d, p.at.1 - 10.0 * d),
            5.5,
            &glyph,
        );
    }
    // The zoom-in key above the center, the zoom-out key under it.
    let out = MARKER + 15.0;
    for (i, (sign, dy)) in [("+", -out), ("−", out)].into_iter().enumerate() {
        let key = match p.keys[i].as_str() {
            "" if editing => "?",
            "" => continue,
            key => key,
        };
        let name = format!("{sign} {key}");
        let shown = Shown::of(p.next == Some(i), p.held[i]);
        tag(canvas, &name, (p.at.0, p.at.1 + dy), shown, ink);
    }
    if p.selected {
        handles(canvas, p.at, p.radius);
        remove_badge(canvas, p.at);
        let (x, y) = (p.at.0 + WHEEL_AT.0, p.at.1 + WHEEL_AT.1);
        tray(
            canvas,
            Rect::from_xywh(x - WHEEL.0 / 2.0, y - WHEEL.1 / 2.0, WHEEL.0, WHEEL.1),
        );
        text(canvas, p.wheel, (x, y), TAG_SIZE, LIGHT);
    }
}

fn macro_(canvas: &Canvas, m: &Macro, ink: Ink) {
    let start = |mark: &Mark| match *mark {
        Mark::Tap(at) | Mark::Swipe(at, _) => at,
    };
    let Some(first) = m.steps.first().map(start) else {
        return;
    };
    if m.open {
        // The finger's path: each swipe an arrow, a faint dashed line from each step to
        // the next, and the steps' numbers.
        let mut hop = stroke(light(ink.line * 2 / 3), 1.5);
        hop.set_path_effect(PathEffect::dash(&[2.0, 5.0], 0.0));
        let mut last = first;
        for (i, mark) in m.steps.iter().enumerate() {
            let from = start(mark);
            if i > 0 && from != last {
                canvas.draw_line(last, from, &hop);
            }
            last = from;
            if let Mark::Swipe(_, to) = *mark {
                path(canvas, from, to, true, ink);
                last = to;
            }
            if i > 0 {
                chip(canvas, from, END, Shown::Plain, ink);
                let n = (i + 1).to_string();
                text(canvas, &n, from, SMALL_SIZE, light(ink.text));
            }
        }
    }
    // A rounded square, to tell it from a key that taps.
    let rect = Rect::from_xywh(
        first.0 - MARKER,
        first.1 - MARKER,
        2.0 * MARKER,
        2.0 * MARKER,
    );
    let corner = 10.0;
    let rounded = |grow: f32, paint: &Paint| {
        canvas.draw_round_rect(
            rect.with_outset((grow, grow)),
            corner + grow,
            corner + grow,
            paint,
        );
    };
    if m.lit {
        rounded(3.0, &stroke(with_alpha(BRAND, 0x59), 5.0));
        rounded(0.0, &fill(BRAND));
        rounded(0.5, &stroke(dark(ink.halo), 1.0));
    } else {
        rounded(0.0, &fill(with_alpha(DISC, ink.fill)));
        rounded(0.5, &stroke(dark(ink.halo), 1.0));
        if m.open {
            rounded(2.0, &stroke(with_alpha(BRAND, 0x52), 4.0));
            rounded(-1.0, &stroke(BRAND, 2.0));
        } else {
            rounded(-0.75, &stroke(light(ink.line), 1.5));
        }
    }
    let color = if m.lit { INK } else { light(ink.text) };
    key_name(canvas, or_ask(&m.label), first, 2.0 * MARKER - 8.0, color);
    if m.removable {
        remove_badge(canvas, first);
    }
}
