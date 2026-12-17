//! The Monitor page's samples: which processes are each running app's and Droiduin's own,
//! what each one is, and their CPU, memory and threads.
//!
//! An app's processes are those of its own systemd scope (`app_scope` in the launcher:
//! `app-…-droiduin\x2d<package>-<pid>.scope`), when the `droiduin run` that holds its
//! instance lock is in one; else that process and its descendants. The scope's
//! `memory.current` (its processes' memory and the page cache they caused) and `cpu.stat`
//! (CPU time of every process it ever had) then also give the app's totals. "Droiduin system"
//! is the `droiduin-system` broker and the speech helper serving this prefix, their
//! descendants that are no app's, and the hub itself.
//!
//! What a process is: the `run` holding the lock is the launcher (when the app isn't
//! sandboxed, also the supervisor that forks its processes); a `run` that is PID 1 of a PID
//! namespace under it, the sandbox (its supervisor); the other `run` processes are app
//! processes, named by the supervisor's `process <name> started (pid <n>)` lines in the app's
//! log, `<n>` being the pid in the supervisor's PID namespace (`NSpid`). An app process in a
//! PID namespace below its supervisor's is an isolated one. Without that line (a run
//! without `--log`), an app process has no name.
//!
//! Cost per sample: one `stat` per process, the app's lock (`flock`) and, for a scope, three
//! small cgroup files; every [`DEEP_EVERY`] samples also `smaps_rollup` and the DRM
//! `fdinfo` of each process; every [`SCAN_EVERY`] samples one pass over `/proc` for the
//! system processes. A process's role is worked out once.

use std::{
    collections::{HashMap, HashSet},
    fs,
    io::{Read as _, Seek as _, SeekFrom},
    os::unix::fs::MetadataExt as _,
    path::PathBuf,
};

use prefix::{APP_INSTANCE, Prefix, instance};

use super::procfs::{Fs, Rollup, Stat, same_path};

/// How many samples apart memory (`smaps_rollup`, GPU) is read again.
const DEEP_EVERY: u32 = 5;
/// How many samples apart `/proc` is searched for the system processes.
const SCAN_EVERY: u32 = 10;
/// The most of an app's log read per sample, looking for its processes' names.
const LOG_CHUNK: u64 = 1 << 20;
/// What the supervisor logs as it forks an app process.
const STARTED: &str = "I/droiduin: process ";
/// The system processes' names (`comm`).
const BROKER: &str = "droiduin-system";
const SPEECH: &str = "droiduin-speech";

/// A row of the page: an app, or Droiduin's own processes.
#[derive(Debug, Clone, PartialEq, Eq, Hash)]
pub(super) enum Key {
    App(String),
    System,
}

/// What a process is.
#[derive(Debug, Clone, PartialEq)]
pub(super) enum Role {
    /// An app process, by its process name once known.
    App {
        name: Option<String>,
        isolated: bool,
    },
    Launcher,
    Sandbox,
    SandboxHost,
    LogWriter,
    AotCache,
    Broker,
    Speech,
    Hub,
    Other(String),
}

impl Role {
    /// How the page names it; `package` is its app's.
    pub fn label(&self, package: Option<&str>) -> String {
        match self {
            Role::App { name, isolated } => {
                let short = match (name, package) {
                    (None, _) => "App process".to_owned(),
                    (Some(n), Some(p)) if n == p => "Main process".to_owned(),
                    (Some(n), Some(p)) => n.strip_prefix(p).unwrap_or(n).to_owned(),
                    (Some(n), None) => n.clone(),
                };
                match isolated {
                    true => format!("{short} (isolated)"),
                    false => short,
                }
            }
            Role::Launcher => "Launcher".into(),
            Role::Sandbox => "Sandbox".into(),
            Role::SandboxHost => "Sandbox host".into(),
            Role::LogWriter => "Log writer".into(),
            Role::AotCache => "AOT cache".into(),
            Role::Broker => "System services".into(),
            Role::Speech => "Speech helper".into(),
            Role::Hub => "Droiduin Hub".into(),
            Role::Other(comm) => comm.clone(),
        }
    }
}

/// One process at a sample.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Process {
    pub pid: i32,
    pub role: Role,
    /// Percent of all CPUs since the last sample.
    pub cpu: f32,
    pub rss: u64,
    pub pss: Option<u64>,
    pub uss: Option<u64>,
    pub gpu: Option<u64>,
    pub threads: u32,
    /// Seconds of CPU since it started (its reaped children's too).
    pub cpu_time: f64,
}

