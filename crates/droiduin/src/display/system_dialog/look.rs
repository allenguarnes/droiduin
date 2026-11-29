//! The system dialog's look, after Android's permission dialog (PermissionController's
//! GrantPermissionsActivity as of Android 12+): a card with an optional icon on top, a
//! centered message (the app's name in bold), an optional hint under it, and one full-width tonal button per option,
//! stacked, in the system's Material You colors and night mode. The card is the whole window.
//! An option with two lines (`title\nsubtitle`) is an entry row, taller and left-aligned, as
//! the rows of Android 14+'s credential selector (`crate::credential_selector`).
//!
//! Everything is in dp; [`draw`] paints at the window's density.

use skia_safe::{
    Canvas, Color, Data, Image, Paint, PaintStyle, RRect, Rect, SamplingOptions,
    font_style::Weight, textlayout::TextAlign,
};

use crate::display::caption::paint;

/// What the dialog says and offers.
pub(super) struct Dialog {
    pub icon: Option<Image>,
    pub message: String,
    /// A part of `message` set in bold (the app's name); may be empty.
    pub emphasis: String,
    pub hint: String,
    pub options: Vec<String>,
}

/// Where everything is, in dp, in a window [`WIDTH`] wide.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Layout {
    /// The icon's square, when the dialog has one.
    pub icon: Option<Rect>,
    pub message_top: f32,
    pub hint_top: f32,
    pub buttons: Vec<Rect>,
    pub height: f32,
}

/// The dialog's state the drawing shows: the button under the pointer, the one pressed, and
/// the one the keyboard moved to.
#[derive(Debug, Clone, Copy, Default, PartialEq, Eq)]
pub(super) struct State {
    pub hover: Option<usize>,
    pub pressed: Option<usize>,
    pub focus: Option<usize>,
}

/// The window's width, dp.
pub(super) const WIDTH: f32 = 320.0;
const PAD: f32 = 24.0;
const PAD_BOTTOM: f32 = 18.0;
/// The icon's size, and the gap under it.
const ICON: f32 = 48.0;
const ICON_GAP: f32 = 16.0;
const MESSAGE_SIZE: f32 = 20.0;
const HINT_SIZE: f32 = 14.0;
const HINT_GAP: f32 = 8.0;
const BUTTONS_GAP: f32 = 24.0;
const BUTTON_H: f32 = 48.0;
/// An entry row's height ([`Dialog`]'s two-line options).
const ENTRY_H: f32 = 64.0;
const SUBTITLE_SIZE: f32 = 13.0;
const BUTTON_GAP: f32 = 6.0;
const BUTTON_RADIUS: f32 = 20.0;
const LABEL_SIZE: f32 = 15.0;
const MESSAGE_LINES: usize = 4;
const HINT_LINES: usize = 3;

/// Colors (ARGB): the system's Material You neutrals and accents, light or dark.
struct Colors {
    surface: u32,
    on_surface: u32,
    secondary: u32,
    tonal: u32,
    on_tonal: u32,
    focus: u32,
}

impl Colors {
    fn new(dark: bool) -> Colors {
        if dark {
            Colors {
                surface: 0xff_30_30_36,
                on_surface: 0xff_f2_f0_f7,
                secondary: 0xff_c6_c5_d0,
                tonal: 0xff_44_46_5a,
                on_tonal: 0xff_e0_e1_f9,
                focus: 0xff_bb_c3_ff,
            }
        } else {
            Colors {
                surface: 0xff_f2_f0_f7,
                on_surface: 0xff_1b_1b_1f,
                secondary: 0xff_46_46_4f,
                tonal: 0xff_e0_e1_f9,
                on_tonal: 0xff_17_1b_2c,
                focus: 0xff_4a_5b_a8,
            }
        }
    }
}

