//! The host JVM through the JNI invocation API: locating `libjvm.so`, creating
//! the VM (once per process), and class facts the translator asks for.

use std::{
    collections::HashMap,
    env,
    ffi::{CString, OsStr, c_void},
    fmt::Write as _,
    fs,
    io::Write as _,
    path::{Path, PathBuf},
    ptr,
    sync::{
        Mutex, OnceLock,
        atomic::{AtomicBool, Ordering::Relaxed},
    },
    time::UNIX_EPOCH,
};

use dex2class::translate::{BYPASS_MARKER, ClassInfo, ClassKind, Supers};
use jni::{
    JNIEnv, JavaVM,
    objects::{GlobalRef, JObject, JObjectArray, JString},
    sys::{self, JNI_OK, JNI_VERSION_1_6, JavaVMInitArgs, JavaVMOption, jint},
};

use crate::Result;

type CreateJavaVm =
    unsafe extern "system" fn(*mut *mut sys::JavaVM, *mut *mut c_void, *mut c_void) -> jint;

/// The oldest JDK droiduin runs on: the AOT cache (`crate::cds`) needs JDK 25.
pub(crate) const MIN_JDK: u32 = 25;

/// The host JVM: `lib/server/libjvm.so` of the [`find_java_home`] runtime.
pub fn find_libjvm() -> Result<PathBuf> {
    let lib = find_java_home()?.join("lib/server/libjvm.so");
    if !lib.is_file() {
        return Err(format!("{} not found", lib.display()).into());
    }
    Ok(lib)
}

/// Overrides the Java runtime, a package's bundled one included (for developers).
pub(crate) const JAVA_HOME_ENV: &str = "DROIDUIN_JAVA_HOME";

/// Where the Java runtime comes from ([`java_home`]).
#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub(crate) enum JavaSource {
    /// `$DROIDUIN_JAVA_HOME`.
    Override,
    /// The system installation's own `jre/`, jlink'd from the JDK it was tested with.
    Bundled,
    /// `$JAVA_HOME`.
    JavaHome,
    /// The JDK that `java` on `PATH` belongs to.
    Path,
}

impl JavaSource {
    pub(crate) fn describe(self) -> &'static str {
        match self {
            JavaSource::Override => JAVA_HOME_ENV,
            JavaSource::Bundled => "bundled",
            JavaSource::JavaHome => "JAVA_HOME",
            JavaSource::Path => "java on PATH",
        }
    }
}

/// The Java runtime droiduin runs apps on: see [`java_home`].
pub(crate) fn find_java_home() -> Result<PathBuf> {
    java_home().map(|(home, _)| home)
}

/// The Java runtime and where it comes from: `$DROIDUIN_JAVA_HOME`, else the bundled
/// runtime of the system installation this binary belongs to (`prefix::system_install`),
/// else `$JAVA_HOME`, else the JDK that `java` on `PATH` belongs to.
pub(crate) fn java_home() -> Result<(PathBuf, JavaSource)> {
    let var = |name| {
        env::var_os(name)
            .filter(|v| !v.is_empty())
            .map(PathBuf::from)
    };
    if let Some(home) = var(JAVA_HOME_ENV) {
        return Ok((home, JavaSource::Override));
    }
    if let Some(jre) = prefix::system_install().map(|root| root.join("jre"))
        && jre.join("lib/server/libjvm.so").is_file()
    {
        return Ok((jre, JavaSource::Bundled));
    }
    if let Some(home) = var("JAVA_HOME") {
        return Ok((home, JavaSource::JavaHome));
    }
    let java = env::split_paths(&env::var_os("PATH").unwrap_or_default())
        .map(|dir| dir.join("java"))
        .find(|p| p.is_file())
        .ok_or("no JDK found: set JAVA_HOME or put java on PATH")?;
    // <home>/bin/java, possibly behind symlinks (e.g. /usr/bin/java).
    let home = java
        .canonicalize()?
        .ancestors()
        .nth(2)
        .ok_or("unexpected java path")?
        .to_owned();
    Ok((home, JavaSource::Path))
}

/// The JDK home of `lib`, `<home>/lib/server/libjvm.so`.
pub(crate) fn home_of(lib: &Path) -> Option<&Path> {
    lib.ancestors().nth(3)
}

/// An error when the JDK at `home` is older than [`MIN_JDK`] by its `release` file (a JDK
/// without one is left to fail on the options it does not know).
pub(crate) fn check_version(home: &Path) -> Result<()> {
    let version = release_version(home);
    let version = version.as_deref();
    let major = version.and_then(|v| v.split(['.', '-', '+']).next()?.parse::<u32>().ok());
    match (version, major) {
        (Some(version), Some(major)) if major < MIN_JDK => Err(format!(
            "droiduin needs JDK {MIN_JDK} or newer, but {} is JDK {version}: set JAVA_HOME \
             to a JDK {MIN_JDK} (or newer) home",
            home.display()
        )
        .into()),
        _ => Ok(()),
    }
}

