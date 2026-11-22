//! droiduin: run Android apps natively on Linux/Wayland.

mod a11y;
mod audio;
mod bus_thread;
mod cds;
mod desktop;
mod display;
mod exec;
mod ffmpeg;
mod geoclue;
mod install;
mod jvm;
mod live_settings;
mod manifest;
mod mpris;
mod natives;
mod ndk;
mod run;
mod setup;
mod translate;
mod webview;

use std::{env, error::Error, process::exit};

type Result<T> = std::result::Result<T, Box<dyn Error>>;

const USAGE: &str = "usage:
  droiduin --version | -V
  droiduin clear-data <package>
  droiduin demo-window
  droiduin exec [--vm <libjvm.so>] [-J<vm-option>]... <main-class> [args...]
  droiduin install [--framework <dir>] [--vm <libjvm.so>] [-J<vm-option>]... <app.apk>
  droiduin list
  droiduin run [--framework <dir>] [--vm <libjvm.so>] [-J<vm-option>]... <package|app.apk>
  droiduin setup [--framework <dir>]
  droiduin translate [--classpath <framework.jar>] <input.apk|.jar|.dex> <output.jar>
  droiduin uninstall [--keep-data] <package>

The prefix is $DROIDUIN_ROOT (default ~/.droiduin); desktop entries and icons go to
$XDG_DATA_HOME (default ~/.local/share).

setup installs this binary to <prefix>/bin and the framework (framework.jar,
framework-res.apk, fonts/) to <prefix>/system/framework, which run and install use without
--framework. The framework comes from --framework <dir>, else ../framework beside this
binary (target/framework for a cargo build). A droiduin-hub beside this binary is installed
too, with a desktop entry.";

fn main() {
    let args: Vec<String> = env::args().skip(1).collect();
    let result = match args.first().map(String::as_str) {
        Some("--version" | "-V") => {
            println!("droiduin {}", env!("CARGO_PKG_VERSION"));
            Ok(())
        }
        // Internal: `run` starts it in the background.
        Some("cds-base") => cds::build_base(&args[1..]),
        Some("clear-data") => install::clear_data(&args[1..]),
        Some("demo-window") => display::demo::run(&args[1..]),
        Some("exec") => exec::run(&args[1..]),
        Some("exec-native") => ndk::exec::run(&args[1..]),
        Some("install") => install::install(&args[1..]),
        Some("list") => install::list(&args[1..]),
        Some("run") => run::run(&args[1..]),
        Some("setup") => setup::run(&args[1..]),
        Some("translate") => translate::run(&args[1..]),
        Some("uninstall") => install::uninstall(&args[1..]),
        _ => Err(USAGE.into()),
    };
    if let Err(e) = result {
        eprintln!("droiduin: {e}");
        exit(1);
    }
}