impl Dialog {
    /// The message as runs: the emphasis, where the message has it, in bold.
    fn runs(&self) -> Vec<(&str, Weight)> {
        let m = self.message.as_str();
        match m
            .find(self.emphasis.as_str())
            .filter(|_| !self.emphasis.is_empty())
        {
            Some(at) => {
                let end = at + self.emphasis.len();
                vec![
                    (&m[..at], Weight::NORMAL),
                    (&m[at..end], Weight::BOLD),
                    (&m[end..], Weight::NORMAL),
                ]
            }
            None => vec![(m, Weight::NORMAL)],
        }
    }

    fn message(&self, color: u32) -> skia_safe::textlayout::Paragraph {
        let width = WIDTH - 2.0 * PAD;
        paint::styled(
            &self.runs(),
            MESSAGE_SIZE,
            color,
            width,
            MESSAGE_LINES,
            TextAlign::Center,
        )
    }

    fn hint(&self, color: u32) -> Option<skia_safe::textlayout::Paragraph> {
        (!self.hint.is_empty()).then(|| {
            paint::styled(
                &[(&self.hint, Weight::NORMAL)],
                HINT_SIZE,
                color,
                WIDTH - 2.0 * PAD,
                HINT_LINES,
                TextAlign::Center,
            )
        })
    }

    /// The layout: the message's and the hint's height decide where the buttons go.
    pub(super) fn layout(&self) -> Layout {
        let icon = self
            .icon
            .as_ref()
            .map(|_| Rect::from_xywh((WIDTH - ICON) / 2.0, PAD, ICON, ICON));
        let message_top = icon.map_or(PAD, |r| r.bottom + ICON_GAP);
        let mut y = message_top + self.message(0xff_00_00_00).height().ceil();
        let hint_top = y + HINT_GAP;
        if let Some(h) = self.hint(0xff_00_00_00) {
            y = hint_top + h.height().ceil();
        }
        y += BUTTONS_GAP;
        let mut buttons = Vec::with_capacity(self.options.len());
        for (i, option) in self.options.iter().enumerate() {
            if i > 0 {
                y += BUTTON_GAP;
            }
            let h = if option.contains('\n') {
                ENTRY_H
            } else {
                BUTTON_H
            };
            buttons.push(Rect::from_xywh(PAD, y, WIDTH - 2.0 * PAD, h));
            y += h;
        }
        Layout {
            icon,
            message_top,
            hint_top,
            buttons,
            height: (y + PAD_BOTTOM).ceil(),
        }
    }
}

/// The PNG at `path` to show as the dialog's icon; `None` when it can't be read.
pub(super) fn icon(path: &str) -> Option<Image> {
    let bytes = std::fs::read(path).ok()?;
    Image::from_encoded(Data::new_copy(&bytes))
}

impl Layout {
    /// The button at `(x, y)` (dp).
    pub(super) fn hit(&self, (x, y): (f32, f32)) -> Option<usize> {
        self.buttons
            .iter()
            .position(|r| x >= r.left && x < r.right && y >= r.top && y < r.bottom)
    }
}

