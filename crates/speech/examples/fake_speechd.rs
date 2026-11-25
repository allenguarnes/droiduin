//! A fake speech-dispatcher for tests: speaks SSIP on a Unix socket, plays nothing, and logs
//! what it was asked on stdout, so tests never reach the desktop's speech-dispatcher.
//!
//! `fake_speechd <socket path>` prints `ready` once listening, then one line per request:
//! `set <SETTING> <value>` for `SET SELF` settings (client name and notifications left out),
//! `speak <text>` (SSML tags removed) and `cancel`. Voices: `fake-en` and `fake-en2` (en-US)
//! and `fake-de` (de). A message "plays" for 150 ms, or 30 s when its text contains `long`,
//! reporting BEGIN, each SSML mark, then END, or CANCELED when cancelled.

use std::{
    io::{BufRead, BufReader, Write},
    os::unix::net::{UnixListener, UnixStream},
    sync::{
        Arc, Mutex,
        atomic::{AtomicBool, AtomicU32, Ordering},
    },
    thread,
    time::{Duration, Instant},
};

#[allow(dead_code)] // the example's entry point; tests use `serve`
fn main() {
    let path = std::path::PathBuf::from(
        std::env::args()
            .nth(1)
            .expect("usage: fake_speechd <socket path>"),
    );
    let _ = std::fs::remove_file(&path);
    // Through the directory's descriptor: test paths under target/ can pass `sun_path`'s limit.
    let dir = std::fs::File::open(path.parent().expect("a directory")).expect("open dir");
    let name = path.file_name().expect("a socket name").to_string_lossy();
    let via = format!(
        "/proc/self/fd/{}/{name}",
        std::os::fd::AsRawFd::as_raw_fd(&dir)
    );
    let listener = UnixListener::bind(via).expect("bind");
    println!("ready");
    serve(listener, |line| println!("{line}"));
}

/// Serves every connection on `listener`, logging requests through `log`.
pub fn serve(listener: UnixListener, log: impl Fn(String) + Send + Sync + Clone + 'static) {
    let ids = Arc::new(AtomicU32::new(1));
    for stream in listener.incoming() {
        let Ok(stream) = stream else { continue };
        let (log, ids) = (log.clone(), ids.clone());
        thread::spawn(move || connection(stream, log, ids));
    }
}

fn connection(
    stream: UnixStream,
    log: impl Fn(String) + Send + Sync + 'static,
    ids: Arc<AtomicU32>,
) {
    let writer = Arc::new(Mutex::new(stream.try_clone().unwrap()));
    let send = |w: &Mutex<UnixStream>, text: &str| {
        let _ = w.lock().unwrap().write_all(text.as_bytes());
    };
    // The playing message's cancel flag.
    let playing: Arc<Mutex<Option<Arc<AtomicBool>>>> = Arc::new(Mutex::new(None));
    let mut reader = BufReader::new(stream);
    let mut line = String::new();
    loop {
        line.clear();
        if reader.read_line(&mut line).unwrap_or(0) == 0 {
            return;
        }
        let command = line.trim_end().to_owned();
        let upper = command.to_ascii_uppercase();
        if let Some(setting) = upper.strip_prefix("SET SELF ") {
            let name = setting.split(' ').next().unwrap_or("");
            if !["CLIENT_NAME", "NOTIFICATION"].contains(&name) {
                let value = command["SET SELF ".len() + name.len()..].trim();
                log(format!("set {name} {value}"));
            }
            send(&writer, "200 OK SET\r\n");
        } else if upper == "LIST SYNTHESIS_VOICES" {
            send(
                &writer,
                "249-fake-en\ten-US\tnone\r\n249-fake-de\tde\tnone\r\n249-fake-en2\ten-US\tnone\r\n\
                 249 OK VOICE LIST SENT\r\n",
            );
        } else if upper == "SPEAK" {
            send(&writer, "230 OK RECEIVING DATA\r\n");
            let mut text = String::new();
            loop {
                line.clear();
                if reader.read_line(&mut line).unwrap_or(0) == 0 {
                    return;
                }
                let data = line.trim_end_matches(['\r', '\n']);
                if data == "." {
                    break;
                }
                if !text.is_empty() {
                    text.push('\n');
                }
                text.push_str(data.strip_prefix('.').unwrap_or(data));
            }
            let id = ids.fetch_add(1, Ordering::Relaxed);
            send(&writer, &format!("225-{id}\r\n225 OK MESSAGE QUEUED\r\n"));
            let (plain, marks) = strip_ssml(&text);
            log(format!("speak {plain}"));
            let cancel = Arc::new(AtomicBool::new(false));
            *playing.lock().unwrap() = Some(cancel.clone());
            let writer = writer.clone();
            let length = if plain.contains("long") {
                Duration::from_secs(30)
            } else {
                Duration::from_millis(150)
            };
            thread::spawn(move || {
                let event = |code: u16, extra: &str, name: &str| {
                    send(
                        &writer,
                        &format!("{code}-{id}\r\n{code}-1\r\n{extra}{code} {name}\r\n"),
                    );
                };
                event(701, "", "BEGIN");
                for mark in marks {
                    event(700, &format!("700-{mark}\r\n"), "INDEX MARK");
                }
                let start = Instant::now();
                while start.elapsed() < length {
                    if cancel.load(Ordering::Acquire) {
                        event(703, "", "CANCELED");
                        return;
                    }
                    thread::sleep(Duration::from_millis(10));
                }
                event(702, "", "END");
            });
        } else if upper == "CANCEL SELF" {
            log("cancel".into());
            if let Some(cancel) = playing.lock().unwrap().take() {
                cancel.store(true, Ordering::Release);
            }
            send(&writer, "210 OK CANCELED\r\n");
        } else if upper == "QUIT" {
            send(&writer, "231 HAPPY HACKING\r\n");
            return;
        } else {
            send(&writer, "300 ERR UNKNOWN COMMAND\r\n");
        }
    }
}

/// `text` without SSML tags (entities decoded), and its marks' names in order.
fn strip_ssml(text: &str) -> (String, Vec<String>) {
    let mut plain = String::new();
    let mut marks = Vec::new();
    let mut rest = text;
    while let Some(open) = rest.find('<') {
        plain.push_str(&rest[..open]);
        let close = rest[open..].find('>').map_or(rest.len(), |c| open + c + 1);
        let tag = &rest[open..close];
        if let Some(name) = tag.strip_prefix("<mark name=\"") {
            marks.push(name.split('"').next().unwrap_or("").to_owned());
        }
        rest = &rest[close..];
    }
    plain.push_str(rest);
    let plain = plain
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&amp;", "&");
    (plain, marks)
}
