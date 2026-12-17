//! `ASensorManager` (libandroid) over the machine's motion sensors ([`crate::sensors`]), as
//! the Java `SensorManager`: an `ASensor*` points at one of [`sensors::list`]'s entries,
//! and an event queue subscribes to the sensors it enables. Its events wait in the queue,
//! which signals an eventfd that the queue's looper (if one was given) watches, as
//! AOSP's queue does with its socket. With no sensors (most desktops) the list is empty and
//! default sensors are null, so games take their "no sensor" path. Direct channels and
//! additional-info events stay unsupported (`-EINVAL`).
//!
//! Spec reference: NDK `android/sensor.h`, `frameworks/base/native/android/sensor.cpp`,
//! `frameworks/native/libs/sensor/SensorEventQueue.cpp` @ android-15.0.0_r36.

use std::{
    collections::VecDeque,
    ffi::{c_char, c_int, c_void},
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd},
    ptr,
    sync::{Arc, Mutex, MutexGuard, OnceLock},
};

use super::looper::{self, EVENT_INPUT};
use crate::sensors::{self, Sensor};

/// The one `ASensorManager*` (never dereferenced by apps).
static MANAGER: u8 = 0;

/// `ASensorEventQueue_enableSensor`'s period (AOSP's `SENSOR_DELAY_NORMAL`), microseconds.
const DEFAULT_PERIOD_US: i64 = 200_000;
/// Events a queue keeps before dropping its oldest (an app not reading).
const QUEUE_CAP: usize = 256;
/// `ASENSOR_STATUS_ACCURACY_HIGH`.
const ACCURACY_HIGH: u32 = 3;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASensorManager_getInstance" | b"ASensorManager_getInstanceForPackage" => {
            manager as *const () as usize
        }
        b"ASensorManager_getSensorList" => sensor_list as *const () as usize,
        b"ASensorManager_getDynamicSensorList" => empty_list as *const () as usize,
        b"ASensorManager_getDefaultSensor" => default_sensor as *const () as usize,
        b"ASensorManager_getDefaultSensorEx" => default_sensor_ex as *const () as usize,
        b"ASensorManager_createEventQueue" => create_queue as *const () as usize,
        b"ASensorManager_destroyEventQueue" => destroy_queue as *const () as usize,
        b"ASensorEventQueue_enableSensor" => enable as *const () as usize,
        b"ASensorEventQueue_registerSensor" => register as *const () as usize,
        b"ASensorEventQueue_disableSensor" => disable as *const () as usize,
        b"ASensorEventQueue_setEventRate" => set_rate as *const () as usize,
        b"ASensorEventQueue_hasEvents" => has_events as *const () as usize,
        b"ASensorEventQueue_getEvents" => get_events as *const () as usize,
        b"ASensorEventQueue_requestAdditionalInfoEvents"
        | b"ASensorManager_createSharedMemoryDirectChannel"
        | b"ASensorManager_createHardwareBufferDirectChannel"
        | b"ASensorManager_configureDirectReport" => invalid as *const () as usize,
        b"ASensorManager_destroyDirectChannel" => nothing as *const () as usize,
        b"ASensor_getName" => sensor_name as *const () as usize,
        b"ASensor_getVendor" => vendor as *const () as usize,
        b"ASensor_getStringType" => string_type as *const () as usize,
        b"ASensor_getType" => kind as *const () as usize,
        b"ASensor_getMinDelay" => min_delay as *const () as usize,
        b"ASensor_getHandle" => handle as *const () as usize,
        b"ASensor_getResolution" => resolution as *const () as usize,
        b"ASensor_getFifoMaxEventCount"
        | b"ASensor_getFifoReservedEventCount"
        | b"ASensor_getReportingMode"
        | b"ASensor_isWakeUpSensor"
        | b"ASensor_isDirectChannelTypeSupported"
        | b"ASensor_getHighestDirectReportRateLevel" => zero as *const () as usize,
        _ => return None,
    })
}

