//! Window shape policy: which [`Lock`] an app's toplevel gets (from the app's size mode and
//! the shown activity's manifest [`Shape`]), the size it opens at, and how a locked window
//! answers configures ([`fit`]).
//!
//! xdg-shell has no aspect-ratio hint, so a ratio is kept by answering: a floating window's
//! client chooses its size inside the proposal (a 0x0 proposal leaves the choice entirely to
//! the client), and during an interactive resize (`resizing` state) the edge the user drags
//! drives the size and the other side follows. The protocol calls the resizing proposal a
//! maximum, but a single dragged edge could never grow a ratio-locked window inside it;
//! compositors take the larger answer, as they do for other aspect-keeping clients.
//!
//! When the compositor forces the size (maximized, fullscreen or tiled states, or a
//! [`Negotiation`] that shows it ignores our answers), the window takes that size and the
//! content is letterboxed: the largest rect of the locked shape, placed as Android places a
//! letterboxed app ([`Fit::offset`]). A ratio within
//! [`RATIO_SLACK`] of the forced size takes the whole window instead: a few px of bars help
//! nobody. An Auto lock ([`Lock::Auto`]) letterboxes a forced size only where Android would
//! ([`Limits`]): a phone screen of the activity's orientation is filled whatever its ratio. A size the user dragged a held window to ([`Chosen`]) is the content's whatever
//! the locked ratio: the user picked it, and the compositor won't take the ratio's.
//!
//! Spec: xdg-shell (`xdg_toplevel.configure` states, `set_min_size`/`set_max_size`), AOSP
//! `ActivityInfo` (`screenOrientation`, `minAspectRatio`/`maxAspectRatio`, `resizeMode`),
//! AOSP `ActivityRecord` (`resolveFixedOrientationConfiguration`,
//! `resolveAspectRatioRestriction`).

use settings::{SizeMode, WindowDefaults};

/// How far (relative) a size may be from the locked ratio and still count as that ratio.
const RATIO_SLACK: f32 = 0.02;

/// What the shown activity asks for (`ActivityInfo`): its requested orientation
/// (`SCREEN_ORIENTATION_*`), aspect ratio limits (long side / short side; 0 when unset) and
/// whether it is resizeable.
#[derive(Debug, Clone, Copy, PartialEq)]
pub struct Shape {
    pub orientation: i32,
    pub min_aspect: f32,
    pub max_aspect: f32,
    pub resizeable: bool,
}

/// The app's size mode (its own, else the default mode) and window defaults, read at
/// launch.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub struct Policy {
    pub mode: SizeMode,
    /// `mode` is the app's own choice, not the default mode.
    pub own: bool,
    pub defaults: WindowDefaults,
    /// The app's key mapping is on: the ratio (width : height) its layout was made at, which
    /// its window keeps whatever `mode` says (`keymap`).
    pub keys: Option<(u32, u32)>,
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Orientation {
    Any,
    Portrait,
    Landscape,
}

/// `SCREEN_ORIENTATION_*`: the portrait and landscape families fix it; the rest (unspecified,
/// user, behind, sensor, nosensor, full sensor, full user, locked) leave it free.
fn orientation(value: i32) -> Orientation {
    match value {
        0 | 6 | 8 | 11 => Orientation::Landscape,
        1 | 7 | 9 | 12 => Orientation::Portrait,
        _ => Orientation::Any,
    }
}

/// A width : height shape, both terms non-zero.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct Ratio {
    pub w: u32,
    pub h: u32,
}

impl Ratio {
    fn of((w, h): (u32, u32)) -> Ratio {
        Ratio {
            w: w.max(1),
            h: h.max(1),
        }
    }

    fn portrait(self) -> bool {
        self.h > self.w
    }

    /// Long side over short side.
    fn aspect(self) -> f32 {
        self.w.max(self.h) as f32 / self.w.min(self.h) as f32
    }

    /// Turned to `o` (unchanged for [`Orientation::Any`]).
    fn turned(self, o: Orientation) -> Ratio {
        let flip = match o {
            Orientation::Any => false,
            Orientation::Portrait => self.w > self.h,
            Orientation::Landscape => self.h > self.w,
        };
        if flip {
            Ratio {
                w: self.h,
                h: self.w,
            }
        } else {
            self
        }
    }

    /// `width` for `height` in this shape, and the other way round.
    fn width(self, height: u32) -> u32 {
        ((height as u64 * self.w as u64 + self.h as u64 / 2) / self.h as u64).max(1) as u32
    }

    fn height(self, width: u32) -> u32 {
        ((width as u64 * self.h as u64 + self.w as u64 / 2) / self.w as u64).max(1) as u32
    }

    /// Whether `size` has this shape, within [`RATIO_SLACK`].
    fn matches(self, (w, h): (u32, u32)) -> bool {
        let want = self.w as f32 / self.h as f32;
        let got = w.max(1) as f32 / h.max(1) as f32;
        (got / want - 1.0).abs() <= RATIO_SLACK
    }

