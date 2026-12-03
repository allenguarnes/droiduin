//! The editor's own chrome over the window's content: its toolbar (`geometry` says where)
//! and, under it, a line of help for what the user is doing now. What they show comes from
//! the editor's state ([`Editor::chrome`]); `draw` paints it in the title bar's look
//! (`caption::paint`): a floating panel in the popover color, icons as strokes, hover and
//! pressed states as a translucent overlay of the text color, Droiduin's orange for the
//! tool in use and for Done. The help also names an input nothing is bound to, and says
//! how mouse look tried out over the editor ends (`live`).

use settings::keymap::Macro;
use skia_safe::{Canvas, PathBuilder, Rect, font_style::Weight, textlayout::TextAlign};

use super::{
    Control, Editor, Item,
    geometry::{MARGIN, Sizes, button_rect, divider, status_rect, toolbar_rect},
};
use crate::display::{
    caption::paint::{BRAND, DANGER, INK, Theme, brand_on, fill, panel, styled, with_alpha},
    keymap::paint::{arrow, stroke},
};

/// How a toolbar button looks.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::display::keymap) enum Shade {
    Idle,
    Hover,
    Pressed,
    /// The tool in use: its control is selected, or about to be drawn.
    Active,
    /// Nothing for it to do.
    Disabled,
}

/// What the editor shows of itself.
#[derive(Debug, Clone, PartialEq)]
pub(in crate::display::keymap) struct Chrome {
    pub theme: Theme,
    /// The toolbar's buttons, left to right.
    buttons: Vec<(Control, &'static str, Shade)>,
    /// A recording's progress: its steps and time so far.
    recording: Option<(usize, u32)>,
    /// The line of help, and a second line of detail (empty: none).
    help: String,
    detail: &'static str,
    /// The name the help starts with, set off from it: an input nothing is bound to.
    named: Option<String>,
}

impl Editor {
    /// The editor's toolbar and help as they are now, in `theme`.
    pub(in crate::display::keymap) fn chrome(&self, theme: Theme) -> Chrome {
        let recording = self.recording.as_ref().map(|(i, _)| &self.macros[*i]);
        let active = match self.selected {
            _ if self.arming => Some(Control::AddSwipe),
            Some(Item::Stick(_)) => Some(Control::AddStick),
            Some(Item::Look) => Some(Control::AddLook),
            Some(Item::Swipe(_)) => Some(Control::AddSwipe),
            Some(Item::Pinch) => Some(Control::AddPinch),
            Some(Item::Macro(_)) => Some(Control::AddMacro),
            Some(Item::Tap(_)) | None => None,
        };
        let shade = |control: Control| {
            if control == Control::Undo && recording.is_some_and(|m| m.steps.is_empty()) {
                Shade::Disabled
            } else if self.pressed == Some(control) {
                Shade::Pressed
            } else if active == Some(control) {
                Shade::Active
            } else if control == Control::AddStick && self.sticks_full() {
                Shade::Disabled
            } else if self.hover == Some(control) && self.pressed.is_none() {
                Shade::Hover
            } else {
                Shade::Idle
            }
        };
        let (help, detail, named) = self.said();
        Chrome {
            theme,
            buttons: self
                .buttons()
                .iter()
                .map(|(c, label)| (*c, *label, shade(*c)))
                .collect(),
            recording: recording.map(|m| (m.steps.len(), m.ms())),
            help,
            detail,
            named,
        }
    }

    /// What the help says now: its line, its detail, and the name it starts with. What the
    /// user's input does comes before what to do next.
    fn said(&self) -> (String, &'static str, Option<String>) {
        if self.looking() {
            let key = self.look.map_or(0, |l| l.toggle);
            let off = format!(
                "Mouse look is on. {} turns it off",
                settings::keymap::key_label(key)
            );
            return (
                off,
                "Move the mouse and press its buttons to try them",
                None,
            );
        }
        // Once a control is picked, what to do with it is what matters.
        let idle = self.selected.is_none() && !self.arming && self.recording.is_none();
        if let Some(name) = self.stray().filter(|_| idle) {
            return if self.stray_is_stick() {
                (
                    "drives nothing".to_owned(),
                    "Select a joystick or Look, then push it",
                    Some(name),
                )
            } else {
                (
                    "is not bound".to_owned(),
                    "Click the game where it should tap, then press it",
                    Some(name),
                )
            };
        }
        let (help, detail) = self.help();
        (help.to_owned(), detail, None)
    }

