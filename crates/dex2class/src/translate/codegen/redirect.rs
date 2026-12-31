//! Call-site redirects: calls the host cannot run as written go to static stand-ins in the
//! framework's `droiduin.runtime` package instead, with the same name.
//!
//! - **Native library loads** (`System.loadLibrary`/`load`, `Runtime.loadLibrary`/`load`)
//!   call `NativeLoader`, which loads Android (bionic) libraries with the runtime's own ELF
//!   loader; HotSpot's would `dlopen` them.
//! - **Process starts** (`ProcessBuilder.start`, every `Runtime.exec`) call
//!   `ProcessLauncher`, which runs a bionic executable from the app's native library
//!   directory through `droiduin exec-native`, and anything else unchanged.
//! - **Hidden-API bypass libraries** call `HiddenApiBypass`, which reports success and
//!   reflects with the plain JDK: there are no hidden-API restrictions to lift, and the
//!   libraries' own code writes ART object offsets through `sun.misc.Unsafe`, which on
//!   HotSpot corrupts memory. Their classes also lose `<clinit>` ([`is_bypass_class`]), where
//!   they look `Unsafe` up, and LSPosed's get stand-in bodies (`super::bypass`), so calling
//!   the class directly runs nothing of theirs.
//! - **HTTP streaming modes** (`HttpURLConnection.setChunkedStreamingMode`/
//!   `setFixedLengthStreamingMode`) and `URLConnection.setDoOutput` call `UrlConnections`,
//!   which applies a streaming mode only once output is on: Android ignores one set on a
//!   request without a body, where the JDK fails the request.
//! - **`ClassLoader.parent`** (`Class.getDeclaredField`, `ClassLoader.getParent`) calls
//!   `ClassLoaders`: HotSpot hides `ClassLoader`'s fields from reflection, and apps rewrite
//!   Android's private `parent` to splice a loader of their own into the chain (Meta's
//!   dextricks). The stand-ins give `dalvik.system.BaseDexClassLoader`'s own `parent`
//!   field, which that loader delegates to, and read it.
//! - **`Class.getPackage`** calls `ClassLoaders`: a class in the unnamed package has no
//!   package on Android, where HotSpot gives one named `""`. R8 moves classes there, and
//!   OkHttp's Android logging then takes `""` for its package's logger name, which is the root
//!   `java.util.logging` logger: its handler gets every logger's records, JDK-internal debug
//!   lines included.
//! - **`ThreadPoolExecutor.setCorePoolSize`** calls `ThreadPools`: Android's libcore accepts a
//!   core size above the maximum (Picasso sets the core size first), where the JDK throws.
//!   A call matches on its owner's superclass chain ([`inherited`]): R8 and javac name the
//!   receiver's static type, often an app subclass such as Picasso's executor.
//! - **`Security.insertProviderAt`** calls `SecurityProviders`, which first initializes the
//!   JDK's TLS named groups: their initializer asks the most preferred provider for every
//!   curve's parameters, and Conscrypt (Google Play services' provider installer puts it
//!   first) throws an unchecked exception for binary curves the JDK does not expect, which
//!   leaves every later JDK TLS connection of the process failing.
//! - **Direct byte buffers** (`ByteBuffer.allocateDirect`, and `isDirect()` on every
//!   `java.nio` buffer class) call `DirectBuffers`: Android's direct buffers are also
//!   array-backed (Google Maps copies Cronet's responses out with `array()`), so the
//!   stand-in makes a heap buffer over a pinned array that native code finds as direct, and
//!   reports those buffers and the ones derived from them as direct.
//! - **`Path.toFile`** calls `File` (below), which gives the empty path as one of its files:
//!   Android's empty file, not the JDK's current directory.
//!
//! Some JDK classes are also swapped where an app creates one ([`new_class`]): `new` and the
//! constructor call name a subclass of it in `droiduin.runtime` with libcore's behavior.
//! Every other use of the type keeps the JDK's class, so instances the JDK creates
//! (`DateFormat.getDateInstance`) still cast to it.
//!
//! - **`java.text.SimpleDateFormat`** takes Android libcore's extra pattern letters (`c`,
//!   `b`, `B`, and 5-letter narrow names), where the JDK's constructor throws.
//! - **`java.util.zip.ZipInputStream`** and **`ZipFile`** check entry names with
//!   `dalvik.system.ZipPathValidator`'s callback, as libcore's `getNextEntry` and
//!   constructors do.
//! - **`java.util.ArrayList`**'s iterators capture the list's size when created, as libcore's
//!   do: adding while visiting the last element ends the loop instead of throwing
//!   `ConcurrentModificationException` (TikTok relies on it). App classes that extend
//!   `java.util.ArrayList`, lists the JDK or framework creates, and `ArrayList::new` method
//!   handles (only in `invoke-custom`, which d8 emits only without desugaring) keep the JDK's.
//! - **`java.io.File`** with an empty path does not exist, as on Android: since JDK 24 the
//!   JDK runs its file system calls against the current directory instead (`/` for apps), so
//!   a recursive delete of `new File("")` would walk the whole file system. `new File("", c)`
//!   is `c` alone, as libcore's. Subclasses and files the JDK or framework creates keep the
//!   JDK's class, as for `ArrayList`.
//!
//! An app must not see those subclasses: on Android the object's class is the JDK-named one,
//! and apps compare and cast with it (Facebook casts a list the JDK made with the class of a
//! list of its own). Its class literals, `instance-of`, `check-cast` and reflection name the
//! JDK's class already, so the only way to a subclass's `Class` is `getClass()` on an
//! instance: **`Object.getClass`** calls `StandIns` ([`get_class`]), which gives the class a
//! stand-in extends.
//!
//! The `Runtime`, connection, `Class`, `ClassLoader` and `Path` methods get the receiver as
//! first argument. A bypass call matches on its parameter types; its result may be unused,
//! which R8 marks by making the library method `void`, and the stand-in's result is then
//! popped.
//!
//! One kind of call is prepared for rather than replaced ([`before`]):
//! **`Method.invoke`** and **`Field.get`/`set`** first pass the member to
//! `ReflectiveAccess`. ART lets any caller use a public member; HotSpot also requires its
//! class to be public and exported (Deezer invokes the package-private
//! `ApplicationPackageManager`'s public methods). The reflective call stays in the app's
//! class, so its access to non-public members is checked as before.
//! `Constructor.newInstance` checks the class on ART too, and is left alone.

