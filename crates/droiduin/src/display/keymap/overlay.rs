//! The key mapping overlay of a window: what its editor or its layout shows (`paint` draws
//! it), recorded into a picture in the content's px that the render thread draws over each
//! frame (`Renderer::set_cover`), again whenever the window's size, the editor or the
//! settings change.

use settings::{
    MouseLook, PadStick,
    keymap::{
        Macro,
        gesture::{Step, Wheel},
        key_label,
    },
};

use super::{editor::Mode, paint};
use crate::display::{Display, State, WindowId, metrics::SCALE_DENOM};

/// The editor's line of help.
fn help(mode: Mode) -> String {
    match mode {
        Mode::Editing => "Click to add a key, then press the key or controller button, or \
                          click it again for the mouse button. Joystick, Mouse look, Swipe, \
                          Pinch and Macro add those; select one and press its key. Drag to \
                          move, a ring to resize. Delete removes. Esc saves."
            .into(),
        Mode::Swipe => "Drag from where the swipe starts to where it ends, then press its \
                        key."
            .into(),
        Mode::Recording { steps, ms } => format!(
            "Recording a macro: click to tap, drag to swipe, at the pace it should play. \
             Undo takes back a step. Stop, then press its key. {steps} of {} steps, {:.1} of \
             {} s.",
            Macro::MAX_STEPS,
            ms as f32 / 1000.0,
            Macro::MAX_MS / 1000,
        ),
    }
}

impl State {
    /// Window `id`'s overlay is to be recorded again.
    pub(in crate::display) fn keys_stale(&mut self, id: WindowId) {
        if !self.keys.stale.contains(&id) {
            self.keys.stale.push(id);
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
        let macro_ = |m: &Macro, open| paint::Macro {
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
        };
        if let Some((_, editor)) = self.keys.editor.as_ref().filter(|(w, _)| *w == id) {
            return Some(paint::Look {
                size,
                markers: editor.markers().map(|(t, s)| marker(t, s)).collect(),
                stick: editor
                    .stick()
                    .map(|(s, next)| stick(s, next, next.is_some())),
                anchor: editor.look().map(|(l, selected)| anchor(l, selected)),
                swipes: editor
                    .swipes()
                    .map(|(s, selected)| swipe(s, selected))
                    .collect(),
                pinch: editor
                    .pinch()
                    .map(|(p, next)| pinch(p, next, next.is_some())),
                macros: editor.macros().map(|(m, open)| macro_(m, open)).collect(),
                editing: Some(paint::Chrome {
                    buttons: editor.buttons(),
                    pressed: editor.pressed(),
                    help: help(editor.mode()),
                }),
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
            stick: layout.stick.map(|s| stick(s, None, false)),
            anchor: layout.look.map(|l| anchor(l, false)),
            swipes: layout.swipes.iter().map(|s| swipe(*s, false)).collect(),
            pinch: layout.pinch.map(|p| pinch(p, None, false)),
            macros: layout.macros.iter().map(|m| macro_(m, false)).collect(),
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
