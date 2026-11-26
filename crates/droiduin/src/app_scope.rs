//! The app's own cgroup: a `droiduin run --log` started by another process (the hub, another
//! app through its sandbox host, the `droiduin-system` broker, microG's sign-in from the hub)
//! moves itself into a transient systemd scope named for the app before it starts anything,
//! so the app's processes (the supervisor, the sandbox host, the VMs, `aot-cache live`,
//! `exec-native` children) are counted as the app's in resource monitors (GNOME Resources and
//! System Monitor, KDE's, `systemd-cgls`) and outlive whatever started them, as an app a
//! desktop launcher starts does.
//!
//! The scope follows the desktop convention (`app[-<launcher>]-<app id>[-<random>].scope`),
//! with the app's desktop id (`droiduin-<package>`, see `desktop::app_id`) escaped as a unit
//! name part and this process's pid as the random part, as GNOME's launcher does:
//! `app-droiduin\x2dcom.example-1234.scope`. It goes in the slice the caller runs in
//! (`app.slice` under a desktop session), so the caller's resource limits still hold. A run
//! the desktop already put in this app's unit (`app-gnome-droiduin\x2d<pkg>-<pid>.scope`,
//! `app-droiduin\x2d<pkg>@<random>.service`) stays there.
//!
//! The scope comes from the user's systemd (`StartTransientUnit` on the session bus). Without
//! one, or when it fails, the run stays where it is.
//!
//! Spec: <https://systemd.io/DESKTOP_ENVIRONMENTS/>, `org.freedesktop.systemd1(5)`
//! (`StartTransientUnit`), `systemd.scope(5)`, `systemd-escape(1)`.

use std::{
    fmt::Write as _,
    fs, io,
    time::{Duration, Instant},
};

use dbus_lite::{Arg, Connection};

/// How long the launch waits for systemd to move this process once it accepted the scope.
const MOVE_TIMEOUT: Duration = Duration::from_millis(50);

/// Asks systemd to move this process into a scope of its own for `package`, unless it already
/// runs in that app's unit. Runs before the app's processes start: only this process moves,
/// and the children it starts after [`Move::finish`] inherit its cgroup.
pub(crate) fn enter(package: &str) -> Option<Move> {
    let t0 = Instant::now();
    let cgroup = own_cgroup()?;
    let app_id = escape(&crate::desktop::app_id(package));
    if in_app_unit(&cgroup, &app_id) {
        return None;
    }
    let unit = format!("app-{app_id}-{}.scope", std::process::id());
    let asked = Connection::session()
        .and_then(|mut bus| start_scope(&mut bus, &unit, package, slice(&cgroup)));
    match asked {
        Ok(()) => Some(Move { unit, asked: t0 }),
        Err(e) => {
            if crate::run::verbose() {
                eprintln!("I/droiduin: no scope of its own ({e}), in {cgroup}");
            }
            None
        }
    }
}

/// A move into the app's scope that systemd accepted. Its start job runs in systemd's own
/// time (5 to 25 ms on a busy desktop), so the run goes on with work that starts no process
/// meanwhile.
pub(crate) struct Move {
    unit: String,
    asked: Instant,
}

impl Move {
    /// Waits until systemd has moved this process (at most `MOVE_TIMEOUT`). Called before
    /// the run starts its first process.
    pub(crate) fn finish(self) {
        let t0 = Instant::now();
        let deadline = t0 + MOVE_TIMEOUT;
        let moved = loop {
            if own_cgroup().is_some_and(|c| c.rsplit('/').next() == Some(self.unit.as_str())) {
                break true;
            }
            if Instant::now() >= deadline {
                break false;
            }
            std::thread::sleep(Duration::from_micros(200));
        };
        if crate::run::verbose() {
            let (total, waited) = (self.asked.elapsed(), t0.elapsed());
            let unit = &self.unit;
            match moved {
                true => eprintln!("I/droiduin: in {unit} ({total:?}, waited {waited:?})"),
                false => eprintln!("I/droiduin: not moved into {unit} after {total:?}"),
            }
        }
    }
}

