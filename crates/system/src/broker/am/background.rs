//! Background activity starts: Android 10+'s restrictions (AOSP `ActivityStarter` and
//! `BackgroundActivityStartController`), so an app in the background can't put a window in
//! front of the user. Every activity start across apps (a `startActivity` to another
//! package, a `PendingIntent` of an activity sent) and every start a process without a
//! visible window makes of its own activities ([`MAY_START_ACTIVITY`]) is decided here and
//! logged in one line, allowed or `Background activity launch blocked`; a blocked start does
//! nothing, as AOSP's aborted one (the caller sees success; a result receiver gets
//! `RESULT_CANCELED`).
//!
//! Each app process's framework reports its state ([`VISIBILITY`]): shown (a window of its
//! task on screen; a headless run counts as shown), hidden, or a user action (the user
//! clicked one of its notifications). Each report is also a use of the app (`standby`), and
//! one that shows it lets its waiting alarms go off (`alarms`). A start is allowed when
//! - the caller is the system (the host's own connection);
//! - a process of the caller's package is shown, or was within [`GRACE`] (AOSP's grace
//!   period after an app's last visible activity), or the user acted on it within [`GRACE`]
//!   (a notification's `PendingIntent`, which Android's system sends);
//! - the caller's service is bound with `BIND_ALLOW_ACTIVITY_STARTS` by an app that is shown;
//! - for a `PendingIntent`, its sender or its creator is allowed by the rules above (AOSP
//!   before Android 14 for the creator; the sender's grants since).
//!
//! Not here: `SYSTEM_ALERT_WINDOW`, which exempts on Android only once the user granted it,
//! while Droiduin grants it to every app that asks (`Settings.canDrawOverlays`), so it would
//! exempt microG and most of Google's apps; companion devices, device admins, accessibility
//! services and `USE_FULL_SCREEN_INTENT` notifications.

use std::time::{Duration, Instant};

use super::{Caller, packages::SYSTEM_UID, parcel::Reader};
use crate::broker::{Broker, Id};

// Calls to the activity manager: `system::am`.
pub(crate) use system::am::{MAY_START_ACTIVITY, VISIBILITY};

/// How long an app may still start activities after it was last shown or the user acted on
/// it (AOSP `ACTIVITY_BG_START_GRACE_PERIOD_MS`).
const GRACE: Duration = Duration::from_secs(10);

// `VISIBILITY` states.
const HIDDEN: i32 = 0;
const SHOWN: i32 = 1;
const USER_ACTION: i32 = 2;

/// One connection's process, as its framework reported it.
#[derive(Default)]
pub(crate) struct Shown {
    visible: bool,
    /// Until when it counts as recently shown, or acted on by the user.
    recent_until: Option<Instant>,
}

/// What the rules look at, for one app (a package).
#[derive(Clone, Copy, Default)]
struct App {
    system: bool,
    visible: bool,
    recent: bool,
    bound_by_visible: bool,
}

/// Why a start is allowed, from the caller's state and, for a `PendingIntent`, its creator's;
/// `None`: blocked.
fn decide(caller: App, creator: Option<App>) -> Option<&'static str> {
    let own = |a: App| {
        Some(if a.system {
            "system"
        } else if a.visible {
            "visible"
        } else if a.recent {
            "recently visible or user action"
        } else if a.bound_by_visible {
            "bound by a visible app"
        } else {
            return None;
        })
    };
    own(caller).or_else(|| {
        let reason = own(creator?)?;
        Some(match reason {
            "visible" => "creator visible",
            "recently visible or user action" => "creator recently visible or user action",
            _ => "creator bound by a visible app",
        })
    })
}

impl Broker {
    /// `VISIBILITY(state)` (one-way): the caller's process is hidden (0), shown (1), or the
    /// user acted on it (2).
    pub(super) fn am_visibility(&mut self, caller: &Caller, r: &mut Reader) -> Option<Vec<u8>> {
        let state = r.int()?;
        let now = Instant::now();
        let s = self.am.shown.entry(caller.conn).or_default();
        match state {
            HIDDEN if s.visible => {
                s.visible = false;
                s.recent_until = Some(now + GRACE);
            }
            HIDDEN => return Some(Vec::new()),
            SHOWN => s.visible = true,
            USER_ACTION => s.recent_until = Some(now + GRACE),
            _ => return None,
        }
        self.am_standby_used(&caller.package);
        if state != HIDDEN {
            self.am_alarms_arm();
        }
        Some(Vec::new())
    }

