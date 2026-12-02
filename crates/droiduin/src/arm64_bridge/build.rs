//! `droiduin component build arm64-bridge`: builds the ARM translation component on this
//! computer and installs it, for the hub's Components page ("Build ARM translation") and
//! `install.sh --with-arm-translation`, which both run this command.
//!
//! The build scripts and sources are the source tree's `bridge/`, which `setup` installs to
//! the prefix (`Prefix::system_bridge`), so the installed Droiduin builds the bridge that
//! matches it without its source tree. First the tools the build runs are checked
//! ([`missing`]), each missing one named with its package for the common distributions, and
//! the network, for a first build (it downloads pinned sources, about 50 MB, and a Go
//! toolchain, about 70 MB). Then `build.sh` and `package.sh` run in the prefix's
//! `cache/arm64-bridge-build/` (one build at a time: [`LOCK`]), and the archive is installed
//! through the same checked path as the hub's "Install from file"
//! (`prefix::arm64_bridge::install`). Afterwards only the downloads
//! stay there, for the next build.
//!
//! Output: the scripts' own, with a line `== <step>` before each step (the hub shows the
//! last one as its progress). Stopping the command (SIGTERM to its process group, the hub's
//! Cancel) leaves a work directory the next build resumes from.
//!
//! `DROIDUIN_ARM_BUILD_STANDIN` (tests) names a script run in place of the build and
//! packaging, without the checks: it gets `DROIDUIN_BRIDGE_DIR` and leaves the archive in
//! its `component/`, as `package.sh` does.

use std::{
    env, fs,
    net::{TcpStream, ToSocketAddrs as _},
    path::{Path, PathBuf},
    process::Command,
    time::Duration,
};

use prefix::Prefix;

use crate::Result;

const USAGE: &str = "usage: droiduin component build arm64-bridge";

/// The work directory, in the prefix.
const WORK: &str = "cache/arm64-bridge-build";

/// Kept after a build: the downloads (and the unpacked libc++ packages, also downloads).
const KEEP: [&str; 3] = ["dl", "libcxx", LOCK];

/// Held while a build runs in the work directory.
const LOCK: &str = ".lock";

/// What the build runs, and the packages that have it: (commands, what it is, Arch, Fedora,
/// Debian and Ubuntu). The compiler links with the system linker, which clang's packages
/// bring.
const TOOLS: [Tool; 8] = [
    (
        &["clang", "clang++"],
        "the C and C++ compiler",
        "clang",
        "clang",
        "clang",
    ),
    (
        &["llvm-ar", "llvm-strip"],
        "LLVM's tools",
        "llvm",
        "llvm",
        "llvm",
    ),
    (&["make"], "make", "make", "make", "make"),
    (&["python3"], "Python 3", "python", "python3", "python3"),
    (&["zstd"], "zstd", "zstd", "zstd", "zstd"),
    (&["git"], "git", "git", "git", "git"),
    (&["curl"], "curl", "curl", "curl", "curl"),
    (&["patch"], "patch", "patch", "patch", "patch"),
];

type Tool = (
    &'static [&'static str],
    &'static str,
    &'static str,
    &'static str,
    &'static str,
);

/// Where the build downloads from first: reachable means the network works.
const NETWORK_PROBE: (&str, u16) = ("github.com", 443);

pub fn run(args: &[String]) -> Result<()> {
    match args {
        [verb, name] if verb == "build" && name == "arm64-bridge" => build(),
        _ => Err(USAGE.into()),
    }
}

fn step(what: &str) {
    println!("== {what}");
}

fn build() -> Result<()> {
    let prefix = Prefix::from_env()?;
    let work = prefix.root.join(WORK);
    let standin = env::var_os("DROIDUIN_ARM_BUILD_STANDIN").filter(|s| !s.is_empty());
    let sources = prefix.system_bridge();
    if standin.is_none() {
        step("Checking what the build needs");
        if !sources.join("build.sh").is_file() {
            return Err(format!(
                "ARM translation's build scripts are not installed ({}): run install.sh from \
                 Droiduin's source again",
                sources.display()
            )
            .into());
        }
        let missing = missing(&|c| on_path(c));
        if !missing.is_empty() {
            return Err(missing_message(&missing).into());
        }
        // shortcut: only a first build is checked; a later one with part of its downloads
        // missing fails in the download, which names what it could not get.
        if !work.join("dl").is_dir() {
            network()?;
        }
    }
    fs::create_dir_all(&work)?;
    let lock = fs::File::create(work.join(LOCK))?;
    if lock.try_lock().is_err() {
        return Err("another ARM translation build is running".into());
    }
    let component = work.join("component");
    if component.exists() {
        fs::remove_dir_all(&component)?;
    }
    // build.sh's JOBS, when the caller sets none: every CPU.
    let jobs = env::var("JOBS").unwrap_or_else(|_| {
        std::thread::available_parallelism()
            .map_or(4, |n| n.get())
            .to_string()
    });
    let script = |path: &Path| {
        let status = Command::new("sh")
            .arg(path)
            .env("DROIDUIN_BRIDGE_DIR", &work)
            .env("JOBS", &jobs)
            .status()
            .map_err(|e| format!("{}: {e}", path.display()))?;
        match status.success() {
            true => Ok(()),
            false => Err(format!("{} failed ({status})", path.display())),
        }
    };
    match &standin {
        Some(s) => {
            step("Building (stand-in)");
            script(Path::new(s))?;
        }
        None => {
            step("Downloading sources and building (a few minutes)");
            script(&sources.join("build.sh"))?;
            step("Packaging");
            script(&sources.join("package.sh"))?;
        }
    }
    let archive = archive(&component)?;
    step("Installing");
    let version = prefix::arm64_bridge::install(&prefix.arm64_bridge(), &archive)?;
    tidy(&work);
    println!("ARM translation {version} installed");
    Ok(())
}