/// Starts the transient scope `unit` holding the caller in `slice` (the manager's default
/// without one).
fn start_scope(
    bus: &mut Connection,
    unit: &str,
    package: &str,
    slice: Option<&str>,
) -> io::Result<()> {
    let description = format!("Android app {package}");
    let mut properties = vec![
        property("Description", Arg::Str(&description)),
        // 0: the caller, as the bus sees it.
        property("PIDs", Arg::Array("u", vec![Arg::U32(0)])),
        // Gone once its processes are, even when the app crashed.
        property("CollectMode", Arg::Str("inactive-or-failed")),
    ];
    if let Some(slice) = slice {
        properties.push(property("Slice", Arg::Str(slice)));
    }
    bus.call(
        "org.freedesktop.systemd1",
        "/org/freedesktop/systemd1",
        "org.freedesktop.systemd1.Manager",
        "StartTransientUnit",
        &[
            Arg::Str(unit),
            Arg::Str("fail"),
            Arg::Array("(sv)", properties),
            Arg::Array("(sa(sv))", Vec::new()),
        ],
    )?;
    Ok(())
}

/// A `(sv)` unit property.
fn property<'a>(name: &'a str, value: Arg<'a>) -> Arg<'a> {
    Arg::Struct(vec![Arg::Str(name), Arg::Variant(Box::new(value))])
}

/// This process's cgroup v2 path (`/user.slice/.../app.slice/x.scope`).
fn own_cgroup() -> Option<String> {
    let text = fs::read_to_string("/proc/self/cgroup").ok()?;
    text.lines()
        .find_map(|l| l.strip_prefix("0::"))
        .map(str::to_owned)
}

/// Whether the cgroup `path` is a desktop app unit for `app_id` (escaped):
/// `app[-<launcher>]-<app id>[-<random>].scope` or `app[-<launcher>]-<app id>[@<random>].service`.
/// An escaped app id has no `-`, so the unit name's `-`-separated fields find it.
fn in_app_unit(path: &str, app_id: &str) -> bool {
    let unit = path.rsplit('/').next().unwrap_or_default();
    let Some(rest) = unit.strip_prefix("app-") else {
        return false;
    };
    let fields = match (rest.strip_suffix(".scope"), rest.strip_suffix(".service")) {
        (Some(scope), _) => scope,
        (None, Some(service)) => service.split('@').next().unwrap_or_default(),
        (None, None) => return false,
    };
    fields.split('-').any(|f| f == app_id)
}

/// The slice of the user's systemd that the cgroup `path` is in (its innermost `.slice`
/// below `user@<uid>.service`); `None` outside the user's systemd.
fn slice(path: &str) -> Option<&str> {
    let mut parts = path.split('/');
    parts.find(|c| c.starts_with("user@") && c.ends_with(".service"))?;
    parts.rfind(|c| c.ends_with(".slice"))
}

