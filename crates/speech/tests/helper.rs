//! The helper end to end over its protocol: started through `speech::connect` with the
//! speech-dispatcher engine pointed at a fake SSIP server (`examples/fake_speechd.rs`, run in
//! this process), never the desktop's; and an engine appearing while the helper runs.

#[path = "../examples/fake_speechd.rs"]
mod fake_speechd;

use std::{
    os::unix::net::{UnixListener, UnixStream},
    path::{Path, PathBuf},
    sync::{Arc, Mutex},
    thread,
    time::Duration,
};

use speech::protocol::{self, Call, Event, Speak};

fn send(stream: &mut UnixStream, call: Call) {
    protocol::write_frame(stream, &call.encode()).unwrap();
}

fn next(stream: &mut UnixStream) -> Event {
    let mut buf = Vec::new();
    assert!(
        protocol::read_frame(stream, &mut buf).unwrap(),
        "helper hung up"
    );
    Event::decode(&buf).unwrap()
}

/// The next event that isn't a `Range`.
fn next_main(stream: &mut UnixStream) -> Event {
    loop {
        match next(stream) {
            Event::Range { .. } => {}
            e => return e,
        }
    }
}

fn speak(id: u32, text: &str, flush: bool) -> Call {
    Call::Speak(Speak {
        id,
        engine: "speechd".into(),
        flush,
        text: text.into(),
        voice: String::new(),
        language: "en-GB".into(),
        rate: 2.0,
        pitch: 1.0,
        volume: 1.0,
    })
}