impl Process {
    /// Its memory as the page counts it: PSS once read, else RSS.
    pub fn memory(&self) -> u64 {
        self.pss.unwrap_or(self.rss)
    }
}

/// A row's processes and totals at a sample.
#[derive(Debug, Clone, PartialEq)]
pub(super) struct Group {
    pub key: Key,
    pub processes: Vec<Process>,
    pub cpu: f32,
    /// Its processes' [`Process::memory`].
    pub memory: u64,
    /// Its scope's `memory.current`, page cache included.
    pub scope_memory: Option<u64>,
    pub gpu: Option<u64>,
    pub threads: u32,
    /// Seconds since it started.
    pub uptime: Option<f64>,
    /// Seconds of CPU since it started.
    pub cpu_time: f64,
}

impl Group {
    /// Whether it is an app running outside the sandbox.
    pub fn unsandboxed(&self) -> bool {
        unsandboxed(self.processes.iter().map(|p| &p.role))
    }
}

/// Whether an app's processes of these roles run outside the sandbox: an app process with no
/// sandbox to supervise it (neither, while the app is still starting).
fn unsandboxed<'a>(roles: impl Iterator<Item = &'a Role>) -> bool {
    let mut app = false;
    for role in roles {
        match role {
            Role::Sandbox => return false,
            Role::App { .. } => app = true,
            _ => {}
        }
    }
    app
}

/// Whether `package` runs now, outside the sandbox.
pub fn runs_unsandboxed(prefix: &Prefix, package: &str) -> bool {
    if !prefix.running(package) {
        return false;
    }
    let sampler = Sampler::new(prefix);
    sampler
        .holder(prefix, package)
        .is_some_and(|holder| sampler.holds_unsandboxed(package, holder))
}

/// What a process was at the last sample.
struct Known {
    start: u64,
    role: Role,
    ticks: u64,
    at: f64,
    rollup: Option<Rollup>,
    gpu: Option<u64>,
    seen: bool,
}

/// A running app's run.
struct Run {
    holder: i32,
    start: u64,
    /// Its own scope's cgroup, if it is in one.
    cgroup: Option<String>,
    /// The scope's `usage_usec` and when it was read.
    usage: Option<(u64, f64)>,
    names: LogNames,
}

pub(super) struct Sampler {
    fs: Fs,
    /// The prefix's root, which the system processes must serve.
    root: PathBuf,
    log_dir: PathBuf,
    hub: i32,
    uid: u32,
    /// Clock ticks per second, CPUs online, page size.
    hz: f64,
    cpus: f64,
    page: u64,
    count: u32,
    known: HashMap<i32, Known>,
    runs: HashMap<String, Run>,
    /// The system processes found by the last scan, with their start times.
    system: Vec<(i32, u64)>,
}

impl Sampler {
    pub fn new(prefix: &Prefix) -> Sampler {
        // SAFETY: sysconf(3) and getuid(2) have no memory effects.
        let (hz, cpus, page, uid) = unsafe {
            (
                libc::sysconf(libc::_SC_CLK_TCK),
                libc::sysconf(libc::_SC_NPROCESSORS_ONLN),
                libc::sysconf(libc::_SC_PAGESIZE),
                libc::getuid(),
            )
        };
        Sampler {
            fs: Fs::default(),
            root: prefix.root.clone(),
            log_dir: prefix.log_dir(),
            hub: std::process::id() as i32,
            uid,
            hz: hz.max(1) as f64,
            cpus: cpus.max(1) as f64,
            page: page.max(1) as u64,
            count: 0,
            known: HashMap::new(),
            runs: HashMap::new(),
            system: Vec::new(),
        }
    }

    /// Forgets the previous samples (the page was hidden): the next one starts over.
    pub fn reset(&mut self) {
        self.count = 0;
        self.known.clear();
        self.runs.clear();
        self.system.clear();
    }

    /// A sample of `packages` (those that run) and the system processes, at `now` seconds
    /// on any monotonic clock.
    pub fn sample(&mut self, prefix: &Prefix, packages: &[String], now: f64) -> Vec<Group> {
        let running: Vec<(String, i32)> = packages
            .iter()
            .filter(|p| prefix.running(p))
            .filter_map(|p| Some((p.clone(), self.holder(prefix, p)?)))
            .collect();
        self.sample_runs(&running, now)
    }