    /// The largest size of this shape inside `avail`.
    fn inside(self, (w, h): (u32, u32)) -> (u32, u32) {
        let by_height = self.width(h);
        if by_height <= w {
            (by_height, h)
        } else {
            (w, self.height(w).min(h))
        }
    }

    /// `size` reshaped to this shape, keeping its long side.
    fn reshape(self, (w, h): (u32, u32)) -> (u32, u32) {
        let long = w.max(h);
        if self.portrait() {
            (self.width(long), long)
        } else {
            (long, self.height(long))
        }
    }

    /// The smallest size of this shape whose short side is `min`.
    fn at_least(self, min: u32) -> (u32, u32) {
        if self.portrait() {
            (min, self.height(min))
        } else {
            (self.width(min), min)
        }
    }
}

/// What an activity asks of a size the compositor forces on its window, as Android asks it
/// of its screen: its orientation, when it fixes one, and its aspect ratio limits (long side
/// over short side, in thousandths; 0 when unset).
///
/// Android letterboxes for orientation only when the screen's orientation differs from the
/// requested one (`ActivityRecord.resolveFixedOrientationConfiguration`), and for aspect
/// ratio only beyond the limits (`resolveAspectRatioRestriction`): a portrait activity fills
/// a portrait phone of any ratio.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct Limits {
    orientation: Orientation,
    min: u32,
    max: u32,
}

impl Limits {
    /// The part of the forced `size` the activity fills; `None` when the orientation differs
    /// (the content then takes the lock's own shape).
    fn fill(self, (w, h): (u32, u32)) -> Option<(u32, u32)> {
        // Android's landscape is wider than tall; a square screen is portrait.
        let landscape = w > h;
        match self.orientation {
            Orientation::Portrait if landscape => return None,
            Orientation::Landscape if !landscape => return None,
            _ => {}
        }
        let (long, short) = (w.max(h) as u64, w.min(h).max(1) as u64);
        let long = if self.max >= 1000 {
            long.min(short * self.max as u64 / 1000)
        } else {
            long
        };
        let short = if self.min >= 1000 {
            short.min(long * 1000 / self.min as u64)
        } else {
            short
        };
        let (long, short) = (long.max(1) as u32, short.max(1) as u32);
        Some(if landscape {
            (long, short)
        } else {
            (short, long)
        })
    }

    fn turned(self) -> Limits {
        let orientation = match self.orientation {
            Orientation::Any => Orientation::Any,
            Orientation::Portrait => Orientation::Landscape,
            Orientation::Landscape => Orientation::Portrait,
        };
        Limits {
            orientation,
            ..self
        }
    }
}

/// What keeps a window's shape. Sizes in dp.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub(super) enum Lock {
    /// Any size.
    #[default]
    Free,
    /// This shape; any size.
    Ratio(Ratio),
    /// The Auto mode's lock of an activity that fixes its orientation, limits its aspect
    /// ratio or is not resizeable: this shape while the window floats; a forced size as
    /// Android treats its screen.
    Auto(Ratio, Limits),
    /// This size.
    Size(u32, u32),
}

impl Lock {
    /// The lock a quarter turn away (the user rotated the window): width and height swap.
    pub(super) fn turned(self) -> Lock {
        match self {
            Lock::Free => Lock::Free,
            Lock::Ratio(r) => Lock::Ratio(Ratio { w: r.h, h: r.w }),
            Lock::Auto(r, l) => Lock::Auto(Ratio { w: r.h, h: r.w }, l.turned()),
            Lock::Size(w, h) => Lock::Size(h, w),
        }
    }
}

/// Whether an activity of `shape` fixes its orientation, so the user can't rotate it.
pub(super) fn fixes_orientation(shape: Option<Shape>) -> bool {
    shape.is_some_and(|s| orientation(s.orientation) != Orientation::Any)
}

