//! Natives of `droiduin.speech.SpeechConnection`: one connection to the prefix's
//! `droiduin-speech` helper per `TextToSpeech` (protocol: `speech::protocol`). A sandboxed app
//! gets its connection from the host process (`speech`, `crate::sandbox`), which starts the
//! helper outside the sandbox; otherwise the app connects (and starts it) itself
//! (`speech::connect`).
//!
//! Listings wait here for their reply; utterance events go to the Java object's
//! `onEvent(kind, id, a, b, c, audio)` from the connection's reader thread (kinds are the
//! protocol's event tags; `a`/`b`/`c` carry `Format`'s rate and channels, `Range`'s start, end
//! and frame, `Stopped`'s started flag, `Failed`'s code), and `onEvent(0, ...)` once the
//! connection ends. `nDefaultVoice(engine)` reads the user's voice for an engine
//! (`droiduin.tts_voice_<engine>`) from the process's settings (`crate::live_settings`).

use std::{
    collections::HashMap,
    ffi::c_void,
    os::unix::net::UnixStream,
    ptr,
    sync::{
        Arc, Mutex,
        atomic::{AtomicU32, Ordering},
        mpsc,
    },
    time::Duration,
};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{GlobalRef, JClass, JObject, JShortArray, JString, JValue},
    sys::{JNI_FALSE, JNI_TRUE, jboolean, jfloat, jint, jlong, jobjectArray, jsize, jstring},
};
use speech::protocol::{self, Call, Event, Speak};

use crate::{live_settings, sandbox};

const CONNECTION: &str = "droiduin/speech/SpeechConnection";
/// How long a listing waits (the first one may start the helper and its engines).
const LIST_TIMEOUT: Duration = Duration::from_secs(10);

pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(CONNECTION) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let method = |name: &str, sig: &str, f: *mut c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr: f,
    };
    env.register_native_methods(
        CONNECTION,
        &[
            method(
                "nOpen",
                "(Ldroiduin/speech/SpeechConnection;)J",
                open as *mut c_void,
            ),
            method("nEngines", "(J)[Ljava/lang/String;", engines as *mut c_void),
            method(
                "nVoices",
                "(JLjava/lang/String;)[Ljava/lang/String;",
                voices as *mut c_void,
            ),
            method(
                "nSpeak",
                "(JILjava/lang/String;ZLjava/lang/String;Ljava/lang/String;Ljava/lang/String;FFF)Z",
                speak as *mut c_void,
            ),
            method("nHold", "(JILjava/lang/String;Z)Z", hold as *mut c_void),
            method("nRelease", "(JI)V", release as *mut c_void),
            method("nStop", "(J)V", stop as *mut c_void),
            method("nClose", "(J)V", close as *mut c_void),
            method(
                "nDefaultVoice",
                "(Ljava/lang/String;)Ljava/lang/String;",
                default_voice as *mut c_void,
            ),
        ],
    )
}

struct Connection {
    stream: UnixStream,
    writer: Mutex<UnixStream>,
    /// Listings waiting for their reply, by `req`.
    replies: Mutex<HashMap<u32, mpsc::Sender<Event>>>,
    next_req: AtomicU32,
}

impl Connection {
    fn send(&self, call: &Call) -> bool {
        let mut w = self.writer.lock().unwrap();
        protocol::write_frame(&mut *w, &call.encode()).is_ok()
    }

    /// Sends a listing and waits for its reply.
    fn ask(&self, call: impl FnOnce(u32) -> Call) -> Option<Event> {
        let req = self.next_req.fetch_add(1, Ordering::Relaxed);
        let (tx, rx) = mpsc::channel();
        self.replies.lock().unwrap().insert(req, tx);
        let reply = if self.send(&call(req)) {
            rx.recv_timeout(LIST_TIMEOUT).ok()
        } else {
            None
        };
        self.replies.lock().unwrap().remove(&req);
        reply
    }
}

/// The helper's connection: from the host process when sandboxed.
fn connect() -> std::io::Result<UnixStream> {
    if sandbox::host_socket().is_some() {
        return sandbox::request_fd(&["speech"]).map(UnixStream::from);
    }
    speech::connect::connect(&prefix::Prefix::from_env()?.root)
}

/// The connection behind a handle from [`open`].
///
/// # Safety
/// `handle` came from [`open`] and [`close`] has not been called for it (the Java side
/// guarantees both).
unsafe fn conn<'a>(handle: jlong) -> &'a Connection {
    // SAFETY: see above.
    unsafe { &*(handle as *const Connection) }
}

