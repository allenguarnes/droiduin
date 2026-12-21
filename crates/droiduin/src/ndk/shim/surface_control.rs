//! `ASurfaceControl` / `ASurfaceTransaction` (libandroid, API 29): compositor layers an app
//! fills with `AHardwareBuffer`s itself, under a window or a Java `SurfaceControl`.
//!
//! The layers are `display/layers`: Wayland subsurfaces of the surface behind the window,
//! kept by the process that shows it. In another process (Chromium's GPU process, given the
//! Surface or `SurfaceControl` in a parcel) the same calls cross over Binder. An
//! `ASurfaceControl*` is a reference-counted [`Control`]: a layer's number on its host.
//!
//! `ASurfaceTransaction_apply` hands the changes to one thread ([`work`]), in the order they
//! were applied. It waits for the acquire fences, turns the buffers into dmabufs or shared
//! memory ([`buffer`]), applies the changes at once and calls `OnCommit`. A second thread
//! ([`settle`]) waits until the frame is on screen and the buffers it replaced are free, then
//! calls `OnComplete`: so the previous release fences are -1, as is the present fence.
//!
//! A control from Java is its layer's own; changes to it go through [`java`], beside the
//! transaction's other changes rather than with them.
//!
//! Frame rates, frame timelines, desired present times, back pressure, data spaces and HDR
//! metadata are accepted and have no effect: buffers show as sRGB in the compositor's next
//! frame.
//!
//! Spec reference: NDK `android/surface_control.h`, `native/android/surface_control.cpp` @
//! android-15.0.0_r36.

mod buffer;
mod java;

use std::{
    ffi::{c_char, c_int, c_void},
    os::fd::{AsRawFd, FromRawFd, OwnedFd},
    ptr,
    sync::{
        Arc, LazyLock, Mutex, PoisonError,
        mpsc::{Receiver, Sender, channel},
    },
};

use jni::{
    objects::{GlobalRef, JObject},
    sys,
};

use self::buffer::{Exports, Held};
use super::{
    android::{VM, env},
    window,
};
use crate::display::{
    Subsurface, dmabuf,
    layers::{self, Call, Change, Parent, What},
};

/// Longest wait for an acquire fence, as a driver that lost its GPU never signals one.
const FENCE_TIMEOUT_MS: c_int = 3000;
/// `ASURFACE_TRANSACTION_VISIBILITY_SHOW`.
const SHOW: i8 = 1;
/// `ASURFACE_TRANSACTION_TRANSPARENCY_OPAQUE`.
const OPAQUE: i8 = 2;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"ASurfaceControl_createFromWindow" => create_from_window as *const () as usize,
        b"ASurfaceControl_create" => create as *const () as usize,
        b"ASurfaceControl_fromJava" => from_java as *const () as usize,
        b"ASurfaceControl_acquire" => acquire as *const () as usize,
        b"ASurfaceControl_release" => release as *const () as usize,
        b"ASurfaceTransaction_create" => transaction_create as *const () as usize,
        b"ASurfaceTransaction_delete" => transaction_delete as *const () as usize,
        b"ASurfaceTransaction_apply" => apply as *const () as usize,
        b"ASurfaceTransaction_setOnComplete" => set_on_complete as *const () as usize,
        b"ASurfaceTransaction_setOnCommit" => set_on_commit as *const () as usize,
        b"ASurfaceTransaction_reparent" => reparent as *const () as usize,
        b"ASurfaceTransaction_setBuffer" => set_buffer as *const () as usize,
        b"ASurfaceTransaction_setGeometry" => set_geometry as *const () as usize,
        b"ASurfaceTransaction_setCrop" => set_crop as *const () as usize,
        b"ASurfaceTransaction_setPosition" => set_position as *const () as usize,
        b"ASurfaceTransaction_setScale" => set_scale as *const () as usize,
        b"ASurfaceTransaction_setBufferTransform" => set_buffer_transform as *const () as usize,
        b"ASurfaceTransaction_setVisibility" => set_visibility as *const () as usize,
        b"ASurfaceTransaction_setZOrder" => set_z_order as *const () as usize,
        b"ASurfaceTransaction_setBufferAlpha" => set_buffer_alpha as *const () as usize,
        b"ASurfaceTransaction_setBufferTransparency" => {
            set_buffer_transparency as *const () as usize
        }
        b"ASurfaceTransaction_setDamageRegion" => set_damage_region as *const () as usize,
        b"ASurfaceTransaction_setBufferDataSpace"
        | b"ASurfaceTransaction_setEnableBackPressure"
        | b"ASurfaceTransaction_setExtendedRangeBrightness"
        | b"ASurfaceTransaction_setFrameRate"
        | b"ASurfaceTransaction_setFrameRateWithChangeStrategy"
        | b"ASurfaceTransaction_setHdrMetadata_cta861_3"
        | b"ASurfaceTransaction_setHdrMetadata_smpte2086" => no_effect as *const () as usize,
        b"ASurfaceTransaction_setDesiredPresentTime" | b"ASurfaceTransaction_setFrameTimeline" => {
            nothing as *const () as usize
        }
        b"ASurfaceTransactionStats_getPreviousReleaseFenceFd" => no_fence as *const () as usize,
        b"ASurfaceTransactionStats_getPresentFenceFd" => no_present_fence as *const () as usize,
        b"ASurfaceTransactionStats_getLatchTime" => latch_time as *const () as usize,
        b"ASurfaceTransactionStats_getASurfaceControls" => controls as *const () as usize,
        b"ASurfaceTransactionStats_releaseASurfaceControls" => {
            release_controls as *const () as usize
        }
        _ => return None,
    })
}

