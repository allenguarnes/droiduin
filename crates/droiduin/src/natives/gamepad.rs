//! `droiduin.display.Gamepads` natives: the app's game controllers (`crate::gamepad`), read
//! on the main thread from the Looper's epoll, as the Wayland display is.
//!
//! Nothing happens until the framework first needs input devices (`nStart`: an app asked for
//! them, or a window got focus): then the controllers present are opened and announced
//! (`onAdded`), on the calling thread. `nAttach`, on the main thread, puts their descriptors
//! and an inotify watch on the nodes' directory in the main Looper: from then on each
//! readable controller has its events read and made into key and motion upcalls (`onKey`,
//! `onMotion`; the axis values go into the `float[]` `onAdded` returned), and controllers
//! come and go (`onAdded`, `onRemoved`, after canceled releases of the buttons held). Reading
//! allocates nothing.
//!
//! A controller that can rumble is announced with a vibrator: `nVibrate` (any thread, even
//! from within an upcall) plays a pattern on it ([`Rumble`], kept apart in [`RUMBLES`]),
//! stepped on by a timerfd in the main Looper, and `nCancelVibrate` stops it; a controller
//! going away stops its rumble.

use std::{
    ffi::c_void,
    mem::MaybeUninit,
    os::fd::{AsRawFd as _, FromRawFd as _, OwnedFd},
    sync::Mutex,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{
        GlobalRef, JClass, JFloatArray, JIntArray, JLongArray, JObject, JStaticMethodID, JValue,
    },
    signature::{Primitive, ReturnType},
    sys::{jint, jlong, jvalue},
};
use rustix::fs::inotify::{self, ReadFlags};

use super::message_queue::event_loop;
use crate::gamepad::{
    self,
    caps::Caps,
    device::{Device, InputEvent, Output},
    node::is_event_node,
    rumble::{self, Rumble},
};

const GAMEPADS: &str = "droiduin/display/Gamepads";

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        GAMEPADS,
        &[
            native("nStart", "()V", start as *mut c_void),
            native(
                "nAttach",
                "(Landroid/os/MessageQueue;)V",
                attach as *mut c_void,
            ),
            native("nVibrate", "(I[J[III)V", vibrate as *mut c_void),
            native("nCancelVibrate", "(II)V", cancel_vibrate as *mut c_void),
        ],
    )
}

struct Upcalls {
    class: GlobalRef,
    added: JStaticMethodID,
    removed: JStaticMethodID,
    key: JStaticMethodID,
    motion: JStaticMethodID,
}

struct Pad {
    id: i32,
    /// Its node's name (`event<N>`).
    node: String,
    fd: OwnedFd,
    device: Device,
    /// The `float[]` the motion upcall reads the axis values from.
    values: GlobalRef,
    watch: Option<usize>,
}

struct State {
    up: Upcalls,
    watch: OwnedFd,
    pads: Vec<Pad>,
    next_id: i32,
    /// The main Looper's `EventLoop` handle once attached; 0 before.
    looper: jlong,
}

/// Set by `nStart`; the fd callbacks run on the main thread, `nStart` may run on another.
static STATE: Mutex<Option<State>> = Mutex::new(None);

/// The rumbles of the open controllers that have one. Apart from [`STATE`], which upcalls
/// hold (an app may vibrate from a key handler); taken after it, never the other way, and
/// never held across an upcall.
struct Rumbles {
    /// Fires when a rumble's next step is due (a `CLOCK_MONOTONIC` timerfd, made by
    /// `nStart`); without it, no controller rumbles.
    timer: Option<OwnedFd>,
    pads: Vec<Rumble>,
}

static RUMBLES: Mutex<Rumbles> = Mutex::new(Rumbles {
    timer: None,
    pads: Vec::new(),
});

fn rumbles() -> std::sync::MutexGuard<'static, Rumbles> {
    RUMBLES.lock().unwrap_or_else(|e| e.into_inner())
}

fn i(v: i32) -> jvalue {
    JValue::Int(v).as_jni()
}

