//! wl-inject: a development tool (never shipped) that runs an app inside a
//! headless `cage` compositor and drives it with real Wayland pointer and
//! keyboard input, screenshots and clipboard access, for end-to-end input tests.
//!
//! It only ever talks to the cage it spawned; see `cage.rs`.
//!
//! ```text
//! wl-inject [--size WxH] [--scale S] [--renderer R] [--script FILE | --step CMD...] [--log FILE] -- APP...
//! ```
//!
//! `--script -` reads steps from stdin as they arrive, for walking an app by hand (a FIFO
//! kept open by the caller); a failing step is reported and the session goes on, until
//! stdin ends or the app exits.
//!
//! cage renders with pixman (CPU) unless `--renderer` names another wlroots renderer:
//! `gles2` or `vulkan` run cage's headless output on the GPU, so it accepts dmabufs.
//!
//! `--log FILE` gets the app's output only (what `wait-log` reads); cage's and Xwayland's own
//! messages go to `FILE.compositor`.

mod cage;
mod keymap;
mod script;
mod session;

use std::fs::File;
use std::io::BufWriter;
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::time::{Duration, Instant};

use cage::Cage;
use script::{Button, Step};
use session::Session;

const USAGE: &str = "usage: wl-inject [--size WxH] [--scale S] [--renderer pixman|gles2|vulkan] [--script FILE | --step CMD...] [--log FILE] -- APP...";

struct Args {
    size: Option<(i32, i32)>,
    scale: Option<f64>,
    renderer: &'static str,
    script: String,
    /// `--script -`: steps come from stdin as they arrive.
    live: bool,
    log: Option<PathBuf>,
    app: Vec<String>,
}

fn parse_args(mut it: impl Iterator<Item = String>) -> Result<Args, String> {
    let mut a = Args {
        size: None,
        scale: None,
        renderer: "pixman",
        script: String::new(),
        live: false,
        log: None,
        app: Vec::new(),
    };
    let mut script_file = None;
    while let Some(arg) = it.next() {
        let mut value = || it.next().ok_or_else(|| format!("{arg} needs a value"));
        match arg.as_str() {
            "--size" => {
                let v = value()?;
                let (w, h) = v.split_once('x').ok_or_else(|| format!("bad --size {v}"))?;
                let (w, h) = (w.parse(), h.parse());
                a.size = Some((
                    w.map_err(|_| "bad --size width")?,
                    h.map_err(|_| "bad --size height")?,
                ));
            }
            "--scale" => a.scale = Some(value()?.parse().map_err(|_| "bad --scale")?),
            "--renderer" => {
                let v = value()?;
                a.renderer = ["pixman", "gles2", "vulkan"]
                    .into_iter()
                    .find(|r| *r == v)
                    .ok_or_else(|| format!("bad --renderer {v} (pixman, gles2 or vulkan)"))?;
            }
            "--script" => script_file = Some(value()?),
            "--step" => {
                a.script.push_str(&value()?);
                a.script.push('\n');
            }
            "--log" => a.log = Some(value()?.into()),
            "--" => {
                a.app = it.collect();
                break;
            }
            _ => return Err(format!("unknown argument {arg}\n{USAGE}")),
        }
    }
    if let Some(f) = script_file {
        if !a.script.is_empty() {
            return Err("--script and --step are exclusive".into());
        }
        if f == "-" {
            a.live = true;
        } else {
            a.script = std::fs::read_to_string(&f).map_err(|e| format!("{f}: {e}"))?;
        }
    }
    if a.app.is_empty() {
        return Err(USAGE.into());
    }
    Ok(a)
}

fn main() -> ExitCode {
    // SAFETY: single-threaded here; nothing else reads the environment yet.
    // The tool never connects through these, so drop them outright.
    unsafe {
        std::env::remove_var("WAYLAND_DISPLAY");
        std::env::remove_var("WAYLAND_SOCKET");
    }
    match run() {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("wl-inject: {e}");
            ExitCode::FAILURE
        }
    }
}