    /// The pid holding `package`'s instance lock: the last one while it still runs (same
    /// start time), else read from the lock.
    fn holder(&self, prefix: &Prefix, package: &str) -> Option<i32> {
        if let Some(run) = self.runs.get(package)
            && self
                .fs
                .stat(run.holder)
                .is_some_and(|s| s.start == run.start)
        {
            return Some(run.holder);
        }
        instance::holder(&prefix.data_dir(package), APP_INSTANCE)
    }

    /// A sample of the apps in `running` (package, holder pid) and the system processes.
    fn sample_runs(&mut self, running: &[(String, i32)], now: f64) -> Vec<Group> {
        let deep = self.count.is_multiple_of(DEEP_EVERY);
        let scan = self.count.is_multiple_of(SCAN_EVERY);
        self.count += 1;
        let uptime = self.fs.uptime();
        let mut claimed = HashSet::new();
        let mut gpu_seen = HashSet::new();
        let mut groups = Vec::new();
        self.runs.retain(|p, _| running.iter().any(|(q, _)| q == p));
        for k in self.known.values_mut() {
            k.seen = false;
        }
        for (package, holder) in running {
            let Some(holder_stat) = self.fs.stat(*holder) else {
                continue;
            };
            let mut run = match self.runs.remove(package) {
                Some(r) if r.holder == *holder && r.start == holder_stat.start => r,
                _ => Run {
                    holder: *holder,
                    start: holder_stat.start,
                    cgroup: self.fs.cgroup_of(*holder).filter(|c| app_unit(c, package)),
                    usage: None,
                    names: LogNames::new(self.log_dir.join(format!("{package}.log"))),
                },
            };
            let pids = run
                .cgroup
                .as_deref()
                .and_then(|c| self.fs.cgroup_procs(c))
                .filter(|p| !p.is_empty())
                .unwrap_or_else(|| self.tree(*holder, &claimed));
            claimed.extend(pids.iter().copied());
            let names_grew = run.names.update();
            let processes: Vec<Process> = pids
                .iter()
                .filter_map(|&pid| {
                    let stat = self.fs.stat(pid)?;
                    Some(self.measure(
                        pid,
                        stat,
                        now,
                        deep,
                        &mut gpu_seen,
                        |fs| app_role(fs, pid, &stat, package, *holder, &run.names),
                        names_grew,
                    ))
                })
                .collect();
            let mut group = self.group(Key::App(package.clone()), processes);
            group.uptime = uptime.map(|u| (u - run.start as f64 / self.hz).max(0.));
            if let Some(cgroup) = run.cgroup.as_deref() {
                group.scope_memory = self.fs.cgroup_memory(cgroup);
                if let Some(usage) = self.fs.cgroup_usage_usec(cgroup) {
                    if let Some((last, at)) = run.usage
                        && now > at
                    {
                        let used = usage.saturating_sub(last) as f64 / 1e6;
                        group.cpu = (used / (now - at) / self.cpus * 100.) as f32;
                    }
                    group.cpu_time = usage as f64 / 1e6;
                    run.usage = Some((usage, now));
                }
            }
            groups.push(group);
            self.runs.insert(package.clone(), run);
        }
        if scan
            || self
                .system
                .iter()
                .any(|&(pid, start)| !self.alive(pid, start))
        {
            self.system = self.scan();
        }
        let roots: Vec<i32> = self.system.iter().map(|s| s.0).chain([self.hub]).collect();
        let mut processes = Vec::new();
        for root in roots {
            if claimed.contains(&root) {
                continue;
            }
            for pid in self.tree(root, &claimed) {
                claimed.insert(pid);
                let Some(stat) = self.fs.stat(pid) else {
                    continue;
                };
                let hub = self.hub;
                processes.push(self.measure(
                    pid,
                    stat,
                    now,
                    deep,
                    &mut gpu_seen,
                    |fs| system_role(fs, pid, hub),
                    false,
                ));
            }
        }
        let mut system = self.group(Key::System, processes);
        system.uptime = uptime.and_then(|u| {
            let first = self.system.iter().map(|s| s.1).min()?;
            Some((u - first as f64 / self.hz).max(0.))
        });
        groups.push(system);
        self.known.retain(|_, k| k.seen);
        groups
    }

    /// Whether `pid` is still the process that started at `start`.
    fn alive(&self, pid: i32, start: u64) -> bool {
        self.fs.stat(pid).is_some_and(|s| s.start == start)
    }

