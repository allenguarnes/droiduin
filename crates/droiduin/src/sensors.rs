//! The machine's motion sensors: accelerometers and gyroscopes found as Linux IIO devices
//! (`/sys/bus/iio/devices/iio:device*`), read for the Java `SensorManager`
//! (`natives::sensors`) and the NDK's `ASensorManager` (`ndk::shim::sensor`).
//!
//! Discovery happens once, on first use. Nothing runs while nobody listens: the first
//! [`subscribe`] starts one poller thread, which reads each subscribed sensor when its
//! period is due and hands the event to the subscriber's sink, and which ends when the last
//! subscription goes. Values are `(raw + offset) * scale`, which IIO defines in Android's
//! units already (m/s² for `in_accel`, rad/s for `in_anglvel`); timestamps are
//! `CLOCK_BOOTTIME` nanoseconds, as Android's.
//!
//! A sandboxed app's `/sys` does not show `/sys/bus/iio`, so there it finds no sensors.
//! The test hook [`TEST_DIR_ENV`] stands a directory of fake `iio:device*` folders in for
//! `/sys/bus/iio/devices`.
//!
//! Spec: Documentation/ABI/testing/sysfs-bus-iio; AOSP `SensorManager`, `android/sensor.h`
//! @ android-15.0.0_r36.

use std::{
    ffi::CString,
    fs,
    io::Read as _,
    path::{Path, PathBuf},
    sync::{Arc, Condvar, Mutex, MutexGuard, OnceLock},
    time::{Duration, Instant},
};

/// Test hook: a directory standing in for `/sys/bus/iio/devices`.
const TEST_DIR_ENV: &str = "DROIDUIN_TEST_SENSORS";

/// Fastest and slowest polling periods, in microseconds.
const MIN_PERIOD_US: i64 = 5_000;
const MAX_PERIOD_US: i64 = 200_000;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Kind {
    Accelerometer,
    Gyroscope,
}

impl Kind {
    /// `Sensor.TYPE_*` / `ASENSOR_TYPE_*`.
    pub(crate) fn android_type(self) -> i32 {
        match self {
            Kind::Accelerometer => 1,
            Kind::Gyroscope => 4,
        }
    }

    /// `Sensor.STRING_TYPE_*`, NUL-terminated for the NDK.
    pub(crate) fn string_type(self) -> &'static std::ffi::CStr {
        match self {
            Kind::Accelerometer => c"android.sensor.accelerometer",
            Kind::Gyroscope => c"android.sensor.gyroscope",
        }
    }

    /// The IIO channel prefix.
    fn channel(self) -> &'static str {
        match self {
            Kind::Accelerometer => "in_accel",
            Kind::Gyroscope => "in_anglvel",
        }
    }

    fn label(self) -> &'static str {
        match self {
            Kind::Accelerometer => "Accelerometer",
            Kind::Gyroscope => "Gyroscope",
        }
    }
}

/// One sensor: an IIO device's accelerometer or gyroscope channels.
#[derive(Debug)]
pub(crate) struct Sensor {
    pub(crate) kind: Kind,
    /// "<device name> Accelerometer".
    pub(crate) name: CString,
    /// Units per raw step.
    pub(crate) scale: f64,
    offset: f64,
    /// The `_x_raw`, `_y_raw`, `_z_raw` attributes.
    axes: [PathBuf; 3],
}

impl Sensor {
    /// Largest value it reports.
    // shortcut: assumes 16-bit samples (most IMUs); read scan_elements/*_type if one isn't.
    pub(crate) fn max_range(&self) -> f32 {
        (32767.0 * self.scale) as f32
    }

    /// Reads the three axes now, in Android's units.
    fn read(&self) -> Option<[f32; 3]> {
        let mut out = [0.0; 3];
        for (v, path) in out.iter_mut().zip(&self.axes) {
            *v = ((read_number(path)? + self.offset) * self.scale) as f32;
        }
        Some(out)
    }
}