/// The `JAVA_VERSION` of the JDK at `home` by its `release` file.
pub(crate) fn release_version(home: &Path) -> Option<String> {
    let release = fs::read_to_string(home.join("release")).ok()?;
    release
        .lines()
        .find_map(|l| l.strip_prefix("JAVA_VERSION="))
        .map(|v| v.trim_matches('"').to_owned())
}

/// Loads `lib` and calls its `JNI_CreateJavaVM`. A process can create only one VM. Fails
/// when `lib` belongs to a JDK older than [`MIN_JDK`].
pub fn create_vm(lib: &Path, opts: &[String]) -> Result<JavaVM> {
    if let Some(home) = home_of(lib) {
        check_version(home)?;
    }
    // The VM lives until process exit, so the library must never be unloaded.
    let lib: &'static libloading::Library = Box::leak(Box::new(
        unsafe { libloading::Library::new(lib) }
            .map_err(|e| format!("loading {}: {e}", lib.display()))?,
    ));
    let create: libloading::Symbol<CreateJavaVm> = unsafe { lib.get(b"JNI_CreateJavaVM\0")? };

    // Binding the JDK's own file natives again (`natives::jdk_files`) is intended: no warning
    // for each. The command line's options come after, so a `-Xlog` there still decides.
    let opts = ["-Xlog:jni+resolve=off"]
        .into_iter()
        .chain(opts.iter().map(String::as_str))
        .map(CString::new)
        .collect::<std::result::Result<Vec<_>, _>>()?;
    let mut raw_opts: Vec<JavaVMOption> = opts
        .iter()
        .map(|o| JavaVMOption {
            optionString: o.as_ptr().cast_mut(),
            extraInfo: ptr::null_mut(),
        })
        .collect();
    raw_opts.push(JavaVMOption {
        optionString: c"exit".as_ptr().cast_mut(),
        extraInfo: exit_hook as *mut c_void,
    });
    // Called once a fatal error's report is written, before the VM aborts.
    raw_opts.push(JavaVMOption {
        optionString: c"abort".as_ptr().cast_mut(),
        extraInfo: crate::crash::abort_hook as *mut c_void,
    });
    let mut init = JavaVMInitArgs {
        version: JNI_VERSION_1_6,
        nOptions: raw_opts.len() as jint,
        options: raw_opts.as_mut_ptr(),
        ignoreUnrecognized: sys::JNI_FALSE,
    };

    drop_preinstalled_fault_handlers();
    let (mut vm, mut env) = (ptr::null_mut(), ptr::null_mut());
    let rc = unsafe { create(&mut vm, &mut env, (&raw mut init).cast()) };
    if rc != JNI_OK {
        return Err(format!("JNI_CreateJavaVM failed with code {rc}").into());
    }
    reset_c_locale();
    Ok(unsafe { JavaVM::from_raw(vm)? })
}

/// Puts the C library's locale back to bionic's only one, `C.UTF-8`. Creating the VM ran
/// `setlocale(LC_ALL, "")` (the JDK reads `user.language` and the encodings from it, once), so
/// under a host locale with a decimal comma `strtod("0.5")` in native code gave 0: Skia
/// rejected its own shaders (Chrome's GPU process crashed again and again) and games misread
/// their data. Apps' own `setlocale` calls never reach glibc (`ndk::shim::locale`).
fn reset_c_locale() {
    // SAFETY: valid C strings; at startup, before app code and its threads run.
    unsafe {
        if libc::setlocale(libc::LC_ALL, c"C.UTF-8".as_ptr()).is_null() {
            // A host without that locale keeps its own character set (UTF-8), nothing else.
            for category in [
                libc::LC_NUMERIC,
                libc::LC_TIME,
                libc::LC_COLLATE,
                libc::LC_MONETARY,
                libc::LC_MESSAGES,
            ] {
                libc::setlocale(category, c"C".as_ptr());
            }
        }
    }
}

/// Puts `SIGSEGV` and `SIGBUS` back to their default action before the VM installs its
/// handlers. HotSpot keeps a handler it finds there and, for a fault it does not expect (a
/// crash), calls it before reporting; Rust's runtime installs one for its stack-overflow
/// guard, which resets the signal to the default action and returns for any other fault. The
/// fault then repeated and killed the process with no crash report (no `hs_err` file, no
/// "Problematic frame" in the app's log).
fn drop_preinstalled_fault_handlers() {
    for sig in [libc::SIGSEGV, libc::SIGBUS] {
        // SAFETY: zeroed is a valid sigaction (SIG_DFL, empty mask); sigaction(2) only reads
        // and writes the structs passed.
        unsafe {
            let mut cur: libc::sigaction = std::mem::zeroed();
            if libc::sigaction(sig, ptr::null(), &mut cur) == 0
                && cur.sa_sigaction != libc::SIG_DFL
                && cur.sa_sigaction != libc::SIG_IGN
            {
                let dfl: libc::sigaction = std::mem::zeroed();
                libc::sigaction(sig, &dfl, ptr::null_mut());
            }
        }
    }
}