/// An `ASurfaceControl*` (an `Arc`'s pointer).
struct Control {
    /// The surface the layer was made under, and calls about it are made on; `None` for a
    /// Java layer without one.
    host: Option<Arc<Subsurface>>,
    /// The layer there; 0 for the host's own.
    id: u64,
    /// The Java handle whose layer this is.
    java: Option<GlobalRef>,
    exports: Mutex<Exports>,
}

impl Control {
    /// A control with one reference, the app's.
    fn make(host: Option<Arc<Subsurface>>, id: u64, java: Option<GlobalRef>) -> *mut c_void {
        let control = Control {
            host,
            id,
            java,
            exports: Mutex::default(),
        };
        Arc::into_raw(Arc::new(control)).cast_mut().cast()
    }

    /// The parent a layer has under this control.
    fn as_parent(&self) -> Parent {
        match self.id {
            0 => Parent::Host,
            id => Parent::Layer(id),
        }
    }
}

impl Drop for Control {
    /// The layer goes after the transactions applied so far.
    fn drop(&mut self) {
        let java = self.java.take();
        let layer = self.host.take().filter(|_| self.id != 0);
        if java.is_some() || layer.is_some() {
            send(Job::Release {
                layer: layer.map(|host| (host, self.id)),
                java,
            });
        }
    }
}

/// # Safety
/// `sc` is null or a live `ASurfaceControl*`.
unsafe fn control(sc: *mut c_void) -> Option<Arc<Control>> {
    let sc: *const Control = sc.cast_const().cast();
    if sc.is_null() {
        return None;
    }
    // SAFETY: per the contract; the new reference is the returned one.
    unsafe {
        Arc::increment_strong_count(sc);
        Some(Arc::from_raw(sc))
    }
}

/// A number no other process picks either (never 0), for a layer or this process.
fn random() -> u64 {
    use std::hash::{BuildHasher, RandomState};
    RandomState::new().hash_one(std::process::id()).max(1)
}

/// This process, to the one that keeps its layers.
fn client() -> u64 {
    static CLIENT: LazyLock<u64> = LazyLock::new(random);
    *CLIENT
}

/// A new layer on `host`, null if it can't have any (it isn't a surface on screen).
fn new_layer(host: Arc<Subsurface>, parent: Parent) -> *mut c_void {
    let id = random();
    if layers::call(&host, client(), Call::Create { id, parent }) < 0 {
        eprintln!("W/droiduin: no surface control can be made here");
        return ptr::null_mut();
    }
    Control::make(Some(host), id, None)
}

/// # Safety
/// `w` is null or a live `ANativeWindow*`.
unsafe extern "C" fn create_from_window(w: *mut c_void, _name: *const c_char) -> *mut c_void {
    if w.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: per the contract.
    new_layer(unsafe { window::window(w) }.sub.clone(), Parent::Host)
}