    /// `root` and its descendants, without those in `claimed` (and theirs).
    fn tree(&self, root: i32, claimed: &HashSet<i32>) -> Vec<i32> {
        let mut out = Vec::new();
        let mut stack = vec![root];
        while let Some(pid) = stack.pop() {
            if claimed.contains(&pid) || out.contains(&pid) {
                continue;
            }
            out.push(pid);
            stack.extend(self.fs.children(pid));
        }
        out
    }

    /// Whether `package`'s run, held by `holder`, is outside the sandbox.
    fn holds_unsandboxed(&self, package: &str, holder: i32) -> bool {
        let names = LogNames::new(PathBuf::new());
        let roles: Vec<Role> = self
            .tree(holder, &HashSet::new())
            .into_iter()
            .filter_map(|pid| {
                let stat = self.fs.stat(pid)?;
                Some(app_role(&self.fs, pid, &stat, package, holder, &names))
            })
            .collect();
        unsandboxed(roles.iter())
    }

    /// The broker and speech helpers of this user that serve this prefix.
    fn scan(&self) -> Vec<(i32, u64)> {
        self.fs
            .all()
            .into_iter()
            .filter(|&(pid, uid)| {
                uid == self.uid && matches!(self.fs.comm(pid).as_str(), BROKER | SPEECH)
            })
            .filter(|&(pid, _)| self.serves(pid))
            .filter_map(|(pid, _)| Some((pid, self.fs.stat(pid)?.start)))
            .collect()
    }

    /// Whether `pid` serves this prefix: the one its environment names (`DROIDUIN_ROOT`,
    /// relative to its working directory; else `~/.droiduin`), as `Prefix::from_env` reads it.
    fn serves(&self, pid: i32) -> bool {
        let served = match self
            .fs
            .env_var(pid, "DROIDUIN_ROOT")
            .filter(|r| !r.is_empty())
        {
            Some(r) if PathBuf::from(&r).is_relative() => self.fs.cwd(pid).map(|c| c.join(r)),
            Some(r) => Some(PathBuf::from(r)),
            None => self
                .fs
                .env_var(pid, "HOME")
                .map(|h| PathBuf::from(h).join(".droiduin")),
        };
        served.is_some_and(|p| same_path(&p, &self.root))
    }

    /// `pid`'s measures, its role from `role` the first time it is seen (and, while it is an
    /// app process without a name, again when `retry`).
    #[allow(clippy::too_many_arguments)]
    fn measure(
        &mut self,
        pid: i32,
        stat: Stat,
        now: f64,
        deep: bool,
        gpu_seen: &mut HashSet<u64>,
        role: impl FnOnce(&Fs) -> Role,
        retry: bool,
    ) -> Process {
        let (fs, hz, cpus) = (&self.fs, self.hz, self.cpus);
        let fresh = self.known.get(&pid).is_none_or(|k| k.start != stat.start);
        let mut role = Some(role);
        if fresh {
            let role = role.take().map(|r| r(fs)).unwrap_or(Role::Launcher);
            self.known.insert(
                pid,
                Known {
                    start: stat.start,
                    role,
                    ticks: stat.ticks,
                    at: now,
                    rollup: None,
                    gpu: None,
                    seen: true,
                },
            );
        }
        let k = self.known.get_mut(&pid).expect("inserted above");
        if retry
            && matches!(k.role, Role::App { name: None, .. })
            && let Some(role) = role.take()
        {
            k.role = role(fs);
        }
        let cpu = match fresh || now <= k.at {
            true => 0.,
            false => stat.ticks.saturating_sub(k.ticks) as f64 / hz / (now - k.at) / cpus * 100.,
        };
        if deep || fresh {
            k.rollup = fs.rollup(pid);
            k.gpu = fs.gpu_memory(pid, gpu_seen);
        }
        (k.ticks, k.at, k.seen) = (stat.ticks, now, true);
        Process {
            pid,
            role: k.role.clone(),
            cpu: cpu as f32,
            rss: stat.rss_pages * self.page,
            pss: k.rollup.map(|r| r.pss),
            uss: k.rollup.map(|r| r.uss),
            gpu: k.gpu,
            threads: stat.threads,
            cpu_time: (stat.ticks + stat.child_ticks) as f64 / hz,
        }
    }