/// How long the C library's exit handlers may run once the VM has shut down.
const EXIT_LIMIT: std::time::Duration = std::time::Duration::from_secs(5);

/// The app's own Java call that is ending the process (`System.exit`, `Runtime.exit`), noted
/// by its shutdown hook (`droiduin.app.Processes`) for [`exit_hook`], which knows the status:
/// the method, then where it was called and the frames that led there, one a line.
static ENDING_CALL: Mutex<Option<(String, String)>> = Mutex::new(None);

/// Notes the app's own Java call ending the process, `call` (`System.exit`) from `place`
/// (see [`ENDING_CALL`]): [`exit_hook`] logs it with the status.
pub(crate) fn ending_call(call: String, place: String) {
    *ENDING_CALL.lock().unwrap_or_else(|e| e.into_inner()) = Some((call, place));
}

/// Logs the app's own call that ended its process with `status` (`prefix::last_exit::
/// ended_by`), `call` (`exit(127)`) from `place`: where it was called (`libfoo.so+0x1234`, a
/// Java frame), then for Java the frames that led there, one a line (a dozen at most). An
/// error for a non-zero status, which the hub then names as the exit's reason; a note in
/// detailed logs for 0, else nothing. One `write`, so no other thread's line splits it.
pub(crate) fn report_ended_by(status: i32, call: &str, place: &str) {
    let level = match status {
        0 if crate::run::verbose() => "I",
        0 => return,
        _ => "E",
    };
    let mut frames = place.lines();
    // ENDED_BY's own level is E.
    let mut text = format!(
        "{level}{}{call} at {}\n",
        &prefix::last_exit::ENDED_BY[1..],
        frames.next().unwrap_or("?")
    );
    for frame in frames.take(11) {
        text.push_str("\tat ");
        text.push_str(frame);
        text.push('\n');
    }
    let _ = std::io::stderr().lock().write_all(text.as_bytes());
}

/// HotSpot's `exit` hook: the VM calls it to end the process, after its own shutdown (shutdown
/// hooks, which run the app's native `atexit` handlers too). It names the app's own call that
/// ended the process, when it was one ([`ENDING_CALL`]). It runs the C library's exit
/// handlers as `exit` does, but no longer than [`EXIT_LIMIT`]: NVIDIA's NVDEC library
/// (`libnvcuvid`, loaded with NVENC) has an exit handler that deadlocked with its own worker
/// threads and left the process hanging after the app was done.
extern "C" fn exit_hook(code: jint) {
    if let Some((call, place)) = ENDING_CALL.lock().unwrap_or_else(|e| e.into_inner()).take() {
        report_ended_by(code, &format!("{call}({code})"), &place);
    }
    extern "C" fn backstop(code: *mut c_void) -> *mut c_void {
        std::thread::sleep(EXIT_LIMIT);
        let msg = b"W/droiduin: exit handlers did not finish; leaving without them\n";
        // SAFETY: write(2) of a static buffer, then ends the process (exit is already under
        // way, so nothing is left to clean up).
        unsafe {
            libc::write(2, msg.as_ptr().cast(), msg.len());
            libc::_exit(code as usize as i32)
        }
    }
    // SAFETY: starts a detached thread running `backstop`, whose argument is the exit status
    // (not a pointer), then exits as the VM would have.
    unsafe {
        let mut thread = std::mem::zeroed();
        let status = code as u32 as usize as *mut c_void;
        if libc::pthread_create(&mut thread, ptr::null(), backstop, status) == 0 {
            libc::pthread_detach(thread);
        }
        libc::exit(code)
    }
}

/// [`ClassInfo`] answered by a JVM's system class loader: either a VM this process
/// already runs ([`JvmClassInfo::with_vm`], whose class path the answers then include),
/// or one started on the first question not answered from the on-disk cache
/// ([`JvmClassInfo::new`]), so translations whose answers are all cached never start it.
/// [`JvmClassInfo::with_loader`] asks a given class loader instead, with no disk cache.
///
/// The disk cache holds one file per JDK and class path under `$XDG_CACHE_HOME/droiduin/`
/// (default `~/.cache/droiduin/`), named `classinfo3-<path>-<id>`: hashes of the class
/// path's path, and of the JDK's identity ([`jdk_id`]) plus the class path's content.
/// Writing a new file deletes the others of the same class path (stale: an older
/// framework.jar or JDK) and those of the old `classinfo2-` naming.
/// Each line is `M <name>` for a class the loader cannot load, else `C` (class) or `I`
/// (interface), the name, the superclass (`-` for none) and the superinterfaces, separated
/// by spaces. A class's members, fetched on the first [`ClassInfo::member_access`] or
/// [`ClassInfo::declares_bypass`] question about it, are a line `P <name>` followed by
/// flags, name and descriptor of each member it declares that is neither public nor
/// private, and of each bypass constructor (`<init>`), separated by spaces. Call
/// [`JvmClassInfo::save`] to write new answers.
pub struct JvmClassInfo {
    vm: OnceLock<Option<JavaVM>>,
    /// Options of the VM [`JvmClassInfo::new`] starts on demand.
    vm_opts: Vec<String>,
    /// The loader to ask; `None` for the system class loader.
    loader: Option<GlobalRef>,
    /// Whether the loader sees every class translated code may use, so one it cannot load
    /// is [`ClassKind::Missing`]; else such classes are assumed to exist.
    complete: bool,
    cache: Mutex<HashMap<String, Entry>>,
    /// Per class: its declared members that are neither public nor private.
    members: Mutex<HashMap<String, Box<[Member]>>>,
    /// Disk cache file for this JDK; `None` when no JDK or cache directory is found.
    path: Option<PathBuf>,
    /// Whether an answer was [`ClassKind::Missing`]: translated code may then throw where a
    /// loader that has the class would not.
    saw_missing: AtomicBool,
    /// Whether `cache` holds answers the disk cache lacks.
    dirty: AtomicBool,
}