extern "C" fn manager() -> *const u8 {
    &MANAGER
}

/// The `ASensorList`: a pointer per sensor, then a null.
fn list() -> &'static [usize] {
    static LIST: OnceLock<Vec<usize>> = OnceLock::new();
    LIST.get_or_init(|| {
        let mut l: Vec<usize> = sensors::list()
            .iter()
            .map(|s| s as *const _ as usize)
            .collect();
        l.push(0);
        l
    })
}

/// The index in [`sensors::list`] and the sensor an `ASensor*` points at; `None` for a
/// pointer that is not one of them.
fn sensor(p: *const c_void) -> Option<(usize, &'static Sensor)> {
    let all = sensors::list();
    let i = all.iter().position(|s| ptr::eq(s, p.cast()))?;
    Some((i, &all[i]))
}

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn sensor_list(_m: *const c_void, out: *mut *const usize) -> c_int {
    let l = list();
    if !out.is_null() {
        // SAFETY: per the contract.
        unsafe { *out = l.as_ptr() };
    }
    (l.len() - 1) as c_int
}

/// # Safety
/// `out` is null or writable.
unsafe extern "C" fn empty_list(_m: *const c_void, out: *mut *const usize) -> c_int {
    static EMPTY: [usize; 1] = [0];
    if !out.is_null() {
        // SAFETY: per the contract.
        unsafe { *out = EMPTY.as_ptr() };
    }
    0
}

extern "C" fn default_sensor(_m: *const c_void, kind: c_int) -> *const Sensor {
    sensors::list()
        .iter()
        .find(|s| s.kind.android_type() == kind)
        .map_or(ptr::null(), ptr::from_ref)
}

extern "C" fn default_sensor_ex(m: *const c_void, kind: c_int, wake_up: bool) -> *const Sensor {
    // None of them is a wake-up sensor.
    if wake_up {
        ptr::null()
    } else {
        default_sensor(m, kind)
    }
}

/// `ASensorEvent` (104 bytes): a vector event's x, y, z in `data[0..3]`, its status in the
/// first byte of `data[3]`.
#[repr(C)]
#[derive(Clone, Copy)]
struct ASensorEvent {
    version: i32,
    sensor: i32,
    kind: i32,
    reserved0: i32,
    timestamp: i64,
    data: [f32; 16],
    flags: u32,
    reserved1: [i32; 3],
}

const _: () = assert!(size_of::<ASensorEvent>() == 104);

impl ASensorEvent {
    fn new(e: &sensors::Event) -> ASensorEvent {
        let mut data = [0.0; 16];
        data[..3].copy_from_slice(&e.values);
        // The status byte, then three reserved zero bytes (little-endian).
        data[3] = f32::from_bits(ACCURACY_HIGH);
        ASensorEvent {
            version: size_of::<ASensorEvent>() as i32,
            sensor: e.sensor as i32 + 1,
            kind: sensors::list()[e.sensor].kind.android_type(),
            reserved0: 0,
            timestamp: e.timestamp,
            data,
            flags: 0,
            reserved1: [0; 3],
        }
    }
}

/// An `ASensorEventQueue*`.
struct Queue {
    shared: Arc<Shared>,
    /// The looper watching the eventfd, if any.
    looper: *const c_void,
}

/// What a queue shares with its subscriptions' sinks.
struct Shared {
    /// Readable while events wait.
    fd: OwnedFd,
    state: Mutex<State>,
}

#[derive(Default)]
struct State {
    events: VecDeque<ASensorEvent>,
    /// (sensor index, subscription id) per enabled sensor.
    enabled: Vec<(usize, u64)>,
}

