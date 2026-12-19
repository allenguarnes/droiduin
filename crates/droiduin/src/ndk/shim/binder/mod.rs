//! libbinder_ndk: binder objects of a device whose binder services are out of reach. There is
//! no service manager, no Java binder and no driver, so the only binders are the app's own:
//! `AIBinder_Class_define` and `AIBinder_new` make them with the class's user data, strong and
//! weak references end them with the class's `onDestroy`, and a transaction on one runs its
//! `onTransact` on the calling thread with [`parcel`] data, as libbinder does for an object
//! of its own process. Every binder is local (`AIBinder_isRemote` false, the caller's own
//! pid); the results are [`status`] objects.
//!
//! Spec reference: NDK `android/binder_ibinder.h`, `binder_parcel.h`, `binder_status.h` and
//! their implementation `frameworks/native/libs/binder/ndk/ibinder.cpp` @ android-15.0.0_r36.

mod parcel;
mod status;

use std::{
    ffi::{CStr, c_char, c_int, c_void},
    sync::atomic::{AtomicUsize, Ordering, fence},
};

use parcel::Parcel;

/// `binder_status_t`.
type Status = i32;
const STATUS_OK: Status = 0;
const STATUS_UNKNOWN_ERROR: Status = i32::MIN;
const STATUS_NO_MEMORY: Status = -libc::ENOMEM;
const STATUS_INVALID_OPERATION: Status = -libc::ENOSYS;
const STATUS_BAD_VALUE: Status = -libc::EINVAL;
const STATUS_BAD_TYPE: Status = STATUS_UNKNOWN_ERROR + 1;
const STATUS_NAME_NOT_FOUND: Status = -libc::ENOENT;
const STATUS_PERMISSION_DENIED: Status = -libc::EPERM;
const STATUS_NO_INIT: Status = -libc::ENODEV;
const STATUS_ALREADY_EXISTS: Status = -libc::EEXIST;
const STATUS_DEAD_OBJECT: Status = -libc::EPIPE;
const STATUS_FAILED_TRANSACTION: Status = STATUS_UNKNOWN_ERROR + 2;
const STATUS_BAD_INDEX: Status = -libc::EOVERFLOW;
const STATUS_NOT_ENOUGH_DATA: Status = -libc::ENODATA;
const STATUS_WOULD_BLOCK: Status = -libc::EWOULDBLOCK;
const STATUS_TIMED_OUT: Status = -libc::ETIMEDOUT;
const STATUS_UNKNOWN_TRANSACTION: Status = -libc::EBADMSG;
const STATUS_FDS_NOT_ALLOWED: Status = STATUS_UNKNOWN_ERROR + 7;
const STATUS_UNEXPECTED_NULL: Status = STATUS_UNKNOWN_ERROR + 8;

/// The transaction codes an app's interface may use (`FIRST_CALL_TRANSACTION` to
/// `LAST_CALL_TRANSACTION`); the others are libbinder's own.
const USER_CODES: std::ops::RangeInclusive<u32> = 0x0000_0001..=0x00ff_ffff;
/// `FLAG_ONEWAY | FLAG_CLEAR_BUF | FLAG_PRIVATE_VENDOR`: the flags a transaction may carry.
const TRANSACTION_FLAGS: u32 = 0x01 | 0x20 | 0x1000_0000;

pub(super) fn lookup(name: &[u8]) -> Option<usize> {
    Some(match name {
        b"AIBinder_Class_define" => class_define as *const () as usize,
        b"AIBinder_Class_setOnDump" => class_set_on_dump as *const () as usize,
        b"AIBinder_new" => new as *const () as usize,
        b"AIBinder_incStrong" => inc_strong as *const () as usize,
        b"AIBinder_decStrong" => dec_strong as *const () as usize,
        b"AIBinder_Weak_new" => weak_new as *const () as usize,
        b"AIBinder_Weak_delete" => weak_delete as *const () as usize,
        b"AIBinder_Weak_promote" => weak_promote as *const () as usize,
        b"AIBinder_associateClass" => associate_class as *const () as usize,
        b"AIBinder_getUserData" => user_data as *const () as usize,
        b"AIBinder_isRemote" => is_remote as *const () as usize,
        b"AIBinder_getCallingPid" => calling_pid as *const () as usize,
        b"AIBinder_dump" => dump as *const () as usize,
        b"AIBinder_prepareTransaction" => prepare_transaction as *const () as usize,
        b"AIBinder_transact" => transact as *const () as usize,
        _ => return parcel::lookup(name).or_else(|| status::lookup(name)),
    })
}