/// A declared member: access flags, name and descriptor.
struct Member {
    flags: u16,
    name: Box<str>,
    desc: Box<str>,
}

/// One answer; `supers` is `None` for a missing class.
#[derive(Clone)]
struct Entry {
    kind: ClassKind,
    supers: Option<Supers>,
}

impl JvmClassInfo {
    /// Lookups in a VM started on demand with the host JDK and, if given, `classpath` (jars
    /// or directories, `:`-separated); loads their disk cache. Without a class path, classes
    /// outside the JDK are assumed to exist.
    pub fn new(classpath: Option<&OsStr>) -> Self {
        let mut info = Self::with_cache(cache_path(classpath), OnceLock::new());
        info.vm_opts = classpath
            .map(|cp| format!("-Djava.class.path={}", cp.display()))
            .into_iter()
            .collect();
        info.complete = classpath.is_some();
        info
    }

    /// Lookups in `vm`, a VM of the host JDK whose class path is `classpath` (`:`-separated).
    pub fn with_vm(vm: &JavaVM, classpath: &OsStr) -> Self {
        // SAFETY: the pointer comes from a live VM, which is never destroyed (see `create_vm`).
        let vm = unsafe { JavaVM::from_raw(vm.get_java_vm_pointer()) }.ok();
        let mut info = Self::with_cache(cache_path(Some(classpath)), OnceLock::from(vm));
        info.complete = true;
        info
    }

    /// Lookups through `loader` (and so its parents) in the running `vm`. Answers are kept
    /// in memory only: they depend on the loader.
    pub fn with_loader(vm: JavaVM, loader: GlobalRef) -> Self {
        let mut info = Self::with_cache(None, OnceLock::from(Some(vm)));
        info.loader = Some(loader);
        info.complete = true;
        info
    }

    fn with_cache(path: Option<PathBuf>, vm: OnceLock<Option<JavaVM>>) -> Self {
        let text = path
            .as_deref()
            .and_then(|p| fs::read_to_string(p).ok())
            .unwrap_or_default();
        let (mut cache, mut members) = (HashMap::new(), HashMap::new());
        for line in text.lines() {
            match line.strip_prefix("P ") {
                Some(rest) => members.extend(parse_members(rest)),
                None => cache.extend(parse_line(line)),
            }
        }
        JvmClassInfo {
            vm,
            vm_opts: Vec::new(),
            loader: None,
            complete: false,
            cache: Mutex::new(cache),
            members: Mutex::new(members),
            path,
            saw_missing: AtomicBool::new(false),
            dirty: AtomicBool::new(false),
        }
    }

    /// Writes the cache to disk if it gained answers. Failures only warn: the
    /// cache is an optimization.
    pub fn save(&self) {
        let (Some(path), true) = (&self.path, self.dirty.load(Relaxed)) else {
            return;
        };
        let mut text = String::new();
        for (name, e) in self.cache.lock().unwrap().iter() {
            let tag = match e.kind {
                ClassKind::Class => 'C',
                ClassKind::Interface => 'I',
                ClassKind::Missing => 'M',
            };
            let _ = write!(text, "{tag} {name}");
            if let Some(s) = &e.supers {
                let _ = write!(text, " {}", s.superclass.as_deref().unwrap_or("-"));
                for i in &s.interfaces {
                    let _ = write!(text, " {i}");
                }
            }
            text.push('\n');
        }
        for (name, members) in self.members.lock().unwrap().iter() {
            let _ = write!(text, "P {name}");
            for m in members {
                let _ = write!(text, " {} {} {}", m.flags, m.name, m.desc);
            }
            text.push('\n');
        }
        // Write then rename, so concurrent runs never read a partial file.
        let new = !path.exists();
        let tmp = path.with_extension(format!("tmp{}", std::process::id()));
        let result = path
            .parent()
            .map_or(Ok(()), fs::create_dir_all)
            .and_then(|()| fs::write(&tmp, text))
            .and_then(|()| fs::rename(&tmp, path));
        if let Err(e) = result {
            let _ = fs::remove_file(&tmp);
            eprintln!("W/droiduin: cannot write {}: {e}", path.display());
        } else if new {
            prune_stale(path, "classinfo2-");
        }
    }

