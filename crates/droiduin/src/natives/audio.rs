//! `android.media.NativeAudio` natives: AudioTrack/SoundPool/MediaPlayer streams, sample
//! decoding and MediaPlayer's decoder over `crate::audio`.
//!
//! Handles are boxed `Arc<Stream>`, `Arc<Sample>` and [`Player`] pointers owned by the Java
//! objects. Java serializes calls per handle and frees it only after interrupting and waiting
//! out its writer (see `AudioTrack.release`), so a handle is valid for every call it reaches.
//! PCM goes from Java arrays straight into the stream's ring (`Get<Type>ArrayRegion`).

use std::{
    ffi::c_void,
    fs::File,
    io::{self, Read, Seek, SeekFrom},
    os::fd::FromRawFd,
    ptr,
    sync::Arc,
};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{
        GlobalRef, JByteArray, JByteBuffer, JClass, JFloatArray, JLongArray, JObject, JShortArray,
        JString, JValue,
    },
    sys::{jboolean, jfloat, jint, jlong, jstring},
};

use crate::audio::{
    self,
    decode::{self, Decoder, FileWindow, Media},
    mixer::{Command, MIX_RATE, Pool, Sample},
    ring::ByteRing,
    stream::{self, Encoding, Format, Source, StaticBuffer, Stream},
};

const CLASS: &str = "android/media/NativeAudio";

/// Binds the natives, if `android.media.NativeAudio` is on the classpath.
pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(CLASS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    let native = |name: &str, sig: &str, fn_ptr: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        class,
        &[
            native("nCreateTrack", "(IIIIZIII)J", create_track as *mut c_void),
            native("nCreatePool", "(II)J", create_pool as *mut c_void),
            native("nInterrupt", "(J)V", interrupt as *mut c_void),
            native("nRelease", "(J)V", release as *mut c_void),
            native("nWriteBytes", "(J[BIIZ)I", write_bytes as *mut c_void),
            native("nWriteShorts", "(J[SIIZ)I", write_shorts as *mut c_void),
            native("nWriteFloats", "(J[FIIZ)I", write_floats as *mut c_void),
            native(
                "nWriteDirect",
                "(JLjava/nio/ByteBuffer;IIZ)I",
                write_direct as *mut c_void,
            ),
            native("nPlay", "(J)V", play as *mut c_void),
            native("nPause", "(J)V", pause as *mut c_void),
            native("nStop", "(J)V", stop as *mut c_void),
            native("nFlush", "(J)V", flush as *mut c_void),
            native("nState", "(J)I", state as *mut c_void),
            native("nPosition", "(J)J", position as *mut c_void),
            native("nTimestamp", "(J[J)Z", timestamp as *mut c_void),
            native("nQueued", "(J)I", queued as *mut c_void),
            native("nCapacity", "(J)I", capacity as *mut c_void),
            native("nSetVolume", "(JFF)V", set_volume as *mut c_void),
            native("nUnderruns", "(J)I", underruns as *mut c_void),
            native("nSetLoop", "(JIII)Z", set_loop as *mut c_void),
            native("nSetHead", "(JI)Z", set_head as *mut c_void),
            native("nSetStreamGain", "(IF)V", set_stream_gain as *mut c_void),
            native(
                "nMedia",
                "(Ljava/lang/String;Ljava/io/FileDescriptor;JJLjava/lang/Object;)J",
                open_media as *mut c_void,
            ),
            native("nMediaFree", "(J)V", free_media as *mut c_void),
            native("nDecodeSample", "(J)J", decode_sample as *mut c_void),
            native("nFreeSample", "(J)V", free_sample as *mut c_void),
            native("nPoolPlay", "(JJFFIIF)I", pool_play as *mut c_void),
            native("nPoolCommand", "(JIIFF)V", pool_command as *mut c_void),
            native("nOpen", "(J)J", open as *mut c_void),
            native("nInfo", "(J[J)V", info as *mut c_void),
            native("nTitle", "(J)Ljava/lang/String;", title as *mut c_void),
            native("nPump", "(JJI)I", pump as *mut c_void),
            native("nSeek", "(JJ)V", seek as *mut c_void),
            native("nClose", "(J)V", close as *mut c_void),
        ],
    )
}

