//! Letterboxing: a toplevel whose content keeps a locked shape inside a size the compositor
//! forces (`sizing`). The window's surface takes the forced size; the content, the size the
//! framework sees, sits centered in it, and the bars around it are drawn into the same
//! buffer by the render thread (a clear in a neutral color that follows the night mode),
//! so no compositor support is needed beyond a plain toplevel.
//!
//! Everything the framework places in window px is moved by the content's offset here:
//! pointer and touch positions (and input on the bars reaches no app: [`State::content_px`]),
//! dialogs and SurfaceView subsurfaces (through [`State::content_offset_logical`]), popups'
//! positioners and the text-input cursor rectangle (through `window::surface_root` and
//! `xdg_parent`).

use super::{Display, State, WindowId, WindowSize, render::Bars, sizing::Fit};

/// Bar colors (ARGB): neutral grays that stand apart from both light and dark app
/// backgrounds, darker in night mode.
const DARK: u32 = 0xff_20_20_20;
const LIGHT: u32 = 0xff_c8_c8_c8;

/// Where a toplevel's content sits in its surface. Logical units.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct Letterbox {
    pub outer: (u32, u32),
    pub offset: (u32, u32),
    pub color: u32,
}

impl Letterbox {
    /// The letterbox of `fit`, or none.
    pub(super) fn of(fit: Fit) -> Option<Letterbox> {
        let Fit::Letterbox { outer, .. } = fit else {
            return None;
        };
        let night =
            crate::live_settings::with(|s| s.effective.night_mode == settings::NightMode::Dark)
                .unwrap_or(false);
        Some(Letterbox {
            outer,
            offset: fit.offset(),
            color: if night { DARK } else { LIGHT },
        })
    }

    /// The bars for the render thread around content of `size` (its px and scale).
    pub(super) fn bars(self, size: WindowSize) -> Bars {
        let (x, y) = offset_px(self.offset, size);
        Bars {
            content: [x, y, size.width_px as i32, size.height_px as i32],
            color: self.color,
        }
    }
}

fn offset_px((x, y): (u32, u32), size: WindowSize) -> (i32, i32) {
    (
        size.to_px(x as f64).round() as i32,
        size.to_px(y as f64).round() as i32,
    )
}

impl Display {
    /// Shows the last frames of windows whose letterbox moved at their new place (the
    /// framework draws nothing new when its size stays).
    pub(super) fn redraw_moved(&mut self) {
        for id in std::mem::take(&mut self.state.moved) {
            if let Some((size, bars)) = self.state.frame_target(id) {
                self.renderer.redraw(id, size, bars);
            }
        }
    }
}

impl State {
    /// Takes `fit` as toplevel `id`'s answer (its size follows with `resize_to`):
    /// its letterbox, logged when it changes.
    pub(super) fn answer(&mut self, id: WindowId, fit: Fit) {
        let Some(w) = self.win_mut(id) else {
            return;
        };
        w.negotiation.answered(match fit {
            Fit::Window(size) => size,
            Fit::Letterbox { outer, .. } => outer,
        });
        let letterbox = Letterbox::of(fit);
        if letterbox == w.letterbox {
            return;
        }
        w.letterbox = letterbox;
        if w.configured && fit.content() == (w.size.width_logical, w.size.height_logical) {
            self.moved.push(id);
        }
        match letterbox {
            Some(l) => {
                let content = fit.content();
                eprintln!(
                    "I/droiduin: window {id}: letterbox {}x{} at {},{} in {}x{} logical",
                    content.0, content.1, l.offset.0, l.offset.1, l.outer.0, l.outer.1
                );
            }
            None => eprintln!("I/droiduin: window {id}: letterbox off"),
        }
        // The opaque region covers the bars too.
        self.apply_opaque_region(id);
    }

    /// What the render thread draws window `id` into: its surface's size (the content's, or
    /// the letterbox's), and the bars around the content.
    pub(super) fn frame_target(&self, id: WindowId) -> Option<(WindowSize, Option<Bars>)> {
        let w = self.win(id)?;
        let s = w.size;
        Some(match w.letterbox {
            None => (s, None),
            Some(l) => (
                WindowSize::new(l.outer.0, l.outer.1, s.scale_120, self.factor),
                Some(l.bars(s)),
            ),
        })
    }

    /// The content's offset in window `id`'s surface, px (0 unless letterboxed).
    pub(super) fn content_offset_px(&self, id: WindowId) -> (i32, i32) {
        self.win(id)
            .and_then(|w| Some(offset_px(w.letterbox?.offset, w.size)))
            .unwrap_or((0, 0))
    }

    /// The content's offset in window `id`'s surface, logical.
    pub(super) fn content_offset_logical(&self, id: WindowId) -> (i32, i32) {
        self.win(id)
            .and_then(|w| w.letterbox)
            .map_or((0, 0), |l| (l.offset.0 as i32, l.offset.1 as i32))
    }

    /// A surface-local logical position on window `id` in content px, and whether it is on
    /// the content (not on letterbox bars).
    pub(super) fn content_px(&self, id: WindowId, (x, y): (f64, f64)) -> (f32, f32, bool) {
        let Some(w) = self.win(id) else {
            return (0.0, 0.0, false);
        };
        let s = w.size;
        let (ox, oy) = w.letterbox.map_or((0, 0), |l| l.offset);
        let (x, y) = (x - ox as f64, y - oy as f64);
        let inside = w.letterbox.is_none()
            || (x >= 0.0 && y >= 0.0 && x < s.width_logical as f64 && y < s.height_logical as f64);
        (s.to_px(x), s.to_px(y), inside)
    }
}