/// Reads a sysfs number attribute without allocating.
fn read_number(path: &Path) -> Option<f64> {
    let mut buf = [0u8; 64];
    let n = fs::File::open(path).ok()?.read(&mut buf).ok()?;
    std::str::from_utf8(&buf[..n]).ok()?.trim().parse().ok()
}

/// The sensors present, found on first use.
pub(crate) fn list() -> &'static [Sensor] {
    static LIST: OnceLock<Vec<Sensor>> = OnceLock::new();
    LIST.get_or_init(|| {
        let root = std::env::var_os(TEST_DIR_ENV)
            .filter(|d| !d.is_empty())
            .map_or_else(|| PathBuf::from("/sys/bus/iio/devices"), PathBuf::from);
        discover(&root)
    })
}

/// The accelerometers and gyroscopes of the `iio:device*` folders under `root`, in
/// device-number order.
fn discover(root: &Path) -> Vec<Sensor> {
    let Ok(entries) = fs::read_dir(root) else {
        return Vec::new();
    };
    let mut devices: Vec<(u32, PathBuf)> = entries
        .flatten()
        .filter_map(|e| {
            let n = e
                .file_name()
                .to_str()?
                .strip_prefix("iio:device")?
                .parse()
                .ok()?;
            Some((n, e.path()))
        })
        .collect();
    devices.sort();
    let mut sensors = Vec::new();
    for (n, dir) in devices {
        let device = fs::read_to_string(dir.join("name"))
            .map(|s| s.trim().to_owned())
            .unwrap_or_else(|_| format!("iio:device{n}"));
        for kind in [Kind::Accelerometer, Kind::Gyroscope] {
            let ch = kind.channel();
            let axes = ["x", "y", "z"].map(|a| dir.join(format!("{ch}_{a}_raw")));
            if !axes.iter().all(|p| p.is_file()) {
                continue;
            }
            // A shared scale, or the x axis's (drivers name it either way).
            let Some(scale) = read_number(&dir.join(format!("{ch}_scale")))
                .or_else(|| read_number(&dir.join(format!("{ch}_x_scale"))))
            else {
                continue;
            };
            // shortcut: ignores in_*_mount_matrix (axes as the chip has them); apply it
            // once a device mounts its IMU rotated relative to the screen.
            sensors.push(Sensor {
                kind,
                name: CString::new(format!("{device} {}", kind.label())).unwrap_or_default(),
                scale,
                offset: read_number(&dir.join(format!("{ch}_offset"))).unwrap_or(0.0),
                axes,
            });
        }
    }
    sensors
}

/// One reading of sensor `sensor` (an index into [`list`]).
#[derive(Clone, Copy, Debug)]
pub(crate) struct Event {
    pub(crate) sensor: usize,
    /// `CLOCK_BOOTTIME` nanoseconds.
    pub(crate) timestamp: i64,
    pub(crate) values: [f32; 3],
}

/// Where a subscription's events go; called on the poller thread, with no lock held (it
/// may still be called once after [`unsubscribe`] returns).
pub(crate) type Sink = Arc<dyn Fn(&Event) + Send + Sync>;

struct Subscription {
    id: u64,
    sensor: usize,
    period: Duration,
    due: Instant,
    sink: Sink,
}

struct Poller {
    subs: Vec<Subscription>,
    next_id: u64,
    running: bool,
}

static POLLER: Mutex<Poller> = Mutex::new(Poller {
    subs: Vec::new(),
    next_id: 1,
    running: false,
});
/// Wakes the poller when subscriptions change.
static CHANGED: Condvar = Condvar::new();

fn poller() -> MutexGuard<'static, Poller> {
    POLLER.lock().unwrap_or_else(|e| e.into_inner())
}

/// A sampling period in microseconds, clamped to what the poller does.
fn period(us: i64) -> Duration {
    Duration::from_micros(us.clamp(MIN_PERIOD_US, MAX_PERIOD_US) as u64)
}

