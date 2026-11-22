//! `droiduin.media.Mpris` natives: hand media session snapshots to the MPRIS player thread
//! ([`crate::mpris`]) and deliver its desktop commands back to `Mpris.onCommand`.
//!
//! The thread starts on the first `nUpdate`; the framework never calls in headless runs
//! without `DROIDUIN_MPRIS_BUS`.

use std::{ffi::c_void, path::PathBuf, sync::OnceLock};

use jni::{
    JNIEnv, JavaVM, NativeMethod,
    objects::{JClass, JIntArray, JString, JValue},
    sys::{jboolean, jfloat, jint, jlong},
};

use crate::mpris::{Art, Command, Player, Request, Snapshot};

const MPRIS: &str = "droiduin/media/Mpris";

static PLAYER: OnceLock<Option<Player>> = OnceLock::new();

pub(super) fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    let class = match env.find_class(MPRIS) {
        Ok(class) => class,
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    };
    env.register_native_methods(
        class,
        &[
            NativeMethod {
                name: "nUpdate".into(),
                sig: "(Ljava/lang/String;Ljava/lang/String;IJJJFZLjava/lang/String;\
                      Ljava/lang/String;Ljava/lang/String;Ljava/lang/String;JLjava/lang/String;\
                      ILjava/lang/String;I[I)V"
                    .into(),
                fn_ptr: update as *mut c_void,
            },
            NativeMethod {
                name: "nWithdraw".into(),
                sig: "()V".into(),
                fn_ptr: withdraw as *mut c_void,
            },
        ],
    )
}

/// The player thread, started on first use; `None` if it could not start.
fn player(env: &mut JNIEnv) -> Option<&'static Player> {
    PLAYER
        .get_or_init(|| {
            let vm = env.get_java_vm().ok()?;
            Player::start(move |command| deliver(&vm, command))
                .inspect_err(|e| eprintln!("W/droiduin: MPRIS player unavailable: {e}"))
                .ok()
        })
        .as_ref()
}

#[allow(clippy::too_many_arguments)]
extern "system" fn update<'l>(
    mut env: JNIEnv<'l>,
    _: JClass<'l>,
    package: JString<'l>,
    identity: JString<'l>,
    state: jint,
    actions: jlong,
    position_ms: jlong,
    update_ms: jlong,
    speed: jfloat,
    can_raise: jboolean,
    media_id: JString<'l>,
    title: JString<'l>,
    artist: JString<'l>,
    album: JString<'l>,
    duration_ms: jlong,
    art_uri: JString<'l>,
    art_generation: jint,
    art_dir: JString<'l>,
    art_width: jint,
    art_pixels: JIntArray<'l>,
) {
    let request = (|| -> jni::errors::Result<Request> {
        let mut string = |s: &JString| -> jni::errors::Result<Option<String>> {
            Ok(if s.is_null() {
                None
            } else {
                Some(env.get_string(s)?.into())
            })
        };
        let snapshot = Snapshot {
            package: string(&package)?.unwrap_or_default(),
            identity: string(&identity)?.unwrap_or_default(),
            state,
            actions,
            position_ms,
            update_ms,
            speed,
            can_raise: can_raise != 0,
            media_id: string(&media_id)?,
            title: string(&title)?,
            artist: string(&artist)?,
            album: string(&album)?,
            duration_ms,
            art_url: string(&art_uri)?,
        };
        let dir = string(&art_dir)?;
        let art = match dir {
            Some(dir) if !art_pixels.is_null() && art_width > 0 => {
                let mut argb = vec![0; env.get_array_length(&art_pixels)? as usize];
                env.get_int_array_region(&art_pixels, 0, &mut argb)?;
                Some(Art {
                    generation: art_generation,
                    dir: PathBuf::from(dir),
                    width: art_width,
                    argb,
                })
            }
            _ => None,
        };
        Ok(Request::Update(Box::new(snapshot), art, art_generation))
    })();
    match request {
        Ok(request) => {
            if let Some(player) = player(&mut env) {
                player.send(request);
            }
        }
        Err(e) => eprintln!("W/droiduin: MPRIS player not updated: {e}"),
    }
}

extern "system" fn withdraw<'l>(_: JNIEnv<'l>, _: JClass<'l>) {
    // Nothing to withdraw before the first update started the thread.
    if let Some(Some(player)) = PLAYER.get() {
        player.send(Request::Withdraw);
    }
}

/// Calls `Mpris.onCommand(String, long)` from the player thread.
fn deliver(vm: &JavaVM, command: Command) {
    let result = (|| -> jni::errors::Result<()> {
        let mut env = vm.attach_current_thread_permanently()?;
        let name = env.new_string(command.name())?;
        let position = match command {
            Command::SeekTo(ms) => ms,
            _ => 0,
        };
        let result = env.call_static_method(
            MPRIS,
            "onCommand",
            "(Ljava/lang/String;J)V",
            &[JValue::Object(&name), JValue::Long(position)],
        );
        if env.exception_check()? {
            env.exception_describe()?;
            env.exception_clear()?;
        }
        env.delete_local_ref(name)?;
        result.map(drop)
    })();
    if let Err(e) = result {
        eprintln!("W/droiduin: MPRIS command not delivered: {e}");
    }
}
