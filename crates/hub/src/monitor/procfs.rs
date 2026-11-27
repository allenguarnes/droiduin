//! What the Monitor page reads of processes and cgroups: a process's `stat` (CPU time,
//! threads, start, RSS), `status` (`NSpid`), `smaps_rollup` (PSS, USS), `comm`, `cmdline`,
//! `cgroup`, the children of each of its threads, and its DRM clients' memory (`fdinfo` of
//! its `/dev/dri` descriptors); a cgroup v2 directory's `cgroup.procs`, `memory.current` and
//! `cpu.stat`. Every path is under [`Fs`]'s roots, so tests read fake trees.
//!
//! Spec: `proc_pid_stat(5)`, `proc_pid_status(5)`, `proc_pid_smaps_rollup(5)`,
//! `proc_pid_task(5)` (`children`), the kernel's `admin-guide/cgroup-v2.rst` and
//! `gpu/drm-usage-stats.rst`.

use std::{
    collections::HashSet,
    ffi::OsString,
    fs,
    os::unix::{ffi::OsStringExt as _, fs::MetadataExt as _},
    path::{Path, PathBuf},
};

/// Where `/proc` and the cgroup v2 hierarchy are.
#[derive(Clone)]
pub(super) struct Fs {
    pub proc: PathBuf,
    pub cgroup: PathBuf,
}

impl Default for Fs {
    fn default() -> Fs {
        Fs {
            proc: PathBuf::from("/proc"),
            cgroup: PathBuf::from("/sys/fs/cgroup"),
        }
    }
}

/// The fields of `/proc/<pid>/stat` the page uses.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub(super) struct Stat {
    pub ppid: i32,
    /// `utime + stime`, in clock ticks.
    pub ticks: u64,
    /// `cutime + cstime`: the CPU time of its children it has reaped.
    pub child_ticks: u64,
    pub threads: u32,
    /// When it started, in clock ticks after boot: with the pid, it names one process.
    pub start: u64,
    pub rss_pages: u64,
}

/// `smaps_rollup`'s proportional and unique set sizes, in bytes.
#[derive(Debug, Clone, Copy, PartialEq, Default)]
pub(super) struct Rollup {
    pub pss: u64,
    pub uss: u64,
}

/// Parses a `stat` line. The name (field 2) is in parentheses and may hold spaces and
/// parentheses itself, so the fields after it are counted from the last `)`.
pub(super) fn parse_stat(text: &str) -> Option<Stat> {
    let rest = &text[text.rfind(')')? + 1..];
    let f: Vec<&str> = rest.split_ascii_whitespace().collect();
    // f[0] is field 3 (state): field n is f[n - 3].
    let n = |i: usize| f.get(i - 3).and_then(|v| v.parse::<u64>().ok());
    Some(Stat {
        ppid: f.get(1)?.parse().ok()?,
        ticks: n(14)? + n(15)?,
        child_ticks: n(16)? + n(17)?,
        threads: n(20)? as u32,
        start: n(22)?,
        rss_pages: n(24)?,
    })
}

/// Parses `smaps_rollup`: `Pss`, and `Private_Clean + Private_Dirty` as the USS.
pub(super) fn parse_rollup(text: &str) -> Option<Rollup> {
    let (mut pss, mut uss, mut found) = (0, 0, false);
    for line in text.lines() {
        let Some((key, value)) = line.split_once(':') else {
            continue;
        };
        let kib = || {
            value
                .trim()
                .trim_end_matches("kB")
                .trim()
                .parse::<u64>()
                .ok()
        };
        match key {
            "Pss" => {
                pss = kib()? * 1024;
                found = true;
            }
            "Private_Clean" | "Private_Dirty" => uss += kib()? * 1024,
            _ => {}
        }
    }
    found.then_some(Rollup { pss, uss })
}

/// The `NSpid` of a `status`: the process's pid in each PID namespace it is in, outermost
/// first.
pub(super) fn parse_nspid(status: &str) -> Vec<i32> {
    status
        .lines()
        .find_map(|l| l.strip_prefix("NSpid:"))
        .map(|v| v.split_ascii_whitespace().flat_map(str::parse).collect())
        .unwrap_or_default()
}

/// The cgroup v2 path of a `/proc/<pid>/cgroup` (its `0::` line).
pub(super) fn parse_cgroup(text: &str) -> Option<&str> {
    text.lines().find_map(|l| l.strip_prefix("0::"))
}

/// `usage_usec` of a `cpu.stat`.
pub(super) fn parse_usage_usec(text: &str) -> Option<u64> {
    text.lines()
        .find_map(|l| l.strip_prefix("usage_usec "))
        .and_then(|v| v.trim().parse().ok())
}