    /// `MAY_START_ACTIVITY(package, class)`: 1 when the caller, which has no window shown,
    /// may start its own activity `class` now, else 0 (logged).
    pub(super) fn am_may_start_activity(
        &mut self,
        caller: &Caller,
        r: &mut Reader,
    ) -> Option<Vec<u8>> {
        let package = r.string()??;
        let class = r.string()??;
        let allowed = self.am_may_start(caller, None, (&package, &class));
        Some(super::Writer::new().int(i32::from(allowed)).data.clone())
    }

    /// Whether `caller` may start activity `target` (package, class) now, for itself or
    /// sending a `PendingIntent` of `creator`; logs the decision.
    pub(super) fn am_may_start(
        &mut self,
        caller: &Caller,
        creator: Option<&str>,
        (package, class): (&str, &str),
    ) -> bool {
        let now = Instant::now();
        let mut app = self.am_app_state(&caller.package, now);
        app.system = caller.uid == SYSTEM_UID;
        let creator_state = creator
            .filter(|c| *c != caller.package)
            .map(|c| self.am_app_state(c, now));
        let reason = decide(app, creator_state);
        let state = match (app.system, app.visible) {
            (true, _) => "system",
            (false, true) => "visible",
            (false, false) => "background",
        };
        let process = self.am_attached_key(caller.conn).unwrap_or_else(|| {
            let pid = self.conns.get(caller.conn).map_or(0, |c| c.pid);
            format!("pid {pid}")
        });
        let via = creator.map_or(String::new(), |c| format!(", a PendingIntent of {c}"));
        let who = format!(
            "{} (uid {}, {process}, {state}{via}) -> {package}/{class}",
            caller.package, caller.uid
        );
        match reason {
            Some(reason) => eprintln!("I/droiduin-system: activity start: {who}: {reason}"),
            None => eprintln!("W/droiduin-system: Background activity launch blocked: {who}"),
        }
        reason.is_some()
    }

    /// Whether the user uses `package` now: a window of it is shown, or was or the user acted
    /// on it within [`GRACE`].
    pub(super) fn am_in_use(&self, package: &str) -> bool {
        let app = self.am_app_state(package, Instant::now());
        app.visible || app.recent
    }

    /// `package`'s state across its connections and bindings.
    fn am_app_state(&self, package: &str, now: Instant) -> App {
        let mut app = App::default();
        for (conn, s) in &self.am.shown {
            if self.conns.get(*conn).is_some_and(|c| c.package == package) {
                app.visible |= s.visible;
                app.recent |= s.recent_until.is_some_and(|t| now < t);
            }
        }
        app.bound_by_visible = self.am.bindings.iter().any(|(_, b)| {
            b.allow_starts
                && !b.dead
                && b.package == package
                && self.am.shown.get(&b.client).is_some_and(|s| s.visible)
        });
        app
    }

    /// Connection `conn` closed.
    pub(super) fn am_shown_closed(&mut self, conn: Id) {
        self.am.shown.remove(&conn);
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    const BACKGROUND: App = App {
        system: false,
        visible: false,
        recent: false,
        bound_by_visible: false,
    };

    #[test]
    fn background_apps_are_blocked_unless_an_exemption_applies() {
        assert_eq!(decide(BACKGROUND, None), None);
        let with = |f: fn(&mut App)| {
            let mut a = BACKGROUND;
            f(&mut a);
            a
        };
        assert_eq!(decide(with(|a| a.visible = true), None), Some("visible"));
        assert_eq!(decide(with(|a| a.system = true), None), Some("system"));
        assert_eq!(
            decide(with(|a| a.recent = true), None),
            Some("recently visible or user action")
        );
        assert_eq!(
            decide(with(|a| a.bound_by_visible = true), None),
            Some("bound by a visible app")
        );
    }

    #[test]
    fn a_pending_intent_starts_when_its_sender_or_creator_may() {
        let visible = App {
            visible: true,
            ..BACKGROUND
        };
        assert_eq!(decide(visible, Some(BACKGROUND)), Some("visible"));
        assert_eq!(decide(BACKGROUND, Some(visible)), Some("creator visible"));
        assert_eq!(decide(BACKGROUND, Some(BACKGROUND)), None);
    }
}