/// The lock `policy` gives a window showing an activity of `shape` (`None` until one is
/// shown). An explicit ratio or size turns with the activity's requested orientation; Auto
/// locks only an activity that fixes its orientation, limits its aspect ratio or is not
/// resizeable, to the default preset's shape turned and clamped to what it asks
/// ([`Lock::Auto`]). A key mapping's ratio wins over all of it, as it is: its points were
/// placed on content of exactly that shape.
pub(super) fn resolve(policy: Policy, shape: Option<Shape>) -> Lock {
    if let Some(keys) = policy.keys {
        return Lock::Ratio(Ratio::of(keys));
    }
    let o = shape.map_or(Orientation::Any, |s| orientation(s.orientation));
    match policy.mode {
        SizeMode::Resizable => Lock::Free,
        SizeMode::Size(w, h) => {
            let r = Ratio::of((w, h)).turned(o);
            Lock::Size(r.w, r.h)
        }
        SizeMode::Ratio(w, h) => Lock::Ratio(Ratio::of((w, h)).turned(o)),
        SizeMode::Auto => {
            let Some(s) = shape else {
                return Lock::Free;
            };
            let limited = s.min_aspect >= 1.0 || s.max_aspect >= 1.0;
            if o == Orientation::Any && !limited && s.resizeable {
                return Lock::Free;
            }
            let base = Ratio::of(policy.defaults.size);
            let o = match o {
                Orientation::Any if base.portrait() => Orientation::Portrait,
                Orientation::Any => Orientation::Landscape,
                o => o,
            };
            let mut aspect = base.aspect();
            if s.max_aspect >= 1.0 {
                aspect = aspect.min(s.max_aspect);
            }
            if s.min_aspect >= 1.0 {
                aspect = aspect.max(s.min_aspect);
            }
            let r = if aspect == base.aspect() {
                base
            } else {
                Ratio {
                    w: (aspect * 1000.0).round() as u32,
                    h: 1000,
                }
            };
            let milli = |a: f32| {
                if a >= 1.0 {
                    (a * 1000.0).round() as u32
                } else {
                    0
                }
            };
            let limits = Limits {
                orientation: orientation(s.orientation),
                min: milli(s.min_aspect),
                max: milli(s.max_aspect),
            };
            Lock::Auto(r.turned(o), limits)
        }
    }
}

/// The size in dp a window opens at: its locked size, else its remembered size (when the
/// defaults remember sizes) or the default preset, reshaped to a locked ratio.
pub(super) fn initial_dp(
    lock: Lock,
    defaults: WindowDefaults,
    remembered: Option<(u32, u32)>,
) -> (u32, u32) {
    let base = remembered
        .filter(|_| defaults.remember)
        .unwrap_or(defaults.size);
    match lock {
        Lock::Free => base,
        Lock::Ratio(r) | Lock::Auto(r, _) => r.reshape(base),
        Lock::Size(w, h) => (w, h),
    }
}

/// Room (logical px) a new window leaves on its output for the desktop's panels and its title
/// bar, as Wayland tells clients no work area: GNOME's top bar (32) or a Plasma panel (44-52)
/// plus a server-side title bar (30-46).
const DESKTOP_MARGIN: (u32, u32) = (32, 96);

/// A new window's `size` (logical) scaled down, keeping its shape, to fit `output` (its
/// logical size) less [`DESKTOP_MARGIN`], but no smaller than `min` on its short side. A size
/// that fits is kept.
pub(super) fn fit_output(size: (u32, u32), output: (u32, u32), min: u32) -> (u32, u32) {
    let room = (
        output.0.saturating_sub(DESKTOP_MARGIN.0).max(min),
        output.1.saturating_sub(DESKTOP_MARGIN.1).max(min),
    );
    if size.0 <= room.0 && size.1 <= room.1 {
        return size;
    }
    let ratio = Ratio::of(size);
    let fitted = ratio.inside(room);
    let short = fitted.0.min(fitted.1);
    if short >= min {
        fitted
    } else {
        ratio.at_least(min)
    }
}

/// A lock in logical units (Wayland surface coordinates), for one density factor.
#[derive(Debug, Clone, Copy, PartialEq, Eq, Default)]
pub(super) enum Logical {
    #[default]
    Free,
    Ratio(Ratio),
    Auto(Ratio, Limits),
    Size(u32, u32),
}

impl Logical {
    pub(super) fn of(lock: Lock, dp_to_logical: impl Fn(u32) -> u32) -> Logical {
        match lock {
            Lock::Free => Logical::Free,
            Lock::Ratio(r) => Logical::Ratio(r),
            Lock::Auto(r, l) => Logical::Auto(r, l),
            Lock::Size(w, h) => Logical::Size(dp_to_logical(w), dp_to_logical(h)),
        }
    }

    /// `xdg_toplevel` min and max size (0 = none) for a smallest side of `min`.
    pub(super) fn hints(self, min: u32) -> ((u32, u32), (u32, u32)) {
        match self {
            Logical::Free => ((min, min), (0, 0)),
            Logical::Ratio(r) | Logical::Auto(r, _) => (r.at_least(min), (0, 0)),
            Logical::Size(w, h) => ((w, h), (w, h)),
        }
    }

    /// The size a floating window takes when its lock changes (the app turned, or its first
    /// activity has a lock), from `current`: `None` when it keeps its size.
    pub(super) fn relock(self, current: (u32, u32), min: u32) -> Option<(u32, u32)> {
        let size = match self {
            Logical::Free => return None,
            Logical::Ratio(r) | Logical::Auto(r, _) if r.matches(current) => return None,
            Logical::Ratio(r) | Logical::Auto(r, _) => at_least(r.reshape(current), r, min),
            Logical::Size(w, h) => (w, h),
        };
        (size != current).then_some(size)
    }
}