/// The archive `package.sh` made in `dir`: its only `.tar.zst`.
fn archive(dir: &Path) -> Result<PathBuf> {
    let mut found = fs::read_dir(dir)
        .map_err(|e| format!("no component was made ({}: {e})", dir.display()))?
        .filter_map(|e| Some(e.ok()?.path()))
        .filter(|p| p.to_string_lossy().ends_with(".tar.zst"));
    match (found.next(), found.next()) {
        (Some(a), None) => Ok(a),
        _ => Err(format!("{}: not one component archive", dir.display()).into()),
    }
}

/// Removes what the build made in `work`, but the downloads.
fn tidy(work: &Path) {
    let Ok(entries) = fs::read_dir(work) else {
        return;
    };
    for path in entries.filter_map(|e| Some(e.ok()?.path())) {
        if !KEEP
            .iter()
            .any(|k| path.file_name().is_some_and(|n| n == *k))
        {
            _ = match path.is_dir() {
                true => fs::remove_dir_all(&path),
                false => fs::remove_file(&path),
            };
        }
    }
}

/// The [`TOOLS`] entries with a command `found` doesn't find.
fn missing(found: &dyn Fn(&str) -> bool) -> Vec<usize> {
    (0..TOOLS.len())
        .filter(|&i| !TOOLS[i].0.iter().all(|c| found(c)))
        .collect()
}

/// What to install for the [`TOOLS`] entries `missing`.
fn missing_message(missing: &[usize]) -> String {
    let tools = missing.iter().map(|&i| &TOOLS[i]);
    let what = tools
        .clone()
        .map(|t| format!("{} ({})", t.1, t.0.join(", ")))
        .collect::<Vec<_>>()
        .join("; ");
    let packages = |pick: fn(&Tool) -> &'static str| {
        let mut p: Vec<&str> = tools.clone().map(pick).collect();
        p.dedup();
        p.join(" ")
    };
    format!(
        "building ARM translation needs programs that are not installed: {what}. Install them \
         with your distribution's packages: on Arch, sudo pacman -S {}; on Fedora, sudo dnf \
         install {}; on Debian and Ubuntu, sudo apt install {}",
        packages(|t| t.2),
        packages(|t| t.3),
        packages(|t| t.4),
    )
}

/// Whether `command` is an executable file in a `PATH` directory.
fn on_path(command: &str) -> bool {
    use std::os::unix::fs::PermissionsExt as _;
    env::var_os("PATH").is_some_and(|path| {
        env::split_paths(&path).any(|dir| {
            fs::metadata(dir.join(command))
                .is_ok_and(|m| m.is_file() && m.permissions().mode() & 0o111 != 0)
        })
    })
}

/// Errors when the build's first download host can't be reached.
fn network() -> Result<()> {
    let (host, port) = NETWORK_PROBE;
    let reached = (host, port).to_socket_addrs().is_ok_and(|mut addrs| {
        addrs.any(|a| TcpStream::connect_timeout(&a, Duration::from_secs(10)).is_ok())
    });
    match reached {
        true => Ok(()),
        false => Err(format!(
            "no connection to {host}: building ARM translation the first time downloads its \
             sources and a Go toolchain (about 120 MB). Connect to the internet and try again"
        )
        .into()),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn names_missing_tools_with_their_packages() {
        assert!(missing(&|_| true).is_empty());
        // One command of a pair missing makes the entry missing.
        let gone = missing(&|c| !matches!(c, "clang++" | "python3" | "zstd"));
        let names: Vec<&str> = gone.iter().map(|&i| TOOLS[i].2).collect();
        assert_eq!(names, ["clang", "python", "zstd"]);
        let message = missing_message(&gone);
        assert!(
            message.contains("the C and C++ compiler (clang, clang++); Python 3 (python3)"),
            "{message}"
        );
        assert!(
            message.contains("sudo pacman -S clang python zstd;"),
            "{message}"
        );
        assert!(
            message.contains("sudo dnf install clang python3 zstd;"),
            "{message}"
        );
        assert!(
            message.ends_with("sudo apt install clang python3 zstd"),
            "{message}"
        );
    }

    #[test]
    fn finds_commands_on_path() {
        assert!(on_path("sh"));
        assert!(!on_path("droiduin-no-such-command"));
    }
}