fn stream_ref<'a>(handle: jlong) -> &'a Arc<Stream> {
    // SAFETY: a live handle from `into_handle` (see the module docs).
    unsafe { &*(handle as *const Arc<Stream>) }
}

/// Boxes a new stream that joins audio session `session` (0: none, global effects only).
fn into_handle(stream: Stream, session: jint) -> jlong {
    let stream = Arc::new(stream);
    audio::fx::attach(&stream, session);
    Box::into_raw(Box::new(stream)) as jlong
}

fn throw(env: &mut JNIEnv, class: &str, msg: &str) {
    if !env.exception_check().unwrap_or(true) {
        let _ = env.throw_new(class, msg);
    }
}

// ---- streams ----

/// A streaming (ring) or static track of audio session `session`. `encoding` 0 = S16,
/// 1 = F32.
#[allow(clippy::too_many_arguments)]
extern "system" fn create_track(
    _: JNIEnv,
    _: JClass,
    encoding: jint,
    channels: jint,
    rate: jint,
    stream_type: jint,
    is_static: jboolean,
    buffer_bytes: jint,
    latency_frames: jint,
    session: jint,
) -> jlong {
    let format = Format {
        encoding: if encoding == 1 {
            Encoding::F32
        } else {
            Encoding::S16
        },
        channels: channels.clamp(1, 8) as u32,
        rate: rate.max(1) as u32,
    };
    let fb = format.frame_bytes();
    let bytes = (buffer_bytes.max(0) as usize / fb).max(16) * fb;
    let source = if is_static != 0 {
        Source::Static(StaticBuffer::new(bytes))
    } else {
        Source::Ring(ByteRing::new(bytes))
    };
    into_handle(
        Stream::new(
            audio::next_id(),
            format,
            stream_type.max(0) as usize,
            source,
            latency_frames.max(0) as u32,
        ),
        session,
    )
}

/// A SoundPool: a stereo F32 mixer stream with `max_streams` voices.
extern "system" fn create_pool(
    _: JNIEnv,
    _: JClass,
    max_streams: jint,
    stream_type: jint,
) -> jlong {
    let format = Format {
        encoding: Encoding::F32,
        channels: 2,
        rate: MIX_RATE,
    };
    let stream = Stream::new(
        audio::next_id(),
        format,
        stream_type.max(0) as usize,
        Source::Pool(Pool::new(max_streams.max(1) as usize)),
        512,
    );
    // Android's SoundPool has no audio session: only global effects reach it.
    into_handle(stream, 0)
}

/// Marks the stream released and wakes a blocked writer; the handle stays valid.
extern "system" fn interrupt(_: JNIEnv, _: JClass, handle: jlong) {
    stream_ref(handle).release();
}

/// Frees the handle (after [`interrupt`] and once no writer is inside).
extern "system" fn release(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: the handle came from `into_handle`; Java frees it exactly once.
    let stream = unsafe { Box::from_raw(handle as *mut Arc<Stream>) };
    stream.release();
    audio::remove(&stream);
    if let Some(pool) = stream.pool() {
        pool.collect_garbage();
    }
}

/// Copies `len` bytes of Java data into a ring or static stream; `copy(dst, offset)` fills
/// `dst` from byte `offset` of the caller's data.
fn write_with(
    stream: &Stream,
    len: usize,
    blocking: bool,
    mut copy: impl FnMut(&mut [u8], usize),
) -> usize {
    match &stream.source {
        Source::Static(_) => stream.write_static(len, |dst| copy(dst, 0)).unwrap_or(0),
        _ => stream.write(len, blocking, copy),
    }
}

extern "system" fn write_bytes(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    data: JByteArray,
    off: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    let stream = stream_ref(handle);
    let n = write_with(stream, len.max(0) as usize, blocking != 0, |dst, at| {
        // SAFETY: u8 and i8 have the same layout.
        let dst = unsafe { &mut *(ptr::from_mut(dst) as *mut [i8]) };
        let _ = env.get_byte_array_region(&data, off + at as jint, dst);
    });
    n as jint
}