    /// What to do now, and a second line of what else can be done.
    fn help(&self) -> (&'static str, &'static str) {
        const RING: &str = "Drag it to move, its ring to resize";
        if self.recording.is_some() {
            return (
                "Click to tap, drag to swipe, at the pace it should play",
                "",
            );
        }
        if self.arming {
            return ("Drag from where the swipe starts to where it ends", "");
        }
        match self.selected {
            None => ("Click the game to add a key, or pick a control above", ""),
            Some(Item::Tap(_)) => (
                "Press a key or a controller button",
                "Click it again to bind that mouse button",
            ),
            Some(Item::Stick(_)) => (
                match self.next {
                    0 => "Press the key for up, or push a controller stick",
                    1 => "Press the key for left",
                    2 => "Press the key for down",
                    _ => "Press the key for right",
                },
                "Drag it to move, its ring to resize. The buttons under it pick the \
                 controller stick that drives it and invert that stick.",
            ),
            Some(Item::Look) => (
                "Look turns the camera: with mouse look on, moving the mouse drags a finger \
                 from here",
                "Press the key that turns mouse look on and off, or push the controller \
                 stick that turns the camera. − and + set how fast it turns.",
            ),
            Some(Item::Swipe(_)) => ("Press the key that swipes", "− and + set how long it takes"),
            Some(Item::Pinch) => (
                if self.next == 0 {
                    "Press the key that zooms in"
                } else {
                    "Press the key that zooms out"
                },
                RING,
            ),
            Some(Item::Macro(_)) => ("Press the key that plays this macro", ""),
        }
    }
}

/// Text sizes: a tile's label, the help, its detail.
const LABEL: f32 = 11.0;
const HELP: f32 = 12.5;
const DETAIL: f32 = 11.5;
/// Corner radii: the toolbar, a button on it.
const PANEL: f32 = 12.0;
const BUTTON: f32 = 8.0;

/// Draws `chrome` along the top of a content area `width` wide, at `scale` px a unit.
pub(in crate::display::keymap) fn draw(canvas: &Canvas, width: f32, chrome: &Chrome, scale: f32) {
    let t = &chrome.theme;
    let recording = chrome.recording.is_some();
    let sizes = Sizes::of(width);
    let [x, y, w, h] = toolbar_rect(recording, width);
    panel(canvas, Rect::from_xywh(x, y, w, h), PANEL, t, scale);
    let (dx, top, bottom) = divider(recording, width);
    canvas.draw_rect(
        Rect::from_ltrb(dx - 0.5 / scale, top, dx + 0.5 / scale, bottom),
        &fill(t.line),
    );
    if let Some((steps, ms)) = chrome.recording {
        status(canvas, status_rect(width), steps, ms, sizes.compact, t);
    }
    for (control, label, shade) in &chrome.buttons {
        let rect = button_rect(*control, width);
        let label = (!sizes.compact).then_some(*label);
        match control {
            Control::Done | Control::Stop => main_button(canvas, rect, *control, label, *shade),
            _ => tile(canvas, rect, *control, label, *shade, t),
        }
    }
    help(canvas, width, y + h + 8.0, chrome, scale);
}

/// `text` on one line, centered on `cx` with its top at `top`.
fn centered(canvas: &Canvas, text: &str, size: f32, weight: Weight, color: u32, cx: f32, top: f32) {
    let p = styled(&[(text, weight)], size, color, f32::MAX, 1, TextAlign::Left);
    p.paint(canvas, ((cx - p.max_intrinsic_width() / 2.0).round(), top));
}

/// A tile: an icon over its label, on its state's background.
fn tile(
    canvas: &Canvas,
    [x, y, w, h]: [f32; 4],
    control: Control,
    label: Option<&str>,
    shade: Shade,
    t: &Theme,
) {
    let rect = Rect::from_xywh(x + 1.0, y, w - 2.0, h);
    // The orange that reads on the popover: the deep one on the light popover.
    let orange = brand_on(t.popover);
    let (bg, ink, text) = match shade {
        Shade::Idle => (0, t.popover_fg, t.popover_muted),
        Shade::Hover => (with_alpha(t.popover_fg, 0x14), t.popover_fg, t.popover_fg),
        Shade::Pressed => (with_alpha(t.popover_fg, 0x29), t.popover_fg, t.popover_fg),
        Shade::Active => (with_alpha(BRAND, 0x2e), orange, orange),
        Shade::Disabled => {
            let faint = with_alpha(t.popover_muted, 0x80);
            (0, faint, faint)
        }
    };
    if bg != 0 {
        canvas.draw_round_rect(rect, BUTTON, BUTTON, &fill(bg));
    }
    let cx = x + w / 2.0;
    match label {
        Some(label) => {
            icon(canvas, control, (cx, y + 17.0), ink);
            centered(canvas, label, LABEL, Weight::MEDIUM, text, cx, y + 29.0);
        }
        None => icon(canvas, control, (cx, y + h / 2.0), ink),
    }
}

/// Done or Stop: the toolbar's filled button.
fn main_button(
    canvas: &Canvas,
    [x, y, w, h]: [f32; 4],
    control: Control,
    label: Option<&str>,
    shade: Shade,
) {
    // Done is Droiduin's orange, with ink on it; Stop is the danger red.
    let (base, ink) = match control {
        Control::Stop => (DANGER, 0xff_ff_ff_ff),
        _ => (BRAND, INK),
    };
    let alpha = match shade {
        Shade::Hover => 0xd9,
        Shade::Pressed => 0xb3,
        _ => 0xff,
    };
    let rect = Rect::from_xywh(x, y, w, h);
    canvas.draw_round_rect(rect, BUTTON, BUTTON, &fill(with_alpha(base, alpha)));
    let cx = x + w / 2.0;
    match label {
        Some(label) => {
            icon(canvas, control, (cx, y + 17.0), ink);
            centered(canvas, label, LABEL, Weight::SEMI_BOLD, ink, cx, y + 29.0);
        }
        None => icon(canvas, control, (cx, y + h / 2.0), ink),
    }
}

/// A recording's progress: a red dot and "Recording", and under it the steps and the time
/// of their caps.
fn status(
    canvas: &Canvas,
    [x, y, _, h]: [f32; 4],
    steps: usize,
    ms: u32,
    compact: bool,
    t: &Theme,
) {
    let secs = ms as f32 / 1000.0;
    if compact {
        canvas.draw_circle((x + 9.0, y + h / 2.0), 4.0, &fill(DANGER));
        let text = format!("{steps}/{} · {secs:.1} s", Macro::MAX_STEPS);
        let p = styled(
            &[(&text, Weight::MEDIUM)],
            LABEL,
            t.popover_fg,
            f32::MAX,
            1,
            TextAlign::Left,
        );
        p.paint(canvas, (x + 18.0, y + ((h - p.height()) / 2.0).round()));
        return;
    }
    canvas.draw_circle((x + 11.0, y + 16.0), 4.5, &fill(DANGER));
    canvas.draw_circle((x + 11.0, y + 16.0), 7.5, &fill(with_alpha(DANGER, 0x38)));
    let title = styled(
        &[("Recording", Weight::SEMI_BOLD)],
        HELP,
        t.popover_fg,
        f32::MAX,
        1,
        TextAlign::Left,
    );
    title.paint(canvas, (x + 24.0, y + 7.0));
    let text = format!(
        "{steps} of {} steps · {secs:.1} of {} s",
        Macro::MAX_STEPS,
        Macro::MAX_MS / 1000
    );
    let progress = styled(
        &[(&text, Weight::NORMAL)],
        LABEL,
        t.popover_muted,
        f32::MAX,
        1,
        TextAlign::Left,
    );
    progress.paint(canvas, (x + 8.0, y + 27.0));
}

/// The help: a pill centered under the toolbar, as wide as its text, with the detail as a
/// second, fainter line.
fn help(canvas: &Canvas, width: f32, top: f32, chrome: &Chrome, scale: f32) {
    let t = &chrome.theme;
    let room = width - 2.0 * MARGIN - 24.0;
    if room < 80.0 {
        return;
    }
    // An input's name stands before the line as a key cap.
    let named = chrome.named.as_deref().map(|name| {
        let p = styled(
            &[(name, Weight::SEMI_BOLD)],
            LABEL,
            INK,
            f32::MAX,
            1,
            TextAlign::Left,
        );
        let w = p.max_intrinsic_width().ceil() + 12.0;
        (p, w.max(22.0))
    });
    let cap_w = named.as_ref().map_or(0.0, |(_, w)| w + 6.0);
    let line = |text: &str, size: f32, weight: Weight, color: u32, room: f32| {
        let mut p = styled(&[(text, weight)], size, color, room, 2, TextAlign::Center);
        // As wide as its longest line, so the pill hugs it.
        let w = p.longest_line().ceil().min(room);
        p.layout(w + 1.0);
        (p, w + 1.0)
    };
    let (main, main_w) = line(
        &chrome.help,
        HELP,
        Weight::MEDIUM,
        t.popover_fg,
        room - cap_w,
    );
    let main_w = main_w + cap_w;
    let detail = (!chrome.detail.is_empty())
        .then(|| line(chrome.detail, DETAIL, Weight::NORMAL, t.popover_muted, room));
    let text_w = detail.as_ref().map_or(main_w, |(_, w)| main_w.max(*w));
    let text_h = main.height() + detail.as_ref().map_or(0.0, |(p, _)| p.height() + 1.0);
    let (w, h) = (text_w + 24.0, text_h + 12.0);
    let x = ((width - w) / 2.0).round();
    panel(
        canvas,
        Rect::from_xywh(x, top, w, h),
        h.min(20.0) / 2.0 + 3.0,
        t,
        scale,
    );
    let cx = width / 2.0;
    let left = (cx - main_w / 2.0).round();
    if let Some((name, w)) = named {
        let cap = Rect::from_xywh(left, top + 5.0, w, main.height() + 2.0);
        canvas.draw_round_rect(cap, 5.0, 5.0, &fill(BRAND));
        let nx = left + ((w - name.max_intrinsic_width()) / 2.0).round();
        name.paint(canvas, (nx, cap.center_y() - name.height() / 2.0));
    }
    main.paint(canvas, (left + cap_w, top + 6.0));
    if let Some((p, w)) = detail {
        p.paint(canvas, ((cx - w / 2.0).round(), top + 7.0 + main.height()));
    }
}

/// A button's icon, 18 px, centered on `at`.
fn icon(canvas: &Canvas, control: Control, (cx, cy): (f32, f32), color: u32) {
    let line = stroke(color, 1.5);
    let dot = fill(color);
    match control {
        // A stick's cap in its ring.
        Control::AddStick => {
            canvas.draw_circle((cx, cy), 7.5, &line);
            canvas.draw_circle((cx, cy), 3.0, &dot);
        }
        // A crosshair.
        Control::AddLook => {
            canvas.draw_circle((cx, cy), 5.0, &line);
            canvas.draw_circle((cx, cy), 1.25, &dot);
            let mut ticks = PathBuilder::new();
            for (dx, dy) in [(0.0, -1.0), (1.0, 0.0), (0.0, 1.0), (-1.0, 0.0)] {
                ticks
                    .move_to((cx + dx * 5.0, cy + dy * 5.0))
                    .line_to((cx + dx * 8.5, cy + dy * 8.5));
            }
            canvas.draw_path(&ticks.detach(), &line);
        }
        // A finger's start and where it goes.
        Control::AddSwipe => {
            canvas.draw_circle((cx - 5.5, cy + 5.5), 2.5, &dot);
            arrow(
                canvas,
                (cx - 4.0, cy + 4.0),
                (cx + 7.0, cy - 7.0),
                5.0,
                &line,
            );
        }
        // Two fingers apart.
        Control::AddPinch => {
            arrow(
                canvas,
                (cx + 1.5, cy - 1.5),
                (cx + 7.5, cy - 7.5),
                4.5,
                &line,
            );
            arrow(
                canvas,
                (cx - 1.5, cy + 1.5),
                (cx - 7.5, cy + 7.5),
                4.5,
                &line,
            );
        }
        // Steps along a path.
        Control::AddMacro => {
            let points = [(-7.0, 4.0), (-2.5, -4.0), (2.5, 4.0), (7.0, -4.0)];
            let mut path = PathBuilder::new();
            path.move_to((cx + points[0].0, cy + points[0].1));
            for (dx, dy) in &points[1..] {
                path.line_to((cx + dx, cy + dy));
            }
            canvas.draw_path(&path.detach(), &line);
            for (dx, dy) in points {
                canvas.draw_circle((cx + dx, cy + dy), 2.25, &dot);
            }
        }
        // A check mark.
        Control::Done => {
            let mut path = PathBuilder::new();
            path.move_to((cx - 6.0, cy + 0.5))
                .line_to((cx - 2.0, cy + 4.5))
                .line_to((cx + 6.0, cy - 4.0));
            let mut check = stroke(color, 2.0);
            check.set_stroke_join(skia_safe::PaintJoin::Round);
            canvas.draw_path(&path.detach(), &check);
        }
        // An arrow turning back.
        Control::Undo => {
            let oval = Rect::from_xywh(cx - 2.0, cy - 3.5, 8.0, 8.0);
            canvas.draw_arc(oval, -90.0, 180.0, false, &line);
            canvas.draw_line((cx + 2.0, cy + 4.5), (cx - 3.0, cy + 4.5), &line);
            arrow(
                canvas,
                (cx + 2.0, cy - 3.5),
                (cx - 6.5, cy - 3.5),
                4.0,
                &line,
            );
        }
        // A square.
        Control::Stop => {
            let square = Rect::from_xywh(cx - 5.0, cy - 5.0, 10.0, 10.0);
            canvas.draw_round_rect(square, 2.0, 2.0, &dot);
        }
        Control::Remove
        | Control::Less
        | Control::More
        | Control::Source
        | Control::InvertX
        | Control::InvertY
        | Control::Wheel => {}
    }
}

#[cfg(test)]
mod tests {
    use settings::KeyLayout;