/// `nOpen(this)`: a handle, 0 when the helper can't be reached.
extern "system" fn open(env: JNIEnv, _: JClass, this: JObject) -> jlong {
    let result = (|| -> Result<jlong, String> {
        let stream = connect().map_err(|e| e.to_string())?;
        let reader = stream.try_clone().map_err(|e| e.to_string())?;
        let conn = Arc::new(Connection {
            writer: Mutex::new(stream.try_clone().map_err(|e| e.to_string())?),
            stream,
            replies: Mutex::new(HashMap::new()),
            next_req: AtomicU32::new(1),
        });
        let vm = env.get_java_vm().map_err(|e| e.to_string())?;
        let target = env.new_global_ref(this).map_err(|e| e.to_string())?;
        let ours = conn.clone();
        std::thread::Builder::new()
            .name("SpeechConnection".into())
            .spawn(move || read(vm, target, reader, ours))
            .map_err(|e| e.to_string())?;
        Ok(Arc::into_raw(conn) as jlong)
    })();
    result.unwrap_or_else(|e| {
        eprintln!("W/TextToSpeech: no speech helper: {e}");
        0
    })
}

/// The reader thread: replies to their waiters, events to Java.
fn read(vm: JavaVM, target: GlobalRef, mut stream: UnixStream, conn: Arc<Connection>) {
    let Ok(mut env) = vm.attach_current_thread_permanently() else {
        return;
    };
    let mut buf = Vec::new();
    while let Ok(true) = protocol::read_frame(&mut stream, &mut buf) {
        let Ok(event) = Event::decode(&buf) else {
            break;
        };
        let (kind, id, a, b, c, audio): (i32, u32, i32, i32, i32, Option<Vec<i16>>) = match event {
            Event::Engines { req, .. } | Event::Voices { req, .. } => {
                if let Some(tx) = conn.replies.lock().unwrap().get(&req) {
                    let _ = tx.send(event);
                }
                continue;
            }
            Event::Started { id } => (3, id, 0, 0, 0, None),
            Event::Format {
                id,
                sample_rate,
                channels,
            } => (4, id, sample_rate as i32, channels as i32, 0, None),
            Event::Audio { id, samples } => (5, id, 0, 0, 0, Some(samples)),
            Event::Range {
                id,
                start,
                end,
                frame,
            } => (6, id, start as i32, end as i32, frame as i32, None),
            Event::Done { id } => (7, id, 0, 0, 0, None),
            Event::Stopped { id, started } => (8, id, started as i32, 0, 0, None),
            Event::Failed { id, code } => (9, id, code, 0, 0, None),
        };
        deliver(
            &mut env,
            &target,
            kind,
            id as i32,
            a,
            b,
            c,
            audio.as_deref(),
        );
    }
    deliver(&mut env, &target, 0, 0, 0, 0, 0, None);
}

#[allow(clippy::too_many_arguments)]
fn deliver(
    env: &mut JNIEnv,
    target: &GlobalRef,
    kind: i32,
    id: i32,
    a: i32,
    b: i32,
    c: i32,
    audio: Option<&[i16]>,
) {
    let result = (|| -> jni::errors::Result<()> {
        let array = match audio {
            Some(samples) => {
                let array = env.new_short_array(samples.len() as jsize)?;
                env.set_short_array_region(&array, 0, samples)?;
                array
            }
            None => JShortArray::from(JObject::null()),
        };
        env.call_method(
            target,
            "onEvent",
            "(IIIII[S)V",
            &[
                JValue::Int(kind),
                JValue::Int(id),
                JValue::Int(a),
                JValue::Int(b),
                JValue::Int(c),
                JValue::Object(&array),
            ],
        )?;
        env.delete_local_ref(array)?;
        Ok(())
    })();
    if env.exception_check().unwrap_or(false) {
        let _ = env.exception_describe();
        let _ = env.exception_clear();
    }
    if let Err(e) = result {
        eprintln!("W/TextToSpeech: speech event not delivered: {e}");
    }
}