/// `s` escaped as a unit name part, as `systemd-escape` does: ASCII letters, digits, `:`,
/// `_` and a `.` that does not lead stay, `/` becomes `-`, and every other byte `\xNN`.
fn escape(s: &str) -> String {
    let mut out = String::with_capacity(s.len() + 8);
    for (i, b) in s.bytes().enumerate() {
        match b {
            b'/' => out.push('-'),
            b'.' if i > 0 => out.push('.'),
            b if b.is_ascii_alphanumeric() || b == b':' || b == b'_' => out.push(b as char),
            b => _ = write!(out, "\\x{b:02x}"),
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn escapes_like_systemd_escape() {
        assert_eq!(
            escape("droiduin-com.instagram.android"),
            "droiduin\\x2dcom.instagram.android"
        );
        assert_eq!(escape("droiduin-com.a_b:c.d"), "droiduin\\x2dcom.a_b:c.d");
        assert_eq!(escape(".a/b c"), "\\x2ea-b\\x20c");
    }

    #[test]
    fn finds_the_app_unit_a_launcher_made() {
        let id = "droiduin\\x2dcom.a";
        let base = "/user.slice/user-1000.slice/user@1000.service/app.slice";
        for unit in [
            "app-gnome-droiduin\\x2dcom.a-1234.scope",
            "app-droiduin\\x2dcom.a-1234.scope",
            "app-droiduin\\x2dcom.a@0f3c.service",
            "app-kde-droiduin\\x2dcom.a@0f3c.service",
            "app-droiduin\\x2dcom.a.scope",
        ] {
            assert!(in_app_unit(&format!("{base}/{unit}"), id), "{unit}");
        }
        for unit in [
            "app-droiduin\\x2dhub@f6c0.service",
            "app-gnome-droiduin\\x2dcom.ab-1234.scope",
            "app-droiduin\\x2dcom.b-1234.scope",
            "app-gnome-kitty-1234.scope",
            "droiduin\\x2dcom.a.scope",
            "app-droiduin\\x2dcom.a-1.slice",
            "session-2.scope",
        ] {
            assert!(!in_app_unit(&format!("{base}/{unit}"), id), "{unit}");
        }
    }

    #[test]
    fn keeps_the_callers_slice() {
        let user = "/user.slice/user-1000.slice/user@1000.service";
        assert_eq!(
            slice(&format!("{user}/app.slice/app-droiduin\\x2dhub@f6.service")),
            Some("app.slice")
        );
        assert_eq!(
            slice(&format!(
                "{user}/app.slice/app-t.slice/app-t-a.slice/t-1.scope"
            )),
            Some("app-t-a.slice")
        );
        assert_eq!(slice(&format!("{user}/init.scope")), None);
        assert_eq!(slice("/user.slice/user-1000.slice/session-2.scope"), None);
        assert_eq!(slice("/system.slice/a.service/b.slice"), None);
    }

    /// The call as systemd gets it, through a private bus (no service directories, so nothing
    /// is ever started on it) with a stand-in for the manager.
    #[test]
    fn asks_systemd_for_the_scope() {
        use dbus_lite::Value;
        let dir = std::env::temp_dir().join(format!("droiduin-scope-{}", std::process::id()));
        fs::create_dir_all(&dir).unwrap();
        let conf = dir.join("bus.conf");
        fs::write(
            &conf,
            format!(
                "<busconfig><type>session</type><listen>unix:dir={}</listen>\
                 <auth>EXTERNAL</auth><policy context=\"default\">\
                 <allow send_destination=\"*\" eavesdrop=\"true\"/><allow eavesdrop=\"true\"/>\
                 <allow own=\"*\"/></policy></busconfig>",
                dir.display()
            ),
        )
        .unwrap();
        /// Kills the bus when the test ends, failed or not.
        struct Daemon(std::process::Child);
        impl Drop for Daemon {
            fn drop(&mut self) {
                let _ = self.0.kill();
                let _ = self.0.wait();
            }
        }
        let Ok(child) = std::process::Command::new("dbus-daemon")
            .arg(format!("--config-file={}", conf.display()))
            .args(["--nofork", "--print-address=1"])
            .stdout(std::process::Stdio::piped())
            .spawn()
        else {
            eprintln!("skip: no dbus-daemon");
            return;
        };
        let mut daemon = Daemon(child);
        let mut address = String::new();
        io::BufRead::read_line(
            &mut io::BufReader::new(daemon.0.stdout.take().unwrap()),
            &mut address,
        )
        .unwrap();
        let address = address.trim().to_owned();
        let mut manager = Connection::open(&address).unwrap();
        manager.request_name("org.freedesktop.systemd1").unwrap();
        let stand_in = std::thread::spawn(move || {
            let call = manager.next_call().unwrap();
            manager
                .reply(&call, &[Arg::ObjectPath("/org/freedesktop/systemd1/job/1")])
                .unwrap();
            (call.interface, call.member, call.body)
        });
        let mut bus = Connection::open(&address).unwrap();
        let unit = "app-droiduin\\x2dcom.a-12.scope";
        start_scope(&mut bus, unit, "com.a", Some("app.slice")).unwrap();
        let (interface, member, body) = stand_in.join().unwrap();
        drop(daemon);
        fs::remove_dir_all(&dir).unwrap();

        assert_eq!(
            interface.as_deref(),
            Some("org.freedesktop.systemd1.Manager")
        );
        assert_eq!(member, "StartTransientUnit");
        let [
            Value::Str(name),
            Value::Str(mode),
            Value::Array(props),
            Value::Array(aux),
        ] = &body[..]
        else {
            panic!("{body:?}")
        };
        assert_eq!((name.as_str(), mode.as_str()), (unit, "fail"));
        assert!(aux.is_empty());
        let props: Vec<(&str, &Value)> = props
            .iter()
            .map(|p| match p {
                Value::Struct(f) => match &f[..] {
                    [Value::Str(k), v] => (k.as_str(), v.inner()),
                    _ => panic!("{p:?}"),
                },
                _ => panic!("{p:?}"),
            })
            .collect();
        let str_of = |k| match props.iter().find(|(n, _)| *n == k) {
            Some((_, Value::Str(v))) => v.as_str(),
            other => panic!("{k}: {other:?}"),
        };
        assert_eq!(str_of("Description"), "Android app com.a");
        assert_eq!(str_of("Slice"), "app.slice");
        assert_eq!(str_of("CollectMode"), "inactive-or-failed");
        let pids = props.iter().find(|(n, _)| *n == "PIDs").map(|(_, v)| *v);
        assert!(
            matches!(pids, Some(Value::Array(p)) if matches!(&p[..], [Value::Uint(0)])),
            "{pids:?}"
        );
    }
}
