//! A fake GeoClue2 service for tests: `fake_geoclue <bus address> [available level]` owns
//! `org.freedesktop.GeoClue2` on that bus (a private one, never the system bus), prints one
//! line per call it receives on stdout, and sends one fixed location every time a client
//! starts.
//!
//! Output lines: `ready`, then `AvailableAccuracyLevel`, `GetClient`, `Set <name>=<value>`,
//! `Start`, `Stop`, `GetAll Location`.
//!
//! The location: 48.8584, 2.2945, 12 m (5 km below the exact level), altitude 35.5 m, no
//! speed or heading (GeoClue's -1), timestamp 1700000000.25 s.
//!
//! Spec: <https://www.freedesktop.org/software/geoclue/docs/>.

use std::{
    env,
    io::{self, Write},
};

use dbus_lite::{Arg, Connection, MethodCall, PROPERTIES, Value};

const NAME: &str = "org.freedesktop.GeoClue2";
const MANAGER: &str = "org.freedesktop.GeoClue2.Manager";
const CLIENT: &str = "org.freedesktop.GeoClue2.Client";
const LOCATION: &str = "org.freedesktop.GeoClue2.Location";
const CLIENT_PATH: &str = "/org/freedesktop/GeoClue2/Client/1";
const LOCATION_PATH: &str = "/org/freedesktop/GeoClue2/Location/1";
const EXACT: u32 = 8;

fn main() -> io::Result<()> {
    let mut args = env::args().skip(1);
    let address = args
        .next()
        .expect("usage: fake_geoclue <bus address> [level]");
    let level: u32 = args.next().map_or(EXACT, |l| l.parse().expect("level"));
    let mut conn = Connection::open(&address)?;
    conn.request_name(NAME)?;
    println!("ready");
    io::stdout().flush()?;
    loop {
        let call = match conn.next_call() {
            Ok(call) => call,
            Err(e)
                if matches!(
                    e.kind(),
                    io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
                ) =>
            {
                continue;
            }
            Err(e) => return Err(e),
        };
        let first = |c: &MethodCall| match c.body.first() {
            Some(Value::Str(s)) => s.clone(),
            _ => String::new(),
        };
        match (call.interface.as_deref(), call.member.as_str()) {
            (Some(PROPERTIES), "Get") if first(&call) == MANAGER => {
                println!("AvailableAccuracyLevel");
                conn.reply(&call, &[Arg::Variant(Box::new(Arg::U32(level)))])?;
            }
            (Some(MANAGER), "GetClient") => {
                println!("GetClient");
                conn.reply(&call, &[Arg::ObjectPath(CLIENT_PATH)])?;
            }
            (Some(PROPERTIES), "Set") => {
                let name = match call.body.get(1) {
                    Some(Value::Str(s)) => s.as_str(),
                    _ => "?",
                };
                let value = match call.body.get(2).map(Value::inner) {
                    Some(Value::Str(s)) => s.clone(),
                    Some(Value::Uint(u)) => u.to_string(),
                    other => format!("{other:?}"),
                };
                println!("Set {name}={value}");
                conn.reply(&call, &[])?;
            }
            (Some(CLIENT), "Start") => {
                println!("Start");
                conn.reply(&call, &[])?;
                conn.emit(
                    None,
                    CLIENT_PATH,
                    CLIENT,
                    "LocationUpdated",
                    &[Arg::ObjectPath("/"), Arg::ObjectPath(LOCATION_PATH)],
                )?;
            }
            (Some(CLIENT), "Stop") => {
                println!("Stop");
                conn.reply(&call, &[])?;
            }
            (Some(PROPERTIES), "GetAll") if first(&call) == LOCATION => {
                println!("GetAll Location");
                let accuracy = if level >= EXACT { 12.0 } else { 5000.0 };
                conn.reply(
                    &call,
                    &[Arg::Dict(vec![
                        ("Latitude", Arg::F64(48.8584)),
                        ("Longitude", Arg::F64(2.2945)),
                        ("Accuracy", Arg::F64(accuracy)),
                        ("Altitude", Arg::F64(35.5)),
                        ("Speed", Arg::F64(-1.0)),
                        ("Heading", Arg::F64(-1.0)),
                        ("Description", Arg::Str("fake")),
                        (
                            "Timestamp",
                            Arg::Struct(vec![Arg::U64(1_700_000_000), Arg::U64(250_000)]),
                        ),
                    ])],
                )?;
            }
            _ => conn.reply_error(
                &call,
                "org.freedesktop.DBus.Error.UnknownMethod",
                &call.member,
            )?,
        }
        io::stdout().flush()?;
    }
}
