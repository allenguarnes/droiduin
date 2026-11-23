//! Natives of `droiduin.app.HostDocuments`: the desktop's file chooser for Android's document
//! picker, and the files and folders the app keeps (`settings::DocumentGrant`).
//!
//! Each host path crosses with the path the app reaches it at: the same one outside the
//! sandbox; in it, where `run` bound it (at launch for kept grants, [`set_mounts`]; at pick
//! time through the host process, which shows the chooser there).

use std::{
    path::{Path, PathBuf},
    ptr,
    sync::OnceLock,
};

use jni::{
    JNIEnv, NativeMethod,
    objects::{JClass, JObject, JObjectArray, JString},
    sys::{jboolean, jobjectArray, jsize},
};
use settings::DocumentGrant;

use crate::{file_chooser, live_settings, sandbox};

const HOST_DOCUMENTS: &str = "droiduin/app/HostDocuments";

/// Where kept grants were bound at launch, when the app runs sandboxed.
static MOUNTS: OnceLock<Vec<(PathBuf, PathBuf)>> = OnceLock::new();

/// Records where the sandbox bound the kept grants (`sandbox::Sandbox::expose_documents`);
/// only for an app that entered the sandbox.
pub(crate) fn set_mounts(mounts: Vec<(PathBuf, PathBuf)>) {
    let _ = MOUNTS.set(mounts);
}

/// Binds the natives; skipped on a class path without the framework (launcher smoke test).
pub fn register(env: &mut JNIEnv) -> jni::errors::Result<()> {
    match env.find_class(HOST_DOCUMENTS) {
        Ok(_) => {}
        Err(jni::errors::Error::JavaException) => return env.exception_clear(),
        Err(e) => return Err(e),
    }
    let method = |name: &str, sig: &str, fn_ptr: *mut std::ffi::c_void| NativeMethod {
        name: name.into(),
        sig: sig.into(),
        fn_ptr,
    };
    env.register_native_methods(
        HOST_DOCUMENTS,
        &[
            method(
                "nativePick",
                "(Ljava/lang/String;ZZLjava/lang/String;Ljava/lang/String;Ljava/lang/String;\
                 [Ljava/lang/String;)[Ljava/lang/String;",
                pick as *mut _,
            ),
            method("nativeKept", "()[Ljava/lang/String;", kept as *mut _),
            method(
                "nativePersist",
                "(Ljava/lang/String;ZZ)Z",
                persist as *mut _,
            ),
            method("nativeRelease", "(Ljava/lang/String;)Z", release as *mut _),
        ],
    )
}

fn string(env: &mut JNIEnv, s: &JString) -> String {
    if s.is_null() {
        return String::new();
    }
    env.get_string(s).map(String::from).unwrap_or_default()
}

fn strings(env: &mut JNIEnv, array: &JObjectArray) -> Vec<String> {
    if array.is_null() {
        return Vec::new();
    }
    let len = env.get_array_length(array).unwrap_or(0);
    let mut out = Vec::with_capacity(len as usize);
    for i in 0..len {
        if let Ok(o) = env.get_object_array_element(array, i) {
            out.push(string(env, &JString::from(o)));
        }
    }
    out
}

fn string_array(env: &mut JNIEnv, values: &[String]) -> jobjectArray {
    let result = (|| {
        let array =
            env.new_object_array(values.len() as jsize, "java/lang/String", JObject::null())?;
        for (i, v) in values.iter().enumerate() {
            let s = env.new_string(v)?;
            env.set_object_array_element(&array, i as jsize, s)?;
        }
        Ok::<_, jni::errors::Error>(array.into_raw())
    })();
    result.unwrap_or(ptr::null_mut())
}