    /// Whether a class was missing (see [`ClassInfo::kind`]) since this was made.
    pub fn saw_missing(&self) -> bool {
        self.saw_missing.load(Relaxed)
    }

    fn vm(&self) -> Option<&JavaVM> {
        self.vm
            .get_or_init(
                || match find_libjvm().and_then(|lib| create_vm(&lib, &self.vm_opts)) {
                    Ok(vm) => Some(vm),
                    Err(e) => {
                        eprintln!("W/droiduin: no JVM for class lookups, assuming classes: {e}");
                        None
                    }
                },
            )
            .as_ref()
    }

    /// The answer for `internal_name`, from the cache or else the JVM. Without a JVM,
    /// a class with unknown supers.
    fn entry(&self, internal_name: &str) -> Entry {
        if let Some(e) = self.cache.lock().unwrap().get(internal_name) {
            return e.clone();
        }
        let Some(e) = self.query(internal_name) else {
            return Entry {
                kind: ClassKind::Class,
                supers: None,
            };
        };
        self.cache
            .lock()
            .unwrap()
            .insert(internal_name.to_owned(), e.clone());
        self.dirty.store(true, Relaxed);
        e
    }

    /// Class `internal_name` loaded (not initialized) by the loader asked, as a local ref.
    fn load<'l>(
        &self,
        env: &mut JNIEnv<'l>,
        internal_name: &str,
    ) -> jni::errors::Result<JObject<'l>> {
        // Class.forName(name, false, loader), not FindClass: HotSpot's FindClass runs
        // static initializers, here on a translation thread before the app's main Looper exists.
        let loader = match &self.loader {
            Some(l) => env.new_local_ref(l)?,
            None => env
                .call_static_method(
                    "java/lang/ClassLoader",
                    "getSystemClassLoader",
                    "()Ljava/lang/ClassLoader;",
                    &[],
                )?
                .l()?,
        };
        let name = env.new_string(internal_name.replace('/', "."))?;
        env.call_static_method(
            "java/lang/Class",
            "forName",
            "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;",
            &[(&name).into(), false.into(), (&loader).into()],
        )?
        .l()
    }

    /// The JVM's answer; `None` when no JVM could be started.
    fn query(&self, internal_name: &str) -> Option<Entry> {
        let mut env = self.vm()?.attach_current_thread_permanently().ok()?;
        // A local frame: this thread stays attached, so its local refs would pile up.
        let answer = env.with_local_frame(8, |env| -> jni::errors::Result<Entry> {
            let cls = self.load(env, internal_name)?;
            let interface = env.call_method(&cls, "isInterface", "()Z", &[])?.z()?;
            let sup = env
                .call_method(&cls, "getSuperclass", "()Ljava/lang/Class;", &[])?
                .l()?;
            let superclass = match sup.is_null() {
                true => None,
                false => Some(class_name(env, &sup)?),
            };
            let ifaces: JObjectArray = env
                .call_method(&cls, "getInterfaces", "()[Ljava/lang/Class;", &[])?
                .l()?
                .into();
            let n = env.get_array_length(&ifaces)?;
            let mut interfaces = Vec::with_capacity(n as usize);
            for i in 0..n {
                let c = env.get_object_array_element(&ifaces, i)?;
                interfaces.push(class_name(env, &c)?);
                env.delete_local_ref(c)?;
            }
            Ok(Entry {
                kind: match interface {
                    true => ClassKind::Interface,
                    false => ClassKind::Class,
                },
                supers: Some(Supers {
                    superclass,
                    interfaces,
                }),
            })
        });
        if answer.is_err() {
            let _ = env.exception_clear();
        }
        Some(answer.unwrap_or(Entry {
            kind: ClassKind::Missing,
            supers: None,
        }))
    }

    /// The members `internal_name` declares that are neither public nor private, from the
    /// JVM; empty when it cannot be loaded or its members not listed (a missing parameter
    /// type), `None` when no JVM could be started.
    fn query_members(&self, internal_name: &str) -> Option<Box<[Member]>> {
        let mut env = self.vm()?.attach_current_thread_permanently().ok()?;
        let answer = env.with_local_frame(8, |env| -> jni::errors::Result<Vec<Member>> {
            let cls = self.load(env, internal_name)?;
            let mut out = Vec::new();
            for (list, kind) in [
                ("getDeclaredMethods", MemberKind::Method),
                ("getDeclaredFields", MemberKind::Field),
                ("getDeclaredConstructors", MemberKind::Constructor),
            ] {
                let sig = match kind {
                    MemberKind::Method => "()[Ljava/lang/reflect/Method;",
                    MemberKind::Field => "()[Ljava/lang/reflect/Field;",
                    MemberKind::Constructor => "()[Ljava/lang/reflect/Constructor;",
                };
                let all: JObjectArray = match env.call_method(&cls, list, sig, &[]) {
                    Ok(all) => all.l()?.into(),
                    // Only bypass constructors are kept: a constructor naming a class that
                    // can't be loaded loses those, not the methods and fields.
                    Err(jni::errors::Error::JavaException) if kind == MemberKind::Constructor => {
                        env.exception_clear()?;
                        continue;
                    }
                    Err(e) => return Err(e),
                };
                for i in 0..env.get_array_length(&all)? {
                    let m = env.get_object_array_element(&all, i)?;
                    if let Some(m) = env.with_local_frame(8, |env| member(env, &m, kind))? {
                        out.push(m);
                    }
                    env.delete_local_ref(m)?;
                }
            }
            Ok(out)
        });
        if answer.is_err() {
            let _ = env.exception_clear();
        }
        Some(answer.unwrap_or_default().into_boxed_slice())
    }
}