    /// `processes`' totals; the scope's figures and the uptime are the caller's.
    fn group(&self, key: Key, mut processes: Vec<Process>) -> Group {
        processes.sort_by_key(|p| p.pid);
        let gpu = processes.iter().filter_map(|p| p.gpu).reduce(|a, b| a + b);
        Group {
            key,
            cpu: processes.iter().map(|p| p.cpu).sum(),
            memory: processes.iter().map(Process::memory).sum(),
            scope_memory: None,
            gpu,
            threads: processes.iter().map(|p| p.threads).sum(),
            uptime: None,
            cpu_time: processes.iter().map(|p| p.cpu_time).sum(),
            processes,
        }
    }
}

/// What process `pid` of `package`'s run (held by `holder`) is.
fn app_role(fs: &Fs, pid: i32, stat: &Stat, package: &str, holder: i32, names: &LogNames) -> Role {
    if pid == holder {
        return Role::Launcher;
    }
    let comm = fs.comm(pid);
    if comm == "droiduin-log" {
        return Role::LogWriter;
    }
    if comm == SPEECH {
        return Role::Speech;
    }
    let nspid = fs.nspid(pid);
    // Its pid as its supervisor (its parent) knows it.
    let level = fs.nspid(stat.ppid).len().max(1);
    let name = nspid.get(level - 1).and_then(|n| names.names.get(n));
    let args = fs.args(pid);
    match args.get(1).map(String::as_str) {
        Some("sandbox-host") => return Role::SandboxHost,
        Some("aot-cache") => return Role::AotCache,
        Some("run") => {}
        // An app process shows its process name as its command line once it is set up.
        _ if name.is_some() || args.first().is_some_and(|a| process_of(a, package)) => {}
        _ => return Role::Other(comm),
    }
    if stat.ppid == holder && nspid.len() > 1 && nspid.last() == Some(&1) {
        return Role::Sandbox;
    }
    Role::App {
        name: name.cloned(),
        isolated: nspid.len() > level,
    }
}

/// Whether the command line `arg` (padded with spaces) is `package`'s main process's name or
/// one of its private ones' (`<package>:<name>`).
fn process_of(arg: &str, package: &str) -> bool {
    arg.trim_end()
        .strip_prefix(package)
        .is_some_and(|rest| rest.is_empty() || rest.starts_with(':'))
}

/// What system process `pid` is.
fn system_role(fs: &Fs, pid: i32, hub: i32) -> Role {
    if pid == hub {
        return Role::Hub;
    }
    match fs.comm(pid).as_str() {
        BROKER => Role::Broker,
        SPEECH => Role::Speech,
        "droiduin-log" => Role::LogWriter,
        comm => Role::Other(comm.to_owned()),
    }
}

/// Whether the cgroup `path` is a desktop app unit of `package`'s (as the launcher's
/// `app_scope` names it): `app[-<launcher>]-droiduin\x2d<package>[-<random>].scope`, or a
/// `.service` with `@<random>`. A package name needs no escaping but for the `-`.
fn app_unit(path: &str, package: &str) -> bool {
    let unit = path.rsplit('/').next().unwrap_or_default();
    let Some(rest) = unit.strip_prefix("app-") else {
        return false;
    };
    let fields = match (rest.strip_suffix(".scope"), rest.strip_suffix(".service")) {
        (Some(scope), _) => scope,
        (None, Some(service)) => service.split('@').next().unwrap_or_default(),
        (None, None) => return false,
    };
    let id = format!("droiduin\\x2d{package}");
    fields.split('-').any(|f| f == id)
}

/// The names of an app's processes by pid (in its supervisor's PID namespace), read from
/// its log as it grows; a new log (another run) starts over.
struct LogNames {
    path: PathBuf,
    inode: u64,
    offset: u64,
    names: HashMap<i32, String>,
}

impl LogNames {
    fn new(path: PathBuf) -> LogNames {
        LogNames {
            path,
            inode: 0,
            offset: 0,
            names: HashMap::new(),
        }
    }

    /// Reads what was added (at most [`LOG_CHUNK`]); true when it named a process.
    fn update(&mut self) -> bool {
        let Ok(mut file) = fs::File::open(&self.path) else {
            return false;
        };
        let Ok(meta) = file.metadata() else {
            return false;
        };
        if meta.ino() != self.inode || meta.len() < self.offset {
            (self.inode, self.offset) = (meta.ino(), 0);
            self.names.clear();
        }
        if meta.len() == self.offset || file.seek(SeekFrom::Start(self.offset)).is_err() {
            return false;
        }
        let mut buf = Vec::new();
        if (&mut file).take(LOG_CHUNK).read_to_end(&mut buf).is_err() {
            return false;
        }
        // Whole lines only: a partial one is read again next time.
        let Some(end) = buf.iter().rposition(|&b| b == b'\n') else {
            return false;
        };
        self.offset += end as u64 + 1;
        let mut named = false;
        for line in buf[..end].split(|&b| b == b'\n') {
            if let Some((pid, name)) = started(&String::from_utf8_lossy(line)) {
                self.names.insert(pid, name.to_owned());
                named = true;
            }
        }
        named
    }
}