/// `dst` as a slice of `T` when aligned (ring spans are); `None` for odd carry bytes.
fn as_typed<T>(dst: &mut [u8]) -> Option<&mut [T]> {
    let size = size_of::<T>();
    ((dst.as_ptr() as usize).is_multiple_of(align_of::<T>()) && dst.len().is_multiple_of(size))
        .then(|| {
            // SAFETY: aligned, in bounds, and every bit pattern is a valid i16/f32.
            unsafe {
                std::slice::from_raw_parts_mut(dst.as_mut_ptr().cast::<T>(), dst.len() / size)
            }
        })
}

/// Fills `dst` (byte offset `at` into the caller's `T` data) through `get`, directly when the
/// span is aligned, else through a small stack buffer.
fn fill_typed<T: Copy + Default, const N: usize>(
    dst: &mut [u8],
    at: usize,
    to_bytes: impl Fn(T, &mut [u8]),
    mut get: impl FnMut(usize, &mut [T]),
) {
    let size = size_of::<T>();
    if let Some(typed) = as_typed::<T>(dst)
        && at.is_multiple_of(size)
    {
        get(at / size, typed);
        return;
    }
    // Unaligned (a partial frame in the carry buffer): convert through a stack buffer.
    let mut tmp = [T::default(); N];
    let mut bytes = [0u8; 8];
    let mut done = 0;
    while done < dst.len() {
        let pos = at + done;
        let skip = pos % size;
        let count = (skip + dst.len() - done).div_ceil(size).min(N);
        get(pos / size, &mut tmp[..count]);
        let take = (count * size - skip).min(dst.len() - done);
        for (i, b) in dst[done..done + take].iter_mut().enumerate() {
            let k = skip + i;
            to_bytes(tmp[k / size], &mut bytes[..size]);
            *b = bytes[k % size];
        }
        done += take;
    }
}

extern "system" fn write_shorts(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    data: JShortArray,
    off: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    let stream = stream_ref(handle);
    let n = write_with(stream, len.max(0) as usize * 2, blocking != 0, |dst, at| {
        fill_typed::<i16, 32>(
            dst,
            at,
            |v, b| b.copy_from_slice(&v.to_le_bytes()),
            |i, out| {
                let _ = env.get_short_array_region(&data, off + i as jint, out);
            },
        );
    });
    (n / 2) as jint
}

extern "system" fn write_floats(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    data: JFloatArray,
    off: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    let stream = stream_ref(handle);
    let n = write_with(stream, len.max(0) as usize * 4, blocking != 0, |dst, at| {
        fill_typed::<f32, 16>(
            dst,
            at,
            |v, b| b.copy_from_slice(&v.to_le_bytes()),
            |i, out| {
                let _ = env.get_float_array_region(&data, off + i as jint, out);
            },
        );
    });
    (n / 4) as jint
}

/// Writes from a direct `ByteBuffer` at `pos`.
extern "system" fn write_direct(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    buffer: JByteBuffer,
    pos: jint,
    len: jint,
    blocking: jboolean,
) -> jint {
    let Ok(base) = env.get_direct_buffer_address(&buffer) else {
        return -2;
    };
    let len = len.max(0) as usize;
    // SAFETY: Java checked `pos + len` against the buffer's limit.
    let src = unsafe { std::slice::from_raw_parts(base.add(pos.max(0) as usize), len) };
    write_with(stream_ref(handle), len, blocking != 0, |dst, at| {
        dst.copy_from_slice(&src[at..at + dst.len()]);
    }) as jint
}

extern "system" fn play(_: JNIEnv, _: JClass, handle: jlong) {
    let stream = stream_ref(handle);
    if stream.play() {
        audio::start(stream);
    }
}

extern "system" fn pause(_: JNIEnv, _: JClass, handle: jlong) {
    let stream = stream_ref(handle);
    stream.pause();
    stream
        .running
        .store(false, std::sync::atomic::Ordering::SeqCst);
    audio::pause(stream);
}

