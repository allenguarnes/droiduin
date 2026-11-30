//! The title bar's Foldable preview (size menu, off by default, never stored): the window
//! takes a book-style foldable's inner screen size and the framework hears of a hinge across
//! its middle, so Jetpack WindowManager reports a `FoldingFeature` (type fold, flat or
//! half-opened) as a Pixel Fold-style device does. Turning it off, or choosing a size mode,
//! returns the window to its mode.
//!
//! The size is the Pixel Fold's inner display (2208 × 1840 px at 420 dpi, its natural
//! orientation landscape with a vertical fold), and turns with the shown activity's
//! orientation and the size menu's Rotate like any locked size; the framework puts the hinge
//! across the longer side's middle (`droiduin.app.TaskLayout`).

use settings::SizeMode;

use super::{Display, Event, WindowId, caption, sizing};

/// The inner screen's size in dp: 2208 × 1840 px at 420 dpi.
const SIZE_DP: (u32, u32) = (841, 701);

/// The hinge's posture.
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(in crate::display) enum Posture {
    Flat,
    HalfOpened,
}

impl Posture {
    /// The framework's code: 1 flat, 2 half-opened (0 is no fold).
    pub(in crate::display) fn code(fold: Option<Posture>) -> u8 {
        match fold {
            None => 0,
            Some(Posture::Flat) => 1,
            Some(Posture::HalfOpened) => 2,
        }
    }
}

/// The policy a window of `policy` follows while `fold` is on: the inner screen's size.
pub(in crate::display) fn policy(policy: sizing::Policy, fold: Option<Posture>) -> sizing::Policy {
    match fold {
        Some(_) => sizing::Policy {
            mode: SizeMode::Size(SIZE_DP.0, SIZE_DP.1),
            ..policy
        },
        None => policy,
    }
}

impl Display {
    /// Turns toplevel `id`'s Foldable preview on with `fold`'s posture, or off (`None`). The
    /// framework never hears of a hinge at a size it doesn't belong to: turned on, the window
    /// takes its new size before the hinge comes; turned off, the hinge goes first. Turned on
    /// or off, the app restarts at the new size ([`Event::Restart`]); a posture change is a
    /// live one, as a foldable's hinge.
    pub(in crate::display) fn set_fold(&mut self, id: WindowId, fold: Option<Posture>) {
        let Some(w) = self.state.win_mut(id) else {
            return;
        };
        if w.fold == fold {
            return;
        }
        let resize = w.fold.is_none() != fold.is_none();
        w.fold = fold;
        if resize {
            self.state.events.push_back(Event::Restart { window: id });
            let Some(w) = self.state.win_mut(id) else {
                return;
            };
            // A preview size turns from its natural landscape, as a rotated one does.
            w.rotated = false;
            let mode = w.policy.mode;
            if let Some(d) = &mut w.decor {
                d.set_label(match fold {
                    Some(_) => "Foldable".into(),
                    None => caption::menu::bar_label(mode, false),
                });
            }
            self.state.redecorate(id);
        }
        if crate::run::verbose() {
            eprintln!("I/droiduin: window {id}: foldable preview {fold:?}");
        }
        let event = Event::Fold {
            window: id,
            posture: Posture::code(fold),
        };
        if resize && fold.is_some() {
            self.relock(id, true, None, "foldable preview");
            self.state.events.push_back(event);
        } else {
            self.state.events.push_back(event);
            if resize {
                self.relock(id, true, None, "foldable preview");
            }
        }
        self.flush_chrome();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn the_preview_locks_the_inner_screen_size() {
        let own = sizing::Policy {
            mode: SizeMode::Ratio(9, 16),
            own: true,
            ..Default::default()
        };
        assert_eq!(policy(own, None), own);
        let folded = policy(own, Some(Posture::HalfOpened));
        assert_eq!(folded.mode, SizeMode::Size(841, 701));
        assert!(folded.own);
        assert_eq!(sizing::resolve(folded, None), sizing::Lock::Size(841, 701));
        assert_eq!(Posture::code(None), 0);
        assert_eq!(Posture::code(Some(Posture::Flat)), 1);
        assert_eq!(Posture::code(Some(Posture::HalfOpened)), 2);
    }
}