/// A configure, as far as sizing cares.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) struct Proposal {
    /// The proposed size; `None`: the client chooses.
    pub size: Option<(u32, u32)>,
    /// The compositor holds the window at `size` (maximized, fullscreen, tiled, or it
    /// ignored our answer).
    pub forced: bool,
    /// The user is resizing the window interactively.
    pub resizing: bool,
    /// The user dragged the forced window to `size` ([`Chosen`]): a locked ratio gives way.
    pub chosen: bool,
}

/// How a window answers a configure. Logical sizes.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(super) enum Fit {
    /// The window, and its content, take this size.
    Window((u32, u32)),
    /// The window takes `outer`; the content is `content`, with bars around it.
    Letterbox {
        outer: (u32, u32),
        content: (u32, u32),
    },
    /// The window takes `outer` and shows only `rect` (x, y, width, height) of a larger
    /// `content`, centered: a dialog that is its task's root ([`crop`]).
    Crop {
        outer: (u32, u32),
        content: (u32, u32),
        rect: [u32; 4],
    },
}

impl Fit {
    /// The content's offset in the window (negative when cropped). Letterboxed content sits
    /// where AOSP's defaults put it (`ActivityRecord.updateResolvedBoundsPosition`, offset =
    /// ceil(free space x multiplier)): `config_letterboxHorizontalPositionMultiplier` 0.5
    /// (centered) and `config_letterboxVerticalPositionMultiplier` 0.0 (at the top).
    pub(super) fn offset(self) -> (i32, i32) {
        let centered = |outer: u32, inner: u32| (outer as i32 - inner as i32) / 2;
        match self {
            Fit::Window(_) => (0, 0),
            Fit::Letterbox { outer, content } => ((outer.0 as i32 - content.0 as i32 + 1) / 2, 0),
            Fit::Crop { outer, rect, .. } => (
                centered(outer.0, rect[2]) - rect[0] as i32,
                centered(outer.1, rect[3]) - rect[1] as i32,
            ),
        }
    }

    pub(super) fn content(self) -> (u32, u32) {
        match self {
            Fit::Window(size) => size,
            Fit::Letterbox { content, .. } | Fit::Crop { content, .. } => content,
        }
    }

    /// The window's own size.
    pub(super) fn outer(self) -> (u32, u32) {
        match self {
            Fit::Window(size) => size,
            Fit::Letterbox { outer, .. } | Fit::Crop { outer, .. } => outer,
        }
    }
}

/// The answer of a window showing only `rect` of its `content` (a dialog that is its task's
/// root) to `p`: the window is the rect's size, unless the compositor forces another, where
/// the rect is centered. The content, the display the app sees, keeps its size whatever the
/// window's: the dialog is measured against it as on a phone.
pub(super) fn crop(p: Proposal, content: (u32, u32), rect: [u32; 4]) -> Fit {
    let outer = match p.size {
        Some(size) if p.forced => size,
        _ => (rect[2].max(1), rect[3].max(1)),
    };
    Fit::Crop {
        outer,
        content,
        rect,
    }
}

/// The answer of a window locked by `lock`, now `current` in size, to `p`; `min` is its
/// smallest side.
pub(super) fn fit(lock: Logical, p: Proposal, current: (u32, u32), min: u32) -> Fit {
    let Some(size) = p.size else {
        // The client chooses: keep the size, reshaped to the lock.
        return Fit::Window(lock.relock(current, min).unwrap_or(current));
    };
    if p.forced {
        let content = match lock {
            Logical::Free => size,
            Logical::Ratio(r) if r.matches(size) || p.chosen => size,
            Logical::Ratio(r) => r.inside(size),
            Logical::Auto(_, _) if p.chosen => size,
            Logical::Auto(r, l) => l.fill(size).unwrap_or_else(|| r.inside(size)),
            Logical::Size(w, h) if w <= size.0 && h <= size.1 => (w, h),
            Logical::Size(w, h) => Ratio::of((w, h)).inside(size),
        };
        return if content == size {
            Fit::Window(size)
        } else {
            Fit::Letterbox {
                outer: size,
                content,
            }
        };
    }
    Fit::Window(match lock {
        Logical::Free => size,
        Logical::Size(w, h) => (w, h),
        Logical::Ratio(r) | Logical::Auto(r, _) if r.matches(size) => size,
        Logical::Ratio(r) | Logical::Auto(r, _) if p.resizing => {
            at_least(drag(r, size, current), r, min)
        }
        Logical::Ratio(r) | Logical::Auto(r, _) => at_least(r.inside(size), r, min),
    })
}

/// The size of shape `r` that follows an interactive resize from `current` to `size`: the
/// side that changed more (relative to its length) drives.
fn drag(r: Ratio, size: (u32, u32), current: (u32, u32)) -> (u32, u32) {
    let change = |to: u32, from: u32| to.abs_diff(from) as f32 / from.max(1) as f32;
    if change(size.0, current.0) >= change(size.1, current.1) {
        (size.0, r.height(size.0))
    } else {
        (r.width(size.1), size.1)
    }
}

