//! Host location from GeoClue2 on the system bus, for `android.location`.
//!
//! One thread per process owns its own bus connection and one GeoClue client
//! (`Manager.GetClient`). The framework asks it to start the client at an accuracy level while
//! any location request is active and to stop it when none is left; each `LocationUpdated`
//! signal becomes a [`Fix`] for the framework. The client goes away with the connection when
//! the process exits.
//!
//! Consent is GeoClue's: its agent (the desktop shell) asks the user for apps it does not
//! know, by the `DesktopId` we set (`droiduin-<package>`, the app's desktop entry). `Start`
//! may wait for that answer longer than a call may block; the fixes then arrive as signals
//! anyway.
//!
//! Its bus, and whether GeoClue is there at all, are `system::location_source`'s
//! (`DROIDUIN_GEOCLUE_BUS` names another bus for tests; `DROIDUIN_HOST=none` without it never
//! connects).
//!
//! Spec: <https://www.freedesktop.org/software/geoclue/docs/>.

use std::io;

use dbus_lite::{Arg, Connection, PROPERTIES, Value};
use system::location_source::{
    GEOCLUE as NAME, GEOCLUE_MANAGER as MANAGER, GEOCLUE_MANAGER_PATH as MANAGER_PATH,
    geoclue_bus as connect,
};

use crate::bus_thread::{BusThread, Inbox};

use crate::desktop;

const CLIENT: &str = "org.freedesktop.GeoClue2.Client";
const LOCATION: &str = "org.freedesktop.GeoClue2.Location";

/// GeoClue's "unknown" for altitude (`-G_MAXDOUBLE`) is any value at or below this.
const UNKNOWN_ALTITUDE: f64 = -1e300;

/// One GeoClue location. Unknown values are `None`.
#[derive(Debug, PartialEq)]
pub(crate) struct Fix {
    pub latitude: f64,
    pub longitude: f64,
    /// Horizontal accuracy radius in meters.
    pub accuracy: f64,
    pub altitude: Option<f64>,
    /// Meters per second.
    pub speed: Option<f64>,
    /// Degrees clockwise from north.
    pub heading: Option<f64>,
    /// Unix time in milliseconds.
    pub time_ms: Option<i64>,
}

enum Request {
    Start { package: String, level: u32 },
    Stop,
}

/// The queue into the location thread.
pub(crate) struct Service(BusThread<Request>);

impl Service {
    /// Starts the thread; it connects on the first start and gives up (dropping later
    /// requests) if there is no usable bus.
    pub(crate) fn start(on_fix: impl Fn(Fix) + Send + 'static) -> io::Result<Service> {
        BusThread::spawn("geoclue", move |inbox| run(&inbox, on_fix)).map(Service)
    }

    /// Starts (or restarts at a new level) `package`'s client.
    pub(crate) fn start_client(&self, package: String, level: u32) {
        self.send(Request::Start { package, level });
    }

    pub(crate) fn stop_client(&self) {
        self.send(Request::Stop);
    }

    fn send(&self, request: Request) {
        self.0.send(request);
    }
}

/// The thread's client while it has one.
struct Client {
    conn: Connection,
    path: String,
    level: u32,
    running: bool,
}

fn run(inbox: &Inbox<Request>, on_fix: impl Fn(Fix)) {
    let mut client: Option<Client> = None;
    loop {
        while let Some(request) = inbox.next() {
            let result = match request {
                Request::Start { package, level } => start(&mut client, &package, level),
                Request::Stop => match client.as_mut() {
                    Some(c) if c.running => {
                        c.running = false;
                        c.conn.call(NAME, &c.path, CLIENT, "Stop", &[]).map(drop)
                    }
                    _ => Ok(()),
                },
            };
            if let Err(e) = result {
                eprintln!("W/droiduin: GeoClue: {e}");
            }
        }
        let Some(c) = client.as_mut() else {
            inbox.wait(None);
            continue;
        };
        loop {
            let signals = match c.conn.drain_signals() {
                Ok(signals) => signals,
                Err(e) => {
                    eprintln!("W/droiduin: GeoClue client lost, the bus went away: {e}");
                    return;
                }
            };
            if signals.is_empty() {
                break;
            }
            for signal in signals {
                if signal.member != "LocationUpdated" || !c.running {
                    continue;
                }
                let Some(Value::Str(location)) = signal.body.get(1) else {
                    continue;
                };
                let props =
                    c.conn
                        .call(NAME, location, PROPERTIES, "GetAll", &[Arg::Str(LOCATION)]);
                match props.as_deref().map(fix) {
                    Ok(Some(fix)) => on_fix(fix),
                    Ok(None) => eprintln!("W/droiduin: GeoClue location without coordinates"),
                    Err(e) => eprintln!("W/droiduin: GeoClue location not read: {e}"),
                }
            }
        }
        inbox.wait(Some(&client.as_ref().unwrap().conn));
    }
}