impl Upcalls {
    fn call(&self, env: &mut JNIEnv, method: JStaticMethodID, args: &[jvalue]) {
        let class: &JClass = self.class.as_obj().into();
        // SAFETY: `method` is a static void method of `class` whose signature matches
        // `args` at each call site.
        let _ = unsafe {
            env.call_static_method_unchecked(
                class,
                method,
                ReturnType::Primitive(Primitive::Void),
                args,
            )
        };
    }
}

/// `nStart()`: opens the controllers present and announces them.
extern "system" fn start(mut env: JNIEnv, class: JClass) {
    let mut state = STATE.lock().unwrap_or_else(|e| e.into_inner());
    if state.is_some() {
        return;
    }
    let up = {
        let mut id = |name: &str, sig: &str| env.get_static_method_id(&class, name, sig);
        let (Ok(added), Ok(removed), Ok(key), Ok(motion)) = (
            id(
                "onAdded",
                "(ILjava/lang/String;Ljava/lang/String;IIIIZ[I[F[I)[F",
            ),
            id("onRemoved", "(I)V"),
            id("onKey", "(IZZIIJ)V"),
            id("onMotion", "(IJ)V"),
        ) else {
            return; // NoSuchMethodError pending
        };
        let Ok(class) = env.new_global_ref(&class) else {
            return;
        };
        Upcalls {
            class,
            added,
            removed,
            key,
            motion,
        }
    };
    let (watch, names) = match gamepad::watch() {
        Ok(w) => w,
        Err(e) => {
            if crate::run::verbose() {
                eprintln!("I/droiduin: no game controllers: {e}");
            }
            return;
        }
    };
    // SAFETY: timerfd_create has no memory arguments.
    let timer = unsafe {
        libc::timerfd_create(
            libc::CLOCK_MONOTONIC,
            libc::TFD_NONBLOCK | libc::TFD_CLOEXEC,
        )
    };
    if timer >= 0 {
        // SAFETY: a new descriptor that nothing else owns.
        rumbles().timer = Some(unsafe { OwnedFd::from_raw_fd(timer) });
    } else {
        let e = std::io::Error::last_os_error();
        eprintln!("W/droiduin: game controllers won't rumble: {e}");
    }
    let state = state.insert(State {
        up,
        watch,
        pads: Vec::new(),
        next_id: 1,
        looper: 0,
    });
    for name in names {
        open(&mut env, state, name);
    }
}

/// `nAttach(queue)`, on the main thread: reads the controllers from its Looper from now on.
extern "system" fn attach(mut env: JNIEnv, _: JClass, queue: JObject) {
    let looper = match env.get_field(&queue, "mPtr", "J").and_then(|v| v.j()) {
        Ok(ptr) if ptr != 0 => ptr,
        _ => {
            let _ = env.exception_clear();
            return;
        }
    };
    let mut guard = STATE.lock().unwrap_or_else(|e| e.into_inner());
    let Some(state) = guard.as_mut() else {
        return;
    };
    if state.looper != 0 {
        return;
    }
    state.looper = looper;
    // SAFETY: the handle comes from the calling (main) thread's own live MessageQueue.
    let lp = unsafe { event_loop(looper) };
    if let Err(e) = lp.add_fd(
        state.watch.as_raw_fd(),
        libc::EPOLLIN as u32,
        Box::new(|env, _| on_watch(env)),
    ) {
        eprintln!("W/droiduin: game controller hotplug not watched: {e}");
    }
    if let Some(timer) = &rumbles().timer
        && let Err(e) = lp.add_fd(
            timer.as_raw_fd(),
            libc::EPOLLIN as u32,
            Box::new(|env, _| on_timer(env)),
        )
    {
        eprintln!("W/droiduin: game controller rumble not timed: {e}");
    }
    for pad in &mut state.pads {
        pad.watch = watch_pad(looper, pad);
    }
}

fn watch_pad(looper: jlong, pad: &Pad) -> Option<usize> {
    // SAFETY: `looper` is the main thread's live loop, and this runs on the main thread.
    let lp = unsafe { event_loop(looper) };
    let id = pad.id;
    lp.add_fd(
        pad.fd.as_raw_fd(),
        libc::EPOLLIN as u32,
        Box::new(move |env, _| on_readable(env, id)),
    )
    .inspect_err(|e| eprintln!("W/droiduin: game controller {} not read: {e}", pad.node))
    .ok()
}

