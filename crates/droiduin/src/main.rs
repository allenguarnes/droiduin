//! droiduin: run Android apps natively on Linux/Wayland.

mod display;
mod exec;
mod jvm;
mod natives;
mod run;
mod translate;

use std::{env, error::Error, process::exit};

type Result<T> = std::result::Result<T, Box<dyn Error>>;

const USAGE: &str = "usage:
  droiduin demo-window
  droiduin exec [--vm <libjvm.so>] [-J<vm-option>]... <main-class> [args...]
  droiduin run [--framework <dir>] [--vm <libjvm.so>] [-J<vm-option>]... <app.apk>
  droiduin translate <input.apk|.jar|.dex> <output.jar>";

fn main() {
    let args: Vec<String> = env::args().skip(1).collect();
    let result = match args.first().map(String::as_str) {
        Some("demo-window") => display::demo::run(&args[1..]),
        Some("exec") => exec::run(&args[1..]),
        Some("run") => run::run(&args[1..]),
        Some("translate") => translate::run(&args[1..]),
        _ => Err(USAGE.into()),
    };
    if let Err(e) = result {
        eprintln!("droiduin: {e}");
        exit(1);
    }
}
