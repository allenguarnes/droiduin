//! Performance checks on the framework resources: lookups and XML parsing
//! never allocate (counting allocator), and `--ignored` release timings and
//! the heap the index keeps:
//! `cargo test -p apk --release --test perf -- --ignored --nocapture`.

mod common;

use std::alloc::{GlobalAlloc, Layout, System};
use std::hint::black_box;
use std::sync::atomic::{AtomicUsize, Ordering};
use std::time::{Duration, Instant};

use apk::{Config, Event, ResourceTable, XmlParser};

struct Counting;

static ALLOCS: AtomicUsize = AtomicUsize::new(0);
/// Bytes currently allocated.
static LIVE: AtomicUsize = AtomicUsize::new(0);

// SAFETY: forwards to the system allocator; only counts calls.
unsafe impl GlobalAlloc for Counting {
    unsafe fn alloc(&self, layout: Layout) -> *mut u8 {
        ALLOCS.fetch_add(1, Ordering::Relaxed);
        LIVE.fetch_add(layout.size(), Ordering::Relaxed);
        // SAFETY: same contract as the caller's.
        unsafe { System.alloc(layout) }
    }

    unsafe fn dealloc(&self, ptr: *mut u8, layout: Layout) {
        LIVE.fetch_sub(layout.size(), Ordering::Relaxed);
        // SAFETY: same contract as the caller's.
        unsafe { System.dealloc(ptr, layout) }
    }
}

#[global_allocator]
static GLOBAL: Counting = Counting;

/// Allocations made by `f` on this thread's watch (tests in this file run
/// their measured sections single-threaded via a lock).
fn allocations(f: impl FnOnce()) -> usize {
    let before = ALLOCS.load(Ordering::SeqCst);
    f();
    ALLOCS.load(Ordering::SeqCst) - before
}

static SERIAL: std::sync::Mutex<()> = std::sync::Mutex::new(());

fn device() -> Config {
    let mut c = Config {
        sdk_version: 35,
        density: Config::DENSITY_XXHIGH,
        smallest_screen_width_dp: 411,
        screen_width_dp: 411,
        screen_height_dp: 891,
        orientation: Config::ORIENTATION_PORT,
        screen_layout: Config::SCREENSIZE_NORMAL | Config::LAYOUTDIR_LTR,
        ui_mode: Config::UI_MODE_TYPE_NORMAL | Config::UI_MODE_NIGHT_NO,
        touchscreen: Config::TOUCHSCREEN_FINGER,
        ..Config::default()
    };
    c.set_locale("en-US");
    c
}

/// Every resource id of every package, in id order.
fn all_ids(t: &ResourceTable<'_>) -> Vec<u32> {
    let mut ids = Vec::new();
    for p in t.packages() {
        for ty in t.types(p.id) {
            let ty = ty.unwrap();
            ids.extend((0..ty.entry_count).map(|i| (p.id as u32) << 24 | (ty.id as u32) << 16 | i));
        }
    }
    ids
}

/// Resolves `id` the way `TypedArray` would: best entry, then its string or bag.
fn resolve(t: &ResourceTable<'_>, id: u32) -> usize {
    match t.entry(id).unwrap() {
        Some(e) => match e.value() {
            Some(v) => e
                .string(v)
                .unwrap()
                .map_or(v.data as usize, |s| s.utf16().count()),
            None => e
                .bag()
                .map_or(0, |b| b.iter().map(|i| i.value.data as usize).sum()),
        },
        None => 0,
    }
}

fn walk_xml(p: &mut XmlParser<'_>) -> usize {
    let mut n = 0;
    while p.next().unwrap() != Event::EndDocument {
        n += p.name().unwrap().map_or(0, |s| s.is_empty() as usize);
        for i in 0..p.attribute_count() {
            let a = p.attribute(i).unwrap();
            n += a.resource_id().unwrap_or(0) as usize + a.name().unwrap().is_empty() as usize;
        }
    }
    n
}