/// # Safety
/// `parent` is null or a live `ASurfaceControl*`.
unsafe extern "C" fn create(parent: *mut c_void, _name: *const c_char) -> *mut c_void {
    // SAFETY: per the contract.
    let Some(parent) = (unsafe { control(parent) }) else {
        return ptr::null_mut();
    };
    match &parent.host {
        Some(host) => new_layer(host.clone(), parent.as_parent()),
        None => {
            eprintln!("W/droiduin: a layer without a surface can't have native ones under it");
            ptr::null_mut()
        }
    }
}

/// # Safety
/// JNI calling convention.
unsafe extern "C" fn from_java(
    env: *mut sys::JNIEnv,
    surface_control: sys::jobject,
) -> *mut c_void {
    if surface_control.is_null() {
        return ptr::null_mut();
    }
    // SAFETY: per the contract.
    let Some(mut env) = (unsafe { self::env(env) }) else {
        return ptr::null_mut();
    };
    // SAFETY: a live reference from the caller.
    let object = unsafe { JObject::from_raw(surface_control) };
    match java::open(&mut env, &object) {
        Some((own, host)) => Control::make(host, 0, Some(own)),
        None => ptr::null_mut(),
    }
}

/// # Safety
/// `sc` is null or a live `ASurfaceControl*`.
unsafe extern "C" fn acquire(sc: *mut c_void) {
    if !sc.is_null() {
        // SAFETY: per the contract.
        unsafe { Arc::increment_strong_count(sc.cast_const().cast::<Control>()) };
    }
}

/// # Safety
/// `sc` is null or a live `ASurfaceControl*`; this gives up one reference.
unsafe extern "C" fn release(sc: *mut c_void) {
    if !sc.is_null() {
        // SAFETY: per the contract.
        drop(unsafe { Arc::from_raw(sc.cast_const().cast::<Control>()) });
    }
}

/// One change of a transaction.
enum Setter {
    Parent(Option<Arc<Control>>),
    /// The buffer and its acquire fence.
    Buffer(Option<Held>, Option<OwnedFd>),
    /// Neither [`What::Parent`] nor [`What::Buffer`].
    Other(What),
}

/// `ASurfaceTransaction_OnCommit` and `ASurfaceTransaction_OnComplete`: context, stats.
type Callback = unsafe extern "C" fn(*mut c_void, *mut c_void);

/// An `ASurfaceTransaction*`: its changes in order, and its callbacks with their contexts.
#[derive(Default)]
struct Transaction {
    changes: Vec<(Arc<Control>, Setter)>,
    /// The controls it names, each once.
    controls: Vec<Arc<Control>>,
    on_commit: Option<(Callback, usize)>,
    on_complete: Option<(Callback, usize)>,
}

extern "C" fn transaction_create() -> *mut c_void {
    Box::into_raw(Box::<Transaction>::default()).cast()
}

/// # Safety
/// `t` is null or a live `ASurfaceTransaction*`, not used afterwards.
unsafe extern "C" fn transaction_delete(t: *mut c_void) {
    if !t.is_null() {
        // SAFETY: per the contract; made by `transaction_create`.
        drop(unsafe { Box::from_raw(t.cast::<Transaction>()) });
    }
}

/// Names `sc` in transaction `t`, and records `setter` for it.
///
/// # Safety
/// `t` is a live `ASurfaceTransaction*`, `sc` null or a live `ASurfaceControl*`.
unsafe fn change(t: *mut c_void, sc: *mut c_void, setter: Option<Setter>) {
    // SAFETY: per the contract.
    let (t, Some(sc)) = (unsafe { &mut *t.cast::<Transaction>() }, unsafe {
        control(sc)
    }) else {
        return;
    };
    if !t.controls.iter().any(|c| Arc::ptr_eq(c, &sc)) {
        t.controls.push(sc.clone());
    }
    if let Some(setter) = setter {
        t.changes.push((sc, setter));
    }
}

/// # Safety
/// `t` is a live `ASurfaceTransaction*`; `f` null or a function taking `context`.
unsafe extern "C" fn set_on_complete(t: *mut c_void, context: *mut c_void, f: Option<Callback>) {
    // SAFETY: per the contract.
    let t = unsafe { &mut *t.cast::<Transaction>() };
    t.on_complete = f.map(|f| (f, context as usize));
}

/// # Safety
/// `t` is a live `ASurfaceTransaction*`; `f` null or a function taking `context`.
unsafe extern "C" fn set_on_commit(t: *mut c_void, context: *mut c_void, f: Option<Callback>) {
    // SAFETY: per the contract.
    let t = unsafe { &mut *t.cast::<Transaction>() };
    t.on_commit = f.map(|f| (f, context as usize));
}

