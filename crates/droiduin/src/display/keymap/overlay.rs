//! The key mapping overlay of a window: what its editor or its layout shows (`paint` draws
//! it), recorded into a picture in the content's px that the render thread draws over each
//! frame (`Renderer::set_cover`), again whenever the window's size, the editor or the
//! settings change. The editor's toolbar and help take the chrome's colors (night mode).

use settings::{
    MouseLook, PadStick,
    keymap::{
        Macro,
        gesture::{Step, Wheel},
        key_label,
    },
};

use super::{editor::Outcome, paint};
use crate::display::{Display, State, WindowId, metrics::SCALE_DENOM};

impl State {
    /// Window `id`'s overlay is to be recorded again.
    pub(in crate::display) fn keys_stale(&mut self, id: WindowId) {
        if !self.keys.stale.contains(&id) {
            self.keys.stale.push(id);
        }
    }

    /// The pointer is on window `id`'s chrome, off its content: its editor's toolbar has no
    /// button under it.
    pub(in crate::display) fn keys_unhover(&mut self, id: WindowId) {
        if let Some((_, editor)) = self.keys.editor.as_mut().filter(|(w, _)| *w == id)
            && editor.unhover() == Outcome::Changed
        {
            self.keys_stale(id);
        }
    }

    /// What is drawn over window `id`'s content: its editor, or the bound keys as hints.
    fn key_look(&self, id: WindowId) -> Option<paint::Look> {
        let size = self.key_area(id);
        let name = |key: i32| {
            if key == 0 {
                String::new()
            } else {
                key_label(key)
            }
        };
        let marker = |t: settings::KeyTap, selected| paint::Marker {
            at: (t.x * size.0, t.y * size.1),
            label: name(t.key),
            selected,
        };
        let stick = |s: settings::Joystick, next: Option<usize>, selected| {
            let (at, radius) = s.place(size);
            paint::Stick {
                at,
                radius,
                keys: s.keys.map(name),
                pad: s.pad.map_or("", PadStick::label),
                invert: s.invert,
                selected,
                next,
            }
        };
        let anchor = |l: MouseLook, selected| {
            let (at, reach) = l.place(size);
            paint::Anchor {
                at,
                reach,
                key: name(l.toggle),
                sensitivity: l.sensitivity,
                pad: l.pad.map_or("", PadStick::label),
                invert: l.invert,
                selected,
            }
        };
        let point = |(x, y): (f32, f32)| (x * size.0, y * size.1);
        let swipe = |s: settings::keymap::Swipe, selected| paint::Swipe {
            from: point(s.from),
            to: point(s.to),
            label: name(s.key),
            ms: s.ms,
            selected,
        };
        let pinch = |p: settings::keymap::Pinch, next: Option<usize>, selected| {
            let (at, radius) = p.place(size);
            paint::Pinch {
                at,
                radius,
                keys: p.keys.map(name),
                wheel: match p.wheel {
                    Wheel::Ctrl => "Ctrl + wheel",
                    Wheel::Plain => "Wheel",
                    Wheel::Off => "No wheel",
                },
                selected,
                next,
            }
        };
        let macro_ = |m: &Macro, open, removable| paint::Macro {
            label: name(m.key),
            steps: m
                .steps
                .iter()
                .filter_map(|s| match *s {
                    Step::Tap { x, y, .. } => Some(paint::Mark::Tap(point((x, y)))),
                    Step::Swipe { from, to, .. } => {
                        Some(paint::Mark::Swipe(point(from), point(to)))
                    }
                    Step::Wait(_) => None,
                })
                .collect(),
            open,
            removable,
        };
        if let Some((_, editor)) = self.keys.editor.as_ref().filter(|(w, _)| *w == id) {
            return Some(paint::Look {
                size,
                markers: editor.markers().map(|(t, s)| marker(t, s)).collect(),
                sticks: editor
                    .sticks()
                    .map(|(s, next)| stick(s, next, next.is_some()))
                    .collect(),
                anchor: editor.look().map(|(l, selected)| anchor(l, selected)),
                swipes: editor
                    .swipes()
                    .map(|(s, selected)| swipe(s, selected))
                    .collect(),
                pinch: editor
                    .pinch()
                    .map(|(p, next)| pinch(p, next, next.is_some())),
                macros: editor
                    .macros()
                    .map(|(m, open)| macro_(m, open, open && !editor.is_recording()))
                    .collect(),
                editing: Some(editor.chrome(self.theme(None))),
            });
        }
        if !self.takes_keys(id) {
            return None;
        }
        let (layout, hints) = crate::live_settings::key_mapping();
        let layout = layout.filter(|_| hints)?;
        Some(paint::Look {
            size,
            markers: layout.taps.iter().map(|t| marker(*t, false)).collect(),
            sticks: (layout.sticks.iter())
                .map(|s| stick(*s, None, false))
                .collect(),
            anchor: layout.look.map(|l| anchor(l, false)),
            swipes: layout.swipes.iter().map(|s| swipe(*s, false)).collect(),
            pinch: layout.pinch.map(|p| pinch(p, None, false)),
            macros: layout
                .macros
                .iter()
                .map(|m| macro_(m, false, false))
                .collect(),
            editing: None,
        })
    }
}

impl Display {
    /// Records the overlays of windows whose look changed and hands them to the render
    /// thread.
    pub(in crate::display) fn flush_keys(&mut self) {
        for id in std::mem::take(&mut self.state.keys.stale) {
            let look = self.state.key_look(id);
            let Some(w) = self.state.win_mut(id) else {
                continue;
            };
            if look.is_none() && !w.key_cover {
                continue;
            }
            w.key_cover = look.is_some();
            let scale = w.size.scale_120 as f32 / SCALE_DENOM as f32;
            let configured = w.configured;
            let picture = look.and_then(|l| paint::picture(&l, scale));
            self.renderer.set_cover(id, picture);
            if configured && let Some((size, layout)) = self.state.frame_target(id) {
                self.renderer.redraw(id, size, layout);
            }
        }
    }
}