/// A DRM file's client id and the memory its client holds, in bytes: the sum of its
/// `drm-resident-<region>` keys, or of the older `drm-memory-<region>` ones.
pub(super) fn parse_drm(fdinfo: &str) -> Option<(u64, u64)> {
    let (mut client, mut resident, mut memory) = (None, 0, 0);
    for line in fdinfo.lines() {
        let Some((key, value)) = line.split_once(':') else {
            continue;
        };
        let bytes = || {
            let mut v = value.split_ascii_whitespace();
            let n: u64 = v.next()?.parse().ok()?;
            Some(match v.next() {
                Some("KiB") => n << 10,
                Some("MiB") => n << 20,
                Some("GiB") => n << 30,
                _ => n,
            })
        };
        if key == "drm-client-id" {
            client = value.trim().parse().ok();
        } else if key.starts_with("drm-resident-") {
            resident += bytes().unwrap_or(0);
        } else if key.starts_with("drm-memory-") {
            memory += bytes().unwrap_or(0);
        }
    }
    Some((client?, if resident > 0 { resident } else { memory }))
}

impl Fs {
    fn pid_file(&self, pid: i32, name: &str) -> PathBuf {
        self.proc.join(pid.to_string()).join(name)
    }

    fn read(&self, pid: i32, name: &str) -> Option<String> {
        fs::read_to_string(self.pid_file(pid, name)).ok()
    }

    pub fn stat(&self, pid: i32) -> Option<Stat> {
        parse_stat(&self.read(pid, "stat")?)
    }

    pub fn rollup(&self, pid: i32) -> Option<Rollup> {
        parse_rollup(&self.read(pid, "smaps_rollup")?)
    }

    pub fn nspid(&self, pid: i32) -> Vec<i32> {
        self.read(pid, "status")
            .map(|s| parse_nspid(&s))
            .unwrap_or_default()
    }

    pub fn comm(&self, pid: i32) -> String {
        self.read(pid, "comm")
            .map(|c| c.trim_end().to_owned())
            .unwrap_or_default()
    }

    /// Its command line's arguments, lossily as text.
    pub fn args(&self, pid: i32) -> Vec<String> {
        fs::read(self.pid_file(pid, "cmdline"))
            .map(|b| {
                b.split(|&c| c == 0)
                    .filter(|a| !a.is_empty())
                    .map(|a| String::from_utf8_lossy(a).into_owned())
                    .collect()
            })
            .unwrap_or_default()
    }

    /// The value of `name` in its environment.
    pub fn env_var(&self, pid: i32, name: &str) -> Option<OsString> {
        let environ = fs::read(self.pid_file(pid, "environ")).ok()?;
        environ.split(|&b| b == 0).find_map(|kv| {
            let value = kv.strip_prefix(name.as_bytes())?.strip_prefix(b"=")?;
            Some(OsString::from_vec(value.to_vec()))
        })
    }

    /// Its working directory.
    pub fn cwd(&self, pid: i32) -> Option<PathBuf> {
        fs::read_link(self.pid_file(pid, "cwd")).ok()
    }

    /// Its children, forked by any of its threads.
    pub fn children(&self, pid: i32) -> Vec<i32> {
        let Ok(tasks) = fs::read_dir(self.pid_file(pid, "task")) else {
            return Vec::new();
        };
        let mut out = Vec::new();
        for task in tasks.flatten() {
            if let Ok(text) = fs::read_to_string(task.path().join("children")) {
                out.extend(text.split_ascii_whitespace().flat_map(str::parse::<i32>));
            }
        }
        out
    }

    /// Every process, with the uid that owns it.
    pub fn all(&self) -> Vec<(i32, u32)> {
        let Ok(entries) = fs::read_dir(&self.proc) else {
            return Vec::new();
        };
        entries
            .flatten()
            .filter_map(|e| {
                let pid = e.file_name().to_str()?.parse().ok()?;
                Some((pid, e.metadata().ok()?.uid()))
            })
            .collect()
    }

    /// Its cgroup v2 path (`/user.slice/…/x.scope`).
    pub fn cgroup_of(&self, pid: i32) -> Option<String> {
        parse_cgroup(&self.read(pid, "cgroup")?).map(str::to_owned)
    }

    fn cgroup_file(&self, cgroup: &str, name: &str) -> PathBuf {
        self.cgroup.join(cgroup.trim_start_matches('/')).join(name)
    }

    pub fn cgroup_procs(&self, cgroup: &str) -> Option<Vec<i32>> {
        let text = fs::read_to_string(self.cgroup_file(cgroup, "cgroup.procs")).ok()?;
        Some(text.split_ascii_whitespace().flat_map(str::parse).collect())
    }