/// # Safety
/// As [`change`]; `parent` is null (offscreen) or a live `ASurfaceControl*`.
unsafe extern "C" fn reparent(t: *mut c_void, sc: *mut c_void, parent: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { change(t, sc, Some(Setter::Parent(control(parent)))) };
}

/// # Safety
/// As [`change`]; `buffer` is null or a live `AHardwareBuffer*`, `fence` -1 or a descriptor
/// the call takes over.
unsafe extern "C" fn set_buffer(
    t: *mut c_void,
    sc: *mut c_void,
    buffer: *mut c_void,
    fence: c_int,
) {
    // SAFETY: per the contract.
    unsafe {
        let fence = (fence >= 0).then(|| OwnedFd::from_raw_fd(fence));
        let buffer = (!buffer.is_null()).then(|| Held::new(buffer));
        change(t, sc, Some(Setter::Buffer(buffer, fence)));
    }
}

/// # Safety
/// As [`change`].
unsafe fn other(t: *mut c_void, sc: *mut c_void, what: What) {
    // SAFETY: per the contract.
    unsafe { change(t, sc, Some(Setter::Other(what))) };
}

/// The rects are C++ references: left, top, right, bottom.
///
/// # Safety
/// As [`change`]; the rects are readable.
unsafe extern "C" fn set_geometry(
    t: *mut c_void,
    sc: *mut c_void,
    source: *const [i32; 4],
    dest: *const [i32; 4],
    transform: i32,
) {
    // SAFETY: per the contract.
    unsafe {
        let what = What::Geometry {
            source: *source,
            dest: *dest,
            transform,
        };
        other(t, sc, what);
    }
}

/// # Safety
/// As [`change`]; the rect is readable.
unsafe extern "C" fn set_crop(t: *mut c_void, sc: *mut c_void, crop: *const [i32; 4]) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Crop(*crop)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_position(t: *mut c_void, sc: *mut c_void, x: i32, y: i32) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Position(x as f32, y as f32)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_scale(t: *mut c_void, sc: *mut c_void, x: f32, y: f32) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Scale(x, y)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_buffer_transform(t: *mut c_void, sc: *mut c_void, transform: i32) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Transform(transform)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_visibility(t: *mut c_void, sc: *mut c_void, visibility: i8) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Visible(visibility == SHOW)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_z_order(t: *mut c_void, sc: *mut c_void, z: i32) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Z(z)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_buffer_alpha(t: *mut c_void, sc: *mut c_void, alpha: f32) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Alpha(alpha)) };
}

/// # Safety
/// As [`change`].
unsafe extern "C" fn set_buffer_transparency(t: *mut c_void, sc: *mut c_void, transparency: i8) {
    // SAFETY: per the contract.
    unsafe { other(t, sc, What::Opaque(transparency == OPAQUE)) };
}

/// # Safety
/// As [`change`]; `rects` is null or has `count` readable rects.
unsafe extern "C" fn set_damage_region(
    t: *mut c_void,
    sc: *mut c_void,
    rects: *const [i32; 4],
    count: u32,
) {
    // SAFETY: per the contract.
    unsafe {
        let rects = if rects.is_null() || count == 0 {
            Vec::new()
        } else {
            std::slice::from_raw_parts(rects, count as usize).to_vec()
        };
        // A single empty rect stands for the whole buffer, as none does.
        let all = matches!(rects[..], [[l, t, r, b]] if r <= l || b <= t);
        other(t, sc, What::Damage(if all { Vec::new() } else { rects }));
    }
}

/// A setter with no effect here still names the control in the transaction's stats.
///
/// # Safety
/// As [`change`].
unsafe extern "C" fn no_effect(t: *mut c_void, sc: *mut c_void) {
    // SAFETY: per the contract.
    unsafe { change(t, sc, None) };
}

extern "C" fn nothing() {}

/// Applying empties the transaction, its callbacks included: one applied again doesn't call
/// them a second time.
///
/// # Safety
/// `t` is a live `ASurfaceTransaction*`.
unsafe extern "C" fn apply(t: *mut c_void) {
    // SAFETY: per the contract.
    let t = std::mem::take(unsafe { &mut *t.cast::<Transaction>() });
    if !t.controls.is_empty() || t.on_commit.is_some() || t.on_complete.is_some() {
        send(Job::Apply(t));
    }
}