type OnCreate = unsafe extern "C" fn(*mut c_void) -> *mut c_void;
type OnDestroy = unsafe extern "C" fn(*mut c_void);
type OnTransact = unsafe extern "C" fn(*mut Binder, u32, *const Parcel, *mut Parcel) -> Status;
type OnDump = unsafe extern "C" fn(*mut Binder, c_int, *const *const c_char, u32) -> Status;

/// `AIBinder_Class`: an interface and its callbacks. Classes live as long as the process.
struct Class {
    descriptor: Vec<u16>,
    on_create: OnCreate,
    on_destroy: OnDestroy,
    on_transact: OnTransact,
    /// An `OnDump`, or 0.
    on_dump: AtomicUsize,
}

/// `AIBinder`: a local binder. `weak` counts the weak references plus one that all strong
/// references share, as `Arc` does; the object is freed when it reaches 0.
struct Binder {
    class: &'static Class,
    user_data: *mut c_void,
    strong: AtomicUsize,
    weak: AtomicUsize,
}

/// `AIBinder_Weak`.
struct WeakRef {
    binder: *mut Binder,
}

/// # Safety
/// `descriptor` is null or a C string.
unsafe extern "C" fn class_define(
    descriptor: *const c_char,
    on_create: Option<OnCreate>,
    on_destroy: Option<OnDestroy>,
    on_transact: Option<OnTransact>,
) -> *const Class {
    let (Some(on_create), Some(on_destroy), Some(on_transact)) =
        (on_create, on_destroy, on_transact)
    else {
        return std::ptr::null();
    };
    if descriptor.is_null() {
        return std::ptr::null();
    }
    // SAFETY: per the contract.
    let descriptor = unsafe { CStr::from_ptr(descriptor) }.to_string_lossy();
    Box::leak(Box::new(Class {
        descriptor: parcel::utf16(&descriptor),
        on_create,
        on_destroy,
        on_transact,
        on_dump: AtomicUsize::new(0),
    }))
}

/// # Safety
/// `class` is null or from [`class_define`].
unsafe extern "C" fn class_set_on_dump(class: *const Class, on_dump: Option<OnDump>) {
    // SAFETY: per the contract.
    if let Some(class) = unsafe { class.as_ref() } {
        class
            .on_dump
            .store(on_dump.map_or(0, |f| f as usize), Ordering::Release);
    }
}

/// `AIBinder_new(class, args)`: a binder whose user data is `onCreate(args)`, with one strong
/// reference for the caller.
///
/// # Safety
/// `class` is null or from [`class_define`]; its `onCreate` accepts `args`.
unsafe extern "C" fn new(class: *const Class, args: *mut c_void) -> *mut Binder {
    // SAFETY: per the contract; classes are never freed.
    let Some(class) = (unsafe { class.as_ref() }) else {
        return std::ptr::null_mut();
    };
    // SAFETY: per the contract.
    let user_data = unsafe { (class.on_create)(args) };
    Box::into_raw(Box::new(Binder {
        class,
        user_data,
        strong: AtomicUsize::new(1),
        weak: AtomicUsize::new(1),
    }))
}

/// The binder behind `b`, if any.
///
/// # Safety
/// `b` is null or a binder the caller holds a reference to.
unsafe fn binder<'a>(b: *mut Binder) -> Option<&'a Binder> {
    // SAFETY: per the contract.
    unsafe { b.as_ref() }
}

/// # Safety
/// See [`binder`].
unsafe extern "C" fn inc_strong(b: *mut Binder) {
    // SAFETY: per the contract.
    if let Some(b) = unsafe { binder(b) } {
        b.strong.fetch_add(1, Ordering::Relaxed);
    }
}

/// Drops a strong reference: the last one runs the class's `onDestroy`.
///
/// # Safety
/// `b` is null or a binder the caller holds a strong reference to, which it gives up.
unsafe extern "C" fn dec_strong(b: *mut Binder) {
    // SAFETY: per the contract.
    let Some(r) = (unsafe { binder(b) }) else {
        return;
    };
    if r.strong.fetch_sub(1, Ordering::Release) == 1 {
        fence(Ordering::Acquire);
        // SAFETY: the user data `onCreate` made, destroyed once.
        unsafe { (r.class.on_destroy)(r.user_data) };
        // SAFETY: the weak reference the strong ones shared.
        unsafe { release_weak(b) };
    }
}