fn string_array(env: &mut JNIEnv, values: &[String]) -> jobjectArray {
    let result = (|| {
        let array =
            env.new_object_array(values.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, v) in values.iter().enumerate() {
            let s = env.new_string(v)?;
            env.set_object_array_element(&array, i as jsize, &s)?;
            env.delete_local_ref(s)?;
        }
        Ok::<_, jni::errors::Error>(array.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(String::from).unwrap_or_default()
}

/// `nEngines(handle)`: the default engine's id, then one `id\tlabel\taudio\tranges\tnetwork`
/// line per engine (flags `0`/`1`); null when the helper didn't answer.
extern "system" fn engines(mut env: JNIEnv, _: JClass, handle: jlong) -> jobjectArray {
    // SAFETY: a live handle (see `conn`).
    let conn = unsafe { conn(handle) };
    let Some(Event::Engines {
        default, engines, ..
    }) = conn.ask(|req| Call::ListEngines { req })
    else {
        return ptr::null_mut();
    };
    let flag = |b: bool| if b { "1" } else { "0" };
    let mut lines = vec![default];
    lines.extend(engines.iter().map(|e| {
        format!(
            "{}\t{}\t{}\t{}\t{}",
            e.id,
            e.label,
            flag(e.capabilities.returns_audio),
            flag(e.capabilities.word_ranges),
            flag(e.capabilities.network)
        )
    }));
    string_array(&mut env, &lines)
}

/// `nVoices(handle, engine)`: one
/// `name\tlocale\tquality\tlatency\tnetwork\tinstalled\tfeature,...` line per voice; null when
/// the helper didn't answer.
extern "system" fn voices(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    engine: JString,
) -> jobjectArray {
    let engine = string(&mut env, &engine);
    // SAFETY: a live handle (see `conn`).
    let conn = unsafe { conn(handle) };
    let Some(Event::Voices { voices, .. }) = conn.ask(|req| Call::ListVoices { req, engine })
    else {
        return ptr::null_mut();
    };
    let lines: Vec<String> = voices
        .iter()
        .map(|v| {
            format!(
                "{}\t{}\t{}\t{}\t{}\t{}\t{}",
                v.name,
                v.locale,
                v.quality,
                v.latency,
                v.network_required as u8,
                v.installed as u8,
                v.features.join(",")
            )
        })
        .collect();
    string_array(&mut env, &lines)
}

/// `nDefaultVoice(engine)`: the user's voice for `engine`; null when there is none.
extern "system" fn default_voice(mut env: JNIEnv, _: JClass, engine: JString) -> jstring {
    let engine = string(&mut env, &engine);
    let voice = live_settings::with(|s| s.store.tts_voice(&engine).map(str::to_owned)).flatten();
    voice
        .and_then(|v| env.new_string(v).ok())
        .map_or(ptr::null_mut(), |s| s.into_raw())
}

#[allow(clippy::too_many_arguments)]
extern "system" fn speak(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    id: jint,
    engine: JString,
    flush: jboolean,
    text: JString,
    voice: JString,
    language: JString,
    rate: jfloat,
    pitch: jfloat,
    volume: jfloat,
) -> jboolean {
    let call = Call::Speak(Speak {
        id: id as u32,
        engine: string(&mut env, &engine),
        flush: flush != JNI_FALSE,
        text: string(&mut env, &text),
        voice: string(&mut env, &voice),
        language: string(&mut env, &language),
        rate,
        pitch,
        volume,
    });
    // SAFETY: a live handle (see `conn`).
    let sent = unsafe { conn(handle) }.send(&call);
    if sent { JNI_TRUE } else { JNI_FALSE }
}

extern "system" fn hold(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    id: jint,
    engine: JString,
    flush: jboolean,
) -> jboolean {
    let call = Call::Hold {
        id: id as u32,
        engine: string(&mut env, &engine),
        flush: flush != JNI_FALSE,
    };
    // SAFETY: a live handle (see `conn`).
    let sent = unsafe { conn(handle) }.send(&call);
    if sent { JNI_TRUE } else { JNI_FALSE }
}

extern "system" fn release(_: JNIEnv, _: JClass, handle: jlong, id: jint) {
    // SAFETY: a live handle (see `conn`).
    unsafe { conn(handle) }.send(&Call::Release { id: id as u32 });
}

extern "system" fn stop(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: a live handle (see `conn`).
    unsafe { conn(handle) }.send(&Call::Stop);
}

/// `nClose(handle)`: ends the connection (the helper stops its utterances); the handle is
/// dead after.
extern "system" fn close(_: JNIEnv, _: JClass, handle: jlong) {
    // SAFETY: the handle came from `open` (`Arc::into_raw`) and is closed once.
    let conn = unsafe { Arc::from_raw(handle as *const Connection) };
    let _ = conn.stream.shutdown(std::net::Shutdown::Both);
}