/// `size` grown to `r`'s minimum when its short side is under `min`.
fn at_least(size: (u32, u32), r: Ratio, min: u32) -> (u32, u32) {
    if size.0.min(size.1) < min {
        r.at_least(min)
    } else {
        size
    }
}

/// Tells whether a compositor that sets no tiled state still forces a floating window's size
/// (tiling or scrolling compositors that ignore the answer): it proposed a size, we answered
/// with another one and showed it, and it proposed the same size again.
#[derive(Debug, Default)]
pub(super) struct Negotiation {
    proposed: Option<(u32, u32)>,
    answered: Option<(u32, u32)>,
    /// A frame at `answered` reached the screen since it was answered.
    shown: bool,
    forced: bool,
}

impl Negotiation {
    /// Whether the floating proposal `size` is in fact forced.
    pub(super) fn forced(&mut self, size: Option<(u32, u32)>, resizing: bool) -> bool {
        let Some(size) = size.filter(|_| !resizing) else {
            self.proposed = None;
            self.forced = false;
            return false;
        };
        if self.proposed == Some(size) {
            if self.shown && self.answered.is_some_and(|a| a != size) {
                self.forced = true;
            }
        } else {
            self.proposed = Some(size);
            self.forced = false;
        }
        self.forced
    }

    /// The window took `size`.
    pub(super) fn answered(&mut self, size: (u32, u32)) {
        if self.answered != Some(size) {
            self.answered = Some(size);
            self.shown = false;
        }
    }

    /// A frame callback fired: the last answer is on screen.
    pub(super) fn frame(&mut self) {
        self.shown = true;
    }
}

/// Tells whether the user chose the size of a window the compositor holds on all four tiled
/// edges. Hyprland sends all four tiled states and the maximized state to every mapped
/// window, its floating ones too (to keep clients from drawing their own decorations), and
/// keeps each window at the size it proposed whatever the client answers: a floating window
/// there looks like a tiled or maximized one, and a ratio-locked app could never get rid of
/// its bars. What shows the user sizing it is an interactive resize (the `resizing` state),
/// which no compositor runs on a window it really holds maximized. The size dragged to stays
/// chosen until the compositor proposes another one without a drag (a layout change, a move
/// to another workspace); fullscreen configures leave it as it was, for the window's return.
/// Windows without all four tiled states (floating ones, GNOME's and KDE's edge tiling)
/// never count as chosen.
#[derive(Debug, Default)]
pub(super) struct Chosen(Option<(u32, u32)>);