/// Drops a weak reference, freeing the binder with the last.
///
/// # Safety
/// `b` is a binder the caller holds a weak reference to.
unsafe fn release_weak(b: *mut Binder) {
    // SAFETY: per the contract.
    if unsafe { &*b }.weak.fetch_sub(1, Ordering::Release) == 1 {
        fence(Ordering::Acquire);
        // SAFETY: made by `new`, and no reference is left.
        drop(unsafe { Box::from_raw(b) });
    }
}

/// # Safety
/// See [`binder`].
unsafe extern "C" fn weak_new(b: *mut Binder) -> *mut WeakRef {
    // SAFETY: per the contract.
    let Some(r) = (unsafe { binder(b) }) else {
        return std::ptr::null_mut();
    };
    r.weak.fetch_add(1, Ordering::Relaxed);
    Box::into_raw(Box::new(WeakRef { binder: b }))
}

/// # Safety
/// `w` is null or from [`weak_new`], not yet deleted.
unsafe extern "C" fn weak_delete(w: *mut WeakRef) {
    if w.is_null() {
        return;
    }
    // SAFETY: per the contract.
    let w = unsafe { Box::from_raw(w) };
    // SAFETY: the weak reference `w` held.
    unsafe { release_weak(w.binder) };
}

/// The binder with a new strong reference, or null once its last strong reference is gone.
///
/// # Safety
/// `w` is null or from [`weak_new`], not yet deleted.
unsafe extern "C" fn weak_promote(w: *mut WeakRef) -> *mut Binder {
    // SAFETY: per the contract.
    let Some(w) = (unsafe { w.as_ref() }) else {
        return std::ptr::null_mut();
    };
    // SAFETY: the weak reference keeps the object.
    let strong = &unsafe { &*w.binder }.strong;
    let mut n = strong.load(Ordering::Relaxed);
    while n != 0 {
        match strong.compare_exchange_weak(n, n + 1, Ordering::Acquire, Ordering::Relaxed) {
            Ok(_) => return w.binder,
            Err(now) => n = now,
        }
    }
    std::ptr::null_mut()
}

/// True if `class` is the binder's own (a local binder's class is the one it was made with).
///
/// # Safety
/// See [`binder`].
unsafe extern "C" fn associate_class(b: *mut Binder, class: *const Class) -> bool {
    // SAFETY: per the contract.
    unsafe { binder(b) }.is_some_and(|b| std::ptr::eq(b.class, class))
}

/// # Safety
/// See [`binder`].
unsafe extern "C" fn user_data(b: *mut Binder) -> *mut c_void {
    // SAFETY: per the contract.
    unsafe { binder(b) }.map_or(std::ptr::null_mut(), |b| b.user_data)
}

extern "C" fn is_remote(_b: *const Binder) -> bool {
    false
}

/// Outside a transaction from another process, which never comes: this process's pid.
extern "C" fn calling_pid() -> libc::pid_t {
    // SAFETY: getpid has no preconditions.
    unsafe { libc::getpid() }
}

/// `AIBinder_dump(binder, fd, args, n)`: the class's `onDump`, if it has one.
///
/// # Safety
/// See [`binder`]; `args` holds `n` C strings for `onDump`.
unsafe extern "C" fn dump(b: *mut Binder, fd: c_int, args: *const *const c_char, n: u32) -> Status {
    // SAFETY: per the contract.
    let Some(r) = (unsafe { binder(b) }) else {
        return STATUS_UNEXPECTED_NULL;
    };
    match r.class.on_dump.load(Ordering::Acquire) {
        0 => STATUS_OK,
        f => {
            // SAFETY: stored from an `OnDump` by `class_set_on_dump`.
            let on_dump: OnDump = unsafe { std::mem::transmute(f) };
            // SAFETY: per the contract.
            status::prune_status(unsafe { on_dump(b, fd, args, n) })
        }
    }
}