use crate::dex::InvokeKind;

/// A static call replacing an invoke: `owner.name` (the invoke's own name) with `desc`.
#[derive(Debug, PartialEq, Eq)]
pub(super) struct Redirect {
    pub owner: &'static str,
    pub desc: &'static str,
}

impl Redirect {
    /// The stand-in's return type descriptor.
    pub fn return_desc(&self) -> &'static str {
        self.desc.rsplit_once(')').map_or("V", |(_, r)| r)
    }
}

/// The redirect for an invoke of `owner.name` with descriptor `desc`, if it has one.
pub(super) fn call(kind: InvokeKind, owner: &str, name: &str, desc: &str) -> Option<Redirect> {
    match kind {
        InvokeKind::Static => match owner {
            "java/security/Security" => table(SECURITY_PROVIDERS, INSERT_PROVIDER, name, desc),
            "java/nio/ByteBuffer" => table(DIRECT_BUFFERS, ALLOCATE_DIRECT, name, desc),
            _ => native_load(owner, name, desc, false).or_else(|| bypass(owner, name, desc)),
        },
        InvokeKind::Interface if owner == "java/nio/file/Path" => {
            table(FILE, PATH_TO_FILE, name, desc)
        }
        InvokeKind::Virtual => match owner {
            "java/lang/Runtime" => native_load(owner, name, desc, true)
                .or_else(|| table(PROCESS_LAUNCHER, RUNTIME_EXEC, name, desc)),
            "java/lang/ProcessBuilder" => table(PROCESS_LAUNCHER, PROCESS_BUILDER, name, desc),
            "java/net/HttpURLConnection" | "javax/net/ssl/HttpsURLConnection" => {
                table(URL_CONNECTIONS, HTTP_URL_CONNECTION, name, desc)
            }
            "java/net/URLConnection" => table(URL_CONNECTIONS, SET_DO_OUTPUT, name, desc),
            "java/lang/Class" => table(CLASS_LOADERS, CLASS_METHODS, name, desc),
            "java/lang/ClassLoader" => table(CLASS_LOADERS, GET_PARENT, name, desc),
            "java/nio/Buffer"
            | "java/nio/ByteBuffer"
            | "java/nio/MappedByteBuffer"
            | "java/nio/CharBuffer"
            | "java/nio/ShortBuffer"
            | "java/nio/IntBuffer"
            | "java/nio/LongBuffer"
            | "java/nio/FloatBuffer"
            | "java/nio/DoubleBuffer" => table(DIRECT_BUFFERS, IS_DIRECT, name, desc),
            _ if owner.starts_with("dalvik/system/") && owner.ends_with("ClassLoader") => {
                table(CLASS_LOADERS, GET_PARENT, name, desc)
            }
            _ => None,
        },
        _ => None,
    }
}