impl Chosen {
    /// Takes a configure of `size`; `all_tiled`: its four tiled states. Returns whether the
    /// user chose `size`.
    pub(super) fn configure(
        &mut self,
        size: Option<(u32, u32)>,
        resizing: bool,
        all_tiled: bool,
        fullscreen: bool,
    ) -> bool {
        if fullscreen {
            return false;
        }
        match size {
            Some(size) if all_tiled && resizing => self.0 = Some(size),
            Some(size) if all_tiled && self.0 == Some(size) => {}
            // The client chooses: nothing to give way to, and nothing proposed in its place.
            None if all_tiled => return false,
            _ => self.0 = None,
        }
        self.0.is_some()
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const PORTRAIT: i32 = 1;
    const LANDSCAPE: i32 = 0;
    const SENSOR_LANDSCAPE: i32 = 6;
    const UNSPECIFIED: i32 = -1;

    fn shape(orientation: i32) -> Shape {
        Shape {
            orientation,
            min_aspect: 0.0,
            max_aspect: 0.0,
            resizeable: true,
        }
    }

    fn policy(mode: SizeMode) -> Policy {
        Policy {
            mode,
            own: true,
            defaults: WindowDefaults::default(),
            keys: None,
        }
    }

    fn ratio(w: u32, h: u32) -> Lock {
        Lock::Ratio(Ratio { w, h })
    }

    fn auto_lock(w: u32, h: u32, orientation: Orientation, min: u32, max: u32) -> Lock {
        Lock::Auto(
            Ratio { w, h },
            Limits {
                orientation,
                min,
                max,
            },
        )
    }

    use Orientation::{Any, Landscape, Portrait};

    #[test]
    fn auto_follows_the_manifest() {
        let auto = policy(SizeMode::Auto);
        assert_eq!(resolve(auto, None), Lock::Free);
        assert_eq!(resolve(auto, Some(shape(UNSPECIFIED))), Lock::Free);
        // Orientation: the default preset's shape (450x800), turned.
        assert_eq!(
            resolve(auto, Some(shape(PORTRAIT))),
            auto_lock(450, 800, Portrait, 0, 0)
        );
        assert_eq!(
            resolve(auto, Some(shape(LANDSCAPE))),
            auto_lock(800, 450, Landscape, 0, 0)
        );
        assert_eq!(
            resolve(auto, Some(shape(SENSOR_LANDSCAPE))),
            auto_lock(800, 450, Landscape, 0, 0)
        );
        // Not resizeable: the preset's own shape.
        let fixed = Shape {
            resizeable: false,
            ..shape(UNSPECIFIED)
        };
        assert_eq!(resolve(auto, Some(fixed)), auto_lock(450, 800, Any, 0, 0));
        // An aspect limit clamps the preset's 1.78.
        let max = Shape {
            max_aspect: 1.6,
            ..shape(LANDSCAPE)
        };
        assert_eq!(
            resolve(auto, Some(max)),
            auto_lock(1600, 1000, Landscape, 0, 1600)
        );
        let min = Shape {
            min_aspect: 2.4,
            ..shape(PORTRAIT)
        };
        assert_eq!(
            resolve(auto, Some(min)),
            auto_lock(1000, 2400, Portrait, 2400, 0)
        );
        // A landscape default preset gives orientation-free locks its landscape shape.
        let wide = Policy {
            mode: SizeMode::Auto,
            own: false,
            defaults: WindowDefaults {
                size: (1024, 576),
                ..WindowDefaults::default()
            },
            keys: None,
        };
        // A key mapping's ratio wins over the mode and the activity's orientation, unturned.
        let mapped = Policy {
            keys: Some((16, 9)),
            ..policy(SizeMode::Size(450, 800))
        };
        assert_eq!(resolve(mapped, Some(shape(PORTRAIT))), ratio(16, 9));
        assert_eq!(resolve(mapped, None), ratio(16, 9));
        assert_eq!(resolve(wide, Some(fixed)), auto_lock(1024, 576, Any, 0, 0));
        assert_eq!(
            resolve(wide, Some(shape(PORTRAIT))),
            auto_lock(576, 1024, Portrait, 0, 0)
        );
    }

    #[test]
    fn the_app_mode_wins_and_turns_with_the_activity() {
        let r = policy(SizeMode::Ratio(9, 16));
        assert_eq!(resolve(r, None), ratio(9, 16));
        assert_eq!(resolve(r, Some(shape(LANDSCAPE))), ratio(16, 9));
        assert_eq!(resolve(r, Some(shape(UNSPECIFIED))), ratio(9, 16));
        let s = policy(SizeMode::Size(400, 700));
        assert_eq!(resolve(s, Some(shape(LANDSCAPE))), Lock::Size(700, 400));
        assert_eq!(
            resolve(policy(SizeMode::Resizable), Some(shape(PORTRAIT))),
            Lock::Free
        );
    }

    #[test]
    fn rotating_swaps_the_lock_unless_the_activity_fixes_its_orientation() {
        assert_eq!(ratio(16, 9).turned(), ratio(9, 16));
        assert_eq!(
            auto_lock(16, 9, Any, 0, 0).turned(),
            auto_lock(9, 16, Any, 0, 0)
        );
        assert_eq!(Lock::Size(300, 400).turned(), Lock::Size(400, 300));
        assert_eq!(Lock::Free.turned(), Lock::Free);
        assert!(fixes_orientation(Some(shape(PORTRAIT))));
        assert!(fixes_orientation(Some(shape(SENSOR_LANDSCAPE))));
        assert!(!fixes_orientation(Some(shape(UNSPECIFIED))));
        assert!(!fixes_orientation(None));
    }

    #[test]
    fn opening_size_follows_mode_then_memory_then_default() {
        let d = WindowDefaults::default();
        let forget = WindowDefaults {
            remember: false,
            ..d
        };
        assert_eq!(initial_dp(Lock::Free, d, None), (450, 800));
        assert_eq!(initial_dp(Lock::Free, d, Some((600, 500))), (600, 500));
        assert_eq!(initial_dp(Lock::Free, forget, Some((600, 500))), (450, 800));
        assert_eq!(
            initial_dp(Lock::Size(300, 300), d, Some((600, 500))),
            (300, 300)
        );
        // A ratio keeps the long side.
        assert_eq!(initial_dp(ratio(16, 9), d, None), (800, 450));
        assert_eq!(initial_dp(ratio(3, 4), d, Some((600, 500))), (450, 600));
        let tablet = WindowDefaults {
            size: (720, 960),
            ..WindowDefaults::default()
        };
        assert_eq!(initial_dp(Lock::Free, tablet, None), (720, 960));
    }

    #[test]
    fn opening_size_fits_the_output_keeping_its_shape() {
        // An 800 px tall screen (a VM) takes a 450x800 window down to 396x704.
        assert_eq!(fit_output((450, 800), (1280, 800), 220), (396, 704));
        // Fitting sizes stay; a wide window is bounded by width.
        assert_eq!(fit_output((450, 800), (1920, 1080), 220), (450, 800));
        assert_eq!(fit_output((1600, 900), (1280, 1024), 220), (1248, 702));
        // Never below the minimum short side.
        assert_eq!(fit_output((450, 800), (300, 300), 220), (220, 391));
    }

    fn floating(size: Option<(u32, u32)>) -> Proposal {
        Proposal {
            size,
            forced: false,
            resizing: false,
            chosen: false,
        }
    }

    const R169: Logical = Logical::Ratio(Ratio { w: 16, h: 9 });

    #[test]
    fn floating_windows_answer_with_the_ratio() {
        // 0x0: the client chooses; it keeps its long side.
        assert_eq!(
            fit(R169, floating(None), (420, 900), 200),
            Fit::Window((900, 506))
        );
        assert_eq!(
            fit(R169, floating(None), (800, 450), 200),
            Fit::Window((800, 450))
        );
        // A proposal: the largest 16:9 inside it.
        assert_eq!(
            fit(R169, floating(Some((1000, 1000))), (800, 450), 200),
            Fit::Window((1000, 563))
        );
        // Interactive resize: the dragged side drives, the other follows.
        let drag = |size| Proposal {
            size: Some(size),
            forced: false,
            resizing: true,
            chosen: false,
        };
        assert_eq!(
            fit(R169, drag((900, 450)), (800, 450), 200),
            Fit::Window((900, 506))
        );
        assert_eq!(
            fit(R169, drag((800, 600)), (800, 450), 200),
            Fit::Window((1067, 600))
        );
        // Never under the minimum (short side 200).
        assert_eq!(
            fit(R169, drag((100, 450)), (800, 450), 200),
            Fit::Window((356, 200))
        );
        // A locked size ignores proposals; free windows take them.
        let size = Logical::Size(300, 500);
        assert_eq!(
            fit(size, floating(Some((900, 900))), (300, 500), 200),
            Fit::Window((300, 500))
        );
        assert_eq!(
            fit(Logical::Free, floating(Some((900, 700))), (300, 500), 200),
            Fit::Window((900, 700))
        );
    }

    #[test]
    fn forced_sizes_letterbox_unless_the_ratio_nearly_fits() {
        let forced = |size| Proposal {
            size: Some(size),
            forced: true,
            resizing: false,
            chosen: false,
        };
        let f = fit(R169, forced((420, 900)), (420, 900), 200);
        assert_eq!(
            f,
            Fit::Letterbox {
                outer: (420, 900),
                content: (420, 236)
            }
        );
        // At the top, as Android places it.
        assert_eq!(f.offset(), (0, 0));
        // 420x900 is within 2% of 9:19.5: no bars.
        let phone = Logical::Ratio(Ratio { w: 9, h: 19 });
        assert_eq!(
            fit(phone, forced((420, 900)), (1, 1), 200),
            Fit::Window((420, 900))
        );
        // A locked size sits at its size, centered across at the top (an odd gap rounds
        // right, as Android's ceil does), or shrinks to fit keeping its shape.
        let size = Logical::Size(300, 500);
        assert_eq!(
            fit(size, forced((1001, 800)), (300, 500), 200).offset(),
            (351, 0)
        );
        assert_eq!(
            fit(size, forced((1000, 400)), (300, 500), 200).content(),
            (240, 400)
        );
        assert_eq!(
            fit(Logical::Free, forced((1000, 400)), (1, 1), 200),
            Fit::Window((1000, 400))
        );
    }

    #[test]
    fn auto_letterboxes_a_forced_size_only_where_android_would() {
        let forced = |size| Proposal {
            size: Some(size),
            forced: true,
            resizing: false,
            chosen: false,
        };
        let logical = |lock| Logical::of(lock, |dp| dp);
        // A portrait activity fills a portrait screen of any ratio (TikTok at 9:19.5).
        let portrait = logical(auto_lock(450, 800, Portrait, 0, 0));
        assert_eq!(
            fit(portrait, forced((270, 585)), (270, 585), 200),
            Fit::Window((270, 585))
        );
        // A landscape screen: the lock's shape, centered.
        assert_eq!(
            fit(portrait, forced((900, 420)), (1, 1), 200),
            Fit::Letterbox {
                outer: (900, 420),
                content: (236, 420)
            }
        );
        // Not resizeable without limits: any screen.
        let fixed = logical(auto_lock(450, 800, Any, 0, 0));
        assert_eq!(
            fit(fixed, forced((900, 420)), (1, 1), 200),
            Fit::Window((900, 420))
        );
        // Aspect limits cut the long side (max) or the short side (min).
        let max = logical(auto_lock(1000, 2000, Any, 0, 2000));
        assert_eq!(
            fit(max, forced((420, 900)), (1, 1), 200).content(),
            (420, 840)
        );
        let min = logical(auto_lock(1000, 2400, Any, 2400, 0));
        assert_eq!(
            fit(min, forced((420, 900)), (1, 1), 200).content(),
            (375, 900)
        );
        // A size the user chose is the content's.
        let chosen = Proposal {
            chosen: true,
            ..forced((900, 420))
        };
        assert_eq!(fit(portrait, chosen, (1, 1), 200), Fit::Window((900, 420)));
    }

    #[test]
    fn a_size_the_user_dragged_a_held_window_to_is_the_apps() {
        let mut c = Chosen::default();
        let (tiled, floating) = (true, false);
        // Hyprland (all four tiled states, maximized too): a window on a floating workspace
        // opens and is sized without a drag: still the compositor's size.
        assert!(!c.configure(Some((1024, 680)), false, tiled, false));
        // The user drags it, and lets go: chosen, the drag's last size.
        assert!(c.configure(Some((900, 700)), true, tiled, false));
        assert!(c.configure(Some((1100, 640)), true, tiled, false));
        assert!(c.configure(Some((1100, 640)), false, tiled, false));
        // Focus changes keep it; fullscreen it isn't, and back at the size it is again.
        assert!(c.configure(Some((1100, 640)), false, tiled, false));
        assert!(!c.configure(Some((1600, 1000)), false, tiled, true));
        assert!(c.configure(Some((1100, 640)), false, tiled, false));
        // The layout proposes another size (tiled again, another workspace): held.
        assert!(!c.configure(Some((1600, 1000)), false, tiled, false));
        assert!(!c.configure(Some((1100, 640)), false, tiled, false));
        // GNOME and KDE edge tiling (three edges) and floating windows never count.
        assert!(!c.configure(Some((800, 1000)), true, floating, false));
        assert!(!c.configure(Some((800, 1000)), false, floating, false));
        // A ratio-locked window takes the chosen size whole; the lock still letterboxes a
        // size it didn't choose, and a locked size keeps its size.
        let chosen = |size, chosen| Proposal {
            size: Some(size),
            forced: true,
            resizing: false,
            chosen,
        };
        assert_eq!(
            fit(R169, chosen((700, 900), true), (800, 450), 200),
            Fit::Window((700, 900))
        );
        assert_eq!(
            fit(R169, chosen((700, 900), false), (800, 450), 200).content(),
            (700, 394)
        );
        assert_eq!(
            fit(
                Logical::Size(300, 500),
                chosen((700, 900), true),
                (300, 500),
                200
            )
            .content(),
            (300, 500)
        );
    }

    #[test]
    fn a_cropped_window_is_its_rect_unless_forced() {
        let rect = [40, 300, 353, 168];
        let fit = crop(floating(Some((450, 800))), (450, 800), rect);
        assert_eq!(fit.outer(), (353, 168));
        assert_eq!(fit.content(), (450, 800));
        assert_eq!(fit.offset(), (-40, -300));
        assert_eq!(crop(floating(None), (450, 800), rect).outer(), (353, 168));
        // A forced size centers the rect in it.
        let held = Proposal {
            forced: true,
            ..floating(Some((600, 1000)))
        };
        let fit = crop(held, (450, 800), rect);
        assert_eq!(fit.outer(), (600, 1000));
        assert_eq!(fit.offset(), (123 - 40, 416 - 300));
    }

    #[test]
    fn hints_and_relock() {
        assert_eq!(Logical::Free.hints(200), ((200, 200), (0, 0)));
        assert_eq!(R169.hints(200), ((356, 200), (0, 0)));
        assert_eq!(Logical::Size(300, 500).hints(200), ((300, 500), (300, 500)));
        // Turning a 16:9 window to 9:16 keeps its long side.
        let r916 = Logical::Ratio(Ratio { w: 9, h: 16 });
        assert_eq!(r916.relock((800, 450), 200), Some((450, 800)));
        assert_eq!(R169.relock((800, 450), 200), None);
        assert_eq!(Logical::Free.relock((800, 450), 200), None);
    }

    #[test]
    fn a_compositor_that_ignores_answers_forces_its_size() {
        let mut n = Negotiation::default();
        // Proposed 1000x1000, answered 1000x563, shown, proposed again: forced.
        assert!(!n.forced(Some((1000, 1000)), false));
        n.answered((1000, 563));
        assert!(!n.forced(Some((1000, 1000)), false), "not shown yet");
        n.frame();
        assert!(n.forced(Some((1000, 1000)), false));
        n.answered((1000, 1000));
        assert!(
            n.forced(Some((1000, 1000)), false),
            "stays forced while it insists"
        );
        // A new size (or the client's choice) starts over.
        assert!(!n.forced(Some((800, 800)), false));
        assert!(!n.forced(None, false));
        // A compositor that takes the answer proposes it back: never forced.
        let mut kwin = Negotiation::default();
        assert!(!kwin.forced(None, false));
        kwin.answered((900, 506));
        kwin.frame();
        assert!(!kwin.forced(Some((900, 506)), false));
        assert!(!kwin.forced(Some((900, 506)), false));
        // Interactive resizes never count.
        let mut drag = Negotiation::default();
        drag.answered((900, 506));
        drag.frame();
        assert!(!drag.forced(Some((950, 506)), true));
        assert!(!drag.forced(Some((950, 506)), true));
    }
}
