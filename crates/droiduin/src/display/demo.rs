//! `droiduin demo-window`: an animated Skia scene driven by frame callbacks from an epoll
//! loop shaped like the future Looper. Prints input events and frame timings to stderr: main
//! thread (record + handoff), render thread (replay + present) and frame callback intervals.
//! `DROIDUIN_RENDERER` picks the backend.

use std::{
    fs::File,
    io::{Read, Write},
    mem::MaybeUninit,
    time::{Duration, Instant},
};

use rustix::event::epoll;
use skia_safe::{
    Color, Color4f, Font, FontMgr, FontStyle, Paint, Point, Rect, TileMode,
    gradient::{Colors, Gradient, Interpolation, shaders},
};

use super::{Display, Event, PointerKind, WindowSize};
use crate::Result;

const WIN: u32 = 0;
const MAX_DOTS: usize = 16;
const LINE: usize = 160;

struct Scene {
    font: Font,
    text: Paint,
    rect: Paint,
    dot: Paint,
    spinner: Paint,
    background: Paint,
    pointer: Point,
    /// Ring of click positions.
    dots: [Point; MAX_DOTS],
    ndots: usize,
    line: [u8; LINE],
}

impl Scene {
    fn new() -> Scene {
        let mgr = FontMgr::new();
        let typeface = mgr
            .match_family_style("sans-serif", FontStyle::normal())
            .or_else(|| mgr.legacy_make_typeface(None, FontStyle::normal()));
        let mut font = Font::default();
        if let Some(tf) = typeface {
            font.set_typeface(tf);
        }
        let paint = |c: Color| {
            let mut p = Paint::default();
            p.set_anti_alias(true).set_color(c);
            p
        };
        Scene {
            font,
            text: paint(Color::WHITE),
            rect: paint(Color::from_argb(200, 255, 170, 0)),
            dot: paint(Color::from_argb(220, 60, 200, 255)),
            spinner: paint(Color::from_argb(255, 120, 255, 140)),
            background: Paint::default(),
            pointer: Point::new(-1000.0, -1000.0),
            dots: [Point::default(); MAX_DOTS],
            ndots: 0,
            line: [0; LINE],
        }
    }

    fn resize(&mut self, s: &WindowSize) {
        let (w, h) = (s.width_px as f32, s.height_px as f32);
        let colors = [
            Color4f::from(Color::from_rgb(20, 24, 48)),
            Color4f::from(Color::from_rgb(70, 20, 60)),
        ];
        let gradient = Gradient::new(
            Colors::new_evenly_spaced(&colors, TileMode::Clamp, None),
            Interpolation::default(),
        );
        self.background.set_shader(shaders::linear_gradient(
            ((0.0, 0.0), (w, h)),
            &gradient,
            None,
        ));
        self.font.set_size(20.0 * s.density);
    }

    fn draw(&mut self, c: &skia_safe::Canvas, s: &WindowSize, t_ms: u32, stats: &Stats) {
        let (w, h, d) = (s.width_px as f32, s.height_px as f32, s.density);
        c.draw_paint(&self.background);

        // Spinner: proves the frame clock advances.
        c.save();
        c.translate((w / 2.0, h / 2.0));
        c.rotate((t_ms % 3600) as f32 / 10.0, None);
        let r = 40.0 * d;
        c.draw_rect(
            Rect::from_xywh(-r, -r / 6.0, 2.0 * r, r / 3.0),
            &self.spinner,
        );
        c.restore();

        let half = 24.0 * d;
        let p = self.pointer;
        c.draw_rect(
            Rect::from_ltrb(p.x - half, p.y - half, p.x + half, p.y + half),
            &self.rect,
        );
        for dot in &self.dots[..self.ndots.min(MAX_DOTS)] {
            c.draw_circle(*dot, 16.0 * d, &self.dot);
        }

        self.text_line(c, 0, d, format_args!("Droiduin display layer"));
        self.text_line(
            c,
            1,
            d,
            format_args!(
                "{}x{} px, {:.0}x{:.0} dp, density {:.2} ({:.0} dpi)",
                s.width_px,
                s.height_px,
                s.width_dp(),
                s.height_dp(),
                s.density,
                s.dpi()
            ),
        );
        self.text_line(
            c,
            2,
            d,
            format_args!(
                "record+handoff avg {:.2} ms, max {:.2} ms",
                stats.last_avg_ms, stats.last_max_ms
            ),
        );
    }

    /// Formats into the fixed line buffer (no allocation) and draws it as text row `row`.
    fn text_line(&mut self, c: &skia_safe::Canvas, row: u32, d: f32, args: std::fmt::Arguments) {
        let mut buf = &mut self.line[..];
        let _ = buf.write_fmt(args); // truncated if longer than the buffer
        let n = LINE - buf.len();
        let text = std::str::from_utf8(&self.line[..n]).unwrap_or("");
        let y = (32.0 + 30.0 * row as f32) * d;
        c.draw_str(text, (16.0 * d, y), &self.font, &self.text);
    }
}