impl Shared {
    fn state(&self) -> MutexGuard<'_, State> {
        self.state.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// From the poller thread: queues `e` and signals the fd.
    fn push(&self, e: &sensors::Event) {
        let mut st = self.state();
        if st.events.len() == QUEUE_CAP {
            st.events.pop_front();
        }
        st.events.push_back(ASensorEvent::new(e));
        let one = 1u64;
        // SAFETY: an 8-byte write to our eventfd.
        unsafe { ::libc::write(self.fd.as_raw_fd(), (&raw const one).cast(), 8) };
    }

    /// Subscribes the queue to sensor `i` (or changes its period if enabled already).
    fn enable(self: &Arc<Self>, i: usize, period_us: i64) -> c_int {
        if let Some(&(_, id)) = self.state().enabled.iter().find(|e| e.0 == i) {
            sensors::set_period(id, period_us);
            return 0;
        }
        let me = Arc::clone(self);
        let Some(id) = sensors::subscribe(i, period_us, Arc::new(move |e| me.push(e))) else {
            return -::libc::EINVAL;
        };
        self.state().enabled.push((i, id));
        0
    }

    fn disable(&self, i: usize) -> c_int {
        let mut st = self.state();
        let Some(at) = st.enabled.iter().position(|e| e.0 == i) else {
            return -::libc::EINVAL;
        };
        let (_, id) = st.enabled.swap_remove(at);
        drop(st);
        sensors::unsubscribe(id);
        0
    }
}

/// # Safety
/// `q` is null or a live queue from [`create_queue`].
unsafe fn queue<'a>(q: *mut c_void) -> Option<&'a Queue> {
    // SAFETY: per the contract.
    unsafe { q.cast::<Queue>().as_ref() }
}

/// # Safety
/// `l` is null or a live looper.
unsafe extern "C" fn create_queue(
    _m: *const c_void,
    l: *mut c_void,
    ident: c_int,
    callback: Option<looper::Callback>,
    data: *mut c_void,
) -> *mut c_void {
    // SAFETY: plain eventfd(2).
    let fd = unsafe { ::libc::eventfd(0, ::libc::EFD_CLOEXEC | ::libc::EFD_NONBLOCK) };
    if fd < 0 {
        return ptr::null_mut();
    }
    let shared = Arc::new(Shared {
        // SAFETY: a new fd we own.
        fd: unsafe { OwnedFd::from_raw_fd(fd) },
        state: Mutex::default(),
    });
    if !l.is_null() {
        // SAFETY: per the contract.
        unsafe { looper::looper(l) }.add(fd, ident, EVENT_INPUT, callback, data);
    }
    Box::into_raw(Box::new(Queue { shared, looper: l })).cast()
}

/// # Safety
/// `q` is null or from [`create_queue`], not used afterwards; its looper is still live.
unsafe extern "C" fn destroy_queue(_m: *const c_void, q: *mut c_void) -> c_int {
    if q.is_null() {
        return -::libc::EINVAL;
    }
    // SAFETY: per the contract.
    let q = unsafe { Box::from_raw(q.cast::<Queue>()) };
    // shortcut: holds no reference on the looper (AOSP's sp<Looper> does); fine while
    // games destroy their queue before their looper, as the NDK samples do.
    if !q.looper.is_null() {
        // SAFETY: per the contract.
        unsafe { looper::looper(q.looper) }.remove(q.shared.fd.as_raw_fd(), None);
    }
    let ids: Vec<u64> = q.shared.state().enabled.drain(..).map(|e| e.1).collect();
    for id in ids {
        sensors::unsubscribe(id);
    }
    0
}

/// # Safety
/// `q` is null or a live queue.
unsafe extern "C" fn enable(q: *mut c_void, s: *const c_void) -> c_int {
    // SAFETY: per the contract.
    unsafe { register(q, s, DEFAULT_PERIOD_US as i32, 0) }
}

