//! A client of SSIP, speech-dispatcher's text protocol (speech-dispatcher manual, "SSIP"):
//! commands and their replies, `SPEAK` data, and the asynchronous event notifications. Only
//! the protocol is spoken; libspeechd is not used.
//!
//! Lines end in CRLF. A reply is lines `NNN-data` then a final `NNN text`; codes 2xx are
//! success, 3xx/4xx/5xx errors, 7xx event notifications, which arrive at any time (between a
//! command and its reply included) as `7NN-<message id>`, `7NN-<client id>`, for 700 the
//! `7NN-<index mark name>`, then `7NN <EVENT>`.

use std::{
    collections::VecDeque,
    io::{self, BufRead, BufReader, Write},
    os::unix::net::UnixStream,
    path::Path,
    time::{Duration, Instant},
};

/// How long [`Connection::next_event`] waits for each read; also the step of command waits.
const POLL: Duration = Duration::from_millis(50);
/// How long a command waits for its reply.
const REPLY_TIMEOUT: Duration = Duration::from_secs(10);

/// One complete message: its code, data lines and final text.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Message {
    pub code: u16,
    pub data: Vec<String>,
    pub text: String,
}

/// An event notification about a message.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Notification {
    Begin(u32),
    End(u32),
    Cancel(u32),
    /// The message reached `<mark name="..."/>`.
    Mark(u32, String),
    Pause(u32),
    Resume(u32),
}

impl Notification {
    fn from(message: &Message) -> Option<Notification> {
        let id = message.data.first()?.trim().parse().ok()?;
        Some(match message.code {
            700 => Notification::Mark(id, message.data.get(2)?.clone()),
            701 => Notification::Begin(id),
            702 => Notification::End(id),
            703 => Notification::Cancel(id),
            704 => Notification::Pause(id),
            705 => Notification::Resume(id),
            _ => return None,
        })
    }
}

pub struct Connection {
    writer: UnixStream,
    reader: BufReader<UnixStream>,
    /// A line read in part before a read timed out.
    line: Vec<u8>,
    /// The lines so far of a message not yet complete.
    pending: Vec<(u16, String)>,
    events: VecDeque<Notification>,
}

impl Connection {
    pub fn open(path: &Path) -> io::Result<Connection> {
        // Through the directory's descriptor: no `sun_path` limit on the directory.
        let stream = match (path.parent(), path.file_name()) {
            (Some(dir), Some(name)) if path.as_os_str().len() >= 100 => {
                let dir = std::fs::File::open(dir)?;
                let mut via = std::path::PathBuf::from(format!(
                    "/proc/self/fd/{}",
                    std::os::fd::AsRawFd::as_raw_fd(&dir)
                ));
                via.push(name);
                UnixStream::connect(via)?
            }
            _ => UnixStream::connect(path)?,
        };
        Connection::from_stream(stream)
    }

    fn from_stream(writer: UnixStream) -> io::Result<Connection> {
        writer.set_write_timeout(Some(REPLY_TIMEOUT))?;
        let reader = writer.try_clone()?;
        reader.set_read_timeout(Some(POLL))?;
        Ok(Connection {
            writer,
            reader: BufReader::new(reader),
            line: Vec::new(),
            pending: Vec::new(),
            events: VecDeque::new(),
        })
    }

    /// Sends `command`; its reply, an error for a non-2xx one.
    pub fn command(&mut self, command: &str) -> io::Result<Message> {
        self.writer.write_all(format!("{command}\r\n").as_bytes())?;
        self.reply(command)
    }

    /// Speaks `text` (`SPEAK`, then the text with lines starting with `.` escaped); the new
    /// message's id.
    pub fn speak(&mut self, text: &str) -> io::Result<u32> {
        self.command("SPEAK")?;
        let mut data = String::with_capacity(text.len() + 8);
        for line in text.split('\n') {
            let line = line.strip_suffix('\r').unwrap_or(line);
            if line.starts_with('.') {
                data.push('.');
            }
            data.push_str(line);
            data.push_str("\r\n");
        }
        data.push_str(".\r\n");
        self.writer.write_all(data.as_bytes())?;
        let reply = self.reply("SPEAK data")?;
        reply
            .data
            .first()
            .and_then(|id| id.trim().parse().ok())
            .ok_or_else(|| io::Error::other(format!("no message id in {reply:?}")))
    }

    /// The next notification, waiting at most one poll step.
    pub fn next_event(&mut self) -> io::Result<Option<Notification>> {
        if let Some(event) = self.events.pop_front() {
            return Ok(Some(event));
        }
        match self.read_message()? {
            Some(m) if m.code / 100 == 7 => Ok(Notification::from(&m)),
            Some(m) => Err(io::Error::other(format!("unexpected reply {m:?}"))),
            None => Ok(None),
        }
    }

