//! The Android simple buffer queue (`SLAndroidSimpleBufferQueueItf`, also answering for
//! `SLBufferQueueItf`) shared by players and recorders: the app enqueues buffers it keeps
//! alive until their callback; a worker thread of the owner (player feeder, recorder filler)
//! takes the front one, plays or fills it, then reports it through [`Shared::finish`].

use std::{
    collections::VecDeque,
    ffi::c_void,
    sync::{Condvar, Mutex, MutexGuard},
};

use super::{BUFFER_INSUFFICIENT, Itf, PARAMETER_INVALID, PRECONDITIONS_VIOLATED, Res, SUCCESS};

pub(super) struct Queue {
    /// Enqueued (address, length) buffers; the front one is being played or filled.
    pub(super) buffers: VecDeque<(usize, usize)>,
    capacity: u32,
    /// Buffers finished since creation (`SLAndroidSimpleBufferQueueState.index`).
    index: u32,
    /// Bumped by `Clear`: work on a buffer from before no longer counts.
    pub(super) generation: u32,
    callback: Option<(usize, usize)>,
    /// The owner is being destroyed: workers return.
    pub(super) quit: bool,
}

pub(super) struct Shared {
    queue: Mutex<Queue>,
    /// Signalled on enqueue, on quit and on the owner's state changes.
    pub(super) cond: Condvar,
}

impl Shared {
    pub(super) fn new(buffers: u32) -> Shared {
        Shared {
            queue: Mutex::new(Queue {
                buffers: VecDeque::with_capacity(buffers as usize),
                capacity: buffers,
                index: 0,
                generation: 0,
                callback: None,
                quit: false,
            }),
            cond: Condvar::new(),
        }
    }

    pub(super) fn lock(&self) -> MutexGuard<'_, Queue> {
        self.queue.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Waits on the queue's condition variable.
    pub(super) fn wait<'a>(&self, q: MutexGuard<'a, Queue>) -> MutexGuard<'a, Queue> {
        self.cond.wait(q).unwrap_or_else(|e| e.into_inner())
    }

    pub(super) fn quit(&self) {
        self.lock().quit = true;
        self.cond.notify_all();
    }

    /// Pops the front buffer if it is still the one taken in `generation`, then calls the
    /// app's callback with `caller` (the queue interface). Returns false when quitting.
    pub(super) fn finish(&self, generation: u32, caller: usize) -> bool {
        let callback = {
            let mut q = self.lock();
            if q.quit {
                return false;
            }
            if q.generation != generation {
                return true;
            }
            q.buffers.pop_front();
            q.index = q.index.wrapping_add(1);
            q.callback
        };
        if let Some((cb, ctx)) = callback {
            type Callback = unsafe extern "C" fn(usize, usize);
            // SAFETY: the app's slAndroidSimpleBufferQueueCallback, with its interface and
            // context.
            unsafe { std::mem::transmute::<usize, Callback>(cb)(caller, ctx) };
        }
        true
    }
}

/// The queue an interface belongs to, and whether its owner is stopped (callbacks may only
/// be registered then).
///
/// # Safety
/// `itf` is the queue interface of a live player or recorder.
unsafe fn shared<'a>(itf: *const Itf) -> (&'a Shared, bool) {
    // SAFETY: per the contract.
    match &unsafe { super::owner(itf) }.kind {
        super::Kind::Player(p) => (&p.shared, p.stopped()),
        super::Kind::Recorder(r) => (&r.shared, r.stopped()),
        _ => unreachable!("queue interface on another object"),
    }
}

pub(super) static QUEUE_VTBL: super::Vtbl<4> = super::Vtbl([
    enqueue as *const (),
    clear as *const (),
    queue_state as *const (),
    register_callback as *const (),
]);

/// # Safety
/// `itf` is a live queue; `buf` holds `size` bytes until its callback.
unsafe extern "C" fn enqueue(itf: *const Itf, buf: *const c_void, size: u32) -> Res {
    if buf.is_null() || size == 0 {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let (s, _) = unsafe { shared(itf) };
    let mut q = s.lock();
    if q.buffers.len() as u32 >= q.capacity {
        return BUFFER_INSUFFICIENT;
    }
    q.buffers.push_back((buf as usize, size as usize));
    drop(q);
    s.cond.notify_all();
    SUCCESS
}

/// # Safety
/// `itf` is a live queue.
unsafe extern "C" fn clear(itf: *const Itf) -> Res {
    // SAFETY: per the contract.
    let (s, _) = unsafe { shared(itf) };
    let mut q = s.lock();
    q.buffers.clear();
    q.generation = q.generation.wrapping_add(1);
    SUCCESS
}

/// # Safety
/// `itf` is a live queue; `out` holds `{count, index}`.
unsafe extern "C" fn queue_state(itf: *const Itf, out: *mut [u32; 2]) -> Res {
    if out.is_null() {
        return PARAMETER_INVALID;
    }
    // SAFETY: per the contract.
    let q = unsafe { shared(itf) }.0.lock();
    // SAFETY: per the contract.
    unsafe { *out = [q.buffers.len() as u32, q.index] };
    SUCCESS
}

/// # Safety
/// `itf` is a live queue.
unsafe extern "C" fn register_callback(itf: *const Itf, cb: usize, ctx: usize) -> Res {
    // SAFETY: per the contract.
    let (s, stopped) = unsafe { shared(itf) };
    if !stopped {
        return PRECONDITIONS_VIOLATED;
    }
    s.lock().callback = (cb != 0).then_some((cb, ctx));
    SUCCESS
}