/// Paints `dialog` laid out as `l` onto `canvas`, scaled to dp, in night mode `dark`.
pub(super) fn draw(canvas: &Canvas, dialog: &Dialog, l: &Layout, state: State, dark: bool) {
    let c = Colors::new(dark);
    canvas.clear(Color::new(c.surface));
    if let (Some(image), Some(r)) = (&dialog.icon, l.icon) {
        let mut p = Paint::default();
        p.set_anti_alias(true);
        canvas.draw_image_rect_with_sampling_options(
            image,
            None,
            r,
            SamplingOptions::new(skia_safe::FilterMode::Linear, skia_safe::MipmapMode::Linear),
            &p,
        );
    }
    dialog
        .message(c.on_surface)
        .paint(canvas, (PAD, l.message_top));
    if let Some(h) = dialog.hint(c.secondary) {
        h.paint(canvas, (PAD, l.hint_top));
    }
    for (i, (r, label)) in l.buttons.iter().zip(&dialog.options).enumerate() {
        let shape = RRect::new_rect_xy(*r, BUTTON_RADIUS, BUTTON_RADIUS);
        canvas.draw_rrect(shape, &paint::fill(c.tonal));
        let overlay = if state.pressed == Some(i) {
            0x29
        } else if state.hover == Some(i) {
            0x14
        } else {
            0
        };
        if overlay > 0 {
            canvas.draw_rrect(shape, &paint::fill(paint::with_alpha(c.on_tonal, overlay)));
        }
        if state.focus == Some(i) {
            let mut ring = Paint::default();
            ring.set_anti_alias(true);
            ring.set_style(PaintStyle::Stroke);
            ring.set_stroke_width(2.0);
            ring.set_color(Color::new(c.focus));
            canvas.draw_rrect(shape, &ring);
        }
        if let Some((title, subtitle)) = label.split_once('\n') {
            let width = r.width() - 2.0 * PAD;
            let t = paint::styled(
                &[(title, Weight::MEDIUM)],
                LABEL_SIZE,
                c.on_tonal,
                width,
                1,
                TextAlign::Left,
            );
            let s = paint::styled(
                &[(subtitle, Weight::NORMAL)],
                SUBTITLE_SIZE,
                paint::with_alpha(c.on_tonal, 0xb3),
                width,
                1,
                TextAlign::Left,
            );
            let top = (r.top + (r.height() - t.height() - s.height()) / 2.0).round();
            t.paint(canvas, (r.left + PAD, top));
            s.paint(canvas, (r.left + PAD, top + t.height()));
            continue;
        }
        let p = paint::styled(
            &[(label, Weight::MEDIUM)],
            LABEL_SIZE,
            c.on_tonal,
            r.width() - 2.0 * PAD,
            1,
            TextAlign::Center,
        );
        p.paint(
            canvas,
            (
                r.left + PAD,
                (r.top + (r.height() - p.height()) / 2.0).round(),
            ),
        );
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn dialog(options: &[&str]) -> Dialog {
        Dialog {
            icon: None,
            message: "Allow App to record audio?".into(),
            emphasis: "App".into(),
            hint: "Allow privately: the app gets empty stand-in data, never yours.".into(),
            options: options.iter().map(|s| (*s).to_owned()).collect(),
        }
    }

    #[test]
    fn stacks_one_full_width_button_per_option_under_the_text() {
        let d = dialog(&["Allow", "Allow privately", "Don’t allow"]);
        let l = d.layout();
        assert_eq!(l.buttons.len(), 3);
        assert_eq!(l.icon, None);
        assert_eq!(l.message_top, PAD);
        assert!(l.hint_top > l.message_top);
        assert!(l.buttons[0].top >= l.hint_top + HINT_SIZE);
        for pair in l.buttons.windows(2) {
            assert_eq!(pair[1].top - pair[0].bottom, BUTTON_GAP);
        }
        assert_eq!(l.buttons[0].width(), WIDTH - 2.0 * PAD);
        assert_eq!(l.height, (l.buttons[2].bottom + PAD_BOTTOM).ceil());
        let b = l.buttons[1];
        assert_eq!(l.hit((b.center_x(), b.center_y())), Some(1));
        assert_eq!(l.hit((2.0, 2.0)), None);
        assert_eq!(l.hit((b.center_x(), b.bottom + BUTTON_GAP / 2.0)), None);
    }

    #[test]
    fn two_line_options_are_taller_entry_rows() {
        let d = dialog(&["alice\nPassword · Vault", "Cancel"]);
        let l = d.layout();
        assert_eq!(l.buttons[0].height(), ENTRY_H);
        assert_eq!(l.buttons[1].height(), BUTTON_H);
        assert_eq!(l.buttons[1].top - l.buttons[0].bottom, BUTTON_GAP);
    }

    #[test]
    fn emphasizes_the_apps_name_only() {
        let d = dialog(&["Allow"]);
        assert_eq!(
            d.runs(),
            vec![
                ("Allow ", Weight::NORMAL),
                ("App", Weight::BOLD),
                (" to record audio?", Weight::NORMAL)
            ]
        );
        let plain = Dialog {
            emphasis: String::new(),
            ..dialog(&["Allow"])
        };
        assert_eq!(plain.runs().len(), 1);
    }
}