/// A static call on an invoke's receiver, made before the invoke: `REFLECTIVE_ACCESS.name`
/// with [`BEFORE_DESC`].
pub(super) fn before(
    kind: InvokeKind,
    owner: &str,
    name: &str,
    desc: &str,
) -> Option<(&'static str, &'static str)> {
    if kind != InvokeKind::Virtual {
        return None;
    }
    let method = match owner {
        "java/lang/reflect/Method" if name == "invoke" && desc == METHOD_INVOKE => "open",
        "java/lang/reflect/Field" if FIELD_GETS.contains(&(name, desc)) => "open",
        "java/lang/reflect/Field" if FIELD_SETS.contains(&(name, desc)) => "openForWrite",
        _ => return None,
    };
    Some((REFLECTIVE_ACCESS, method))
}

/// The descriptor of every [`before`] method.
pub(super) const BEFORE_DESC: &str = "(Ljava/lang/Object;)V";

const METHOD_INVOKE: &str = "(Ljava/lang/Object;[Ljava/lang/Object;)Ljava/lang/Object;";

const FIELD_GETS: [(&str, &str); 9] = [
    ("get", "(Ljava/lang/Object;)Ljava/lang/Object;"),
    ("getBoolean", "(Ljava/lang/Object;)Z"),
    ("getByte", "(Ljava/lang/Object;)B"),
    ("getChar", "(Ljava/lang/Object;)C"),
    ("getShort", "(Ljava/lang/Object;)S"),
    ("getInt", "(Ljava/lang/Object;)I"),
    ("getLong", "(Ljava/lang/Object;)J"),
    ("getFloat", "(Ljava/lang/Object;)F"),
    ("getDouble", "(Ljava/lang/Object;)D"),
];

const FIELD_SETS: [(&str, &str); 9] = [
    ("set", "(Ljava/lang/Object;Ljava/lang/Object;)V"),
    ("setBoolean", "(Ljava/lang/Object;Z)V"),
    ("setByte", "(Ljava/lang/Object;B)V"),
    ("setChar", "(Ljava/lang/Object;C)V"),
    ("setShort", "(Ljava/lang/Object;S)V"),
    ("setInt", "(Ljava/lang/Object;I)V"),
    ("setLong", "(Ljava/lang/Object;J)V"),
    ("setFloat", "(Ljava/lang/Object;F)V"),
    ("setDouble", "(Ljava/lang/Object;D)V"),
];

/// The class a `new-instance` of the class named `internal_name`, and the constructor call
/// that initializes it, name instead (see the module docs). Each is a subclass of the class
/// it replaces and implements `StandIns.StandIn`, by which [`get_class`]'s stand-in knows it.
pub(super) fn new_class(internal_name: &str) -> Option<&'static str> {
    match internal_name {
        "java/text/SimpleDateFormat" => Some("droiduin/runtime/SimpleDateFormat"),
        "java/util/zip/ZipInputStream" => Some("droiduin/runtime/ZipInputStream"),
        "java/util/zip/ZipFile" => Some("droiduin/runtime/ZipFile"),
        "java/util/ArrayList" => Some("droiduin/runtime/ArrayList"),
        "java/io/File" => Some(FILE),
        _ => None,
    }
}

/// The redirect for an invoke of `Object.getClass()`, whatever class the call names: the
/// stand-in gives the JDK's class for an instance of a [`new_class`] subclass. The caller
/// leaves out the calls that cannot show one.
pub(super) fn get_class(kind: InvokeKind, name: &str, desc: &str) -> Option<Redirect> {
    (matches!(kind, InvokeKind::Virtual | InvokeKind::Interface)
        && name == "getClass"
        && desc == "()Ljava/lang/Class;")
        .then_some(Redirect {
            owner: STAND_INS,
            desc: "(Ljava/lang/Object;)Ljava/lang/Class;",
        })
}