    use super::*;

    const SIZE: (f32, f32) = (420.0, 860.0);

    fn chrome(e: &Editor) -> Chrome {
        e.chrome(Theme::new(false, None))
    }

    fn shade(e: &Editor, control: Control) -> Option<Shade> {
        let buttons = chrome(e).buttons;
        buttons.iter().find(|b| b.0 == control).map(|b| b.2)
    }

    fn click(e: &mut Editor, at: (f32, f32)) {
        e.press(at, SIZE);
        e.release(at, SIZE, true);
    }

    fn on(control: Control) -> (f32, f32) {
        let [x, y, w, h] = button_rect(control, SIZE.0);
        (x + w / 2.0, y + h / 2.0)
    }

    #[test]
    fn the_toolbar_shows_what_is_pressed_under_the_pointer_and_in_use() {
        let layout = KeyLayout::parse("1:2 STICK:W,A,S,D@0.5,0.5,0.25").unwrap();
        let mut e = Editor::new(Some(&layout));
        let labels: Vec<_> = chrome(&e).buttons.iter().map(|b| b.1).collect();
        assert_eq!(
            labels,
            ["Joystick", "Look", "Swipe", "Pinch", "Macro", "Done"]
        );
        assert_eq!(shade(&e, Control::AddLook), Some(Shade::Idle));
        e.motion(on(Control::AddLook), SIZE);
        assert_eq!(shade(&e, Control::AddLook), Some(Shade::Hover));
        e.press(on(Control::AddLook), SIZE);
        assert_eq!(shade(&e, Control::AddLook), Some(Shade::Pressed));
        // Added and selected: its tool is the one in use, whatever the pointer is on.
        e.release(on(Control::AddLook), SIZE, true);
        assert_eq!(shade(&e, Control::AddLook), Some(Shade::Active));
        // The joystick, selected by a click on it.
        click(&mut e, (210.0, 430.0));
        assert_eq!(shade(&e, Control::AddStick), Some(Shade::Active));
        assert_eq!(shade(&e, Control::AddLook), Some(Shade::Hover));
        // The Swipe button armed: in use until the swipe is drawn.
        click(&mut e, on(Control::AddSwipe));
        assert_eq!(shade(&e, Control::AddSwipe), Some(Shade::Active));
        assert_eq!(shade(&e, Control::AddStick), Some(Shade::Idle));
        // The Joystick button adds joysticks until the layout is full of them.
        click(&mut e, on(Control::AddStick));
        click(&mut e, on(Control::AddStick));
        assert_eq!(shade(&e, Control::AddStick), Some(Shade::Active));
        // Full, and none of them selected: nothing for it to do.
        click(&mut e, on(Control::AddLook));
        assert_eq!(shade(&e, Control::AddStick), Some(Shade::Disabled));
    }

