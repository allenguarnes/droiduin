//! A small AT-SPI client for tests: walks applications' accessibility trees on the bus at
//! `$AT_SPI_BUS_ADDRESS` (point it at a private bus, never the desktop's), runs actions and
//! listens to events, printing one line per result.
//!
//! Commands:
//! - `tree`: every application's tree, one node per line: indent, role name, quoted name,
//!   `[states]`, `bus path`; then `nodes=N ms=T`.
//! - `do <role> <name> <action>`: the first node with that role name and name runs the named
//!   action; prints `done=true|false`.
//! - `text <role> <name>`: `text=… count=… caret=…` of its Text interface.
//! - `settext <role> <name> <text>`: `EditableText.SetTextContents`; prints `done=…`.
//! - `extents <role> <name>`: `extents=x,y,w,h` in window coordinates.
//! - `listen <event>…`: registers the events with the registry, prints `listening`, then
//!   `event <class>:<member>:<detail> <d1> <d2> <path> <data>` per signal until killed.
//!
//! The tree changes while a command walks it (a node can be removed between listing it and
//! asking about it): a command that meets a gone node (`UnknownObject`) or a busy app
//! (`Timeout`) starts over from the registry, a few times.
//!
//! Spec: <https://gitlab.gnome.org/GNOME/at-spi2-core/-/tree/main/xml>.

use std::{
    env,
    fmt::Write as _,
    io::{self, Write},
    thread,
    time::{Duration, Instant},
};

use dbus_lite::{Arg, Connection, PROPERTIES, Value};

const REGISTRY: &str = "org.a11y.atspi.Registry";
const ROOT: &str = "/org/a11y/atspi/accessible/root";
const ACCESSIBLE: &str = "org.a11y.atspi.Accessible";

/// `AtspiStateType` names printed in tree lines.
const STATES: [(u32, &str); 13] = [
    (1, "active"),
    (4, "checked"),
    (7, "editable"),
    (8, "enabled"),
    (11, "focusable"),
    (12, "focused"),
    (17, "multi-line"),
    (23, "selected"),
    (25, "showing"),
    (26, "single-line"),
    (32, "indeterminate"),
    (41, "checkable"),
    (6, "defunct"),
];

type Ref = (String, String);

/// How many times a command starts over after meeting a changing tree.
const ATTEMPTS: u32 = 10;

fn main() -> io::Result<()> {
    let address = env::var("AT_SPI_BUS_ADDRESS")
        .map_err(|_| io::Error::other("AT_SPI_BUS_ADDRESS is not set"))?;
    let mut conn = Connection::open(&address)?;
    let args: Vec<String> = env::args().skip(1).collect();
    if args.first().map(String::as_str) == Some("listen") {
        return listen(&mut conn, &args[1..]);
    }
    let mut attempt = 1;
    loop {
        match command(&mut conn, &args) {
            Ok(out) => {
                print!("{out}");
                return Ok(());
            }
            Err(e) if attempt < ATTEMPTS && changing(&e) => {
                attempt += 1;
                thread::sleep(Duration::from_millis(100));
            }
            Err(e) => return Err(e),
        }
    }
}

/// Whether error `e` comes from the tree changing under the command, not from a bug.
fn changing(e: &io::Error) -> bool {
    let e = e.to_string();
    e.contains("org.freedesktop.DBus.Error.UnknownObject")
        || e.contains("org.freedesktop.DBus.Error.Timeout")
}