extern "system" fn stop(_: JNIEnv, _: JClass, handle: jlong) {
    stream_ref(handle).stop();
}

extern "system" fn flush(_: JNIEnv, _: JClass, handle: jlong) {
    stream_ref(handle).flush();
}

extern "system" fn state(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    jint::from(stream_ref(handle).state())
}

extern "system" fn position(_: JNIEnv, _: JClass, handle: jlong) -> jlong {
    stream_ref(handle).position(audio::monotonic_nanos()) as jlong
}

/// Fills `out` with {frame position, CLOCK_MONOTONIC nanos}; false before anything played.
extern "system" fn timestamp(env: JNIEnv, _: JClass, handle: jlong, out: JLongArray) -> jboolean {
    match stream_ref(handle).timestamp() {
        Some((frames, nanos)) => env
            .set_long_array_region(&out, 0, &[frames as jlong, nanos])
            .is_ok()
            .into(),
        None => 0,
    }
}

extern "system" fn queued(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    stream_ref(handle).queued_frames() as jint
}

extern "system" fn capacity(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    stream_ref(handle).capacity_frames() as jint
}

extern "system" fn set_volume(_: JNIEnv, _: JClass, handle: jlong, left: jfloat, right: jfloat) {
    stream_ref(handle).set_volume(left, right);
}

extern "system" fn underruns(_: JNIEnv, _: JClass, handle: jlong) -> jint {
    stream_ref(handle).underruns() as jint
}

extern "system" fn set_loop(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    start: jint,
    end: jint,
    count: jint,
) -> jboolean {
    stream_ref(handle)
        .set_loop(start.max(0) as u64, end.max(0) as u64, count)
        .into()
}

extern "system" fn set_head(_: JNIEnv, _: JClass, handle: jlong, frame: jint) -> jboolean {
    stream_ref(handle)
        .set_static_position(frame.max(0) as u64)
        .into()
}

extern "system" fn set_stream_gain(_: JNIEnv, _: JClass, stream_type: jint, gain: jfloat) {
    stream::set_type_gain(stream_type.max(0) as usize, gain);
}

// ---- media sources ----

/// A Java `InputStream` (HTTP and other non-file sources), read on the calling Java thread.
struct JavaStream {
    vm: JavaVM,
    stream: GlobalRef,
    buf: GlobalRef,
}

const JAVA_CHUNK: usize = 16 * 1024;

impl Read for JavaStream {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        let mut env = self.vm.get_env().map_err(io::Error::other)?;
        let n = out.len().min(JAVA_CHUNK) as jint;
        let got = env
            .call_method(
                &self.stream,
                "read",
                "([BII)I",
                &[JValue::Object(&self.buf), JValue::Int(0), JValue::Int(n)],
            )
            .and_then(|v| v.i());
        let got = match got {
            Ok(got) => got,
            Err(_) => {
                let _ = env.exception_clear();
                return Err(io::Error::other("InputStream.read failed"));
            }
        };
        copy_chunk(&mut env, &self.buf, out, got)
    }
}

/// Copies the first `got` bytes of the Java chunk buffer `buf` into `out` (0 at the end).
fn copy_chunk(env: &mut JNIEnv, buf: &GlobalRef, out: &mut [u8], got: jint) -> io::Result<usize> {
    if got <= 0 {
        return Ok(0);
    }
    let got = (got as usize).min(out.len());
    let array = <&JByteArray>::from(buf.as_obj());
    // SAFETY: u8 and i8 have the same layout.
    let dst = unsafe { &mut *(ptr::from_mut(&mut out[..got]) as *mut [i8]) };
    env.get_byte_array_region(array, 0, dst)
        .map_err(io::Error::other)?;
    Ok(got)
}

impl Seek for JavaStream {
    fn seek(&mut self, _: SeekFrom) -> io::Result<u64> {
        Err(io::Error::new(
            io::ErrorKind::Unsupported,
            "stream is not seekable",
        ))
    }
}