/// Opens controller node `name` and announces it; skips it quietly when it can't be opened.
fn open(env: &mut JNIEnv, state: &mut State, name: String) {
    let (fd, caps) = match gamepad::open(&name) {
        Ok(o) => o,
        Err(e) => {
            if crate::run::verbose() {
                eprintln!("I/droiduin: game controller {name} not opened: {e}");
            }
            return;
        }
    };
    let id = state.next_id;
    state.next_id += 1;
    let rumble = (caps.has_rumble() && rumbles().timer.is_some())
        .then(|| fd.try_clone())
        .and_then(|r| {
            r.inspect_err(|e| eprintln!("W/droiduin: game controller {name} won't rumble: {e}"))
                .ok()
        })
        .map(|fd| Rumble::new(id, fd));
    let device = Device::new(caps);
    let Some(values) = announce(env, &state.up, id, &device, rumble.is_some()) else {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
        return;
    };
    if crate::run::verbose() {
        let c = &device.caps;
        eprintln!(
            "I/droiduin: game controller {id}: {} ({name}, {:04x}:{:04x} version {:04x}{})",
            c.name,
            c.vendor,
            c.product,
            c.version,
            if rumble.is_some() { ", rumble" } else { "" }
        );
    }
    if let Some(r) = rumble {
        rumbles().pads.push(r);
    }
    let mut pad = Pad {
        id,
        node: name,
        fd,
        device,
        values,
        watch: None,
    };
    if state.looper != 0 {
        pad.watch = watch_pad(state.looper, &pad);
    }
    state.pads.push(pad);
}

/// `onAdded`: the device's description; the `float[]` for its axis values.
fn announce(
    env: &mut JNIEnv,
    up: &Upcalls,
    id: i32,
    device: &Device,
    vibrator: bool,
) -> Option<GlobalRef> {
    let c: &Caps = &device.caps;
    let axes = device.axis_ids();
    let mut ranges = Vec::with_capacity(axes.len() * 5);
    for a in &device.axes {
        let range = [a.min, a.max, a.flat, a.fuzz, a.resolution];
        ranges.extend_from_slice(&range);
        if a.compat >= 0 {
            ranges.extend_from_slice(&range);
        }
    }
    let name = env.new_string(&c.name).ok()?;
    let uniq = env.new_string(&c.uniq).ok()?;
    let axes_array = env.new_int_array(axes.len() as i32).ok()?;
    env.set_int_array_region(&axes_array, 0, &axes).ok()?;
    let ranges_array = env.new_float_array(ranges.len() as i32).ok()?;
    env.set_float_array_region(&ranges_array, 0, &ranges).ok()?;
    let codes = device.key_codes();
    let codes_array = env.new_int_array(codes.len() as i32).ok()?;
    env.set_int_array_region(&codes_array, 0, &codes).ok()?;
    let class: &JClass = up.class.as_obj().into();
    // SAFETY: `added` is `onAdded` of `class`, called with its signature's arguments.
    let values = unsafe {
        env.call_static_method_unchecked(
            class,
            up.added,
            ReturnType::Array,
            &[
                i(id),
                JValue::Object(&name).as_jni(),
                JValue::Object(&uniq).as_jni(),
                i(c.bus.into()),
                i(c.vendor.into()),
                i(c.product.into()),
                i(device.sources()),
                JValue::Bool(vibrator.into()).as_jni(),
                JValue::Object(&axes_array).as_jni(),
                JValue::Object(&ranges_array).as_jni(),
                JValue::Object(&codes_array).as_jni(),
            ],
        )
    }
    .and_then(|v| v.l())
    .ok()?;
    env.new_global_ref(values).ok()
}