fn run() -> Result<(), String> {
    let args = parse_args(std::env::args().skip(1))?;
    let steps = script::parse(&args.script)?;
    let cage = Cage::spawn(&args.app, args.renderer, args.log.as_deref())?;
    let mut s = Session::start(cage, args.size, args.scale)?;
    if args.live {
        return run_live(&mut s, args.log.as_deref());
    }
    for line in &steps {
        run_line(&mut s, line, args.log.as_deref())?;
    }
    Ok(())
}

fn run_line(s: &mut Session, line: &script::Line, log: Option<&Path>) -> Result<(), String> {
    eprintln!("wl-inject: {}", line.text);
    run_step(s, &line.step, log)
        .and_then(|()| match line.step {
            // They send nothing, and the app may be gone after them.
            Step::WaitExit(_) | Step::WaitLog(..) => Ok(()),
            _ => s.sync(),
        })
        .map_err(|e| format!("line {}: {}: {e}", line.number, line.text))
}

/// Runs steps from stdin as they arrive, keeping the session pumped in between.
fn run_live(s: &mut Session, log: Option<&Path>) -> Result<(), String> {
    let (tx, rx) = std::sync::mpsc::channel();
    std::thread::spawn(move || {
        for line in std::io::stdin().lines().map_while(Result::ok) {
            if tx.send(line).is_err() {
                break;
            }
        }
    });
    loop {
        match rx.try_recv() {
            Ok(text) => match script::parse(&text) {
                Ok(lines) => {
                    for line in &lines {
                        if let Err(e) = run_line(s, line, log) {
                            eprintln!("wl-inject: {e}");
                        }
                    }
                }
                Err(e) => eprintln!("wl-inject: {e}"),
            },
            Err(std::sync::mpsc::TryRecvError::Empty) => s.sleep(Duration::from_millis(50))?,
            Err(std::sync::mpsc::TryRecvError::Disconnected) => return Ok(()),
        }
    }
}

