//! Letterboxing: a toplevel whose content keeps a locked shape inside a size the compositor
//! forces (`sizing`). The window's surface takes the forced size; the content, the size the
//! framework sees, sits in it where Android places a letterboxed app (`sizing::Fit::offset`),
//! and the bars around it are drawn into the same buffer by the render thread (a clear in
//! Android's letterbox color), so no compositor support is needed beyond a plain toplevel.
//!
//! Everything the framework places in window px is moved by the content's offset here:
//! pointer and touch positions (and input on the bars reaches no app: [`State::content_px`]),
//! dialogs and SurfaceView subsurfaces (through [`State::content_offset_logical`]), popups'
//! positioners and the text-input cursor rectangle (through `window::surface_root` and
//! `xdg_parent`). The offset includes the window's own title bar and shadow room when it has
//! them (`caption`): the content area starts below the bar.
//!
//! A cropped window (`crop`) is the other way round: its content is larger than its surface,
//! which shows one rect of it (a dialog that is its task's root), so its offset is negative
//! and nothing is drawn around it.

use super::{State, WindowId, WindowSize, caption::px_rect, render::Layout, sizing::Fit};

/// Bar color (ARGB): AOSP's default solid letterbox background (`config_letterboxBackgroundType`
/// 0, `config_letterboxBackgroundColor` = `system_neutral1_1000` = #000000), in both night modes.
const BARS: u32 = 0xff_00_00_00;

/// Where a toplevel's content sits in its surface. Logical units.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct Letterbox {
    pub outer: (u32, u32),
    pub offset: (i32, i32),
    /// The bars' color (ARGB); transparent for a cropped window.
    pub color: u32,
}

impl Letterbox {
    /// The letterbox of `fit`, or none.
    pub(super) fn of(fit: Fit) -> Option<Letterbox> {
        let color = match fit {
            Fit::Window(_) => return None,
            Fit::Crop { .. } => 0,
            Fit::Letterbox { .. } => BARS,
        };
        Some(Letterbox {
            outer: fit.outer(),
            offset: fit.offset(),
            color,
        })
    }
}

/// What a cropped toplevel shows of its content (`Display::set_crop`), logical rects (x, y,
/// width, height) in the content: all of it it shows (a dialog with room for its shadow), and
/// the dialog's card in that.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct Crop {
    pub shown: [u32; 4],
    pub card: [u32; 4],
}

fn offset_px((x, y): (i32, i32), size: WindowSize) -> (i32, i32) {
    (
        size.to_px(x as f64).round() as i32,
        size.to_px(y as f64).round() as i32,
    )
}

impl State {
    /// The part of toplevel `id`'s content it shows while cropped: the dialog's card alone
    /// under Droiduin's title bar, whose window shadow stands for the dialog's, else the card
    /// with its shadow room.
    pub(super) fn crop_rect(&self, id: WindowId) -> Option<[u32; 4]> {
        let c = self.win(id)?.crop?;
        Some(if self.decor(id).is_some() {
            c.card
        } else {
            c.shown
        })
    }

    /// Where the dialog's card is in toplevel `id`'s surface while it is cropped without
    /// Droiduin's title bar and shown at its own size: its window geometry and input region,
    /// so the desktop's decorations and placement go by the card and the pointer goes through
    /// the shadow.
    pub(super) fn crop_geometry(&self, id: WindowId) -> Option<[u32; 4]> {
        let w = self.win(id)?;
        let c = w.crop?;
        if self.decor(id).is_some()
            || w.letterbox
                .is_some_and(|l| l.outer != (c.shown[2], c.shown[3]))
        {
            return None;
        }
        Some([
            c.card[0] - c.shown[0],
            c.card[1] - c.shown[1],
            c.card[2],
            c.card[3],
        ])
    }

    /// Takes `fit` as toplevel `id`'s answer (its size follows with `resize_to`):
    /// its letterbox, logged when it or the content in it changes.
    pub(super) fn answer(&mut self, id: WindowId, fit: Fit) {
        let Some(w) = self.win_mut(id) else {
            return;
        };
        w.negotiation.answered(fit.outer());
        let letterbox = Letterbox::of(fit);
        let same_content = fit.content() == (w.size.width_logical, w.size.height_logical);
        // Content placed at the top keeps its offset when only its height changes: still news.
        if letterbox == w.letterbox && (letterbox.is_none() || same_content) {
            return;
        }
        w.letterbox = letterbox;
        if w.configured && same_content {
            self.moved.push(id);
        }
        if crate::run::verbose() {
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
        }
        // The opaque region covers the bars too.
        self.apply_opaque_region(id);
        if self.decor(id).is_some()
            || self
                .win(id)
                .is_some_and(|w| w.applied_geometry.is_some() || w.crop.is_some())
        {
            self.apply_frame(id);
            self.redecorate(id);
        }
    }

    /// What the render thread draws window `id` into: its surface's size (the content's, or
    /// with a letterbox, title bar or shadow around it, the whole), and where the content
    /// goes in it (`None`: it fills it).
    pub(super) fn frame_target(&self, id: WindowId) -> Option<(WindowSize, Option<Layout>)> {
        let w = self.win(id)?;
        let s = w.size;
        if self.is_menu(id) {
            // Nothing but chrome.
            let layout = Layout {
                content: [0; 4],
                bars: None,
                decorated: true,
            };
            return Some((s, Some(layout)));
        }
        let decorated = self.decor(id).is_some();
        if w.letterbox.is_none() && !decorated {
            return Some((s, None));
        }
        let ((ax, ay), [_, _, r, b]) = self.frame_origin(id);
        let area = w
            .letterbox
            .map_or((s.width_logical, s.height_logical), |l| l.outer);
        let outer = WindowSize::new(
            ax + area.0 + r,
            ay + area.1 + b,
            s.host_scale_120,
            self.scaling(),
        );
        let (x, y) = self.content_offset_px(id);
        Some((
            outer,
            Some(Layout {
                content: [x, y, s.width_px as i32, s.height_px as i32],
                bars: w
                    .letterbox
                    .map(|l| (px_rect([ax, ay, area.0, area.1], s.scale_120), l.color)),
                decorated,
            }),
        ))
    }

    /// The content's offset in window `id`'s surface, px (0 unless letterboxed, cropped or
    /// decorated).
    pub(super) fn content_offset_px(&self, id: WindowId) -> (i32, i32) {
        let offset = self.content_offset_logical(id);
        self.win(id).map_or((0, 0), |w| offset_px(offset, w.size))
    }

    /// The content's offset in window `id`'s surface, logical.
    pub(super) fn content_offset_logical(&self, id: WindowId) -> (i32, i32) {
        let ((ax, ay), _) = self.frame_origin(id);
        let (lx, ly) = self
            .win(id)
            .and_then(|w| w.letterbox)
            .map_or((0, 0), |l| l.offset);
        (ax as i32 + lx, ay as i32 + ly)
    }

    /// A surface-local logical position on window `id` in content px, and whether it is on
    /// the content (not on letterbox bars or chrome).
    pub(super) fn content_px(&self, id: WindowId, (x, y): (f64, f64)) -> (f32, f32, bool) {
        let Some(w) = self.win(id) else {
            return (0.0, 0.0, false);
        };
        let s = w.size;
        let (ox, oy) = self.content_offset_logical(id);
        let (x, y) = (x - ox as f64, y - oy as f64);
        let inside =
            x >= 0.0 && y >= 0.0 && x < s.width_logical as f64 && y < s.height_logical as f64;
        let plain = w.letterbox.is_none() && self.decor(id).is_none();
        (s.to_px(x), s.to_px(y), inside || plain)
    }
}