/// The pid and name of a `process <name> started (pid <n>)` line.
fn started(line: &str) -> Option<(i32, &str)> {
    let rest = &line[line.find(STARTED)? + STARTED.len()..];
    let (name, pid) = rest.rsplit_once(" started (pid ")?;
    Some((pid.strip_suffix(')')?.parse().ok()?, name))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::Path;

    /// A fake `/proc` and cgroup tree under target/.
    struct Fake {
        dir: PathBuf,
    }

    impl Fake {
        fn new(name: &str) -> Fake {
            let dir = Path::new(env!("CARGO_MANIFEST_DIR")).join(format!(
                "../../target/hub-tests/monitor-{name}-{}",
                std::process::id()
            ));
            _ = fs::remove_dir_all(&dir);
            fs::create_dir_all(dir.join("proc")).unwrap();
            fs::write(dir.join("proc/uptime"), "1000.00 5000.00\n").unwrap();
            Fake { dir }
        }

        fn write(&self, path: &str, text: &str) {
            let path = self.dir.join(path);
            fs::create_dir_all(path.parent().unwrap()).unwrap();
            fs::write(path, text).unwrap();
        }

        /// A process: parent, CPU ticks, threads, start, RSS pages, comm and arguments,
        /// its NSpid and children.
        #[allow(clippy::too_many_arguments)]
        fn process(
            &self,
            pid: i32,
            ppid: i32,
            ticks: u64,
            threads: u32,
            start: u64,
            args: &[&str],
            nspid: &[i32],
            children: &[i32],
        ) {
            let comm = args[0].rsplit('/').next().unwrap();
            let p = format!("proc/{pid}");
            self.write(
                &format!("{p}/stat"),
                &format!(
                    "{pid} ({comm}) S {ppid} 1 1 0 -1 0 0 0 0 0 {ticks} 0 0 0 20 0 {threads} \
                     0 {start} 1000 100 0"
                ),
            );
            self.write(&format!("{p}/comm"), &format!("{comm}\n"));
            self.write(&format!("{p}/cmdline"), &(args.join("\0") + "\0"));
            let ns: Vec<String> = nspid.iter().map(i32::to_string).collect();
            self.write(
                &format!("{p}/status"),
                &format!("NSpid:\t{}\n", ns.join("\t")),
            );
            let kids: Vec<String> = children.iter().map(i32::to_string).collect();
            self.write(&format!("{p}/task/{pid}/children"), &kids.join(" "));
            self.write(
                &format!("{p}/smaps_rollup"),
                "Pss: 2048 kB\nPrivate_Clean: 0 kB\nPrivate_Dirty: 1024 kB\n",
            );
            self.write(&format!("{p}/cgroup"), "0::/user.slice/agents.scope\n");
        }

        fn sampler(&self) -> Sampler {
            Sampler {
                fs: Fs {
                    proc: self.dir.join("proc"),
                    cgroup: self.dir.join("cgroup"),
                },
                root: self.dir.join("prefix"),
                log_dir: self.dir.join("log"),
                hub: 50,
                uid: fs::metadata(&self.dir).unwrap().uid(),
                hz: 100.,
                cpus: 4.,
                page: 4096,
                count: 0,
                known: HashMap::new(),
                runs: HashMap::new(),
                system: Vec::new(),
            }
        }
    }

    const RUN: &[&str] = &["/x/droiduin", "run", "--log", "com.a"];

    /// A sandboxed app: the run (10) with its log writer (11), sandbox host (12) and
    /// sandbox (13, PID 1 of its namespace), whose app processes are the main one (14, pid
    /// 2 inside), `:worker` (15, pid 3) and an isolated one (16, pid 4, in a namespace of its
    /// own).
    fn sandboxed_app(fake: &Fake) {
        fake.process(10, 1, 10, 1, 500, RUN, &[10], &[11, 12, 13]);
        fake.process(11, 10, 0, 1, 501, &["droiduin-log"], &[11], &[]);
        fake.process(
            12,
            10,
            0,
            2,
            501,
            &["/x/droiduin", "sandbox-host"],
            &[12],
            &[],
        );
        fake.process(13, 10, 0, 1, 502, RUN, &[13, 1], &[14, 15, 16]);
        fake.process(14, 13, 100, 30, 503, &["com.a      "], &[14, 2], &[]);
        fake.process(15, 13, 0, 20, 600, RUN, &[15, 3], &[]);
        fake.process(16, 13, 0, 10, 700, RUN, &[16, 4, 1], &[]);
        fake.write(
            "log/com.a.log",
            "I/droiduin: process com.a started (pid 2)\nhello\n\
             [com.a] I/droiduin: process com.a:worker started (pid 3)\n\
             I/droiduin: process com.a:iso started (pid 4)\n",
        );
    }

    #[test]
    fn an_apps_processes_are_named_from_its_tree_and_log() {
        let fake = Fake::new("roles");
        sandboxed_app(&fake);
        fake.process(50, 1, 0, 8, 100, &["droiduin-hub"], &[50], &[10]);
        let mut sampler = fake.sampler();
        let groups = sampler.sample_runs(&[("com.a".into(), 10)], 0.);
        let labels: Vec<(i32, String)> = groups[0]
            .processes
            .iter()
            .map(|p| (p.pid, p.role.label(Some("com.a"))))
            .collect();
        assert_eq!(
            labels,
            [
                (10, "Launcher".into()),
                (11, "Log writer".into()),
                (12, "Sandbox host".into()),
                (13, "Sandbox".into()),
                (14, "Main process".into()),
                (15, ":worker".into()),
                (16, ":iso (isolated)".into()),
            ]
        );
        // The hub is Droiduin's own; the app it started is not.
        assert_eq!(groups[1].key, Key::System);
        let system: Vec<i32> = groups[1].processes.iter().map(|p| p.pid).collect();
        assert_eq!(system, [50]);
        assert_eq!(groups[1].processes[0].role, Role::Hub);
    }

    #[test]
    fn an_app_without_a_sandbox_process_is_unsandboxed() {
        let fake = Fake::new("unsandboxed");
        sandboxed_app(&fake);
        // Full access: the run forks the app's processes itself.
        fake.process(20, 1, 0, 1, 500, RUN, &[20], &[21, 22]);
        fake.process(21, 20, 0, 1, 501, &["droiduin-log"], &[21], &[]);
        fake.process(22, 20, 0, 30, 502, &["com.b      "], &[22], &[]);
        // Still starting: no app process yet.
        fake.process(30, 1, 0, 1, 500, RUN, &[30], &[]);
        let mut sampler = fake.sampler();
        let runs = [("com.a", 10), ("com.b", 20), ("com.c", 30)];
        let groups = sampler.sample_runs(&runs.map(|(p, h)| (p.into(), h)), 0.);
        let of = |groups: &[Group]| groups.iter().map(Group::unsandboxed).collect::<Vec<_>>();
        // The last one is Droiduin's own processes.
        assert_eq!(of(&groups), [false, true, false, false]);
        assert_eq!(
            runs.map(|(p, h)| sampler.holds_unsandboxed(p, h)),
            [false, true, false]
        );
    }

    #[test]
    fn cpu_and_memory_add_up_per_app() {
        let fake = Fake::new("totals");
        sandboxed_app(&fake);
        let mut sampler = fake.sampler();
        let first = sampler.sample_runs(&[("com.a".into(), 10)], 0.);
        assert_eq!(first[0].cpu, 0.);
        assert_eq!(first[0].threads, 1 + 1 + 2 + 1 + 30 + 20 + 10);
        // PSS once read: 2 MiB a process.
        assert_eq!(first[0].memory, 7 * (2 << 20));
        assert_eq!(first[0].processes[0].uss, Some(1 << 20));
        // 400 ticks (4 s at 100 Hz) in 2 s by the main process: 2 of 4 CPUs.
        fake.process(14, 13, 500, 30, 503, RUN, &[14, 2], &[]);
        let second = sampler.sample_runs(&[("com.a".into(), 10)], 2.);
        let main = second[0].processes.iter().find(|p| p.pid == 14).unwrap();
        assert_eq!(main.cpu, 50.);
        assert_eq!(second[0].cpu, 50.);
        assert_eq!(main.cpu_time, 5.);
        // Started at tick 500 (5 s after boot); up 1000 s.
        assert_eq!(second[0].uptime, Some(995.));
        // A process that is another one now (new start time) starts over.
        fake.process(14, 13, 900, 30, 900, RUN, &[14, 2], &[]);
        let third = sampler.sample_runs(&[("com.a".into(), 10)], 3.);
        assert_eq!(
            third[0].processes.iter().find(|p| p.pid == 14).unwrap().cpu,
            0.
        );
    }

    #[test]
    fn an_app_in_its_own_scope_counts_the_scope() {
        let fake = Fake::new("scope");
        sandboxed_app(&fake);
        let scope = "user.slice/app.slice/app-droiduin\\x2dcom.a-10.scope";
        fake.write("proc/10/cgroup", &format!("0::/{scope}\n"));
        // The scope also has a process outside the tree (reparented).
        fake.process(20, 1, 0, 3, 800, &["droiduin-speech"], &[20], &[]);
        fake.write(&format!("cgroup/{scope}/cgroup.procs"), "10\n11\n14\n20\n");
        fake.write(&format!("cgroup/{scope}/memory.current"), "123456789\n");
        fake.write(&format!("cgroup/{scope}/cpu.stat"), "usage_usec 1000000\n");
        let mut sampler = fake.sampler();
        let first = sampler.sample_runs(&[("com.a".into(), 10)], 0.);
        let pids: Vec<i32> = first[0].processes.iter().map(|p| p.pid).collect();
        assert_eq!(pids, [10, 11, 14, 20]);
        assert_eq!(first[0].processes[3].role, Role::Speech);
        assert_eq!(first[0].scope_memory, Some(123456789));
        assert_eq!(first[0].cpu_time, 1.);
        fake.write(&format!("cgroup/{scope}/cpu.stat"), "usage_usec 3000000\n");
        let second = sampler.sample_runs(&[("com.a".into(), 10)], 1.);
        // 2 s of CPU in 1 s: 2 of 4 CPUs.
        assert_eq!(second[0].cpu, 50.);
    }

    #[test]
    fn system_processes_are_those_serving_the_prefix() {
        let fake = Fake::new("system");
        let root = fake.dir.join("prefix");
        fs::create_dir_all(&root).unwrap();
        fake.process(30, 1, 0, 5, 100, &["droiduin-system"], &[30], &[31]);
        fake.write(
            "proc/30/environ",
            &format!("A=b\0DROIDUIN_ROOT={}\0", root.display()),
        );
        fake.process(31, 30, 0, 1, 101, &["droiduin-log"], &[31], &[]);
        // Another prefix's broker.
        fake.process(40, 1, 0, 5, 100, &["droiduin-system"], &[40], &[]);
        fake.write("proc/40/environ", "DROIDUIN_ROOT=/elsewhere\0");
        fake.process(50, 1, 0, 8, 100, &["droiduin-hub"], &[50], &[]);
        let groups = fake.sampler().sample_runs(&[], 0.);
        let system: Vec<(i32, String)> = groups[0]
            .processes
            .iter()
            .map(|p| (p.pid, p.role.label(None)))
            .collect();
        assert_eq!(
            system,
            [
                (30, "System services".into()),
                (31, "Log writer".into()),
                (50, "Droiduin Hub".into()),
            ]
        );
    }

    #[test]
    fn app_units_are_the_apps_own() {
        assert!(app_unit(
            "/a/app.slice/app-droiduin\\x2dcom.a-12.scope",
            "com.a"
        ));
        assert!(app_unit(
            "/a/app-gnome-droiduin\\x2dcom.a-12.scope",
            "com.a"
        ));
        assert!(app_unit("/a/app-droiduin\\x2dcom.a@0f.service", "com.a"));
        assert!(!app_unit("/a/app-droiduin\\x2dcom.ab-12.scope", "com.a"));
        assert!(!app_unit("/a/app-droiduin\\x2dhub@f6.service", "com.a"));
        assert!(!app_unit("/a/t3code-claude.scope", "com.a"));
    }

    #[test]
    fn app_processes_are_told_by_their_command_line() {
        assert!(process_of("com.a        ", "com.a"));
        assert!(process_of("com.a:worker", "com.a"));
        assert!(!process_of("com.ab", "com.a"));
        assert!(!process_of("/x/droiduin", "com.a"));
    }

    #[test]
    fn started_lines_name_processes() {
        assert_eq!(
            started("[x] I/droiduin: process com.a:b c started (pid 12)"),
            Some((12, "com.a:b c"))
        );
        assert_eq!(started("I/droiduin: process x not started: no"), None);
    }
}
