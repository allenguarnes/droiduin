//! `droiduin system-dialog [--parent <handle>] [--icon <png>] <title> <message> <emphasis>
//! <hint> <option>...` (internal): a dialog of Droiduin's own, in a process and window of its
//! own, for what
//! Android asks in its system UI rather than in the app (the runtime permission prompt, the
//! account chooser, the launcher's confirmation of a pinned shortcut, Credential Manager's
//! selector):
//! the app's code never runs here, so it can't answer for the user. `crate::consent` starts
//! it outside the app's sandbox and acts on the answer.
//!
//! The window (`title`, the Hub's app id, so the desktop shows it as Droiduin's) is a fixed
//! size, as a dialog: tiling compositors float it, and where one forces a larger size (cage)
//! it sits centered (`Display::set_crop`). With `--parent` (the
//! xdg-foreign handle of the asking app's window, `crate::parent_window`) it is a modal
//! child of that window where the compositor ties windows of different processes
//! (`super::foreign`): over the app, which takes no input until it is answered, as Android's
//! dialog over the app. Only where it sits comes from the app: its text, drawing and input
//! stay in this process. It shows the icon
//! (a PNG file; none when it can't be read), `message`
//! (its `emphasis` in bold; empty for none), `hint` under it (empty for none) and one button
//! per option, stacked ([`look`]; an option `title\nsubtitle` is a two-line entry row). A
//! click or a tap on a button, or Enter on the one Tab and the arrow keys moved to, prints
//! that option's index on stdout and ends the process;
//! Escape or closing the window ends it with nothing printed. Without a display it prints
//! nothing either. Before the process ends the window goes, its modal tie first
//! (`super::foreign`), so the compositor stops dimming the app's window at once.
//!
//! Buttons take no press, tap or key until [`ARM_DELAY`] after the dialog is first drawn:
//! an app can make the dialog appear under the pointer while the user clicks in its own
//! window (a double click, a game), so the click meant for the app would answer it.

mod look;

use std::{
    io::Write as _,
    mem::MaybeUninit,
    time::{Duration, Instant},
};

use rustix::event::epoll;

use super::{Display, Event, PointerKind, TouchKind, WindowSize};
use crate::{Result, live_settings};

/// How long after it is first drawn the dialog starts taking answers (see the module docs).
const ARM_DELAY: Duration = Duration::from_millis(400);

/// The Hub's app id: the desktop shows the dialog with Droiduin's name and icon.
const APP_ID: &str = "droiduin-hub";
const BTN_LEFT: u32 = 0x110;
const KEY_ESC: u32 = 1;
const KEY_TAB: u32 = 15;
const KEY_ENTER: u32 = 28;
const KEY_SPACE: u32 = 57;
const KEY_KPENTER: u32 = 96;
const KEY_UP: u32 = 103;
const KEY_DOWN: u32 = 108;

pub(crate) fn run(args: &[String]) -> Result<()> {
    let (parent, args) = match args {
        [flag, handle, rest @ ..] if flag == "--parent" => (Some(handle.as_str()), rest),
        _ => (None, args),
    };
    let (icon, args) = match args {
        [flag, path, rest @ ..] if flag == "--icon" => (look::icon(path), rest),
        _ => (None, args),
    };
    let [title, message, emphasis, hint, options @ ..] = args else {
        return Err(crate::USAGE.into());
    };
    if options.is_empty() {
        return Err(crate::USAGE.into());
    }
    let dialog = look::Dialog {
        icon,
        message: message.clone(),
        emphasis: emphasis.clone(),
        hint: hint.clone(),
        options: options.to_vec(),
    };
    // The renderer, density factor and night mode, as the app's windows get them.
    let prefix = prefix::Prefix::from_env()?;
    live_settings::start(&prefix.root)
        .join()
        .map_err(|_| "the settings thread panicked")?;
    let dark = live_settings::with(|s| s.effective.night_mode == settings::NightMode::Dark)
        .unwrap_or(false);
    let answer = match Display::connect(None) {
        Ok(display) => show(display, title, &dialog, dark, parent)?,
        Err(e) => {
            eprintln!("W/SystemDialog: no display for \"{title}\": {e}");
            None
        }
    };
    eprintln!(
        "I/SystemDialog: \"{title}\": {}",
        answer.map_or_else(
            || "dismissed".to_owned(),
            |i| dialog.options[i].replace('\n', " · ")
        )
    );
    if let Some(i) = answer {
        let mut out = std::io::stdout().lock();
        writeln!(out, "{i}")?;
        out.flush()?;
    }
    Ok(())
}

/// Shows `dialog` until the user answers: the option's index, `None` when dismissed. With
/// `parent`, as a modal child of that foreign toplevel.
fn show(
    mut display: Display,
    title: &str,
    dialog: &look::Dialog,
    dark: bool,
    parent: Option<&str>,
) -> Result<Option<usize>> {
    let layout = dialog.layout();
    let size = (look::WIDTH as u32, layout.height as u32);
    let window = display.create_window(
        title,
        APP_ID,
        super::Policy {
            mode: settings::SizeMode::Size(size.0, size.1),
            own: true,
            keys: None,
            defaults: settings::WindowDefaults {
                size,
                remember: false,
                title_bar: settings::TitleBar::Desktop,
                ..Default::default()
            },
        },
        None,
        false,
        false,
    )?;
    // A dialog: where the compositor forces a larger size (cage) it sits centered, as
    // Android centers a dialog, not where an app's letterbox puts its content.
    if let Some(s) = display.size(window) {
        let all = [0, 0, s.width_px as i32, s.height_px as i32];
        display.set_crop(window, Some((all, all)));
    }
    // Before its first buffer, so the compositor maps it over the app.
    if let Some(handle) = parent {
        display.set_foreign_parent(window, Some(handle), true);
    }
    let answer = answer(&mut display, window, title, dialog, &layout, dark);
    // Its modal tie goes first (`Display::destroy_window`), sent before the process ends.
    display.destroy_window(window);
    display.flush()?;
    answer
}