/// Frame time accumulator, reported every two seconds.
struct Stats {
    frames: u32,
    total: Duration,
    max: Duration,
    since: Instant,
    last_avg_ms: f64,
    last_max_ms: f64,
    /// Previous `Event::Frame`, and the longest gap between two.
    last_callback: Option<Instant>,
    max_interval: Duration,
}

impl Stats {
    fn callback(&mut self) {
        let now = Instant::now();
        if let Some(last) = self.last_callback.replace(now) {
            self.max_interval = self.max_interval.max(now - last);
        }
    }

    fn record(&mut self, d: Duration, s: &WindowSize, display: &Display) {
        self.frames += 1;
        self.total += d;
        self.max = self.max.max(d);
        let elapsed = self.since.elapsed();
        if elapsed < Duration::from_secs(2) {
            return;
        }
        let ms = |d: Duration| d.as_secs_f64() * 1e3;
        let r = display.renderer.take_stats();
        self.last_avg_ms = ms(self.total) / self.frames as f64;
        self.last_max_ms = ms(self.max);
        eprintln!(
            "frames: {}x{} px, {:.1} fps, max callback gap {:.2} ms | main record+handoff avg {:.3} \
             max {:.3} ms | render replay+present avg {:.3} max {:.3} ms ({} frames) | first frame \
             {:.1} ms | rss {} KiB",
            s.width_px,
            s.height_px,
            self.frames as f64 / elapsed.as_secs_f64(),
            ms(self.max_interval),
            self.last_avg_ms,
            self.last_max_ms,
            ms(r.total) / r.frames.max(1) as f64,
            ms(r.max),
            r.frames,
            r.first_frame.map_or(f64::NAN, ms),
            rss_kib()
        );
        (
            self.frames,
            self.total,
            self.max,
            self.since,
            self.max_interval,
        ) = (
            0,
            Duration::ZERO,
            Duration::ZERO,
            Instant::now(),
            Duration::ZERO,
        );
    }
}

/// Resident set size from `/proc/self/statm` (pages × 4 KiB).
fn rss_kib() -> u64 {
    let mut buf = [0u8; 128];
    let n = File::open("/proc/self/statm")
        .and_then(|mut f| f.read(&mut buf))
        .unwrap_or(0);
    let text = std::str::from_utf8(&buf[..n]).unwrap_or("");
    text.split(' ')
        .nth(1)
        .and_then(|v| v.parse::<u64>().ok())
        .unwrap_or(0)
        * 4
}

pub fn run(args: &[String]) -> Result<()> {
    if !args.is_empty() {
        return Err("usage: droiduin demo-window".into());
    }
    let mut display = Display::connect(None)?;
    let window = display.create_window(
        "Droiduin demo",
        "dev.droiduin.Demo",
        super::Policy {
            mode: settings::SizeMode::Resizable,
            own: true,
            keys: None,
            defaults: settings::WindowDefaults {
                size: (480, 320),
                remember: false,
                ..Default::default()
            },
        },
        None,
        false,
        false,
    )?;
    debug_assert_eq!(window, WIN);

    let epoll = epoll::create(epoll::CreateFlags::CLOEXEC)?;
    epoll::add(
        &epoll,
        display.wake_fd(),
        epoll::EventData::new_u64(0),
        epoll::EventFlags::IN,
    )?;
    let mut ready = [MaybeUninit::uninit(); 4];

    let mut scene = Scene::new();
    let mut stats = Stats {
        frames: 0,
        total: Duration::ZERO,
        max: Duration::ZERO,
        since: Instant::now(),
        last_avg_ms: 0.0,
        last_max_ms: 0.0,
        last_callback: None,
        max_interval: Duration::ZERO,
    };
    let mut dirty = false;
    let mut t_ms = 0;
    loop {
        display.drain_wake();
        display.dispatch_pending()?;
        while let Some(event) = display.next_event() {
            match event {
                Event::Frame { time_ms, .. } => {
                    stats.callback();
                    t_ms = time_ms;
                    dirty = true;
                }
                Event::Configure { size, .. } => {
                    eprintln!("{event:?}");
                    scene.resize(&size);
                    dirty = true;
                }
                Event::Close { .. } => {
                    eprintln!("close requested");
                    return Ok(());
                }
                Event::Pointer { x, y, kind, .. } => {
                    eprintln!("{event:?}");
                    scene.pointer = Point::new(x, y);
                    if let PointerKind::Down { .. } = kind {
                        scene.dots[scene.ndots % MAX_DOTS] = scene.pointer;
                        scene.ndots += 1;
                    }
                }
                Event::Touch { x, y, .. } => {
                    eprintln!("{event:?}");
                    scene.pointer = Point::new(x, y);
                }
                _ => eprintln!("{event:?}"),
            }
        }
        if dirty && let Some(size) = display.size(WIN) {
            let start = Instant::now();
            // `None`: not configured yet; the configure event retries.
            if let Some(canvas) = display.begin_frame(WIN)? {
                scene.draw(canvas, &size, t_ms, &stats);
                display.present(WIN, &[])?;
                stats.record(start.elapsed(), &size, &display);
                dirty = false;
            }
        }
        display.flush()?;
        epoll::wait(&epoll, &mut ready, None)?;
    }
}