/// What [`work`] does.
enum Job {
    Apply(Transaction),
    /// The last reference to a control went.
    Release {
        layer: Option<(Arc<Subsurface>, u64)>,
        java: Option<GlobalRef>,
    },
}

/// A transaction on its way to the screen, for [`settle`].
struct Applied {
    waits: Vec<(Arc<Subsurface>, u64)>,
    on_complete: Option<(Callback, usize)>,
    stats: Stats,
}

/// An `ASurfaceTransactionStats*`, valid during a callback.
struct Stats {
    /// `CLOCK_MONOTONIC`, ns.
    latch: i64,
    controls: Vec<Arc<Control>>,
}

/// Hands `job` to the thread that does them in order.
fn send(job: Job) {
    static JOBS: LazyLock<Sender<Job>> = LazyLock::new(|| {
        let (jobs, todo) = channel();
        let (applied, unsettled) = channel();
        start("SurfaceTxn", move || work(&todo, &applied));
        start("SurfaceTxnDone", move || settle(&unsettled));
        jobs
    });
    let _ = JOBS.send(job);
}

/// Runs `run` on a thread that app callbacks may use JNI on, and that doesn't keep the process.
fn start(name: &str, run: impl FnOnce() + Send + 'static) {
    let started = std::thread::Builder::new().name(name.into()).spawn(|| {
        if let Some(vm) = VM.get()
            && let Err(e) = vm.attach_current_thread_as_daemon()
        {
            eprintln!("E/droiduin: surface transactions: {e}");
        }
        run();
    });
    if let Err(e) = started {
        eprintln!("E/droiduin: surface transactions: {e}");
    }
}

fn work(todo: &Receiver<Job>, applied: &Sender<Applied>) {
    for job in todo {
        match job {
            Job::Apply(t) => {
                let waits = show(t.changes);
                let stats = Stats {
                    latch: now(),
                    controls: t.controls,
                };
                report(t.on_commit, &stats);
                let _ = applied.send(Applied {
                    waits,
                    on_complete: t.on_complete,
                    stats,
                });
            }
            Job::Release { layer, java } => {
                if let Some((host, id)) = layer {
                    layers::call(&host, client(), Call::Release { id });
                }
                if let Some(java) = java
                    && let Some(mut env) = VM.get().and_then(|vm| vm.get_env().ok())
                {
                    java::release(&mut env, &java);
                }
            }
        }
    }
}

fn settle(unsettled: &Receiver<Applied>) {
    for t in unsettled {
        for (host, number) in t.waits {
            layers::call(&host, client(), Call::Wait(number));
        }
        report(t.on_complete, &t.stats);
    }
}

fn report(callback: Option<(Callback, usize)>, stats: &Stats) {
    if let Some((f, context)) = callback {
        // SAFETY: the app's callback with its context, and stats that outlive the call.
        unsafe {
            f(
                context as *mut c_void,
                ptr::from_ref(stats).cast_mut().cast(),
            )
        };
    }
}

fn now() -> i64 {
    let mut ts = libc::timespec {
        tv_sec: 0,
        tv_nsec: 0,
    };
    // SAFETY: a timespec to fill.
    unsafe { libc::clock_gettime(libc::CLOCK_MONOTONIC, &mut ts) };
    ts.tv_sec * 1_000_000_000 + ts.tv_nsec
}

/// Waits until `fence` signals.
fn wait(fence: &OwnedFd) {
    let mut p = libc::pollfd {
        fd: fence.as_raw_fd(),
        events: libc::POLLIN,
        revents: 0,
    };
    loop {
        // SAFETY: one valid pollfd over an open descriptor.
        match unsafe { libc::poll(&mut p, 1, FENCE_TIMEOUT_MS) } {
            0 => eprintln!("W/droiduin: a buffer's acquire fence never signaled"),
            n if n < 0
                && std::io::Error::last_os_error().kind() == std::io::ErrorKind::Interrupted =>
            {
                continue;
            }
            _ => {}
        }
        return;
    }
}

/// Changes made with one call.
struct Batch {
    host: Arc<Subsurface>,
    /// A change puts a layer under `host` itself.
    named: bool,
    changes: Vec<Change>,
}