/// Runs `window` until the user answers ([`show`]).
fn answer(
    display: &mut Display,
    window: super::WindowId,
    title: &str,
    dialog: &look::Dialog,
    layout: &look::Layout,
    dark: bool,
) -> Result<Option<usize>> {
    let epoll = epoll::create(epoll::CreateFlags::CLOEXEC)?;
    epoll::add(
        &epoll,
        display.wake_fd(),
        epoll::EventData::new_u64(0),
        epoll::EventFlags::IN,
    )?;
    let mut ready = [MaybeUninit::uninit(); 4];
    let mut state = look::State::default();
    let mut current: Option<WindowSize> = None;
    let mut dirty = false;
    let mut shown = false;
    // When answers count from (`ARM_DELAY` after the first frame).
    let mut armed_at: Option<Instant> = None;
    let n = dialog.options.len();
    loop {
        display.drain_wake();
        display.dispatch_pending()?;
        while let Some(event) = display.next_event() {
            let before = state;
            let armed = armed(armed_at, Instant::now());
            let dp = |x: f32, y: f32| {
                let d = current.map_or(1.0, |s| s.density);
                (x / d, y / d)
            };
            match event {
                Event::Configure { size, .. } => {
                    current = Some(size);
                    dirty = true;
                }
                Event::Close { .. } => return Ok(None),
                Event::Pointer { x, y, kind, .. } => {
                    let at = layout.hit(dp(x, y));
                    match kind {
                        PointerKind::Enter | PointerKind::Motion => state.hover = at,
                        PointerKind::Leave => {
                            state = look::State {
                                hover: None,
                                pressed: None,
                                ..state
                            }
                        }
                        PointerKind::Down { button: BTN_LEFT } => {
                            state.pressed = at.filter(|_| armed)
                        }
                        PointerKind::Up { button: BTN_LEFT }
                            if at.is_some() && at == state.pressed.take() =>
                        {
                            return Ok(at);
                        }
                        _ => {}
                    }
                }
                Event::Touch { x, y, kind, .. } => {
                    let at = layout.hit(dp(x, y));
                    match kind {
                        TouchKind::Down => state.pressed = at.filter(|_| armed),
                        TouchKind::Up if at.is_some() && at == state.pressed.take() => {
                            return Ok(at);
                        }
                        TouchKind::Motion | TouchKind::Up => {}
                    }
                }
                Event::TouchCancel { .. } => state.pressed = None,
                Event::Key {
                    pressed: true,
                    code,
                    modifiers,
                    ..
                } => match code {
                    KEY_ESC => return Ok(None),
                    KEY_TAB if modifiers.shift => state.focus = Some(step(state.focus, n, false)),
                    KEY_TAB | KEY_DOWN => state.focus = Some(step(state.focus, n, true)),
                    KEY_UP => state.focus = Some(step(state.focus, n, false)),
                    KEY_ENTER | KEY_KPENTER | KEY_SPACE if armed && state.focus.is_some() => {
                        return Ok(state.focus);
                    }
                    _ => {}
                },
                _ => {}
            }
            dirty |= state != before;
        }
        if dirty
            && let Some(size) = current
            && let Some(canvas) = display.begin_frame(window)?
        {
            canvas.scale((size.density, size.density));
            look::draw(canvas, dialog, layout, state, dark);
            display.present(window, &[])?;
            dirty = false;
            if !shown {
                shown = true;
                armed_at = Some(Instant::now() + ARM_DELAY);
                eprintln!(
                    "I/SystemDialog: showing \"{title}\" ({}): {}",
                    dialog.message,
                    dialog.options.join(", ").replace('\n', " · ")
                );
            }
        }
        display.flush()?;
        epoll::wait(&epoll, &mut ready, None)?;
    }
}

/// Whether the dialog takes answers at `now`, armed at `armed_at` (none before it is drawn).
fn armed(armed_at: Option<Instant>, now: Instant) -> bool {
    armed_at.is_some_and(|t| now >= t)
}

/// The option after (`forward`) or before `focus` among `n`, wrapping; the first or the last
/// when none has focus.
fn step(focus: Option<usize>, n: usize, forward: bool) -> usize {
    match (focus, forward) {
        (None, true) => 0,
        (None, false) => n - 1,
        (Some(i), true) => (i + 1) % n,
        (Some(i), false) => (i + n - 1) % n,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn answers_count_only_once_armed() {
        let now = Instant::now();
        assert!(!armed(None, now));
        assert!(!armed(Some(now + ARM_DELAY), now));
        assert!(armed(Some(now), now + Duration::from_millis(1)));
    }

    #[test]
    fn keyboard_focus_wraps_around_the_options() {
        assert_eq!(step(None, 3, true), 0);
        assert_eq!(step(None, 3, false), 2);
        assert_eq!(step(Some(2), 3, true), 0);
        assert_eq!(step(Some(0), 3, false), 2);
        assert_eq!(step(Some(1), 3, true), 2);
    }
}