/// Starts reading sensor `sensor` every `period_us` (clamped to 5..200 ms) into `sink`;
/// returns the subscription's id, or `None` for no such sensor (or no poller thread).
pub(crate) fn subscribe(sensor: usize, period_us: i64, sink: Sink) -> Option<u64> {
    if sensor >= list().len() {
        return None;
    }
    let mut p = poller();
    if !p.running {
        std::thread::Builder::new()
            .name("sensors".into())
            .spawn(run)
            .inspect_err(|e| eprintln!("W/droiduin: sensor thread not started: {e}"))
            .ok()?;
        p.running = true;
    }
    let id = p.next_id;
    p.next_id += 1;
    p.subs.push(Subscription {
        id,
        sensor,
        period: period(period_us),
        due: Instant::now(),
        sink,
    });
    CHANGED.notify_all();
    Some(id)
}

/// Changes subscription `id`'s period.
pub(crate) fn set_period(id: u64, period_us: i64) {
    let mut p = poller();
    if let Some(s) = p.subs.iter_mut().find(|s| s.id == id) {
        s.period = period(period_us);
        s.due = Instant::now();
        CHANGED.notify_all();
    }
}

/// Ends subscription `id` (nothing for an unknown one).
pub(crate) fn unsubscribe(id: u64) {
    let mut p = poller();
    p.subs.retain(|s| s.id != id);
    CHANGED.notify_all();
}

/// The poller thread: reads due sensors (each once per round) and delivers, until no
/// subscription is left.
fn run() {
    let mut due: Vec<(usize, Sink)> = Vec::new();
    let mut readings: Vec<Option<Event>> = Vec::new();
    loop {
        {
            let mut p = poller();
            loop {
                if p.subs.is_empty() {
                    p.running = false;
                    return;
                }
                let now = Instant::now();
                let next = p.subs.iter().map(|s| s.due).min().unwrap_or(now);
                if next <= now {
                    break;
                }
                p = CHANGED
                    .wait_timeout(p, next - now)
                    .unwrap_or_else(|e| e.into_inner())
                    .0;
            }
            let now = Instant::now();
            for s in p.subs.iter_mut().filter(|s| s.due <= now) {
                // Keep the cadence, but never queue up missed rounds.
                s.due = (s.due + s.period).max(now);
                due.push((s.sensor, s.sink.clone()));
            }
        }
        let sensors = list();
        readings.clear();
        readings.resize(sensors.len(), None);
        for (i, sink) in due.drain(..) {
            let event = *readings[i].get_or_insert_with(|| Event {
                sensor: i,
                timestamp: boot_time_ns(),
                values: sensors[i].read().unwrap_or([f32::NAN; 3]),
            });
            if !event.values[0].is_nan() {
                sink(&event);
            }
        }
    }
}

/// `CLOCK_BOOTTIME` now, in nanoseconds.
fn boot_time_ns() -> i64 {
    let mut ts = ::libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: clock_gettime into a local.
    unsafe { ::libc::clock_gettime(::libc::CLOCK_BOOTTIME, &mut ts) };
    ts.tv_sec * 1_000_000_000 + ts.tv_nsec
}

#[cfg(test)]
pub(crate) mod tests {
    use std::sync::mpsc;

    use super::*;