/// Applies `changes` once their buffers are ready; what to wait for until they are on screen.
fn show(mut changes: Vec<(Arc<Control>, Setter)>) -> Vec<(Arc<Subsurface>, u64)> {
    // Every fence first, so that the changes land together.
    for (_, setter) in &mut changes {
        if let Setter::Buffer(_, fence) = setter
            && let Some(fence) = fence.take()
        {
            wait(&fence);
        }
    }
    let mut batches: Vec<Batch> = Vec::new();
    let mut javas = Vec::new();
    for (control, setter) in changes {
        if let Some(java) = &control.java {
            javas.push((java.clone(), setter));
            continue;
        }
        let Some(own) = &control.host else { continue };
        let (host, named, what) = match setter {
            Setter::Other(what) => (own, false, what),
            Setter::Parent(None) => (own, false, What::Parent(Parent::None)),
            Setter::Parent(Some(parent)) => {
                let up = parent.as_parent();
                // A Java layer with no surface shows nothing under it.
                let (host, up) = match &parent.host {
                    Some(host) => (host, up),
                    None => (own, Parent::None),
                };
                add(
                    &mut batches,
                    host,
                    up == Parent::Host,
                    control.id,
                    What::Parent(up),
                );
                continue;
            }
            Setter::Buffer(None, _) => (own, false, What::Buffer(None)),
            Setter::Buffer(Some(buffer), _) => {
                let mut exports = control
                    .exports
                    .lock()
                    .unwrap_or_else(PoisonError::into_inner);
                let takes = |modifier| {
                    let format = dmabuf::ABGR8888;
                    layers::call(own, client(), Call::Takes { format, modifier }) == 1
                };
                match exports.content(&buffer, takes) {
                    Some(content) => (own, false, What::Buffer(Some(content))),
                    None => continue,
                }
            }
        };
        add(&mut batches, host, named, control.id, what);
    }
    if !javas.is_empty()
        && let Some(mut env) = VM.get().and_then(|vm| vm.get_env().ok())
    {
        java::apply(&mut env, &javas);
    }
    let mut waits = Vec::new();
    for Batch { host, changes, .. } in batches {
        let number = layers::call(&host, client(), Call::Apply(changes));
        if number > 0 {
            waits.push((host, number as u64));
        }
    }
    waits
}

/// Adds a change to the last batch if one call can make both: on one host, or on two of this
/// process unless both are named as parents.
fn add(batches: &mut Vec<Batch>, host: &Arc<Subsurface>, named: bool, layer: u64, what: What) {
    let change = Change { layer, what };
    if let Some(last) = batches.last_mut() {
        let same = Arc::ptr_eq(&last.host, host);
        let local = !last.host.is_remote() && !host.is_remote();
        if same || local && !(named && last.named) {
            if named {
                last.host = host.clone();
                last.named = true;
            }
            last.changes.push(change);
            return;
        }
    }
    batches.push(Batch {
        host: host.clone(),
        named,
        changes: vec![change],
    });
}

/// Replaced buffers are free by the time `OnComplete` is called.
extern "C" fn no_fence(_stats: *mut c_void, _sc: *mut c_void) -> c_int {
    -1
}

/// The compositor gives no fence for a frame.
extern "C" fn no_present_fence(_stats: *mut c_void) -> c_int {
    -1
}

/// # Safety
/// `stats` is the live `ASurfaceTransactionStats*` of a callback.
unsafe extern "C" fn latch_time(stats: *mut c_void) -> i64 {
    // SAFETY: per the contract.
    unsafe { &*stats.cast::<Stats>() }.latch
}

/// `ASurfaceTransactionStats_getASurfaceControls(stats, &controls, &count)`: the controls the
/// transaction named, not acquired, in an array for [`release_controls`].
///
/// # Safety
/// `stats` is the live `ASurfaceTransactionStats*` of a callback; `out` and `count` are null
/// or writable.
unsafe extern "C" fn controls(stats: *mut c_void, out: *mut *mut *mut c_void, count: *mut usize) {
    // SAFETY: per the contract; the array has room for every control.
    unsafe {
        let controls = &(*stats.cast::<Stats>()).controls;
        if !count.is_null() {
            *count = controls.len();
        }
        if !out.is_null() {
            let array: *mut *mut c_void =
                libc::malloc(controls.len().max(1) * size_of::<*mut c_void>()).cast();
            assert!(!array.is_null(), "out of memory");
            for (i, control) in controls.iter().enumerate() {
                *array.add(i) = Arc::as_ptr(control).cast_mut().cast();
            }
            *out = array;
        }
    }
}