/// Runs a command other than `listen`; its output.
fn command(conn: &mut Connection, args: &[String]) -> io::Result<String> {
    let arg = |i: usize| args.get(i).map(String::as_str).unwrap_or("");
    let mut out = String::new();
    match arg(0) {
        "tree" => {
            let start = Instant::now();
            let mut count = 0;
            for app in children(conn, &(REGISTRY.into(), ROOT.into()))? {
                walk(conn, &app, 0, &mut |depth, line| {
                    count += 1;
                    let _ = writeln!(out, "{}{line}", "  ".repeat(depth));
                })?;
            }
            let _ = writeln!(out, "nodes={count} ms={}", start.elapsed().as_millis());
        }
        "do" => {
            let node = find(conn, arg(1), arg(2))?;
            let actions = call(conn, &node, "org.a11y.atspi.Action", "GetActions", &[])?;
            let index = match actions.first() {
                Some(Value::Array(list)) => list.iter().position(|a| {
                    matches!(a, Value::Struct(f) if f.first() == Some(&Value::Str(arg(3).into())))
                }),
                _ => None,
            }
            .ok_or_else(|| io::Error::other(format!("no action {}", arg(3))))?;
            let done = call(
                conn,
                &node,
                "org.a11y.atspi.Action",
                "DoAction",
                &[Arg::I32(index as i32)],
            )?;
            let _ = writeln!(
                out,
                "done={}",
                matches!(done.first(), Some(Value::Bool(true)))
            );
        }
        "text" => {
            let node = find(conn, arg(1), arg(2))?;
            let text = call(
                conn,
                &node,
                "org.a11y.atspi.Text",
                "GetText",
                &[Arg::I32(0), Arg::I32(-1)],
            )?;
            let count = property(conn, &node, "org.a11y.atspi.Text", "CharacterCount")?;
            let caret = property(conn, &node, "org.a11y.atspi.Text", "CaretOffset")?;
            let _ = writeln!(
                out,
                "text={} count={} caret={}",
                str_of(text.first()),
                int_of(&count),
                int_of(&caret)
            );
        }
        "settext" => {
            let node = find(conn, arg(1), arg(2))?;
            let done = call(
                conn,
                &node,
                "org.a11y.atspi.EditableText",
                "SetTextContents",
                &[Arg::Str(arg(3))],
            )?;
            let _ = writeln!(
                out,
                "done={}",
                matches!(done.first(), Some(Value::Bool(true)))
            );
        }
        "extents" => {
            let node = find(conn, arg(1), arg(2))?;
            let r = call(
                conn,
                &node,
                "org.a11y.atspi.Component",
                "GetExtents",
                &[Arg::U32(1)],
            )?;
            if let Some(Value::Struct(v)) = r.first() {
                let v: Vec<String> = v.iter().map(|v| int_of(v).to_string()).collect();
                let _ = writeln!(out, "extents={}", v.join(","));
            }
        }
        _ => {
            return Err(io::Error::other(
                "usage: atspi_probe tree|do|text|settext|extents|listen …",
            ));
        }
    }
    Ok(out)
}

/// Registers `events` and prints the signals that arrive, until killed.
fn listen(conn: &mut Connection, events: &[String]) -> io::Result<()> {
    conn.add_match("type='signal',interface='org.a11y.atspi.Event.Object'")?;
    conn.add_match("type='signal',interface='org.a11y.atspi.Event.Focus'")?;
    conn.add_match("type='signal',interface='org.a11y.atspi.Event.Window'")?;
    for event in events {
        conn.call(
            REGISTRY,
            "/org/a11y/atspi/registry",
            REGISTRY,
            "RegisterEvent",
            &[Arg::Str(event), Arg::StrArray(&[]), Arg::Str("")],
        )?;
    }
    println!("listening");
    io::stdout().flush()?;
    loop {
        for s in conn.drain_signals()? {
            let class = s.interface.rsplit('.').next().unwrap_or("");
            let b = &s.body;
            println!(
                "event {class}:{}:{} {} {} {} {}",
                s.member,
                str_of(b.first()),
                b.get(1).map_or(0, int_of),
                b.get(2).map_or(0, int_of),
                s.path.as_deref().unwrap_or(""),
                b.get(3).map_or(String::new(), |v| show(v.inner())),
            );
        }
        io::stdout().flush()?;
        thread::sleep(Duration::from_millis(20));
    }
}