/// What a reflected member is.
#[derive(Clone, Copy, PartialEq)]
enum MemberKind {
    Method,
    Field,
    Constructor,
}

/// Reflected member `m` as a [`Member`]: a method or field that is neither public nor
/// private, or a bypass constructor (named `<init>`, see [`ClassInfo::declares_bypass`]).
fn member(env: &mut JNIEnv, m: &JObject, kind: MemberKind) -> jni::errors::Result<Option<Member>> {
    let flags = env.call_method(m, "getModifiers", "()I", &[])?.i()? as u16;
    // java.lang.reflect.Modifier PUBLIC | PRIVATE, the same bits as the class file's.
    if flags & 0x3 != 0 && kind != MemberKind::Constructor {
        return Ok(None);
    }
    let name: JString = match kind {
        MemberKind::Constructor => env.new_string("<init>")?,
        _ => env
            .call_method(m, "getName", "()Ljava/lang/String;", &[])?
            .l()?
            .into(),
    };
    let desc: JString = match kind {
        MemberKind::Method | MemberKind::Constructor => {
            let ret = match kind {
                MemberKind::Method => env
                    .call_method(m, "getReturnType", "()Ljava/lang/Class;", &[])?
                    .l()?,
                _ => env
                    .get_static_field("java/lang/Void", "TYPE", "Ljava/lang/Class;")?
                    .l()?,
            };
            let params = env
                .call_method(m, "getParameterTypes", "()[Ljava/lang/Class;", &[])?
                .l()?;
            let ty = env
                .call_static_method(
                    "java/lang/invoke/MethodType",
                    "methodType",
                    "(Ljava/lang/Class;[Ljava/lang/Class;)Ljava/lang/invoke/MethodType;",
                    &[(&ret).into(), (&params).into()],
                )?
                .l()?;
            env.call_method(&ty, "toMethodDescriptorString", "()Ljava/lang/String;", &[])?
        }
        MemberKind::Field => {
            let ty = env
                .call_method(m, "getType", "()Ljava/lang/Class;", &[])?
                .l()?;
            env.call_method(&ty, "descriptorString", "()Ljava/lang/String;", &[])?
        }
    }
    .l()?
    .into();
    let name: String = env.get_string(&name)?.into();
    let desc: String = env.get_string(&desc)?.into();
    if kind == MemberKind::Constructor && !desc.contains(BYPASS_MARKER) {
        return Ok(None);
    }
    Ok(Some(Member {
        flags,
        name: name.into(),
        desc: desc.into(),
    }))
}

/// Internal name of class object `cls`.
fn class_name(env: &mut JNIEnv, cls: &JObject) -> jni::errors::Result<String> {
    let name: JString = env
        .call_method(cls, "getName", "()Ljava/lang/String;", &[])?
        .l()?
        .into();
    let s: String = env.get_string(&name)?.into();
    env.delete_local_ref(name)?;
    Ok(s.replace('.', "/"))
}

/// A disk cache `P` line after its tag: see [`JvmClassInfo`].
fn parse_members(line: &str) -> Option<(String, Box<[Member]>)> {
    let mut words = line.split(' ');
    let name = words.next()?.to_owned();
    let mut members = Vec::new();
    while let Some(flags) = words.next() {
        members.push(Member {
            flags: flags.parse().ok()?,
            name: words.next()?.into(),
            desc: words.next()?.into(),
        });
    }
    Some((name, members.into()))
}

/// A disk cache line: see [`JvmClassInfo`].
fn parse_line(line: &str) -> Option<(String, Entry)> {
    let mut words = line.split(' ');
    let kind = match words.next()? {
        "C" => ClassKind::Class,
        "I" => ClassKind::Interface,
        "M" => ClassKind::Missing,
        _ => return None,
    };
    let name = words.next()?.to_owned();
    let supers = match kind {
        ClassKind::Missing => None,
        _ => Some(Supers {
            superclass: Some(words.next()?).filter(|&s| s != "-").map(str::to_owned),
            interfaces: words.map(str::to_owned).collect(),
        }),
    };
    Some((name, Entry { kind, supers }))
}