/// The redirect for an invoke of an inherited method `name` with descriptor `desc`, and the
/// class the invoke's owner must be or extend for it to apply (the caller walks the
/// hierarchy).
pub(super) fn inherited(
    kind: InvokeKind,
    name: &str,
    desc: &str,
) -> Option<(&'static str, Redirect)> {
    match (kind, name, desc) {
        (InvokeKind::Virtual, "setCorePoolSize", "(I)V") => Some((
            "java/util/concurrent/ThreadPoolExecutor",
            Redirect {
                owner: THREAD_POOLS,
                desc: "(Ljava/util/concurrent/ThreadPoolExecutor;I)V",
            },
        )),
        _ => None,
    }
}

/// Whether the class named `internal_name` is a known hidden-API bypass library class, whose
/// `<clinit>` is dropped.
pub(crate) fn is_bypass_class(internal_name: &str) -> bool {
    BYPASS_CLASSES
        .iter()
        .any(|(class, _)| *class == internal_name)
}

/// Whether the class named `internal_name` is one of LSPosed's HiddenApiBypass classes, whose
/// methods all get stand-in bodies (see `bypass`): R8 can reshape their signatures past the
/// call-site redirects while keeping the name.
pub(crate) fn is_lsposed_class(internal_name: &str) -> bool {
    LSPOSED_CLASSES.contains(&internal_name)
}

/// LSPosed's HiddenApiBypass and the same library's fallback for older releases
/// (Property-based reflection).
const LSPOSED_CLASSES: [&str; 2] = [
    "org/lsposed/hiddenapibypass/HiddenApiBypass",
    "org/lsposed/hiddenapibypass/LSPass",
];

/// The class that loads native libraries for apps.
const NATIVE_LOADER: &str = "droiduin/runtime/NativeLoader";
/// The class that starts processes for apps.
const PROCESS_LAUNCHER: &str = "droiduin/runtime/ProcessLauncher";
/// The class that applies HTTP streaming modes as Android does.
const URL_CONNECTIONS: &str = "droiduin/runtime/UrlConnections";
/// The class that stands in for reflection on `ClassLoader.parent`.
const CLASS_LOADERS: &str = "droiduin/runtime/ClassLoaders";
/// The class that sets thread pool sizes as Android does.
const THREAD_POOLS: &str = "droiduin/runtime/ThreadPools";
/// The class that inserts security providers after the JDK's TLS setup reads them.
const SECURITY_PROVIDERS: &str = "droiduin/runtime/SecurityProviders";
/// The stand-in for hidden-API bypass libraries.
const BYPASS: &str = "droiduin/runtime/HiddenApiBypass";
/// The class that makes direct buffers array-backed as Android's are.
const DIRECT_BUFFERS: &str = "droiduin/runtime/DirectBuffers";
/// `java.io.File` with Android's empty path.
const FILE: &str = "droiduin/runtime/File";
/// The class that opens public members to reflection as ART does.
const REFLECTIVE_ACCESS: &str = "droiduin/runtime/ReflectiveAccess";
/// The class that reports a [`new_class`] subclass's instances as the JDK class's.
const STAND_INS: &str = "droiduin/runtime/StandIns";

/// `System.loadLibrary`/`load` (static) or `Runtime.loadLibrary`/`load` (`runtime`).
fn native_load(owner: &str, name: &str, desc: &str, runtime: bool) -> Option<Redirect> {
    if !matches!(name, "loadLibrary" | "load") || desc != "(Ljava/lang/String;)V" {
        return None;
    }
    let desc = match (runtime, owner) {
        (false, "java/lang/System") => "(Ljava/lang/String;)V",
        (true, "java/lang/Runtime") => "(Ljava/lang/Runtime;Ljava/lang/String;)V",
        _ => return None,
    };
    Some(Redirect {
        owner: NATIVE_LOADER,
        desc,
    })
}

/// `(name, call-site descriptor, stand-in descriptor)` of redirected methods.
type Table = &'static [(&'static str, &'static str, &'static str)];

const PROCESS_BUILDER: Table = &[(
    "start",
    "()Ljava/lang/Process;",
    "(Ljava/lang/ProcessBuilder;)Ljava/lang/Process;",
)];

const CLASS_METHODS: Table = &[
    (
        "getDeclaredField",
        "(Ljava/lang/String;)Ljava/lang/reflect/Field;",
        "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;",
    ),
    (
        "getPackage",
        "()Ljava/lang/Package;",
        "(Ljava/lang/Class;)Ljava/lang/Package;",
    ),
];