    #[test]
    fn a_recording_shows_its_progress_and_undo_needs_a_step() {
        let mut e = Editor::new(None);
        assert_eq!(chrome(&e).recording, None);
        click(&mut e, on(Control::AddMacro));
        let c = chrome(&e);
        assert_eq!(c.recording, Some((0, 0)));
        let labels: Vec<_> = c.buttons.iter().map(|b| b.1).collect();
        assert_eq!(labels, ["Undo", "Stop"]);
        assert_eq!(shade(&e, Control::Undo), Some(Shade::Disabled));
        e.clock(1000);
        e.press((100.0, 400.0), SIZE);
        e.clock(1080);
        e.release((100.0, 400.0), SIZE, true);
        assert_eq!(chrome(&e).recording, Some((1, 80)));
        assert_eq!(shade(&e, Control::Undo), Some(Shade::Idle));
    }

    #[test]
    fn the_help_names_an_input_nothing_is_bound_to() {
        let layout = KeyLayout::parse("1:2 LOOK:GRAVE,1@0.5,0.5,0.25").unwrap();
        let mut e = Editor::new(Some(&layout));
        e.hold(52, true, 0);
        let c = chrome(&e);
        assert_eq!(
            (c.named.as_deref(), c.help.as_str()),
            (Some("X"), "is not bound")
        );
        // A stick that drives nothing, too.
        e.hold(52, false, 0);
        e.pads([(1.0, 0.0), (0.0, 0.0), (0.0, 0.0)], 0.5, 0);
        let c = chrome(&e);
        assert_eq!(
            (c.named.as_deref(), c.help.as_str()),
            (Some("L stick"), "drives nothing")
        );
        // With a control picked, the help says what to do with it.
        click(&mut e, (100.0, 700.0));
        let c = chrome(&e);
        assert_eq!(c.named, None);
        assert_eq!(c.help, "Press a key or a controller button");
        // Mouse look tried out says how it ends.
        let mut e = Editor::new(Some(&layout));
        e.set_looking(true);
        assert!(chrome(&e).help.starts_with("Mouse look is on."));
    }