#[test]
fn lookups_and_xml_do_not_allocate() {
    if !common::have_sdk() {
        return;
    }
    let _g = SERIAL.lock().unwrap();
    let fw = common::framework_arsc();
    let mut t = ResourceTable::new(&[fw]).unwrap();
    t.set_config(&device());
    let ids = all_ids(&t);
    let n = allocations(|| {
        let sum: usize = ids.iter().map(|&id| resolve(&t, id)).sum();
        black_box(sum);
    });
    assert_eq!(n, 0, "allocations during {} lookups", ids.len());

    let manifest = common::unzip(&common::android_jar(), "AndroidManifest.xml");
    let mut p = XmlParser::new(&manifest).unwrap();
    assert_eq!(
        allocations(|| {
            black_box(walk_xml(&mut p));
        }),
        0
    );
}

fn time<T>(runs: usize, mut f: impl FnMut() -> T) -> Duration {
    (0..runs)
        .map(|_| {
            let s = Instant::now();
            black_box(f());
            s.elapsed()
        })
        .min()
        .unwrap()
}

#[test]
#[ignore = "release timings; run with --release --ignored --nocapture"]
fn timings() {
    if !common::have_sdk() {
        return;
    }
    let _g = SERIAL.lock().unwrap();
    let fw = common::framework_arsc();
    let index = time(20, || ResourceTable::new(&[fw]).unwrap());
    let before = LIVE.load(Ordering::SeqCst);
    let kept = ResourceTable::new(&[fw]).unwrap();
    let heap = LIVE.load(Ordering::SeqCst) - before;
    drop(kept);
    let mut t = ResourceTable::new(&[fw]).unwrap();
    let dev = device();
    let set_config = time(20, || t.set_config(&dev));
    let ids = all_ids(&t);
    let present: Vec<u32> = ids
        .iter()
        .copied()
        .filter(|&id| t.entry(id).unwrap().is_some())
        .collect();
    let rounds = 20;
    let lookups = time(5, || {
        let mut s = 0;
        for _ in 0..rounds {
            s += present.iter().map(|&id| resolve(&t, id)).sum::<usize>();
        }
        s
    });
    let per_lookup = lookups / (rounds * present.len()) as u32;
    let strings: Vec<u32> = present
        .iter()
        .copied()
        .filter(|id| id >> 16 & 0xff == 0x04)
        .collect();
    let string_lookups = time(5, || {
        let mut s = 0;
        for _ in 0..rounds {
            s += strings.iter().map(|&id| resolve(&t, id)).sum::<usize>();
        }
        s
    });
    let per_string = string_lookups / (rounds * strings.len()) as u32;
    let names: Vec<String> = present
        .iter()
        .step_by(97)
        .map(|&id| t.resource_name(id).unwrap().unwrap().to_string())
        .collect();
    let find = time(3, || {
        names
            .iter()
            .filter(|n| t.find(n).unwrap().is_some())
            .count()
    }) / names.len() as u32;

    let manifest = common::unzip(&common::android_jar(), "AndroidManifest.xml");
    let xml = time(20, || walk_xml(&mut XmlParser::new(&manifest).unwrap()));

    eprintln!(
        "framework resources.arsc: {:.1} MB, {} resources",
        fw.len() as f64 / 1e6,
        present.len()
    );
    eprintln!(
        "  index (ResourceTable::new): {index:?}, {} KB of heap",
        heap / 1024
    );
    eprintln!("  set_config: {set_config:?}");
    eprintln!("  lookup + resolve, all resources: {per_lookup:?} each");
    eprintln!("  lookup + resolve, strings (~100 locales each): {per_string:?} each");
    eprintln!("  find by name: {find:?} each");
    eprintln!(
        "framework AndroidManifest.xml ({} KB): full pull walk {xml:?}",
        manifest.len() / 1024
    );
}
