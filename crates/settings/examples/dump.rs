//! Prints the store, the host's settings, the effective values and the Material You colors.
//!
//! `cargo run -p settings --example dump [-- --watch]`. With `--watch`, prints each change
//! until interrupted.

use std::{env, path::PathBuf, sync::mpsc};

use settings::{Namespace, Snapshot, store_path, watch};

fn main() -> Result<(), Box<dyn std::error::Error>> {
    let prefix = match env::var_os("DROIDUIN_ROOT").filter(|r| !r.is_empty()) {
        Some(root) => PathBuf::from(root),
        None => PathBuf::from(env::var_os("HOME").ok_or("HOME is not set")?).join(".droiduin"),
    };
    let path = store_path(&prefix);
    let (tx, rx) = mpsc::channel();
    let (_watcher, snapshot) = watch(&path, move |s| {
        let _ = tx.send(s.clone());
    })?;
    print(&path, &snapshot);
    if env::args().any(|a| a == "--watch") {
        for next in rx {
            println!("\n--- changed ---");
            print(&path, &next);
        }
    }
    Ok(())
}

fn print(path: &std::path::Path, s: &Snapshot) {
    println!("store {}:", path.display());
    for ns in Namespace::ALL {
        for (k, v) in s.store.entries(ns) {
            println!("  {}.{k} = {v}", ns.name());
        }
    }
    println!("host: {:#?}", s.host);
    println!("effective: {:#?}", s.effective);
    match s.effective.palette() {
        Some(palette) => {
            println!("palette (seed #{:06x}):", s.effective.accent.unwrap_or(0));
            for (name, argb) in palette.named() {
                println!("  {name:<22} #{:06x}", argb & 0xff_ffff);
            }
        }
        None => println!("palette: none (no accent; framework-res defaults apply)"),
    }
    if let Some(colors) = s.effective.dynamic_colors() {
        println!("dynamic colors (contrast {}):", s.effective.contrast);
        for (name, argb) in colors.named() {
            println!("  {name:<55} #{argb:08x}");
        }
    }
}