/// `AIBinder_prepareTransaction(binder, &in)`: a parcel for `binder`, holding its interface
/// token.
///
/// # Safety
/// See [`binder`]; `input` is null or writable.
unsafe extern "C" fn prepare_transaction(b: *mut Binder, input: *mut *mut Parcel) -> Status {
    // SAFETY: per the contract.
    let Some(r) = (unsafe { binder(b) }) else {
        return STATUS_UNEXPECTED_NULL;
    };
    if input.is_null() {
        return STATUS_UNEXPECTED_NULL;
    }
    let mut p = Parcel::new(b);
    p.write_string16(Some(&r.class.descriptor));
    // SAFETY: per the contract.
    unsafe { *input = p.into_raw() };
    STATUS_OK
}

/// `AIBinder_transact(binder, code, &in, &out, flags)`: takes and deletes `in`; runs the
/// class's `onTransact` after checking the interface token, and gives the reply in `out` on
/// success (read from its start).
///
/// # Safety
/// See [`binder`]; `input` is null or points at null or a parcel from
/// [`prepare_transaction`]; `out` is null or writable.
unsafe extern "C" fn transact(
    b: *mut Binder,
    code: u32,
    input: *mut *mut Parcel,
    out: *mut *mut Parcel,
    flags: u32,
) -> Status {
    if input.is_null() {
        return STATUS_UNEXPECTED_NULL;
    }
    // SAFETY: per the contract; the parcel is ours to delete from here.
    let taken = unsafe { std::ptr::replace(input, std::ptr::null_mut()) };
    // SAFETY: as above, made by `into_raw`.
    let data = (!taken.is_null()).then(|| unsafe { Box::from_raw(taken) });
    if !USER_CODES.contains(&code) {
        return STATUS_UNKNOWN_TRANSACTION;
    }
    if flags & !TRANSACTION_FLAGS != 0 {
        return STATUS_BAD_VALUE;
    }
    // SAFETY: per the contract.
    let (Some(r), Some(data)) = (unsafe { binder(b) }, data) else {
        return STATUS_UNEXPECTED_NULL;
    };
    if out.is_null() {
        return STATUS_UNEXPECTED_NULL;
    }
    if data.binder != b {
        return STATUS_BAD_VALUE;
    }
    data.set_position(0);
    if data.read_string16().as_deref() != Some(&r.class.descriptor[..]) {
        return STATUS_BAD_TYPE;
    }
    let mut reply = Box::new(Parcel::new(b));
    // SAFETY: the class's callback with the binder and both parcels.
    let status =
        status::prune_status(unsafe { (r.class.on_transact)(b, code, &*data, &mut *reply) });
    let reply = if status == STATUS_OK {
        reply.set_position(0);
        Box::into_raw(reply)
    } else {
        std::ptr::null_mut()
    };
    // SAFETY: per the contract.
    unsafe { *out = reply };
    status
}

#[cfg(test)]
mod tests {
    use std::sync::atomic::AtomicI32;

    use super::*;

    /// What the test class's callbacks saw.
    static CREATED: AtomicI32 = AtomicI32::new(0);
    static DESTROYED: AtomicI32 = AtomicI32::new(0);

    unsafe extern "C" fn on_create(args: *mut c_void) -> *mut c_void {
        CREATED.fetch_add(1, Ordering::SeqCst);
        args
    }

    unsafe extern "C" fn on_destroy(_data: *mut c_void) {
        DESTROYED.fetch_add(1, Ordering::SeqCst);
    }

    /// Code 1 replies with the int it was sent plus one; code 2 fails.
    unsafe extern "C" fn on_transact(
        _b: *mut Binder,
        code: u32,
        data: *const Parcel,
        reply: *mut Parcel,
    ) -> Status {
        if code != 1 {
            return STATUS_PERMISSION_DENIED;
        }
        let read: unsafe extern "C" fn(*const Parcel, *mut i32) -> Status =
            // SAFETY: the NDK signature of AParcel_readInt32.
            unsafe { std::mem::transmute(lookup(b"AParcel_readInt32").unwrap()) };
        let write: unsafe extern "C" fn(*mut Parcel, i32) -> Status =
            // SAFETY: the NDK signature of AParcel_writeInt32.
            unsafe { std::mem::transmute(lookup(b"AParcel_writeInt32").unwrap()) };
        let mut v = 0;
        // SAFETY: the parcels the transaction passes.
        unsafe {
            let status = read(data, &mut v);
            if status != STATUS_OK {
                return status;
            }
            write(reply, v + 1)
        }
    }