/// # Safety
/// `q` is null or a live queue.
unsafe extern "C" fn register(
    q: *mut c_void,
    s: *const c_void,
    period_us: i32,
    _lat: i64,
) -> c_int {
    // SAFETY: per the contract.
    match (unsafe { queue(q) }, sensor(s)) {
        (Some(q), Some((i, _))) if period_us >= 0 => q.shared.enable(i, period_us.into()),
        _ => -::libc::EINVAL,
    }
}

/// # Safety
/// `q` is null or a live queue.
unsafe extern "C" fn disable(q: *mut c_void, s: *const c_void) -> c_int {
    // SAFETY: per the contract.
    match (unsafe { queue(q) }, sensor(s)) {
        (Some(q), Some((i, _))) => q.shared.disable(i),
        _ => -::libc::EINVAL,
    }
}

/// # Safety
/// `q` is null or a live queue.
unsafe extern "C" fn set_rate(q: *mut c_void, s: *const c_void, usec: i32) -> c_int {
    // SAFETY: per the contract.
    let (Some(q), Some((i, _))) = (unsafe { queue(q) }, sensor(s)) else {
        return -::libc::EINVAL;
    };
    let st = q.shared.state();
    match st.enabled.iter().find(|e| e.0 == i) {
        Some(&(_, id)) if usec >= 0 => {
            drop(st);
            sensors::set_period(id, usec.into());
            0
        }
        _ => -::libc::EINVAL,
    }
}

/// # Safety
/// `q` is null or a live queue.
unsafe extern "C" fn has_events(q: *mut c_void) -> c_int {
    // SAFETY: per the contract.
    match unsafe { queue(q) } {
        Some(q) => c_int::from(!q.shared.state().events.is_empty()),
        None => -::libc::EINVAL,
    }
}

/// # Safety
/// `q` is null or a live queue; `out` has room for `count` events.
unsafe extern "C" fn get_events(q: *mut c_void, out: *mut ASensorEvent, count: usize) -> isize {
    // SAFETY: per the contract.
    let Some(q) = (unsafe { queue(q) }) else {
        return -::libc::EINVAL as isize;
    };
    if out.is_null() {
        return -::libc::EINVAL as isize;
    }
    let mut st = q.shared.state();
    let n = count.min(st.events.len());
    for (k, e) in st.events.drain(..n).enumerate() {
        // SAFETY: `k < count`, per the contract.
        unsafe { out.add(k).write(e) };
    }
    if st.events.is_empty() {
        // Not readable until the next push (under the same lock).
        let mut v = 0u64;
        // SAFETY: an 8-byte read from our non-blocking eventfd.
        unsafe { ::libc::read(q.shared.fd.as_raw_fd(), (&raw mut v).cast(), 8) };
    }
    n as isize
}

extern "C" fn sensor_name(s: *const c_void) -> *const c_char {
    sensor(s).map_or(ptr::null(), |(_, s)| s.name.as_ptr())
}

extern "C" fn vendor(s: *const c_void) -> *const c_char {
    sensor(s).map_or(ptr::null(), |_| c"Linux IIO".as_ptr())
}

extern "C" fn string_type(s: *const c_void) -> *const c_char {
    sensor(s).map_or(ptr::null(), |(_, s)| s.kind.string_type().as_ptr())
}

extern "C" fn kind(s: *const c_void) -> c_int {
    sensor(s).map_or(0, |(_, s)| s.kind.android_type())
}

/// The fastest period, microseconds (the poller's).
extern "C" fn min_delay(s: *const c_void) -> c_int {
    sensor(s).map_or(0, |_| 5_000)
}

extern "C" fn handle(s: *const c_void) -> c_int {
    sensor(s).map_or(0, |(i, _)| i as c_int + 1)
}

extern "C" fn resolution(s: *const c_void) -> f32 {
    sensor(s).map_or(0.0, |(_, s)| s.scale as f32)
}

extern "C" fn zero() -> isize {
    0
}

extern "C" fn invalid() -> c_int {
    -::libc::EINVAL
}

extern "C" fn nothing() {}