#[test]
fn speaks_queues_and_flushes_through_speech_dispatcher() {
    let dir = Path::new(env!("CARGO_MANIFEST_DIR"))
        .join("../../target/speech-tests")
        .join(format!("helper-{}", std::process::id()));
    let _ = std::fs::remove_dir_all(&dir);
    std::fs::create_dir_all(&dir).unwrap();
    let socket: PathBuf = dir.join("speechd.sock");
    // Bound through the directory's descriptor: target/ paths can pass `sun_path`'s limit.
    let dir_fd = std::fs::File::open(&dir).unwrap();
    let listener = UnixListener::bind(format!(
        "/proc/self/fd/{}/speechd.sock",
        std::os::fd::AsRawFd::as_raw_fd(&dir_fd)
    ))
    .unwrap();
    let log = Arc::new(Mutex::new(Vec::<String>::new()));
    let sink = log.clone();
    thread::spawn(move || fake_speechd::serve(listener, move |l| sink.lock().unwrap().push(l)));
    // SAFETY: set before any thread reads the environment (the fake server doesn't).
    unsafe { std::env::set_var("DROIDUIN_SPEECHD_SOCKET", &socket) };

    let prefix = dir.join("prefix");
    let helper = Path::new(env!("CARGO_BIN_EXE_droiduin-speech"));
    let mut c = speech::connect::connect_with(&prefix, helper).unwrap();
    c.set_read_timeout(Some(Duration::from_secs(10))).unwrap();

    send(&mut c, Call::ListEngines { req: 1 });
    match next(&mut c) {
        Event::Engines {
            req: 1,
            default,
            engines,
        } => {
            assert_eq!(default, "speechd");
            assert_eq!(engines.len(), 1);
            assert_eq!(engines[0].label, "Droiduin System voices");
            assert!(!engines[0].capabilities.returns_audio);
        }
        e => panic!("{e:?}"),
    }
    send(
        &mut c,
        Call::ListVoices {
            req: 2,
            engine: "speechd".into(),
        },
    );
    match next(&mut c) {
        Event::Voices { req: 2, voices } => {
            let names: Vec<_> = voices.iter().map(|v| (&*v.name, &*v.locale)).collect();
            assert_eq!(
                names,
                [
                    ("fake-en", "en-US"),
                    ("fake-de", "de"),
                    ("fake-en2", "en-US")
                ]
            );
        }
        e => panic!("{e:?}"),
    }

    // Three utterances, queued: each starts and ends in order.
    for (id, text) in [(1, "One."), (2, "Two words."), (3, "Three.")] {
        send(&mut c, speak(id, text, false));
    }
    for id in 1..=3 {
        assert_eq!(next_main(&mut c), Event::Started { id });
        assert_eq!(next_main(&mut c), Event::Done { id });
    }
    // A word range in UTF-16 units of the text.
    send(&mut c, speak(4, "Hi there", false));
    assert_eq!(next(&mut c), Event::Started { id: 4 });
    assert_eq!(
        next(&mut c),
        Event::Range {
            id: 4,
            start: 0,
            end: 2,
            frame: 0
        }
    );
    assert_eq!(next_main(&mut c), Event::Done { id: 4 });

    // A flush stops the long one in progress and drops the queued one.
    send(&mut c, speak(5, "A long one.", false));
    send(&mut c, speak(6, "Queued.", false));
    assert_eq!(next_main(&mut c), Event::Started { id: 5 });
    send(&mut c, speak(7, "After.", true));
    let mut stopped = vec![next_main(&mut c), next_main(&mut c)];
    stopped.sort_by_key(|e| format!("{e:?}"));
    assert_eq!(
        stopped,
        [
            Event::Stopped {
                id: 5,
                started: true
            },
            Event::Stopped {
                id: 6,
                started: false
            },
        ]
    );
    assert_eq!(next_main(&mut c), Event::Started { id: 7 });
    assert_eq!(next_main(&mut c), Event::Done { id: 7 });

    // A hold ends on release.
    send(
        &mut c,
        Call::Hold {
            id: 8,
            engine: "speechd".into(),
            flush: false,
        },
    );
    assert_eq!(next(&mut c), Event::Started { id: 8 });
    send(&mut c, Call::Release { id: 8 });
    assert_eq!(next(&mut c), Event::Done { id: 8 });

    // An unknown engine fails at once.
    send(
        &mut c,
        Call::Hold {
            id: 9,
            engine: "none".into(),
            flush: false,
        },
    );
    assert_eq!(next(&mut c), Event::Failed { id: 9, code: -4 });

    let log = log.lock().unwrap().clone();
    // Rate 2.0 is +50; en-GB falls back to the voices' en-US.
    assert!(log.contains(&"set RATE 50".to_owned()), "{log:?}");
    assert!(log.contains(&"set LANGUAGE en-US".to_owned()), "{log:?}");
    assert!(log.contains(&"set SSML_MODE on".to_owned()), "{log:?}");
    let spoken: Vec<_> = log.iter().filter(|l| l.starts_with("speak ")).collect();
    assert_eq!(
        spoken,
        [
            "speak One.",
            "speak Two words.",
            "speak Three.",
            "speak Hi there",
            "speak A long one.",
            "speak After."
        ]
    );
    assert!(log.contains(&"cancel".to_owned()));

    // A second client reaches the same helper.
    let mut other = speech::connect::connect_with(&prefix, helper).unwrap();
    other
        .set_read_timeout(Some(Duration::from_secs(10)))
        .unwrap();
    send(&mut other, Call::ListEngines { req: 3 });
    assert!(matches!(next(&mut other), Event::Engines { req: 3, .. }));
    // The helper stays for later clients; end it (it is ours) so the test leaves nothing.
    kill_helper(&prefix);

    // An engine that appears after the helper started is listed at the next ListEngines.
    let late = dir.join("late.sock");
    // SAFETY: as above; the new helper inherits it.
    unsafe { std::env::set_var("DROIDUIN_SPEECHD_SOCKET", &late) };
    let prefix = dir.join("prefix2");
    let mut c = speech::connect::connect_with(&prefix, helper).unwrap();
    c.set_read_timeout(Some(Duration::from_secs(10))).unwrap();
    let engines = |c: &mut UnixStream, req| {
        send(c, Call::ListEngines { req });
        match next(c) {
            Event::Engines { engines, .. } => engines.into_iter().map(|e| e.id).collect::<Vec<_>>(),
            e => panic!("{e:?}"),
        }
    };
    assert!(engines(&mut c, 1).is_empty());
    let listener = UnixListener::bind(format!(
        "/proc/self/fd/{}/late.sock",
        std::os::fd::AsRawFd::as_raw_fd(&dir_fd)
    ))
    .unwrap();
    thread::spawn(move || fake_speechd::serve(listener, |_| {}));
    assert_eq!(engines(&mut c, 2), ["speechd"]);
    send(&mut c, speak(1, "Late.", false));
    assert_eq!(next_main(&mut c), Event::Started { id: 1 });
    assert_eq!(next_main(&mut c), Event::Done { id: 1 });
    kill_helper(&prefix);
    std::fs::remove_dir_all(&dir).unwrap();
}

fn kill_helper(prefix: &Path) {
    let pid = helper_pid(prefix);
    let _ = std::process::Command::new("kill")
        .arg(pid.to_string())
        .status();
}

/// The helper's pid: the process holding `<prefix>/speech.sock`'s listening socket, found as
/// the one whose command line names this prefix.
fn helper_pid(prefix: &Path) -> u32 {
    let want = prefix.to_string_lossy().into_owned();
    for entry in std::fs::read_dir("/proc").unwrap().flatten() {
        let Ok(pid) = entry.file_name().to_string_lossy().parse::<u32>() else {
            continue;
        };
        let Ok(cmdline) = std::fs::read(entry.path().join("cmdline")) else {
            continue;
        };
        let args: Vec<_> = cmdline.split(|b| *b == 0).collect();
        if args
            .first()
            .is_some_and(|a| a.ends_with(b"droiduin-speech"))
            && args.contains(&want.as_bytes())
        {
            return pid;
        }
    }
    panic!("no helper for {want}");
}