    unsafe extern "C" fn on_dump(
        _b: *mut Binder,
        fd: c_int,
        _args: *const *const c_char,
        n: u32,
    ) -> Status {
        if fd == 3 && n == 2 {
            STATUS_BAD_VALUE
        } else {
            STATUS_UNKNOWN_ERROR
        }
    }

    #[test]
    fn local_binders_live_and_transact() {
        // SAFETY: the NDK's calls in the NDK's order, on objects made here.
        unsafe {
            assert!(
                class_define(c"x".as_ptr(), None, Some(on_destroy), Some(on_transact)).is_null()
            );
            let class = class_define(
                c"droiduin.test.IAdd".as_ptr(),
                Some(on_create),
                Some(on_destroy),
                Some(on_transact),
            );
            assert!(!class.is_null());
            let other = class_define(
                c"droiduin.test.IAdd".as_ptr(),
                Some(on_create),
                Some(on_destroy),
                Some(on_transact),
            );
            assert!(new(std::ptr::null(), std::ptr::null_mut()).is_null());

            let mut marker = 5u8;
            let b = new(class, (&raw mut marker).cast());
            assert_eq!(CREATED.load(Ordering::SeqCst), 1);
            assert_eq!(user_data(b), (&raw mut marker).cast());
            assert!(associate_class(b, class));
            assert!(!associate_class(b, other));
            assert!(!associate_class(std::ptr::null_mut(), class));
            assert!(!is_remote(b));
            assert_eq!(calling_pid(), libc::getpid());
            assert_eq!(dump(b, 3, std::ptr::null(), 0), STATUS_OK);
            class_set_on_dump(class, Some(on_dump));
            assert_eq!(dump(b, 3, std::ptr::null(), 2), STATUS_BAD_VALUE);
            assert_eq!(
                dump(std::ptr::null_mut(), 3, std::ptr::null(), 0),
                STATUS_UNEXPECTED_NULL
            );

            // A transaction runs onTransact here, with the token checked.
            let mut data = std::ptr::null_mut();
            assert_eq!(prepare_transaction(b, &mut data), STATUS_OK);
            let write: unsafe extern "C" fn(*mut Parcel, i32) -> Status =
                std::mem::transmute(lookup(b"AParcel_writeInt32").unwrap());
            write(data, 41);
            let mut reply = std::ptr::null_mut();
            assert_eq!(transact(b, 1, &mut data, &mut reply, 0), STATUS_OK);
            assert!(data.is_null());
            let read: unsafe extern "C" fn(*const Parcel, *mut i32) -> Status =
                std::mem::transmute(lookup(b"AParcel_readInt32").unwrap());
            let mut v = 0;
            assert_eq!(read(reply, &mut v), STATUS_OK);
            assert_eq!(v, 42);
            let delete: unsafe extern "C" fn(*mut Parcel) =
                std::mem::transmute(lookup(b"AParcel_delete").unwrap());
            delete(reply);

            prepare_transaction(b, &mut data);
            reply = std::ptr::null_mut();
            assert_eq!(
                transact(b, 2, &mut data, &mut reply, 0),
                STATUS_PERMISSION_DENIED
            );
            assert!(reply.is_null());
            prepare_transaction(b, &mut data);
            assert_eq!(
                transact(b, 0x5f4e_5446, &mut data, &mut reply, 0),
                STATUS_UNKNOWN_TRANSACTION
            );
            assert!(data.is_null());
            prepare_transaction(b, &mut data);
            assert_eq!(transact(b, 1, &mut data, &mut reply, 0x4), STATUS_BAD_VALUE);
            // A parcel without the token is refused.
            data = Parcel::new(b).into_raw();
            assert_eq!(transact(b, 1, &mut data, &mut reply, 0), STATUS_BAD_TYPE);

            // References: the weak one promotes until the last strong one goes.
            let w = weak_new(b);
            inc_strong(b);
            dec_strong(b);
            assert_eq!(DESTROYED.load(Ordering::SeqCst), 0);
            let again = weak_promote(w);
            assert_eq!(again, b);
            dec_strong(again);
            dec_strong(b);
            assert_eq!(DESTROYED.load(Ordering::SeqCst), 1);
            assert!(weak_promote(w).is_null());
            weak_delete(w);
            assert!(weak_promote(std::ptr::null_mut()).is_null());
            dec_strong(std::ptr::null_mut());
        }
    }
}
