//! The machine's location service: where apps allowed the user's real location get it from.
//! GeoClue2 on the system bus is the only one. This module is the one answer to "is there a
//! location service" for the launcher (the framework's `droiduin.location.HostLocation`, its
//! GeoClue client), `droiduin doctor` and the hub's Privacy page.
//!
//! Without one Android's semantics hold for apps allowed the real location: location is off
//! (no enabled provider, `isLocationEnabled()` false) and they cannot turn it on. Apps allowed
//! privately get the custom location instead, which needs no service.
//!
//! `DROIDUIN_GEOCLUE_BUS` names another bus (tests); `DROIDUIN_HOST=none` without it never
//! connects.
//!
//! Spec: <https://www.freedesktop.org/software/geoclue/docs/>.

use std::{env, io};

use dbus_lite::{Arg, Connection, PROPERTIES, Value};

/// GeoClue's bus name, manager object and interface.
pub const GEOCLUE: &str = "org.freedesktop.GeoClue2";
pub const GEOCLUE_MANAGER_PATH: &str = "/org/freedesktop/GeoClue2/Manager";
pub const GEOCLUE_MANAGER: &str = "org.freedesktop.GeoClue2.Manager";

/// The bus GeoClue is on: never the system bus under `DROIDUIN_HOST=none`.
pub fn geoclue_bus() -> io::Result<Connection> {
    if let Ok(address) = env::var("DROIDUIN_GEOCLUE_BUS") {
        return Connection::open(&address);
    }
    if env::var_os("DROIDUIN_HOST").is_some_and(|v| v == "none") {
        return Err(io::Error::other(
            "DROIDUIN_HOST=none and no DROIDUIN_GEOCLUE_BUS",
        ));
    }
    let address = env::var("DBUS_SYSTEM_BUS_ADDRESS")
        .unwrap_or_else(|_| "unix:path=/var/run/dbus/system_bus_socket".into());
    Connection::open(&address)
}

/// Whether there is a location service: GeoClue running or activatable on its bus. Starts
/// nothing.
pub fn available() -> io::Result<bool> {
    geoclue_on(&mut geoclue_bus()?)
}

/// The accuracy level the location service offers (GeoClue's scale: 0 none, 4 city ... 8
/// exact), or `None` without one. Asking may activate GeoClue, which the system bus does with
/// the system's environment, not ours.
pub fn level() -> io::Result<Option<u32>> {
    let mut conn = geoclue_bus()?;
    if !geoclue_on(&mut conn)? {
        return Ok(None);
    }
    let reply = conn.call(
        GEOCLUE,
        GEOCLUE_MANAGER_PATH,
        PROPERTIES,
        "Get",
        &[
            Arg::Str(GEOCLUE_MANAGER),
            Arg::Str("AvailableAccuracyLevel"),
        ],
    )?;
    Ok(match reply.first().map(Value::inner) {
        Some(Value::Uint(level)) => Some(*level as u32),
        _ => None,
    })
}

/// Whether GeoClue's name has an owner or is activatable on `conn`.
fn geoclue_on(conn: &mut Connection) -> io::Result<bool> {
    let (bus, path) = ("org.freedesktop.DBus", "/org/freedesktop/DBus");
    let owned = conn.call(bus, path, bus, "NameHasOwner", &[Arg::Str(GEOCLUE)])?;
    if owned.first() == Some(&Value::Bool(true)) {
        return Ok(true);
    }
    let names = conn.call(bus, path, bus, "ListActivatableNames", &[])?;
    Ok(matches!(names.first(), Some(Value::Array(names))
        if names.iter().any(|n| matches!(n, Value::Str(s) if s == GEOCLUE))))
}