/// A controller's events are waiting: reads them all and makes them upcalls.
fn on_readable(env: &mut JNIEnv, id: i32) {
    let mut guard = STATE.lock().unwrap_or_else(|e| e.into_inner());
    let Some(state) = guard.as_mut() else {
        return;
    };
    let Some(index) = state.pads.iter().position(|p| p.id == id) else {
        return;
    };
    let mut buf = [InputEvent::default(); 64];
    loop {
        let pad = &mut state.pads[index];
        // SAFETY: reads at most the buffer's size into it; `InputEvent` is `input_event`.
        let n = unsafe {
            libc::read(
                pad.fd.as_raw_fd(),
                buf.as_mut_ptr().cast(),
                size_of_val(&buf),
            )
        };
        if n < 0 {
            match std::io::Error::last_os_error().raw_os_error() {
                Some(libc::EINTR) => continue,
                Some(libc::EAGAIN) => return,
                _ => {} // ENODEV: unplugged
            }
        }
        if n <= 0 {
            remove(env, state, index);
            return;
        }
        let up = &state.up;
        let Pad { device, values, .. } = pad;
        let values: &JFloatArray = values.as_obj().into();
        for ev in &buf[..n as usize / size_of::<InputEvent>()] {
            let time = event_time(ev);
            device.process(ev, &mut |d, out| deliver(env, up, id, values, d, out, time));
            if env.exception_check().unwrap_or(true) {
                return;
            }
        }
    }
}

/// The event's time in ms on `SystemClock.uptimeMillis`'s clock (`CLOCK_MONOTONIC`, which
/// `node::open` asks for); now for a stamp-less one (the test hook's).
fn event_time(ev: &InputEvent) -> i64 {
    if ev.sec != 0 || ev.usec != 0 {
        return ev.sec * 1000 + ev.usec / 1000;
    }
    now()
}

/// Now, in ms on `CLOCK_MONOTONIC`.
fn now() -> i64 {
    let mut t = MaybeUninit::<libc::timespec>::uninit();
    // SAFETY: clock_gettime fills `t`.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, t.as_mut_ptr()) };
    // SAFETY: filled above (CLOCK_MONOTONIC can't fail).
    let t = unsafe { t.assume_init() };
    t.tv_sec * 1000 + t.tv_nsec / 1_000_000
}

fn deliver(
    env: &mut JNIEnv,
    up: &Upcalls,
    id: i32,
    values: &JFloatArray,
    device: &Device,
    out: Output,
    time: i64,
) {
    match out {
        Output::Key {
            down,
            canceled,
            key_code,
            scan_code,
        } => up.call(
            env,
            up.key,
            &[
                i(id),
                JValue::Bool(down.into()).as_jni(),
                JValue::Bool(canceled.into()).as_jni(),
                i(key_code),
                i(scan_code.into()),
                JValue::Long(time).as_jni(),
            ],
        ),
        Output::Motion => {
            if env
                .set_float_array_region(values, 0, device.values())
                .is_ok()
            {
                up.call(env, up.motion, &[i(id), JValue::Long(time).as_jni()]);
            }
        }
    }
}

/// Controller `index` went away: its held buttons are released as canceled, then it is
/// removed.
fn remove(env: &mut JNIEnv, state: &mut State, index: usize) {
    let mut pad = state.pads.remove(index);
    {
        let mut rumbles = rumbles();
        // Dropped: its rumble stops.
        rumbles.pads.retain(|r| r.id != pad.id);
        rearm(&rumbles);
    }
    if let Some(w) = pad.watch
        && state.looper != 0
    {
        // SAFETY: the main thread's live loop, on the main thread.
        let _ = unsafe { event_loop(state.looper) }.remove_fd(w);
    }
    let time = now();
    let values: &JFloatArray = pad.values.as_obj().into();
    let up = &state.up;
    pad.device
        .reset(&mut |d, out| deliver(env, up, pad.id, values, d, out, time));
    up.call(env, up.removed, &[i(pad.id)]);
    if crate::run::verbose() {
        eprintln!(
            "I/droiduin: game controller {} ({}) removed",
            pad.id, pad.node
        );
    }
}