const GET_PARENT: Table = &[(
    "getParent",
    "()Ljava/lang/ClassLoader;",
    "(Ljava/lang/ClassLoader;)Ljava/lang/ClassLoader;",
)];

const INSERT_PROVIDER: Table = &[(
    "insertProviderAt",
    "(Ljava/security/Provider;I)I",
    "(Ljava/security/Provider;I)I",
)];

const ALLOCATE_DIRECT: Table = &[(
    "allocateDirect",
    "(I)Ljava/nio/ByteBuffer;",
    "(I)Ljava/nio/ByteBuffer;",
)];

const PATH_TO_FILE: Table = &[(
    "toFile",
    "()Ljava/io/File;",
    "(Ljava/nio/file/Path;)Ljava/io/File;",
)];

const IS_DIRECT: Table = &[("isDirect", "()Z", "(Ljava/nio/Buffer;)Z")];

const SET_DO_OUTPUT: Table = &[("setDoOutput", "(Z)V", "(Ljava/net/URLConnection;Z)V")];

const HTTP_URL_CONNECTION: Table = &[
    ("setDoOutput", "(Z)V", "(Ljava/net/URLConnection;Z)V"),
    (
        "setChunkedStreamingMode",
        "(I)V",
        "(Ljava/net/HttpURLConnection;I)V",
    ),
    (
        "setFixedLengthStreamingMode",
        "(I)V",
        "(Ljava/net/HttpURLConnection;I)V",
    ),
    (
        "setFixedLengthStreamingMode",
        "(J)V",
        "(Ljava/net/HttpURLConnection;J)V",
    ),
];

const RUNTIME_EXEC: Table = &[
    (
        "exec",
        "(Ljava/lang/String;)Ljava/lang/Process;",
        "(Ljava/lang/Runtime;Ljava/lang/String;)Ljava/lang/Process;",
    ),
    (
        "exec",
        "(Ljava/lang/String;[Ljava/lang/String;)Ljava/lang/Process;",
        "(Ljava/lang/Runtime;Ljava/lang/String;[Ljava/lang/String;)Ljava/lang/Process;",
    ),
    (
        "exec",
        "(Ljava/lang/String;[Ljava/lang/String;Ljava/io/File;)Ljava/lang/Process;",
        "(Ljava/lang/Runtime;Ljava/lang/String;[Ljava/lang/String;Ljava/io/File;)Ljava/lang/Process;",
    ),
    (
        "exec",
        "([Ljava/lang/String;)Ljava/lang/Process;",
        "(Ljava/lang/Runtime;[Ljava/lang/String;)Ljava/lang/Process;",
    ),
    (
        "exec",
        "([Ljava/lang/String;[Ljava/lang/String;)Ljava/lang/Process;",
        "(Ljava/lang/Runtime;[Ljava/lang/String;[Ljava/lang/String;)Ljava/lang/Process;",
    ),
    (
        "exec",
        "([Ljava/lang/String;[Ljava/lang/String;Ljava/io/File;)Ljava/lang/Process;",
        "(Ljava/lang/Runtime;[Ljava/lang/String;[Ljava/lang/String;Ljava/io/File;)Ljava/lang/Process;",
    ),
];

fn table(owner: &'static str, t: Table, name: &str, desc: &str) -> Option<Redirect> {
    t.iter()
        .find(|(n, d, _)| *n == name && *d == desc)
        .map(|&(_, _, desc)| Redirect { owner, desc })
}

/// Known hidden-API bypass library classes and their public API, as `(name, library
/// descriptor, stand-in descriptor)`.
const BYPASS_CLASSES: &[(&str, Table)] = &[
    (LSPOSED_CLASSES[0], LSPOSED),
    (LSPOSED_CLASSES[1], LSPOSED),
    ("me/weishu/reflection/Reflection", FREE_REFLECTION),
    (
        "org/chickenhook/restrictionbypass/RestrictionBypass",
        RESTRICTION_BYPASS,
    ),
];