impl ClassInfo for JvmClassInfo {
    fn kind(&self, internal_name: &str) -> ClassKind {
        match self.entry(internal_name).kind {
            ClassKind::Missing if !self.complete => ClassKind::Class,
            ClassKind::Missing => {
                self.saw_missing.store(true, Relaxed);
                ClassKind::Missing
            }
            k => k,
        }
    }

    fn supers(&self, internal_name: &str) -> Option<Supers> {
        self.entry(internal_name).supers
    }

    fn member_access(&self, internal_name: &str, name: &str, desc: &str) -> Option<u16> {
        // Bypass constructors are public: not what this answers.
        self.find_member(internal_name, name, desc)
            .filter(|_| name != "<init>")
    }

    fn declares_bypass(&self, internal_name: &str, desc: &str) -> bool {
        self.find_member(internal_name, "<init>", desc).is_some()
    }
}

impl JvmClassInfo {
    /// Flags of member `name` `desc` of `internal_name` among those [`member`] keeps.
    fn find_member(&self, internal_name: &str, name: &str, desc: &str) -> Option<u16> {
        let find = |ms: &[Member]| {
            ms.iter()
                .find(|m| *m.name == *name && *m.desc == *desc)
                .map(|m| m.flags)
        };
        if let Some(ms) = self.members.lock().unwrap().get(internal_name) {
            return find(ms);
        }
        let ms = self.query_members(internal_name)?;
        let flags = find(&ms);
        self.members
            .lock()
            .unwrap()
            .insert(internal_name.to_owned(), ms);
        self.dirty.store(true, Relaxed);
        flags
    }
}

/// The disk cache file for the host JDK and, if any, a class path (jars or directories,
/// `:`-separated).
pub(crate) fn cache_path(classpath: Option<&OsStr>) -> Option<PathBuf> {
    let dir = match env::var_os("XDG_CACHE_HOME").filter(|d| !d.is_empty()) {
        Some(d) => PathBuf::from(d),
        None => PathBuf::from(env::var_os("HOME")?).join(".cache"),
    };
    let mut id = jdk_id(&find_java_home().ok()?)?;
    let cp = classpath.map_or(&[][..], OsStr::as_encoded_bytes);
    for entry in classpath.map(env::split_paths).into_iter().flatten() {
        id.push(0);
        content_id(&entry, &mut id).ok()?;
    }
    Some(dir.join(format!(
        "droiduin/classinfo3-{:016x}-{:016x}",
        fnv1a(cp),
        fnv1a(&id)
    )))
}

/// What identifies the JDK at `home`: its canonical path, `release` file and `lib/modules`
/// mtime. `None` when it is not a JDK.
pub(crate) fn jdk_id(home: &Path) -> Option<Vec<u8>> {
    let home = home.canonicalize().ok()?;
    let modules = fs::metadata(home.join("lib/modules"))
        .and_then(|m| m.modified())
        .ok()?
        .duration_since(UNIX_EPOCH)
        .ok()?
        .as_nanos();
    let release = fs::read(home.join("release")).unwrap_or_default();
    let mut id = home.into_os_string().into_encoded_bytes();
    id.push(0);
    id.extend_from_slice(&release);
    id.extend_from_slice(&modules.to_le_bytes());
    Some(id)
}

/// Deletes the files beside `keep` named like it up to its last `-` (the same group with
/// another id), and those starting with `legacy` (a retired naming; empty for none).
fn prune_stale(keep: &Path, legacy: &str) {
    let (Some(dir), Some(name)) = (keep.parent(), keep.file_name().and_then(|n| n.to_str())) else {
        return;
    };
    let Some(group) = name.rfind('-').map(|i| &name[..=i]) else {
        return;
    };
    let Ok(entries) = fs::read_dir(dir) else {
        return;
    };
    for e in entries.flatten() {
        let other = e.file_name();
        let Some(other) = other.to_str() else {
            continue;
        };
        if other != name
            && (other.starts_with(group) || (!legacy.is_empty() && other.starts_with(legacy)))
        {
            let _ = fs::remove_file(e.path());
        }
    }
}