    fn test_dir(name: &str) -> PathBuf {
        let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("../../target/droiduin-tests/sensors")
            .join(name);
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn write(dir: &Path, files: &[(&str, &str)]) {
        fs::create_dir_all(dir).unwrap();
        for (name, value) in files {
            fs::write(dir.join(name), value).unwrap();
        }
    }

    /// A fake IMU: accelerometer reading 1 g on z, gyroscope turning about x.
    fn imu(root: &Path, device: &str) {
        write(
            &root.join(device),
            &[
                ("name", "bmi260\n"),
                ("in_accel_x_raw", "0\n"),
                ("in_accel_y_raw", "-10\n"),
                ("in_accel_z_raw", "16384\n"),
                ("in_accel_scale", "0.000598550\n"),
                ("in_anglvel_x_raw", "1000\n"),
                ("in_anglvel_y_raw", "0\n"),
                ("in_anglvel_z_raw", "0\n"),
                ("in_anglvel_scale", "0.001065264\n"),
            ],
        );
    }

    #[test]
    fn finds_accelerometer_and_gyroscope_in_device_order() {
        let root = test_dir("discover");
        imu(&root, "iio:device10");
        write(
            &root.join("iio:device2"),
            &[
                ("in_accel_x_raw", "1"),
                ("in_accel_y_raw", "2"),
                ("in_accel_z_raw", "3"),
                ("in_accel_x_scale", "0.5"),
                ("in_accel_offset", "1"),
            ],
        );
        // No scale: not a sensor. Not an IIO device folder: ignored.
        write(
            &root.join("iio:device3"),
            &[
                ("in_anglvel_x_raw", "1"),
                ("in_anglvel_y_raw", "1"),
                ("in_anglvel_z_raw", "1"),
            ],
        );
        imu(&root, "trigger0");

        let s = discover(&root);
        let names: Vec<_> = s.iter().map(|s| s.name.to_str().unwrap()).collect();
        assert_eq!(
            names,
            [
                "iio:device2 Accelerometer",
                "bmi260 Accelerometer",
                "bmi260 Gyroscope"
            ]
        );
        assert_eq!(s[0].read(), Some([1.0, 1.5, 2.0]));
        let accel = s[1].read().unwrap();
        assert!((accel[2] - 9.8067).abs() < 0.001, "{accel:?}");
        assert_eq!(accel[0], 0.0);
        assert_eq!(s[2].kind, Kind::Gyroscope);
        assert!((s[2].read().unwrap()[0] - 1.065264).abs() < 1e-5);
    }

    #[test]
    fn no_sensors_without_iio() {
        assert!(discover(&test_dir("empty")).is_empty());
        assert!(discover(Path::new("/nonexistent/iio")).is_empty());
    }

    #[test]
    fn periods_are_clamped() {
        assert_eq!(period(0), Duration::from_millis(5));
        assert_eq!(period(20_000), Duration::from_millis(20));
        assert_eq!(period(10_000_000), Duration::from_millis(200));
    }

    /// Points [`list`] at one fake IMU (accelerometer 0, gyroscope 1), for every test that
    /// uses it; holding the guard keeps those tests (and their poller) apart.
    pub(crate) fn fake_imu() -> MutexGuard<'static, ()> {
        static SERIAL: Mutex<()> = Mutex::new(());
        static HOOK: std::sync::Once = std::sync::Once::new();
        HOOK.call_once(|| {
            let root = test_dir("hook");
            imu(&root, "iio:device0");
            // SAFETY: set once, before any test reads it (all go through here).
            unsafe { std::env::set_var(TEST_DIR_ENV, &root) };
        });
        let guard = SERIAL.lock().unwrap_or_else(|e| e.into_inner());
        assert_eq!(list().len(), 2);
        guard
    }

    /// The poller runs only while subscribed, and delivers the hook's readings.
    #[test]
    fn poller_runs_only_while_subscribed() {
        let _imu = fake_imu();
        assert!(!poller().running);
        assert!(subscribe(2, 0, Arc::new(|_| {})).is_none());

        let (tx, rx) = mpsc::channel();
        let tx = Mutex::new(tx);
        let id = subscribe(
            1,
            0,
            Arc::new(move |e| {
                let _ = tx.lock().unwrap().send(*e);
            }),
        )
        .unwrap();
        let a = rx.recv_timeout(Duration::from_secs(5)).unwrap();
        let b = rx.recv_timeout(Duration::from_secs(5)).unwrap();
        assert_eq!(a.sensor, 1);
        assert!((a.values[0] - 1.065264).abs() < 1e-5);
        assert!(b.timestamp > a.timestamp && a.timestamp > 0);

        unsubscribe(id);
        wait_idle();
    }

    /// Waits for the poller thread to end.
    pub(crate) fn wait_idle() {
        let start = Instant::now();
        while poller().running {
            assert!(
                start.elapsed() < Duration::from_secs(5),
                "poller still running"
            );
            std::thread::sleep(Duration::from_millis(5));
        }
    }
}