#[cfg(test)]
mod tests {
    use std::{
        ffi::CStr,
        time::{Duration, Instant},
    };

    use super::*;
    use crate::sensors::tests::{fake_imu, wait_idle};

    fn sensors_listed() -> Vec<*const c_void> {
        let mut out = ptr::null();
        // SAFETY: a local out pointer.
        let n = unsafe { sensor_list(ptr::null(), &mut out) };
        // SAFETY: the list has `n` entries.
        unsafe { std::slice::from_raw_parts(out, n as usize) }
            .iter()
            .map(|&p| p as *const c_void)
            .collect()
    }

    #[test]
    fn lists_the_fake_imu() {
        let _imu = fake_imu();
        let l = sensors_listed();
        assert_eq!(l.len(), 2);
        assert_eq!(kind(l[0]), 1);
        assert_eq!(kind(l[1]), 4);
        assert_eq!(handle(l[1]), 2);
        assert_eq!(default_sensor(ptr::null(), 4).cast(), l[1]);
        assert!(default_sensor(ptr::null(), 5).is_null());
        assert!(default_sensor_ex(ptr::null(), 1, true).is_null());
        // SAFETY: our own C strings.
        let (n, t) = unsafe {
            (
                CStr::from_ptr(sensor_name(l[0])),
                CStr::from_ptr(string_type(l[0])),
            )
        };
        assert_eq!(n, c"bmi260 Accelerometer");
        assert_eq!(t, c"android.sensor.accelerometer");
        // Not a sensor: answers for none.
        let bogus = &MANAGER as *const u8 as *const c_void;
        assert!(sensor_name(bogus).is_null());
        assert_eq!(kind(bogus), 0);
    }

    #[test]
    fn queue_delivers_while_enabled() {
        let _imu = fake_imu();
        let accel = sensors_listed()[0];
        // SAFETY: no looper; the queue is used, then destroyed, here only.
        unsafe {
            let q = create_queue(ptr::null(), ptr::null_mut(), 1, None, ptr::null_mut());
            assert!(!q.is_null());
            assert_eq!(has_events(q), 0);
            assert_eq!(disable(q, accel), -::libc::EINVAL);
            assert_eq!(set_rate(q, accel, 10_000), -::libc::EINVAL);
            assert_eq!(enable(q, ptr::null()), -::libc::EINVAL);
            assert_eq!(register(q, accel, 5_000, 0), 0);

            let start = Instant::now();
            while has_events(q) == 0 {
                assert!(start.elapsed() < Duration::from_secs(5), "no event");
                std::thread::sleep(Duration::from_millis(2));
            }
            let mut out = [ASensorEvent::new(&sensors::Event {
                sensor: 1,
                timestamp: 0,
                values: [0.0; 3],
            }); 4];
            let n = get_events(q, out.as_mut_ptr(), out.len());
            assert!(n >= 1);
            let e = out[0];
            assert_eq!((e.version, e.sensor, e.kind), (104, 1, 1));
            assert!((e.data[2] - 9.8067).abs() < 0.001);
            assert_eq!(e.data[3].to_bits(), ACCURACY_HIGH);
            assert!(e.timestamp > 0);

            assert_eq!(set_rate(q, accel, 100_000), 0);
            assert_eq!(disable(q, accel), 0);
            wait_idle();
            assert_eq!(enable(q, accel), 0);
            assert_eq!(destroy_queue(ptr::null(), q), 0);
        }
        wait_idle();
    }

    #[test]
    fn no_events_without_sensors_enabled() {
        let _imu = fake_imu();
        // SAFETY: as above.
        unsafe {
            let q = create_queue(ptr::null(), ptr::null_mut(), 1, None, ptr::null_mut());
            let mut out = [0u8; 104];
            assert_eq!(get_events(q, out.as_mut_ptr().cast(), 1), 0);
            assert_eq!(destroy_queue(ptr::null(), q), 0);
        }
    }
}