/// Appends what identifies the content of class path entry `path` to `id`: for a
/// directory, the names and content of all files below it, so a class rewritten in place
/// counts (it leaves the directory's mtime alone); for a jar, its size and mtime (a jar is
/// rewritten whole, and reading its zip directory would cost every app start).
pub(crate) fn content_id(path: &Path, id: &mut Vec<u8>) -> std::io::Result<()> {
    let meta = fs::metadata(path)?;
    if meta.is_dir() {
        let mut entries: Vec<_> = fs::read_dir(path)?.collect::<std::io::Result<_>>()?;
        entries.sort_by_key(|e| e.file_name());
        for e in entries {
            id.extend_from_slice(e.file_name().as_encoded_bytes());
            id.push(0);
            if e.file_type()?.is_dir() {
                content_id(&e.path(), id)?;
            } else {
                let bytes = fs::read(e.path())?;
                id.extend_from_slice(&(bytes.len() as u64).to_le_bytes());
                id.extend_from_slice(&fnv1a(&bytes).to_le_bytes());
            }
        }
        return Ok(());
    }
    let mtime = meta
        .modified()?
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default();
    id.extend_from_slice(&meta.len().to_le_bytes());
    id.extend_from_slice(&mtime.as_nanos().to_le_bytes());
    Ok(())
}

/// 64-bit FNV-1a: a hash that stays stable across Rust releases, for file names.
pub(crate) fn fnv1a(bytes: &[u8]) -> u64 {
    bytes.iter().fold(0xcbf2_9ce4_8422_2325, |h, &b| {
        (h ^ b as u64).wrapping_mul(0x0100_0000_01b3)
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn old_jdks_are_refused() {
        let dir =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/jdk-version");
        fs::create_dir_all(&dir).unwrap();
        let check = |version: &str| {
            fs::write(dir.join("release"), format!("JAVA_VERSION=\"{version}\"\n")).unwrap();
            check_version(&dir)
        };
        assert!(check("25.0.5.1").is_ok() && check("26-ea").is_ok() && check("25").is_ok());
        let err = check("21.0.5").unwrap_err().to_string();
        assert!(
            err.contains("JDK 25 or newer") && err.contains("JDK 21.0.5"),
            "{err}"
        );
        assert!(check("1.8.0_402").is_err());
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn cache_lines() {
        let (name, e) = parse_line("I java/util/SortedMap - java/util/SequencedMap").unwrap();
        assert_eq!(name, "java/util/SortedMap");
        assert_eq!(e.kind, ClassKind::Interface);
        let s = e.supers.unwrap();
        assert_eq!(s.superclass, None);
        assert_eq!(s.interfaces, ["java/util/SequencedMap"]);
        let (_, e) = parse_line("C java/util/AbstractMap java/lang/Object java/util/Map").unwrap();
        assert_eq!(
            e.supers.unwrap().superclass.as_deref(),
            Some("java/lang/Object")
        );
        let (_, e) = parse_line("C java/lang/Object -").unwrap();
        assert_eq!(e.supers.unwrap(), Supers::default());
        let (_, e) = parse_line("M a/Missing").unwrap();
        assert_eq!((e.kind, e.supers), (ClassKind::Missing, None));
        assert!(parse_line("C").is_none() && parse_line("X a").is_none());
    }

    #[test]
    fn member_lines() {
        let (name, ms) = parse_members("android/view/View 4 getWindowAttachCount ()I 0 mAttachInfo Landroid/view/View$AttachInfo;").unwrap();
        assert_eq!(name, "android/view/View");
        let ms: Vec<_> = ms.iter().map(|m| (m.flags, &*m.name, &*m.desc)).collect();
        assert_eq!(
            ms,
            [
                (4, "getWindowAttachCount", "()I"),
                (0, "mAttachInfo", "Landroid/view/View$AttachInfo;")
            ]
        );
        assert!(parse_members("a/B").unwrap().1.is_empty());
        assert!(parse_members("a/B 4 m").is_none());
    }

    #[test]
    fn prune_keeps_the_current_file_and_other_groups() {
        let dir =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/prune-stale");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(&dir).unwrap();
        let names = [
            "classinfo3-aa-01",
            "classinfo3-aa-02",
            "classinfo3-bb-01",
            "classinfo2-0123",
            "other",
        ];
        for n in names {
            fs::write(dir.join(n), "x").unwrap();
        }
        prune_stale(&dir.join("classinfo3-aa-02"), "classinfo2-");
        let mut left: Vec<_> = fs::read_dir(&dir)
            .unwrap()
            .map(|e| e.unwrap().file_name().into_string().unwrap())
            .collect();
        left.sort();
        assert_eq!(left, ["classinfo3-aa-02", "classinfo3-bb-01", "other"]);
        fs::remove_dir_all(dir).unwrap();
    }

    #[test]
    fn class_dir_id_follows_content() {
        let dir =
            Path::new(env!("CARGO_MANIFEST_DIR")).join("../../target/droiduin-tests/class-dir-id");
        let _ = fs::remove_dir_all(&dir);
        fs::create_dir_all(dir.join("a")).unwrap();
        let class = dir.join("a/B.class");
        let id = || {
            let mut id = Vec::new();
            content_id(&dir, &mut id).unwrap();
            id
        };
        fs::write(&class, b"one").unwrap();
        let one = id();
        assert_eq!(id(), one);
        fs::write(&class, b"two").unwrap();
        assert_ne!(id(), one);
    }
}