/// Connects and creates the client on first use, sets its level, and starts it.
fn start(client: &mut Option<Client>, package: &str, level: u32) -> io::Result<()> {
    if client.is_none() {
        let mut conn = connect()?;
        let reply = conn.call(NAME, MANAGER_PATH, MANAGER, "GetClient", &[])?;
        let Some(Value::Str(path)) = reply.into_iter().next() else {
            return Err(io::Error::other("GetClient returned no client"));
        };
        conn.add_match(&format!(
            "type='signal',sender='{NAME}',interface='{CLIENT}',member='LocationUpdated',path='{path}'"
        ))?;
        let id = desktop::app_id(package);
        set(&mut conn, &path, "DesktopId", Arg::Str(&id))?;
        *client = Some(Client {
            conn,
            path,
            level: 0,
            running: false,
        });
    }
    let c = client.as_mut().unwrap();
    if c.running && c.level == level {
        return Ok(());
    }
    if c.running {
        // The level applies from the next start.
        c.conn.call(NAME, &c.path, CLIENT, "Stop", &[])?;
        c.running = false;
    }
    if c.level != level {
        set(
            &mut c.conn,
            &c.path,
            "RequestedAccuracyLevel",
            Arg::U32(level),
        )?;
        c.level = level;
    }
    c.running = true;
    match c.conn.call(NAME, &c.path, CLIENT, "Start", &[]) {
        // The agent is still asking the user; fixes come as signals once allowed.
        Err(e)
            if matches!(
                e.kind(),
                io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
            ) =>
        {
            Ok(())
        }
        result => result.map(drop),
    }
}

fn set(conn: &mut Connection, path: &str, name: &str, value: Arg) -> io::Result<()> {
    conn.call(
        NAME,
        path,
        PROPERTIES,
        "Set",
        &[
            Arg::Str(CLIENT),
            Arg::Str(name),
            Arg::Variant(Box::new(value)),
        ],
    )
    .map(drop)
}

/// A fix from the body of `Properties.GetAll` on a GeoClue location: `a{sv}` with
/// `Latitude`, `Longitude`, `Accuracy`, `Altitude`, `Speed`, `Heading` (doubles; GeoClue
/// marks unknown altitude with `-G_MAXDOUBLE` and unknown speed and heading with -1) and
/// `Timestamp` (`(tt)` seconds and microseconds). `None` without coordinates.
fn fix(body: &[Value]) -> Option<Fix> {
    let Some(Value::Array(entries)) = body.first() else {
        return None;
    };
    let get = |key: &str| {
        entries.iter().find_map(|e| match e {
            Value::Struct(kv) if kv.first() == Some(&Value::Str(key.into())) => {
                kv.get(1).map(Value::inner)
            }
            _ => None,
        })
    };
    let double = |key: &str| match get(key) {
        Some(Value::Double(d)) => Some(*d),
        _ => None,
    };
    let time_ms = match get("Timestamp") {
        Some(Value::Struct(f)) => match (f.first(), f.get(1)) {
            (Some(Value::Uint(s)), Some(Value::Uint(us))) if *s > 0 => {
                Some(*s as i64 * 1000 + *us as i64 / 1000)
            }
            _ => None,
        },
        _ => None,
    };
    Some(Fix {
        latitude: double("Latitude")?,
        longitude: double("Longitude")?,
        accuracy: double("Accuracy").unwrap_or(0.0).max(0.0),
        altitude: double("Altitude").filter(|&a| a > UNKNOWN_ALTITUDE),
        speed: double("Speed").filter(|&s| s >= 0.0),
        heading: double("Heading").filter(|&h| h >= 0.0),
        time_ms,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn entry(key: &str, value: Value) -> Value {
        Value::Struct(vec![
            Value::Str(key.into()),
            Value::Variant(Box::new(value)),
        ])
    }

    #[test]
    fn maps_location_properties() {
        let body = [Value::Array(vec![
            entry("Latitude", Value::Double(48.8584)),
            entry("Longitude", Value::Double(2.2945)),
            entry("Accuracy", Value::Double(12.0)),
            entry("Altitude", Value::Double(35.5)),
            entry("Speed", Value::Double(3.0)),
            entry("Heading", Value::Double(90.0)),
            entry("Description", Value::Str("x".into())),
            entry(
                "Timestamp",
                Value::Struct(vec![Value::Uint(1_700_000_000), Value::Uint(250_000)]),
            ),
        ])];
        assert_eq!(
            fix(&body),
            Some(Fix {
                latitude: 48.8584,
                longitude: 2.2945,
                accuracy: 12.0,
                altitude: Some(35.5),
                speed: Some(3.0),
                heading: Some(90.0),
                time_ms: Some(1_700_000_000_250),
            })
        );
    }

    #[test]
    fn unknown_values_are_none() {
        let body = [Value::Array(vec![
            entry("Latitude", Value::Double(-33.9)),
            entry("Longitude", Value::Double(151.2)),
            entry("Accuracy", Value::Double(5000.0)),
            entry("Altitude", Value::Double(-f64::MAX)),
            entry("Speed", Value::Double(-1.0)),
            entry("Heading", Value::Double(-1.0)),
            entry(
                "Timestamp",
                Value::Struct(vec![Value::Uint(0), Value::Uint(0)]),
            ),
        ])];
        let fix = fix(&body).unwrap();
        assert_eq!((fix.altitude, fix.speed, fix.heading), (None, None, None));
        assert_eq!(fix.time_ms, None);
        assert_eq!(fix.accuracy, 5000.0);
    }

    #[test]
    fn needs_coordinates() {
        let body = [Value::Array(vec![entry("Accuracy", Value::Double(1.0))])];
        assert_eq!(fix(&body), None);
        assert_eq!(fix(&[]), None);
    }
}