/// The nodes' directory changed: opens new controllers, removes gone ones.
fn on_watch(env: &mut JNIEnv) {
    let mut guard = STATE.lock().unwrap_or_else(|e| e.into_inner());
    let Some(state) = guard.as_mut() else {
        return;
    };
    let mut changes: Vec<(String, bool)> = Vec::new();
    let mut buf = [MaybeUninit::<u8>::uninit(); 4096];
    let mut reader = inotify::Reader::new(&state.watch, &mut buf);
    loop {
        match reader.next() {
            Ok(event) => {
                let Some(name) = event.file_name().and_then(|n| n.to_str().ok()) else {
                    continue;
                };
                if is_event_node(name) {
                    let gone = event
                        .events()
                        .intersects(ReadFlags::DELETE | ReadFlags::MOVED_FROM);
                    changes.push((name.to_owned(), gone));
                }
            }
            Err(rustix::io::Errno::INTR) => continue,
            Err(_) => break, // EAGAIN: all read
        }
    }
    for (name, gone) in changes {
        let open_at = state.pads.iter().position(|p| p.node == name);
        match (gone, open_at) {
            (true, Some(index)) => remove(env, state, index),
            (false, None) => open(env, state, name),
            _ => {}
        }
    }
}

/// `nVibrate(id, timings, amplitudes, repeat, token)`: plays a rumble pattern on controller
/// `id` (AOSP `nativeVibrate`), for vibrator `token`; any thread.
extern "system" fn vibrate(
    env: JNIEnv,
    _: JClass,
    id: jint,
    timings: JLongArray,
    amplitudes: JIntArray,
    repeat: jint,
    token: jint,
) {
    let mut t = [0i64; rumble::MAX_PATTERN + 1];
    let mut a = [0i32; rumble::MAX_PATTERN + 1];
    let n = env.get_array_length(&timings).unwrap_or(0).max(0) as usize;
    let m = env.get_array_length(&amplitudes).unwrap_or(0).max(0) as usize;
    if n != m {
        return;
    }
    // A longer pattern is read only as far as needed to be refused.
    let len = n.min(t.len());
    if env
        .get_long_array_region(&timings, 0, &mut t[..len])
        .is_err()
        || env
            .get_int_array_region(&amplitudes, 0, &mut a[..len])
            .is_err()
    {
        return;
    }
    let mut rumbles = rumbles();
    if let Some(r) = rumbles.pads.iter_mut().find(|r| r.id == id) {
        r.vibrate(&t[..len], &a[..len], repeat, token, now());
        rearm(&rumbles);
    }
}

/// `nCancelVibrate(id, token)`: stops controller `id`'s rumble if vibrator `token` started it.
extern "system" fn cancel_vibrate(_: JNIEnv, _: JClass, id: jint, token: jint) {
    let mut rumbles = rumbles();
    if let Some(r) = rumbles.pads.iter_mut().find(|r| r.id == id) {
        r.cancel(token);
        rearm(&rumbles);
    }
}

/// The rumble timer fired: plays the steps that are due.
fn on_timer(_: &mut JNIEnv) {
    let mut rumbles = rumbles();
    if let Some(timer) = &rumbles.timer {
        let mut expirations = 0u64;
        // SAFETY: reads the 8-byte expiration count into `expirations`.
        unsafe { libc::read(timer.as_raw_fd(), (&raw mut expirations).cast(), 8) };
    }
    let now = now();
    for r in &mut rumbles.pads {
        if r.next_time().is_some_and(|t| t <= now) {
            r.step(now);
        }
    }
    rearm(&rumbles);
}

/// Sets the rumble timer to the earliest next step, or disarms it.
fn rearm(rumbles: &Rumbles) {
    let Some(timer) = &rumbles.timer else {
        return;
    };
    let next = rumbles.pads.iter().filter_map(Rumble::next_time).min();
    // An absolute time of zero disarms; a due step fires at once (1 ns).
    let at = next
        .map_or(0, |ms| ms.max(0) * 1_000_000)
        .max(i64::from(next.is_some()));
    let spec = libc::itimerspec {
        it_interval: libc::timespec {
            tv_sec: 0,
            tv_nsec: 0,
        },
        it_value: libc::timespec {
            tv_sec: at / 1_000_000_000,
            tv_nsec: at % 1_000_000_000,
        },
    };
    // SAFETY: reads one `itimerspec`; no old value is asked for.
    unsafe {
        libc::timerfd_settime(
            timer.as_raw_fd(),
            libc::TFD_TIMER_ABSTIME,
            &spec,
            std::ptr::null_mut(),
        )
    };
}