/// # Safety
/// `array` is null or from [`controls`], freed once.
unsafe extern "C" fn release_controls(array: *mut *mut c_void) {
    // SAFETY: per the contract.
    unsafe { libc::free(array.cast()) };
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn apply_reports_commit_then_completion_once() {
        /// Sent by each callback: which it is, its latch time and the controls named.
        type Seen = (&'static str, i64, Vec<usize>);
        unsafe fn seen(what: &'static str, stats: *mut c_void) -> Seen {
            let mut array = ptr::null_mut();
            let mut count = 0;
            // SAFETY: the callback's stats, and valid out pointers.
            unsafe {
                controls(stats, &mut array, &mut count);
                let named = std::slice::from_raw_parts(array, count);
                let named = named.iter().map(|&c| c as usize).collect();
                release_controls(array);
                (what, latch_time(stats), named)
            }
        }
        unsafe extern "C" fn commit(context: *mut c_void, stats: *mut c_void) {
            // SAFETY: the context set below, alive until both callbacks came.
            let tx = unsafe { &*context.cast::<Sender<Seen>>() };
            // SAFETY: this callback's stats.
            tx.send(unsafe { seen("commit", stats) }).unwrap();
        }
        unsafe extern "C" fn complete(context: *mut c_void, stats: *mut c_void) {
            assert_eq!(no_present_fence(stats), -1);
            // SAFETY: the sender boxed below, handed to this last callback.
            let done = unsafe { Box::from_raw(context.cast::<Sender<Seen>>()) };
            // SAFETY: this callback's stats.
            done.send(unsafe { seen("complete", stats) }).unwrap();
        }
        let (tx, rx) = channel::<Seen>();
        let context = Box::into_raw(Box::new(tx)).cast();
        let before = now();
        let sc = Control::make(None, 0, None);
        let t = transaction_create();
        // SAFETY: a live transaction and control, and callbacks that take the context.
        unsafe {
            set_visibility(t, sc, SHOW);
            set_z_order(t, sc, 3);
            set_on_complete(t, context, Some(complete));
            set_on_commit(t, context, Some(commit));
            apply(t);
            apply(t);
            transaction_delete(t);
        }
        let got: Vec<Seen> = rx.iter().collect();
        assert_eq!(
            got.iter().map(|(what, ..)| *what).collect::<Vec<_>>(),
            ["commit", "complete"]
        );
        for (_, latch, named) in got {
            assert!((before..=now()).contains(&latch));
            assert_eq!(named, [sc as usize]);
        }
        // SAFETY: the reference `Control::make` gave.
        unsafe { release(sc) };
    }

    #[test]
    fn a_set_buffer_owns_its_fence() {
        let (mut done, fence) = std::io::pipe().unwrap();
        let t = transaction_create();
        let sc = Control::make(None, 0, None);
        // SAFETY: a live transaction and control; the descriptor is handed over.
        unsafe {
            set_buffer(
                t,
                sc,
                ptr::null_mut(),
                std::os::fd::IntoRawFd::into_raw_fd(OwnedFd::from(fence)),
            );
            transaction_delete(t);
            release(sc);
        }
        // The pipe's other end is closed.
        assert_eq!(std::io::Read::read(&mut done, &mut [0]).unwrap(), 0);
    }

    /// Chromium looks these up on API 29 to 35 and ends its GPU process without one.
    #[test]
    fn chromium_names_resolve() {
        for name in [
            "ASurfaceControl_fromJava",
            "ASurfaceTransaction_setBufferTransform",
            "ASurfaceTransaction_setCrop",
            "ASurfaceTransaction_setEnableBackPressure",
            "ASurfaceTransaction_setExtendedRangeBrightness",
            "ASurfaceTransaction_setFrameRate",
            "ASurfaceTransaction_setFrameRateWithChangeStrategy",
            "ASurfaceTransaction_setFrameTimeline",
            "ASurfaceTransaction_setHdrMetadata_cta861_3",
            "ASurfaceTransaction_setHdrMetadata_smpte2086",
            "ASurfaceTransaction_setOnCommit",
            "ASurfaceTransaction_setPosition",
            "ASurfaceTransaction_setScale",
            "ASurfaceTransactionStats_getLatchTime",
            "ASurfaceTransactionStats_getPresentFenceFd",
        ] {
            assert!(lookup(name.as_bytes()).is_some(), "{name}");
        }
    }
}