/// org.lsposed.hiddenapibypass (LSPosed's AndroidHiddenApiBypass).
const LSPOSED: Table = &[
    (
        "invoke",
        "(Ljava/lang/Class;Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;",
        "(Ljava/lang/Class;Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;",
    ),
    (
        "newInstance",
        "(Ljava/lang/Class;[Ljava/lang/Object;)Ljava/lang/Object;",
        "(Ljava/lang/Class;[Ljava/lang/Object;)Ljava/lang/Object;",
    ),
    (
        "getDeclaredMethods",
        "(Ljava/lang/Class;)Ljava/util/List;",
        "(Ljava/lang/Class;)Ljava/util/List;",
    ),
    (
        "getDeclaredMethod",
        "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
        "(Ljava/lang/Class;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
    ),
    (
        "getDeclaredConstructor",
        "(Ljava/lang/Class;[Ljava/lang/Class;)Ljava/lang/reflect/Constructor;",
        "(Ljava/lang/Class;[Ljava/lang/Class;)Ljava/lang/reflect/Constructor;",
    ),
    (
        "getInstanceFields",
        "(Ljava/lang/Class;)Ljava/util/List;",
        "(Ljava/lang/Class;)Ljava/util/List;",
    ),
    (
        "getStaticFields",
        "(Ljava/lang/Class;)Ljava/util/List;",
        "(Ljava/lang/Class;)Ljava/util/List;",
    ),
    (
        "setHiddenApiExemptions",
        "([Ljava/lang/String;)Z",
        "([Ljava/lang/String;)Z",
    ),
    (
        "addHiddenApiExemptions",
        "([Ljava/lang/String;)Z",
        "([Ljava/lang/String;)Z",
    ),
    ("clearHiddenApiExemptions", "()Z", "()Z"),
];

/// me.weishu.reflection (FreeReflection).
const FREE_REFLECTION: Table = &[
    (
        "unseal",
        "(Landroid/content/Context;)I",
        "(Ljava/lang/Object;)I",
    ),
    ("exempt", "(Ljava/lang/String;)Z", "(Ljava/lang/String;)Z"),
    ("exempt", "([Ljava/lang/String;)Z", "([Ljava/lang/String;)Z"),
    ("exemptAll", "()Z", "()Z"),
];

/// org.chickenhook.restrictionbypass (ChickenHook's RestrictionBypass).
const RESTRICTION_BYPASS: Table = &[
    (
        "getDeclaredMethod",
        "(Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
        "(Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
    ),
    (
        "getMethod",
        "(Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
        "(Ljava/lang/Object;Ljava/lang/String;[Ljava/lang/Class;)Ljava/lang/reflect/Method;",
    ),
    (
        "getDeclaredField",
        "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;",
        "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;",
    ),
];

/// A static call of a bypass library method: same parameters, and the same return type or
/// `void`.
fn bypass(owner: &str, name: &str, desc: &str) -> Option<Redirect> {
    let (_, api) = BYPASS_CLASSES.iter().find(|(class, _)| *class == owner)?;
    bypass_api(api, name, desc)
}

/// The stand-in for LSPosed's HiddenApiBypass method `name` with descriptor `desc`, matched
/// as [`bypass`] does.
pub(super) fn lsposed(name: &str, desc: &str) -> Option<Redirect> {
    bypass_api(LSPOSED, name, desc)
}