impl Media for JavaStream {
    fn seekable(&self) -> bool {
        false
    }
}

/// An `android.media.MediaDataSource`: random access through `readAt`, on the calling Java
/// thread.
struct DataSource {
    vm: JavaVM,
    source: GlobalRef,
    buf: GlobalRef,
    pos: u64,
    /// `getSize()`, `None` when the source doesn't know it (-1).
    size: Option<u64>,
}

impl Read for DataSource {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        let mut env = self.vm.get_env().map_err(io::Error::other)?;
        let n = out.len().min(JAVA_CHUNK) as jint;
        let got = env
            .call_method(
                &self.source,
                "readAt",
                "(J[BII)I",
                &[
                    JValue::Long(self.pos as jlong),
                    JValue::Object(&self.buf),
                    JValue::Int(0),
                    JValue::Int(n),
                ],
            )
            .and_then(|v| v.i());
        let Ok(got) = got else {
            let _ = env.exception_clear();
            return Err(io::Error::other("MediaDataSource.readAt failed"));
        };
        let got = copy_chunk(&mut env, &self.buf, out, got)?;
        self.pos += got as u64;
        Ok(got)
    }
}

impl Seek for DataSource {
    fn seek(&mut self, to: SeekFrom) -> io::Result<u64> {
        let pos = match to {
            SeekFrom::Start(p) => Some(p),
            SeekFrom::Current(d) => self.pos.checked_add_signed(d),
            SeekFrom::End(d) => self.size.and_then(|s| s.checked_add_signed(d)),
        };
        self.pos = pos.ok_or_else(|| io::Error::from(io::ErrorKind::InvalidInput))?;
        Ok(self.pos)
    }
}

impl Media for DataSource {
    fn seekable(&self) -> bool {
        true
    }
}

/// A [`Media`] from a path, a `FileDescriptor` window, a `MediaDataSource` or an `InputStream`
/// (first non-null).
fn media(
    env: &mut JNIEnv,
    path: &JString,
    fd: &JObject,
    offset: jlong,
    length: jlong,
    input: &JObject,
) -> Result<Box<dyn Media>, String> {
    let len = (length >= 0).then_some(length as u64);
    if !path.is_null() {
        let path: String = env.get_string(path).map_err(|e| e.to_string())?.into();
        let file = File::open(&path).map_err(|e| format!("{path}: {e}"))?;
        return FileWindow::new(file, offset.max(0) as u64, len)
            .map(|w| Box::new(w) as Box<dyn Media>)
            .map_err(|e| e.to_string());
    }
    if !fd.is_null() {
        let raw = env
            .get_field(fd, "fd", "I")
            .and_then(|v| v.i())
            .map_err(|e| e.to_string())?;
        // SAFETY: dup of a descriptor the caller keeps open for this call; we own the copy.
        let dup = unsafe { libc::fcntl(raw, libc::F_DUPFD_CLOEXEC, 0) };
        if dup < 0 {
            return Err(format!("bad file descriptor {raw}"));
        }
        // SAFETY: `dup` is a fresh descriptor owned by the File.
        let file = unsafe { File::from_raw_fd(dup) };
        return FileWindow::new(file, offset.max(0) as u64, len)
            .map(|w| Box::new(w) as Box<dyn Media>)
            .map_err(|e| e.to_string());
    }
    if !input.is_null() {
        let buf = env
            .new_byte_array(JAVA_CHUNK as jint)
            .map_err(|e| e.to_string())?;
        if env
            .is_instance_of(input, "android/media/MediaDataSource")
            .map_err(|e| e.to_string())?
        {
            let size = env
                .call_method(input, "getSize", "()J", &[])
                .and_then(|v| v.j());
            let Ok(size) = size else {
                let _ = env.exception_clear();
                return Err("MediaDataSource.getSize failed".into());
            };
            return Ok(Box::new(DataSource {
                vm: env.get_java_vm().map_err(|e| e.to_string())?,
                source: env.new_global_ref(input).map_err(|e| e.to_string())?,
                buf: env.new_global_ref(buf).map_err(|e| e.to_string())?,
                pos: 0,
                size: (size >= 0).then_some(size as u64),
            }));
        }
        return Ok(Box::new(JavaStream {
            vm: env.get_java_vm().map_err(|e| e.to_string())?,
            stream: env.new_global_ref(input).map_err(|e| e.to_string())?,
            buf: env.new_global_ref(buf).map_err(|e| e.to_string())?,
        }));
    }
    Err("no data source".into())
}