    /// The reply to `what`, queueing notifications that come first.
    fn reply(&mut self, what: &str) -> io::Result<Message> {
        let deadline = Instant::now() + REPLY_TIMEOUT;
        loop {
            match self.read_message()? {
                Some(m) if m.code / 100 == 7 => self.events.extend(Notification::from(&m)),
                Some(m) if m.code / 100 == 2 => return Ok(m),
                Some(m) => {
                    return Err(io::Error::other(format!("{what}: {} {}", m.code, m.text)));
                }
                None if Instant::now() >= deadline => {
                    return Err(io::Error::new(
                        io::ErrorKind::TimedOut,
                        format!("{what}: no reply"),
                    ));
                }
                None => {}
            }
        }
    }

    /// A complete message, or `None` when a poll step passed without one.
    fn read_message(&mut self) -> io::Result<Option<Message>> {
        loop {
            match self.reader.read_until(b'\n', &mut self.line) {
                Ok(0) => return Err(io::ErrorKind::UnexpectedEof.into()),
                Ok(_) if !self.line.ends_with(b"\n") => {
                    return Err(io::ErrorKind::UnexpectedEof.into());
                }
                Ok(_) => {}
                Err(e)
                    if matches!(
                        e.kind(),
                        io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
                    ) =>
                {
                    return Ok(None);
                }
                Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
                Err(e) => return Err(e),
            }
            let line = String::from_utf8_lossy(&self.line).into_owned();
            self.line.clear();
            let (code, last, text) = parse_line(&line)?;
            self.pending.push((code, text));
            if last {
                let (code, text) = self.pending.pop().unwrap();
                let data = self.pending.drain(..).map(|(_, t)| t).collect();
                return Ok(Some(Message { code, data, text }));
            }
        }
    }
}

/// `NNN-text` or `NNN text`: the code, whether it is the last line, and the text.
fn parse_line(line: &str) -> io::Result<(u16, bool, String)> {
    let line = line.trim_end_matches(['\r', '\n']);
    let malformed = || io::Error::new(io::ErrorKind::InvalidData, format!("SSIP line {line:?}"));
    let code = line
        .get(..3)
        .and_then(|c| c.parse().ok())
        .ok_or_else(malformed)?;
    let last = match line.as_bytes().get(3) {
        Some(b' ') | None => true,
        Some(b'-') => false,
        _ => return Err(malformed()),
    };
    Ok((code, last, line.get(4..).unwrap_or("").to_owned()))
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::{io::Read as _, thread};

    #[test]
    fn lines_parse() {
        assert_eq!(parse_line("225-21\r\n").unwrap(), (225, false, "21".into()));
        assert_eq!(
            parse_line("225 OK MESSAGE QUEUED\r\n").unwrap(),
            (225, true, "OK MESSAGE QUEUED".into())
        );
        assert!(parse_line("OK\r\n").is_err());
        assert!(parse_line("2x5 OK\r\n").is_err());
    }

    #[test]
    fn notifications_parse() {
        let m = |code, data: &[&str]| Message {
            code,
            data: data.iter().map(|s| (*s).to_owned()).collect(),
            text: String::new(),
        };
        assert_eq!(
            Notification::from(&m(701, &["12", "3"])),
            Some(Notification::Begin(12))
        );
        assert_eq!(
            Notification::from(&m(700, &["12", "3", "w0_5"])),
            Some(Notification::Mark(12, "w0_5".into()))
        );
        assert_eq!(
            Notification::from(&m(703, &["4", "3"])),
            Some(Notification::Cancel(4))
        );
        assert_eq!(Notification::from(&m(702, &[])), None);
    }

    /// Events before a reply are kept for `next_event`; SPEAK data is dot-escaped.
    #[test]
    fn speak_queues_interleaved_events() {
        let (ours, mut theirs) = UnixStream::pair().unwrap();
        let server = thread::spawn(move || {
            let mut got = Vec::new();
            theirs
                .write_all(b"230 OK RECEIVING DATA\r\n")
                .and_then(|()| {
                    theirs.write_all(
                        b"702-3\r\n702-1\r\n702 END\r\n225-4\r\n225 OK MESSAGE QUEUED\r\n\
                          701-4\r\n701-1\r\n701 BEGIN\r\n",
                    )
                })
                .unwrap();
            theirs.shutdown(std::net::Shutdown::Write).unwrap();
            theirs.read_to_end(&mut got).unwrap();
            got
        });
        let mut c = Connection::from_stream(ours).unwrap();
        assert_eq!(c.speak("a\n.b").unwrap(), 4);
        assert_eq!(c.next_event().unwrap(), Some(Notification::End(3)));
        assert_eq!(c.next_event().unwrap(), Some(Notification::Begin(4)));
        drop(c);
        let sent = server.join().unwrap();
        assert_eq!(sent, b"SPEAK\r\na\r\n..b\r\n.\r\n");
    }
}
