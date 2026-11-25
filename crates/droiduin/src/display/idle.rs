//! Idle inhibition: while a window asks to keep the screen on (a screen wake lock,
//! `FLAG_KEEP_SCREEN_ON` or `View.setKeepScreenOn`), its surface carries a
//! `zwp_idle_inhibitor_v1`, so the compositor neither dims, blanks nor locks the screen while
//! the surface is visible. The compositor decides visibility: a minimized or hidden window
//! keeps its inhibitor without effect. Without the global, requests are logged once and
//! ignored.
//!
//! Spec: idle-inhibit-unstable-v1.

use std::io;

use super::{Display, NoEvents, WindowId};

impl Display {
    /// Creates (`on`) or destroys the idle inhibitor of window `id`'s surface.
    pub fn set_idle_inhibit(&mut self, id: WindowId, on: bool) -> io::Result<()> {
        let qh = self.queue.handle();
        let s = &mut self.state;
        let Some(manager) = s.idle_inhibit.clone() else {
            if on && !std::mem::replace(&mut s.idle_inhibit_missing_logged, true) {
                eprintln!(
                    "W/droiduin: compositor has no zwp_idle_inhibit_manager_v1; idle not inhibited"
                );
            }
            return Ok(());
        };
        let w = s
            .win_mut(id)
            .ok_or_else(|| io::Error::other("no such window"))?;
        match (on, w.idle_inhibitor.take()) {
            (true, None) => {
                w.idle_inhibitor =
                    Some(manager.create_inhibitor(w.shell.wl_surface(), &qh, NoEvents));
                if crate::run::verbose() {
                    eprintln!("I/droiduin: window {id}: idle inhibitor created");
                }
            }
            (false, Some(inhibitor)) => {
                inhibitor.destroy();
                if crate::run::verbose() {
                    eprintln!("I/droiduin: window {id}: idle inhibitor destroyed");
                }
            }
            (_, kept) => w.idle_inhibitor = kept,
        }
        Ok(())
    }
}