/// Opens a source now (so a caller may close its descriptor right after): a path, else a
/// `FileDescriptor` window (dup'd), else a `MediaDataSource` or `InputStream`. Throws
/// IOException.
extern "system" fn open_media(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
    fd: JObject,
    offset: jlong,
    length: jlong,
    input: JObject,
) -> jlong {
    match media(&mut env, &path, &fd, offset, length, &input) {
        Ok(media) => Box::into_raw(Box::new(media)) as jlong,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e);
            0
        }
    }
}

/// Takes ownership of a handle from [`open_media`].
pub(super) fn take_media(handle: jlong) -> Box<dyn Media> {
    // SAFETY: from `open_media`; Java passes it to exactly one consumer.
    *unsafe { Box::from_raw(handle as *mut Box<dyn Media>) }
}

extern "system" fn free_media(_: JNIEnv, _: JClass, handle: jlong) {
    drop(take_media(handle));
}

// ---- SoundPool ----

/// Decodes a whole source (consumed); throws IOException (e.g. "AAC not supported").
extern "system" fn decode_sample(mut env: JNIEnv, _: JClass, media: jlong) -> jlong {
    match decode::decode_all(take_media(media)) {
        Ok(sample) => Box::into_raw(Box::new(Arc::new(sample))) as jlong,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e.to_string());
            0
        }
    }
}

extern "system" fn free_sample(_: JNIEnv, _: JClass, sample: jlong) {
    // SAFETY: from `decode_sample`, freed exactly once by Java.
    drop(unsafe { Box::from_raw(sample as *mut Arc<Sample>) });
}

#[allow(clippy::too_many_arguments)]
extern "system" fn pool_play(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    sample: jlong,
    left: jfloat,
    right: jfloat,
    priority: jint,
    loops: jint,
    rate: jfloat,
) -> jint {
    let stream = stream_ref(handle);
    let Some(pool) = stream.pool() else { return 0 };
    // SAFETY: a live sample handle (Java unloads only after this returns).
    let sample = unsafe { &*(sample as *const Arc<Sample>) };
    let id = pool.play(sample, left, right, priority, loops, rate);
    if id != 0 && stream.wake() {
        audio::start(stream);
    }
    id as jint
}

/// Pool operations by `op`: 0 stop, 1 pause, 2 resume, 3 volume(a, b), 4 rate(a),
/// 5 loop(a), 6 priority(a), 7 autoPause, 8 autoResume.
extern "system" fn pool_command(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
    op: jint,
    id: jint,
    a: jfloat,
    b: jfloat,
) {
    let stream = stream_ref(handle);
    let Some(pool) = stream.pool() else { return };
    let id = id as u32;
    if op <= 6 && !pool.is_live(id) {
        return;
    }
    match op {
        0 => pool.stop(id),
        1 => pool.send(Command::Pause(id)),
        2 => pool.send(Command::Resume(id)),
        3 => pool.send(Command::Volume(id, a, b)),
        4 => pool.send(Command::Rate(id, a)),
        5 => pool.send(Command::Loop(id, a as i32)),
        6 => {
            pool.set_priority(id, a as i32);
            return;
        }
        7 => pool.send(Command::AutoPause),
        8 => pool.send(Command::AutoResume),
        _ => return,
    }
    if stream.wake() {
        audio::start(stream);
    }
}

// ---- MediaPlayer ----

/// An open decoder and its conversion scratch.
struct Player {
    decoder: Decoder,
    scratch: Vec<f32>,
}

fn player<'a>(handle: jlong) -> &'a mut Player {
    // SAFETY: a live handle from `open`; Java serializes calls per player.
    unsafe { &mut *(handle as *mut Player) }
}