    /// `memory.current`, in bytes.
    pub fn cgroup_memory(&self, cgroup: &str) -> Option<u64> {
        fs::read_to_string(self.cgroup_file(cgroup, "memory.current"))
            .ok()?
            .trim()
            .parse()
            .ok()
    }

    /// `cpu.stat`'s `usage_usec`.
    pub fn cgroup_usage_usec(&self, cgroup: &str) -> Option<u64> {
        parse_usage_usec(&fs::read_to_string(self.cgroup_file(cgroup, "cpu.stat")).ok()?)
    }

    /// The memory of the DRM clients its `/dev/dri` descriptors hold that `seen` doesn't
    /// have yet (each client counts once, however many descriptors and processes share
    /// it); `None` when it has none or the driver doesn't tell.
    pub fn gpu_memory(&self, pid: i32, seen: &mut HashSet<u64>) -> Option<u64> {
        let fds = fs::read_dir(self.pid_file(pid, "fd")).ok()?;
        let mut total = None;
        for fd in fds.flatten() {
            let dri = fs::read_link(fd.path()).is_ok_and(|t| t.starts_with("/dev/dri"));
            if !dri {
                continue;
            }
            let info = self.pid_file(pid, "fdinfo").join(fd.file_name());
            let Some((client, bytes)) = fs::read_to_string(info).ok().and_then(|t| parse_drm(&t))
            else {
                continue;
            };
            if seen.insert(client) {
                *total.get_or_insert(0) += bytes;
            }
        }
        total
    }

    /// Seconds since boot (`/proc/uptime`).
    pub fn uptime(&self) -> Option<f64> {
        fs::read_to_string(self.proc.join("uptime"))
            .ok()?
            .split_ascii_whitespace()
            .next()?
            .parse()
            .ok()
    }
}

/// Whether `a` and `b` are the same path once resolved (a missing one compares as it is).
pub(super) fn same_path(a: &Path, b: &Path) -> bool {
    let resolve = |p: &Path| p.canonicalize().unwrap_or_else(|_| p.to_owned());
    resolve(a) == resolve(b)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn stat_fields_count_from_the_last_parenthesis() {
        let line = "42 (a (b) c) S 7 42 42 0 -1 4194560 100 0 0 0 250 50 3 4 20 0 \
                    31 0 12345 1000000 900 18446744073709551615";
        assert_eq!(
            parse_stat(line),
            Some(Stat {
                ppid: 7,
                ticks: 300,
                child_ticks: 7,
                threads: 31,
                start: 12345,
                rss_pages: 900,
            })
        );
        assert_eq!(parse_stat("42 (x) S 1"), None);
    }

    #[test]
    fn rollup_gives_pss_and_private_memory() {
        let text = "55a0-7ffe ---p 00000000 00:00 0  [rollup]\nRss:  4000 kB\nPss:  \
                    3000 kB\nPss_Anon: 2000 kB\nPrivate_Clean: 100 kB\nPrivate_Dirty: \
                    1900 kB\nShared_Clean: 2000 kB\n";
        assert_eq!(
            parse_rollup(text),
            Some(Rollup {
                pss: 3000 << 10,
                uss: 2000 << 10,
            })
        );
        assert_eq!(parse_rollup("Rss: 1 kB\n"), None);
    }

    #[test]
    fn status_cgroup_and_cpu_stat() {
        assert_eq!(
            parse_nspid("Name:\tx\nNSpid:\t900\t1\nThreads:\t3\n"),
            vec![900, 1]
        );
        assert_eq!(parse_nspid("Name:\tx\n"), Vec::<i32>::new());
        assert_eq!(
            parse_cgroup("0::/user.slice/app.slice/a.scope\n"),
            Some("/user.slice/app.slice/a.scope")
        );
        assert_eq!(
            parse_usage_usec("usage_usec 1500\nuser_usec 1000\n"),
            Some(1500)
        );
    }

    #[test]
    fn drm_memory_prefers_resident_keys() {
        let new = "drm-driver:\ti915\ndrm-client-id:\t7\ndrm-total-system0:\t9 MiB\n\
                   drm-resident-system0:\t3 MiB\ndrm-resident-local0:\t1024 KiB\n";
        assert_eq!(parse_drm(new), Some((7, 4 << 20)));
        let old = "drm-driver:\tamdgpu\ndrm-client-id:\t8\ndrm-memory-vram:\t2048 KiB\n\
                   drm-memory-gtt:\t1024 KiB\n";
        assert_eq!(parse_drm(old), Some((8, 3 << 20)));
        assert_eq!(parse_drm("drm-driver:\tnvidia\n"), None);
    }
}
