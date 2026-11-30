//! kwin-input: drives the seat of a headless KWin through `org_kde_kwin_fake_input`, for
//! end-to-end tests that need protocols cage lacks (pointer constraints): fake input moves
//! the pointer by relative deltas, which KWin passes on as relative pointer motion.
//!
//! ```text
//! kwin-input SOCKET < COMMANDS
//! ```
//!
//! It connects only to the socket path given (a KWin the test started, which must run with
//! `KWIN_WAYLAND_NO_PERMISSION_CHECKS=1` to offer fake input), never to `WAYLAND_DISPLAY`.
//! The fake devices live as long as the connection, so commands come from stdin, one per
//! line, until it ends: `abs X Y` (logical px), `rel DX DY`, `button CODE 1|0` (evdev,
//! pressed or released), `axis 0|1 VALUE` (vertical or horizontal), `key CODE 1|0` (evdev),
//! `wait MS`. `ready` is printed once input can be sent.

use std::io::BufRead;
use std::os::unix::net::UnixStream;
use std::process::ExitCode;
use std::time::Duration;

use wayland_client::globals::{GlobalListContents, registry_queue_init};
use wayland_client::protocol::wl_registry;
use wayland_client::{Connection, Dispatch, QueueHandle, delegate_noop};
use wayland_protocols_plasma::fake_input::client::org_kde_kwin_fake_input::OrgKdeKwinFakeInput;

struct State;

impl Dispatch<wl_registry::WlRegistry, GlobalListContents> for State {
    fn event(
        _: &mut State,
        _: &wl_registry::WlRegistry,
        _: wl_registry::Event,
        _: &GlobalListContents,
        _: &Connection,
        _: &QueueHandle<State>,
    ) {
    }
}

delegate_noop!(State: ignore OrgKdeKwinFakeInput);

fn run() -> Result<(), String> {
    let path = std::env::args()
        .nth(1)
        .ok_or("usage: kwin-input SOCKET < COMMANDS")?;
    let stream = UnixStream::connect(&path).map_err(|e| format!("{path}: {e}"))?;
    let conn = Connection::from_socket(stream).map_err(|e| e.to_string())?;
    let (globals, mut queue) = registry_queue_init::<State>(&conn).map_err(|e| e.to_string())?;
    let fake: OrgKdeKwinFakeInput = globals
        .bind(&queue.handle(), 4..=5, ())
        .map_err(|e| format!("org_kde_kwin_fake_input: {e}"))?;
    fake.authenticate("droiduin tests".into(), "test input".into());
    queue.roundtrip(&mut State).map_err(|e| e.to_string())?;
    println!("ready");
    for line in std::io::stdin().lock().lines() {
        let line = line.map_err(|e| e.to_string())?;
        let w: Vec<&str> = line.split_whitespace().collect();
        let n = |i: usize| -> Result<f64, String> {
            w.get(i)
                .and_then(|s| s.parse().ok())
                .ok_or_else(|| format!("bad command: {line}"))
        };
        match w.first().copied() {
            None => continue,
            Some("abs") => fake.pointer_motion_absolute(n(1)?, n(2)?),
            Some("rel") => fake.pointer_motion(n(1)?, n(2)?),
            Some("button") => fake.button(n(1)? as u32, n(2)? as u32),
            Some("axis") => fake.axis(n(1)? as u32, n(2)?),
            Some("key") => fake.keyboard_key(n(1)? as u32, n(2)? as u32),
            Some("wait") => std::thread::sleep(Duration::from_millis(n(1)? as u64)),
            Some(_) => return Err(format!("unknown command: {line}")),
        }
        queue.roundtrip(&mut State).map_err(|e| e.to_string())?;
    }
    Ok(())
}

fn main() -> ExitCode {
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("kwin-input: {e}");
            ExitCode::FAILURE
        }
    }
}