fn bypass_api(api: Table, name: &str, desc: &str) -> Option<Redirect> {
    let (params, ret) = desc.rsplit_once(')')?;
    api.iter()
        .find(|(n, d, _)| {
            *n == name
                && d.rsplit_once(')')
                    .is_some_and(|(p, r)| p == params && (r == ret || ret == "V"))
        })
        .map(|&(_, _, desc)| Redirect {
            owner: BYPASS,
            desc,
        })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn to(owner: &'static str, desc: &'static str) -> Option<Redirect> {
        Some(Redirect { owner, desc })
    }

    #[test]
    fn native_loads_keep_their_shape() {
        let s = InvokeKind::Static;
        let v = InvokeKind::Virtual;
        let d = "(Ljava/lang/String;)V";
        assert_eq!(
            call(s, "java/lang/System", "loadLibrary", d),
            to(NATIVE_LOADER, d)
        );
        assert_eq!(
            call(v, "java/lang/Runtime", "load", d),
            to(NATIVE_LOADER, "(Ljava/lang/Runtime;Ljava/lang/String;)V")
        );
        assert_eq!(call(v, "java/lang/System", "load", d), None);
        assert_eq!(call(s, "Foo", "load", d), None);
    }

    #[test]
    fn http_streaming_modes_take_the_receiver_first() {
        let v = InvokeKind::Virtual;
        let https = "javax/net/ssl/HttpsURLConnection";
        assert_eq!(
            call(v, https, "setChunkedStreamingMode", "(I)V"),
            to(URL_CONNECTIONS, "(Ljava/net/HttpURLConnection;I)V")
        );
        assert_eq!(
            call(v, "java/net/URLConnection", "setDoOutput", "(Z)V"),
            to(URL_CONNECTIONS, "(Ljava/net/URLConnection;Z)V")
        );
        assert_eq!(
            call(
                v,
                "java/net/URLConnection",
                "setChunkedStreamingMode",
                "(I)V"
            ),
            None
        );
        assert_eq!(call(InvokeKind::Super, https, "setDoOutput", "(Z)V"), None);
    }

    #[test]
    fn class_loader_parent_reflection_takes_the_receiver_first() {
        let v = InvokeKind::Virtual;
        let field = "(Ljava/lang/String;)Ljava/lang/reflect/Field;";
        assert_eq!(
            call(v, "java/lang/Class", "getDeclaredField", field),
            to(
                CLASS_LOADERS,
                "(Ljava/lang/Class;Ljava/lang/String;)Ljava/lang/reflect/Field;"
            )
        );
        assert_eq!(call(v, "java/lang/Class", "getField", field), None);
        assert_eq!(
            call(v, "java/lang/Class", "getPackage", "()Ljava/lang/Package;"),
            to(CLASS_LOADERS, "(Ljava/lang/Class;)Ljava/lang/Package;")
        );
        let parent = "()Ljava/lang/ClassLoader;";
        let stand_in = to(
            CLASS_LOADERS,
            "(Ljava/lang/ClassLoader;)Ljava/lang/ClassLoader;",
        );
        assert_eq!(
            call(v, "java/lang/ClassLoader", "getParent", parent),
            stand_in
        );
        assert_eq!(
            call(v, "dalvik/system/PathClassLoader", "getParent", parent),
            stand_in
        );
        // A call naming an app class as owner is not matched (no hierarchy here).
        assert_eq!(call(v, "com/example/Loader", "getParent", parent), None);
    }

    #[test]
    fn reflective_calls_open_their_member_first() {
        let v = InvokeKind::Virtual;
        let method = "java/lang/reflect/Method";
        let field = "java/lang/reflect/Field";
        let open = Some((REFLECTIVE_ACCESS, "open"));
        assert_eq!(before(v, method, "invoke", METHOD_INVOKE), open);
        assert_eq!(before(v, field, "getInt", "(Ljava/lang/Object;)I"), open);
        assert_eq!(
            before(v, field, "setLong", "(Ljava/lang/Object;J)V"),
            Some((REFLECTIVE_ACCESS, "openForWrite"))
        );
        // Other shapes, constructors and app classes of the same method names stay.
        assert_eq!(before(v, field, "getType", "()Ljava/lang/Class;"), None);
        assert_eq!(
            before(v, "com/example/Method", "invoke", METHOD_INVOKE),
            None
        );
        assert_eq!(
            before(
                v,
                "java/lang/reflect/Constructor",
                "newInstance",
                "([Ljava/lang/Object;)Ljava/lang/Object;"
            ),
            None
        );
        assert_eq!(
            before(InvokeKind::Static, method, "invoke", METHOD_INVOKE),
            None
        );
    }

    #[test]
    fn direct_buffers_go_through_the_stand_in() {
        let bb = "java/nio/ByteBuffer";
        let alloc = "(I)Ljava/nio/ByteBuffer;";
        assert_eq!(
            call(InvokeKind::Static, bb, "allocateDirect", alloc),
            to(DIRECT_BUFFERS, alloc)
        );
        assert_eq!(call(InvokeKind::Static, bb, "allocate", alloc), None);
        let is_direct = to(DIRECT_BUFFERS, "(Ljava/nio/Buffer;)Z");
        for owner in ["java/nio/Buffer", bb, "java/nio/FloatBuffer"] {
            assert_eq!(
                call(InvokeKind::Virtual, owner, "isDirect", "()Z"),
                is_direct
            );
        }
        assert_eq!(call(InvokeKind::Virtual, bb, "isReadOnly", "()Z"), None);
        assert_eq!(
            call(InvokeKind::Virtual, "com/example/Buf", "isDirect", "()Z"),
            None
        );
    }

    #[test]
    fn get_class_goes_through_the_stand_in_for_any_owner() {
        let d = "()Ljava/lang/Class;";
        let stand_in = to(STAND_INS, "(Ljava/lang/Object;)Ljava/lang/Class;");
        let v = InvokeKind::Virtual;
        assert_eq!(get_class(v, "getClass", d), stand_in);
        assert_eq!(get_class(InvokeKind::Interface, "getClass", d), stand_in);
        // `super.getClass()` is on `this`, an app class; a static `getClass` is the app's own.
        assert_eq!(get_class(InvokeKind::Super, "getClass", d), None);
        assert_eq!(get_class(InvokeKind::Static, "getClass", d), None);
        assert_eq!(get_class(v, "getClass", "(I)Ljava/lang/Class;"), None);
        assert_eq!(get_class(v, "getSuperclass", d), None);
    }

    #[test]
    fn provider_inserts_go_through_the_stand_in() {
        let s = InvokeKind::Static;
        let d = "(Ljava/security/Provider;I)I";
        let sec = "java/security/Security";
        assert_eq!(
            call(s, sec, "insertProviderAt", d),
            to(SECURITY_PROVIDERS, d)
        );
        assert_eq!(
            call(s, sec, "addProvider", "(Ljava/security/Provider;)I"),
            None
        );
    }

    #[test]
    fn core_pool_size_needs_a_thread_pool_owner() {
        let (base, r) = inherited(InvokeKind::Virtual, "setCorePoolSize", "(I)V").unwrap();
        assert_eq!(base, "java/util/concurrent/ThreadPoolExecutor");
        assert_eq!(
            r,
            Redirect {
                owner: THREAD_POOLS,
                desc: "(Ljava/util/concurrent/ThreadPoolExecutor;I)V"
            }
        );
        assert_eq!(r.return_desc(), "V");
        // `super.setCorePoolSize` (an override's) and other shapes stay.
        assert!(inherited(InvokeKind::Super, "setCorePoolSize", "(I)V").is_none());
        assert!(inherited(InvokeKind::Virtual, "setCorePoolSize", "(J)V").is_none());
        assert!(inherited(InvokeKind::Virtual, "setMaximumPoolSize", "(I)V").is_none());
    }

    #[test]
    fn process_starts_take_the_receiver_first() {
        let v = InvokeKind::Virtual;
        assert_eq!(
            call(
                v,
                "java/lang/ProcessBuilder",
                "start",
                "()Ljava/lang/Process;"
            ),
            to(
                PROCESS_LAUNCHER,
                "(Ljava/lang/ProcessBuilder;)Ljava/lang/Process;"
            )
        );
        let exec = call(
            v,
            "java/lang/Runtime",
            "exec",
            "([Ljava/lang/String;)Ljava/lang/Process;",
        );
        assert_eq!(
            exec,
            to(
                PROCESS_LAUNCHER,
                "(Ljava/lang/Runtime;[Ljava/lang/String;)Ljava/lang/Process;"
            )
        );
        assert_eq!(exec.unwrap().return_desc(), "Ljava/lang/Process;");
        // ProcessBuilder.command() and the like stay.
        assert_eq!(
            call(
                v,
                "java/lang/ProcessBuilder",
                "command",
                "()Ljava/util/List;"
            ),
            None
        );
    }

    #[test]
    fn bypass_calls_match_parameters_and_allow_a_void_result() {
        let s = InvokeKind::Static;
        let lib = "org/lsposed/hiddenapibypass/HiddenApiBypass";
        let r = call(s, lib, "setHiddenApiExemptions", "([Ljava/lang/String;)V").unwrap();
        assert_eq!((r.owner, r.desc), (BYPASS, "([Ljava/lang/String;)Z"));
        assert_eq!(r.return_desc(), "Z");
        assert!(call(s, lib, "setHiddenApiExemptions", "([Ljava/lang/String;)Z").is_some());
        // Another return type or other parameters: not the library's API.
        assert_eq!(
            call(s, lib, "setHiddenApiExemptions", "([Ljava/lang/String;)I"),
            None
        );
        assert_eq!(
            call(s, lib, "setHiddenApiExemptions", "(Ljava/lang/String;)Z"),
            None
        );
        assert_eq!(
            call(InvokeKind::Virtual, lib, "clearHiddenApiExemptions", "()Z"),
            None
        );
        assert_eq!(
            call(
                s,
                "me/weishu/reflection/Reflection",
                "unseal",
                "(Landroid/content/Context;)I"
            ),
            to(BYPASS, "(Ljava/lang/Object;)I")
        );
        assert!(is_bypass_class("org/lsposed/hiddenapibypass/LSPass"));
        assert!(!is_bypass_class("org/lsposed/hiddenapibypass/Helper"));
    }
}