/// Reads a source's header (the source is consumed); throws IOException ("AAC not
/// supported", ...).
extern "system" fn open(mut env: JNIEnv, _: JClass, media: jlong) -> jlong {
    match Decoder::open(take_media(media)) {
        Ok(decoder) => Box::into_raw(Box::new(Player {
            decoder,
            scratch: Vec::new(),
        })) as jlong,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e.to_string());
            0
        }
    }
}

/// {sample rate, channels (1 or 2), duration in ms or -1, 1 if the source has video}.
extern "system" fn info(env: JNIEnv, _: JClass, handle: jlong, out: JLongArray) {
    let d = &player(handle).decoder;
    let values = [
        jlong::from(d.rate),
        d.channels as jlong,
        d.duration_ms().map_or(-1, |ms| ms as jlong),
        jlong::from(d.has_video()),
    ];
    let _ = env.set_long_array_region(&out, 0, &values);
}

extern "system" fn title(env: JNIEnv, _: JClass, handle: jlong) -> jstring {
    player(handle)
        .decoder
        .title
        .as_deref()
        .and_then(|t| env.new_string(t).ok())
        .map_or(ptr::null_mut(), |s| s.into_raw())
}

/// Decodes up to `frames` and writes them to `stream` (blocking). Returns the frames written,
/// 0 at the end, -1 when a stop/flush interrupted the write; throws IOException on bad data.
extern "system" fn pump(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    stream: jlong,
    frames: jint,
) -> jint {
    let p = player(handle);
    let ch = p.decoder.channels;
    p.scratch.resize(frames.max(1) as usize * ch, 0.0);
    let n = match p.decoder.read(&mut p.scratch) {
        Ok(n) => n,
        Err(e) => {
            throw(&mut env, "java/io/IOException", &e.to_string());
            return -1;
        }
    };
    if n == 0 {
        return 0;
    }
    let len = n * ch * 4;
    let src = &p.scratch[..n * ch];
    let written = stream_ref(stream).write(len, true, |dst, at| {
        for (d, s) in dst.as_chunks_mut::<4>().0.iter_mut().zip(&src[at / 4..]) {
            d.copy_from_slice(&s.to_le_bytes());
        }
    });
    if written < len { -1 } else { n as jint }
}

/// Seeks to `ms`; throws IOException when the source can't seek.
extern "system" fn seek(mut env: JNIEnv, _: JClass, handle: jlong, ms: jlong) {
    let d = &mut player(handle).decoder;
    let frame = ms.max(0) as u64 * u64::from(d.rate) / 1000;
    if let Err(e) = d.seek(frame) {
        throw(&mut env, "java/io/IOException", &e.to_string());
    }
}

extern "system" fn close(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: from `open`, closed exactly once by Java.
    drop(unsafe { Box::from_raw(handle as *mut Player) });
}

#[cfg(test)]
mod tests {
    use super::*;

    /// `fill_typed` reproduces the source bytes for aligned, unaligned and mid-element spans.
    #[test]
    fn fill_typed_copies_any_span() {
        let src: Vec<i16> = (0..100).map(|i| i * 300 - 7000).collect();
        let bytes: Vec<u8> = src.iter().flat_map(|v| v.to_le_bytes()).collect();
        let mut backing = vec![0u64; 40];
        // SAFETY: a byte view of the u64 backing.
        let all = unsafe { std::slice::from_raw_parts_mut(backing.as_mut_ptr().cast::<u8>(), 320) };
        for (dst_off, at, len) in [(0, 0, 200), (1, 0, 200), (1, 3, 151), (8, 2, 7)] {
            let dst = &mut all[dst_off..dst_off + len];
            fill_typed::<i16, 32>(
                dst,
                at,
                |v, b| b.copy_from_slice(&v.to_le_bytes()),
                |i, out| out.copy_from_slice(&src[i..i + out.len()]),
            );
            assert_eq!(dst, &bytes[at..at + len], "dst+{dst_off} at {at} len {len}");
        }
    }
}