fn run_step(s: &mut Session, step: &Step, log: Option<&Path>) -> Result<(), String> {
    match step {
        Step::Move(x, y) => s.motion(*x, *y)?,
        Step::Click(x, y, b) => {
            s.motion(*x, *y)?;
            s.button(b.code(), true);
            s.button(b.code(), false);
        }
        Step::Down(x, y) => {
            s.motion(*x, *y)?;
            s.button(Button::Left.code(), true);
        }
        Step::Up => s.button(Button::Left.code(), false),
        Step::Drag { from, to, ms, hz } => {
            s.motion(from.0, from.1)?;
            s.button(Button::Left.code(), true);
            let n = (*ms * *hz / 1000).max(1) as i32;
            for i in 1..=n {
                s.sleep(Duration::from_millis(*ms / n as u64))?;
                s.motion(
                    from.0 + (to.0 - from.0) * i / n,
                    from.1 + (to.1 - from.1) * i / n,
                )?;
            }
            s.button(Button::Left.code(), false);
        }
        Step::Swipe {
            x,
            y,
            d,
            horizontal,
            ms,
            hz,
        } => {
            s.motion(*x, *y)?;
            let n = (*ms * *hz / 1000).max(1) as i32;
            for i in 0..n {
                s.sleep(Duration::from_millis(*ms / n as u64))?;
                s.swipe(*horizontal, f64::from(d * (i + 1) / n - d * i / n));
            }
            s.swipe_end(*horizontal);
        }
        Step::Scroll { x, y, dx, dy } => {
            s.motion(*x, *y)?;
            s.scroll(*dx, *dy);
        }
        Step::Key(name) => {
            let key = s.lookup(name)?;
            s.tap(key);
        }
        Step::KeyDown(name) => {
            let key = s.lookup(name)?;
            s.key(key.code, true);
        }
        Step::KeyUp(name) => {
            let key = s.lookup(name)?;
            s.key(key.code, false);
        }
        Step::Hold(name, ms) => {
            let key = s.lookup(name)?;
            s.key(key.code, true);
            s.sleep(Duration::from_millis(*ms))?;
            s.key(key.code, false);
        }
        Step::Type(text) => s.type_text(text)?,
        Step::Keymap(layouts) => s.set_keymap(layouts)?,
        Step::Layout(group) => s.set_layout(*group)?,
        Step::Wait(ms) => s.sleep(Duration::from_millis(*ms))?,
        Step::WaitLog(re, ms) => {
            let log = log.ok_or("wait-log needs --log")?;
            let deadline = Instant::now() + Duration::from_millis(*ms);
            let matched = || -> Result<bool, String> {
                let text = std::fs::read(log).map_err(|e| format!("{}: {e}", log.display()))?;
                Ok(String::from_utf8_lossy(&text)
                    .lines()
                    .any(|l| re.is_match(l)))
            };
            while !matched()? {
                if Instant::now() >= deadline {
                    return Err(format!("no log line matched within {ms} ms"));
                }
                if let Err(e) = s.sleep(Duration::from_millis(20)) {
                    // The app may print the line and exit (cage with it) between two looks.
                    if matched()? {
                        break;
                    }
                    return Err(e);
                }
            }
        }
        Step::WaitExit(ms) => {
            let status = s.cage().wait_exit(Duration::from_millis(*ms))?;
            if !status.success() {
                return Err(format!("cage exited with {status}"));
            }
        }
        Step::Resize(w, h) => s.resize(*w, *h)?,
        Step::Output(on) => s.set_output(*on)?,
        Step::CloseWindow => s.close_window()?,
        Step::Scale(scale) => s.set_scale(*scale)?,
        Step::Cursor(on) => s.overlay_cursor = *on,
        Step::Run(argv) => {
            let mut child = std::process::Command::new(&argv[0])
                .args(&argv[1..])
                .spawn()
                .map_err(|e| format!("{}: {e}", argv[0]))?;
            // Keep the session pumped while the command runs.
            let status = loop {
                if let Some(status) = child.try_wait().map_err(|e| e.to_string())? {
                    break status;
                }
                s.sleep(Duration::from_millis(20))?;
            };
            if !status.success() {
                return Err(format!("{} exited with {status}", argv[0]));
            }
        }
        Step::Screenshot(path) => {
            let img = s.capture()?;
            write_png(path, &img).map_err(|e| format!("{}: {e}", path.display()))?;
        }
        Step::ClipboardSet(text) => s.clipboard_set(text)?,
        Step::ExpectClipboard(text, ms) => s.expect_clipboard(text, *ms)?,
        Step::ExpectIdleInhibit(on, ms) => s.expect_idle_inhibit(*on, *ms)?,
        Step::ExpectPixel { x, y, rgb, tol, ms } => {
            let deadline = Instant::now() + Duration::from_millis(*ms);
            loop {
                let img = s.capture()?;
                let got = img.pixel(*x, *y).ok_or("pixel outside the output")?;
                if !got.iter().zip(rgb).any(|(g, w)| g.abs_diff(*w) > *tol) {
                    break;
                }
                if Instant::now() >= deadline {
                    let [r, g, b] = got;
                    return Err(format!("pixel is #{r:02x}{g:02x}{b:02x}"));
                }
                s.sleep(Duration::from_millis(16))?;
            }
        }
    }
    Ok(())
}

fn write_png(path: &Path, img: &session::Image) -> Result<(), String> {
    if let Some(dir) = path.parent().filter(|d| !d.as_os_str().is_empty()) {
        std::fs::create_dir_all(dir).map_err(|e| e.to_string())?;
    }
    let file = File::create(path).map_err(|e| e.to_string())?;
    let mut enc = png::Encoder::new(BufWriter::new(file), img.width, img.height);
    enc.set_color(png::ColorType::Rgb);
    enc.set_depth(png::BitDepth::Eight);
    let mut w = enc.write_header().map_err(|e| e.to_string())?;
    w.write_image_data(&img.rgb).map_err(|e| e.to_string())
}

#[cfg(test)]
mod tests {
    use super::*;

    fn args(s: &str) -> Result<Args, String> {
        parse_args(s.split(' ').map(String::from))
    }

    #[test]
    fn parses_cli() {
        let a = args("--size 800x600 --scale 2 --step up --step wait\t1 --log l.txt -- app --x")
            .unwrap();
        assert_eq!(a.size, Some((800, 600)));
        assert_eq!(a.scale, Some(2.0));
        assert_eq!(a.script, "up\nwait\t1\n");
        assert_eq!(a.app, ["app", "--x"]);
        assert!(args("--step up").is_err());
        assert!(args("--size 800 -- app").is_err());
        assert!(args("--bogus -- app").is_err());
    }
}