    #[test]
    fn the_help_follows_what_is_selected() {
        let mut e = Editor::new(None);
        let help = |e: &Editor| e.help().0;
        assert_eq!(
            help(&e),
            "Click the game to add a key, or pick a control above"
        );
        click(&mut e, (100.0, 400.0));
        assert_eq!(help(&e), "Press a key or a controller button");
        click(&mut e, on(Control::AddStick));
        assert_eq!(help(&e), "Press the key for up, or push a controller stick");
        e.key(29);
        assert_eq!(help(&e), "Press the key for left");
        // What Look is for, and that its key is mouse look's toggle.
        click(&mut e, on(Control::AddLook));
        let (main, detail) = e.help();
        assert!(main.starts_with("Look turns the camera"));
        assert!(detail.starts_with("Press the key that turns mouse look on and off"));
        click(&mut e, on(Control::AddPinch));
        assert_eq!(help(&e), "Press the key that zooms in");
        e.key(30);
        assert_eq!(help(&e), "Press the key that zooms out");
        click(&mut e, on(Control::AddSwipe));
        assert_eq!(
            help(&e),
            "Drag from where the swipe starts to where it ends"
        );
        click(&mut e, on(Control::AddMacro));
        assert_eq!(
            help(&e),
            "Click to tap, drag to swipe, at the pace it should play"
        );
    }
}