fn call(
    conn: &mut Connection,
    node: &Ref,
    interface: &str,
    member: &str,
    args: &[Arg],
) -> io::Result<Vec<Value>> {
    conn.call(&node.0, &node.1, interface, member, args)
}

fn property(conn: &mut Connection, node: &Ref, interface: &str, name: &str) -> io::Result<Value> {
    let reply = call(
        conn,
        node,
        PROPERTIES,
        "Get",
        &[Arg::Str(interface), Arg::Str(name)],
    )?;
    Ok(reply
        .into_iter()
        .next()
        .map_or(Value::Int(0), |v| v.inner().clone()))
}

fn children(conn: &mut Connection, node: &Ref) -> io::Result<Vec<Ref>> {
    let reply = call(conn, node, ACCESSIBLE, "GetChildren", &[])?;
    let mut out = Vec::new();
    if let Some(Value::Array(list)) = reply.first() {
        for r in list {
            if let Value::Struct(f) = r
                && let (Some(Value::Str(bus)), Some(Value::Str(path))) = (f.first(), f.get(1))
            {
                out.push((bus.clone(), path.clone()));
            }
        }
    }
    Ok(out)
}

/// A node's tree line: role name, quoted name, states, reference.
fn describe(conn: &mut Connection, node: &Ref) -> io::Result<(String, String, String)> {
    let role = str_of(call(conn, node, ACCESSIBLE, "GetRoleName", &[])?.first());
    let name = str_of(Some(&property(conn, node, ACCESSIBLE, "Name")?));
    let mut bits = 0u64;
    if let Some(Value::Array(words)) = call(conn, node, ACCESSIBLE, "GetState", &[])?.first() {
        for (i, w) in words.iter().enumerate() {
            bits |= (int_of(w) as u64 & 0xffff_ffff) << (32 * i);
        }
    }
    let states: Vec<&str> = STATES
        .iter()
        .filter(|(s, _)| bits >> s & 1 != 0)
        .map(|&(_, n)| n)
        .collect();
    let line = format!(
        "{role} \"{name}\" [{}] {} {}",
        states.join(","),
        node.0,
        node.1
    );
    Ok((role, name, line))
}

fn walk(
    conn: &mut Connection,
    node: &Ref,
    depth: usize,
    out: &mut dyn FnMut(usize, &str),
) -> io::Result<()> {
    let (_, _, line) = describe(conn, node)?;
    out(depth, &line);
    for child in children(conn, node)? {
        walk(conn, &child, depth + 1, out)?;
    }
    Ok(())
}

/// The first node in any application with role name `role` and name `name`.
fn find(conn: &mut Connection, role: &str, name: &str) -> io::Result<Ref> {
    let mut stack = children(conn, &(REGISTRY.into(), ROOT.into()))?;
    stack.reverse();
    while let Some(node) = stack.pop() {
        let (r, n, _) = describe(conn, &node)?;
        if r == role && n == name {
            return Ok(node);
        }
        let mut kids = children(conn, &node)?;
        kids.reverse();
        stack.extend(kids);
    }
    Err(io::Error::other(format!("no {role} named \"{name}\"")))
}

fn str_of(v: Option<&Value>) -> String {
    match v.map(Value::inner) {
        Some(Value::Str(s)) => s.clone(),
        _ => String::new(),
    }
}

fn int_of(v: &Value) -> i64 {
    match v.inner() {
        Value::Int(i) => *i,
        Value::Uint(u) => *u as i64,
        Value::Bool(b) => *b as i64,
        _ => 0,
    }
}

fn show(v: &Value) -> String {
    match v {
        Value::Str(s) => format!("\"{s}\""),
        Value::Struct(f) => f.iter().map(show).collect::<Vec<_>>().join(":"),
        Value::Double(d) => d.to_string(),
        v => int_of(v).to_string(),
    }
}