/// `nativePick(kind, multiple, write, title, name, initial, mimeTypes)`: shows the file
/// chooser and waits for the user (call it off the main thread). `initial` is a host path the
/// app holds a grant for, to open in (empty for none; checked again by the sandbox's host
/// process). Each pick's host path and the path the app reaches it at; empty when cancelled;
/// null when no chooser could be shown.
extern "system" fn pick(
    mut env: JNIEnv,
    _: JClass,
    kind: JString,
    multiple: jboolean,
    write: jboolean,
    title: JString,
    name: JString,
    initial: JString,
    mime_types: JObjectArray,
) -> jobjectArray {
    let kind = string(&mut env, &kind);
    let title = string(&mut env, &title);
    let name = string(&mut env, &name);
    let initial = string(&mut env, &initial);
    let mime_types = strings(&mut env, &mime_types);
    let multiple = multiple != 0;
    let write = write != 0;
    let result = if sandbox::host_socket().is_some() {
        let mut request = vec![
            "pick",
            &kind,
            if multiple { "multiple" } else { "single" },
            if write { "write" } else { "read" },
            &title,
            &name,
            &initial,
        ];
        request.extend(mime_types.iter().map(String::as_str));
        sandbox::request_values(&request, true)
    } else {
        file_chooser::Kind::from_key(&kind)
            .ok_or_else(|| std::io::Error::other("unknown file chooser kind"))
            .and_then(|kind| {
                let current_folder = start_folder(kind, &mime_types, &initial);
                file_chooser::choose(&file_chooser::Request {
                    kind,
                    multiple,
                    title,
                    name,
                    mime_types,
                    current_folder,
                })
            })
            .map(|paths| {
                paths
                    .iter()
                    .flat_map(|p| [p.display().to_string(), p.display().to_string()])
                    .collect()
            })
    };
    match result {
        Ok(values) => string_array(&mut env, &values),
        Err(e) => {
            eprintln!("W/droiduin: no file chooser: {e}");
            ptr::null_mut()
        }
    }
}

/// Where the chooser opens for an app outside the sandbox, which checked `initial` itself.
fn start_folder(kind: file_chooser::Kind, mime_types: &[String], initial: &str) -> Option<PathBuf> {
    let package = live_settings::package()?;
    let prefix = prefix::Prefix::from_env().ok()?;
    live_settings::with(|s| {
        file_chooser::start_folder(
            kind,
            mime_types,
            Some(Path::new(initial)).filter(|p| p.is_absolute()),
            s.permissions.documents(package),
            &sandbox::shared_storage(&prefix.root, package, &s.permissions),
        )
    })?
}

/// Where the app reaches kept `path`: as it is outside the sandbox, where `run` bound it
/// inside; `None` when it wasn't bound (it was missing at launch).
fn reachable_at(path: &Path) -> Option<PathBuf> {
    match MOUNTS.get() {
        None => Some(path.to_owned()),
        Some(mounts) => mounts
            .iter()
            .find(|(host, _)| host == path)
            .map(|(_, inside)| inside.clone()),
    }
}

/// `nativeKept()`: four strings per kept grant: host path, the path the app reaches it at
/// (empty if none), `tree`/`file` and `write`/`read` as one string, time taken (ms).
extern "system" fn kept(mut env: JNIEnv, _: JClass) -> jobjectArray {
    let grants = live_settings::package()
        .and_then(|pkg| live_settings::with(|s| s.permissions.documents(pkg).to_vec()))
        .unwrap_or_default();
    let mut values = Vec::with_capacity(grants.len() * 4);
    for g in grants {
        values.push(g.path.display().to_string());
        values.push(reachable_at(&g.path).map_or(String::new(), |p| p.display().to_string()));
        values.push(format!(
            "{} {}",
            if g.tree { "tree" } else { "file" },
            if g.write { "write" } else { "read" }
        ));
        values.push(g.time_ms.to_string());
    }
    string_array(&mut env, &values)
}

/// `nativePersist(path, tree, write)`: keeps a grant the app holds for later launches.
extern "system" fn persist(
    mut env: JNIEnv,
    _: JClass,
    path: JString,
    tree: jboolean,
    write: jboolean,
) -> jboolean {
    let path = string(&mut env, &path);
    let (tree, write) = (tree != 0, write != 0);
    let Some(package) = live_settings::package() else {
        return 0;
    };
    let time_ms = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map_or(0, |d| d.as_millis() as u64);
    let request = [
        "persist-document",
        &path,
        if tree { "tree" } else { "file" },
        if write { "write" } else { "read" },
    ];
    let grant = DocumentGrant {
        path: PathBuf::from(&path),
        tree,
        write,
        time_ms,
    };
    match live_settings::edit_permissions(&request, |p| p.persist_document(package, grant)) {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: keeping {path}: {e}");
            0
        }
    }
}

/// `nativeRelease(path)`: forgets a kept grant (from the next launch on).
extern "system" fn release(mut env: JNIEnv, _: JClass, path: JString) -> jboolean {
    let path = string(&mut env, &path);
    let Some(package) = live_settings::package() else {
        return 0;
    };
    let result = live_settings::edit_permissions(&["release-document", &path], |p| {
        p.release_document(package, Path::new(&path));
    });
    match result {
        Ok(()) => 1,
        Err(e) => {
            eprintln!("W/droiduin: releasing {path}: {e}");
            0
        }
    }
}
