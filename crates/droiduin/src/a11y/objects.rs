//! The exported AT-SPI objects: the application root and one object per accessibility node,
//! answering `Accessible`, `Component`, `Action`, `Text`, `EditableText`, `Value`,
//! `Application` and their properties.
//!
//! Extents are in window coordinates: a Wayland client does not know where its window is, so
//! `SCREEN` coordinates are the window's too (best effort) and `PARENT` ones are relative to
//! the parent node. Text offsets are characters; the framework's are UTF-16 units.
//!
//! Spec: at-spi2-core `xml/*.xml`.

use std::io;

use dbus_lite::{Arg, Connection, MethodCall, PROPERTIES, Value};

use super::{
    Perform,
    node::{self, APP, Kind, Node, flag},
    roles::{self, action, role},
    text::{self, Side},
    tree::{self, Tree},
};

pub(crate) const ACCESSIBLE: &str = "org.a11y.atspi.Accessible";
const APPLICATION: &str = "org.a11y.atspi.Application";
const COMPONENT: &str = "org.a11y.atspi.Component";
const ACTION: &str = "org.a11y.atspi.Action";
const TEXT: &str = "org.a11y.atspi.Text";
const EDITABLE_TEXT: &str = "org.a11y.atspi.EditableText";
const VALUE: &str = "org.a11y.atspi.Value";

const UNKNOWN_METHOD: &str = "org.freedesktop.DBus.Error.UnknownMethod";
const UNKNOWN_OBJECT: &str = "org.freedesktop.DBus.Error.UnknownObject";
const UNKNOWN_PROPERTY: &str = "org.freedesktop.DBus.Error.UnknownProperty";
const INVALID_ARGS: &str = "org.freedesktop.DBus.Error.InvalidArgs";

/// `AtspiCoordType`.
const COORDS_PARENT: u32 = 2;
/// `AtspiComponentLayer`.
const LAYER_WIDGET: u32 = 3;
const LAYER_WINDOW: u32 = 7;
/// `AtspiRelationType`.
const RELATION_LABEL_FOR: u32 = 1;
const RELATION_LABELLED_BY: u32 = 2;
/// `RangeInfo.RANGE_TYPE_INT`.
const RANGE_INT: i32 = 0;

/// What the application root says about the app.
pub(crate) struct App {
    /// This connection's unique bus name: the bus part of every object reference.
    pub bus: String,
    /// The registry's desktop object, the root's parent.
    pub desktop: (String, String),
    pub name: String,
    pub locale: String,
    /// The id the registry assigned (`Application.Id`).
    pub id: i32,
}

fn reference<'a>(bus: &'a str, path: &'a str) -> Arg<'a> {
    Arg::Struct(vec![Arg::Str(bus), Arg::ObjectPath(path)])
}

/// The node's interfaces.
fn interfaces(n: &Node) -> Vec<&'static str> {
    if n.kind == Kind::Application {
        return vec![ACCESSIBLE, APPLICATION];
    }
    let mut out = vec![ACCESSIBLE, COMPONENT];
    if !roles::actions(n).is_empty() {
        out.push(ACTION);
    }
    if has_text(n) {
        out.push(TEXT);
    }
    if n.has(flag::EDITABLE) {
        out.push(EDITABLE_TEXT);
    }
    if n.range.is_some() {
        out.push(VALUE);
    }
    out
}

fn has_text(n: &Node) -> bool {
    n.kind == Kind::View && (n.text.is_some() || n.has(flag::EDITABLE))
}

fn int(call: &MethodCall, i: usize) -> Option<i32> {
    match call.body.get(i).map(Value::inner) {
        Some(Value::Int(v)) => Some(*v as i32),
        Some(Value::Uint(v)) => Some(*v as i32),
        _ => None,
    }
}

fn string(call: &MethodCall, i: usize) -> Option<&str> {
    match call.body.get(i).map(Value::inner) {
        Some(Value::Str(s)) => Some(s),
        _ => None,
    }
}

/// Answers a method call on an object of this app.
pub(crate) fn answer(
    conn: &mut Connection,
    tree: &mut Tree,
    app: &mut App,
    call: &MethodCall,
) -> io::Result<()> {
    let interface = call.interface.as_deref().unwrap_or("");
    if interface == "org.freedesktop.DBus.Peer" && call.member == "Ping" {
        return conn.reply(call, &[]);
    }
    let Some(id) = call.path.as_deref().and_then(tree::id_of) else {
        return conn.reply_error(call, UNKNOWN_OBJECT, "no such accessible object");
    };
    if tree.get(id).is_none() {
        if interface == ACCESSIBLE && call.member == "GetState" {
            let defunct = 1u32 << roles::state::DEFUNCT;
            return conn.reply(
                call,
                &[Arg::Array("u", vec![Arg::U32(defunct), Arg::U32(0)])],
            );
        }
        return conn.reply_error(call, UNKNOWN_OBJECT, "the object is gone");
    }
    let result = match interface {
        PROPERTIES => properties(conn, tree, app, id, call),
        ACCESSIBLE => accessible(conn, tree, app, id, call),
        COMPONENT => component(conn, tree, app, id, call),
        ACTION => action(conn, tree, id, call),
        TEXT => text_call(conn, tree, id, call),
        EDITABLE_TEXT => editable(conn, tree, id, call),
        APPLICATION if call.member == "GetLocale" => conn.reply(call, &[Arg::Str(&app.locale)]),
        _ => conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    };
    tree.remember(id);
    result
}

fn accessible(
    conn: &mut Connection,
    tree: &mut Tree,
    app: &App,
    id: u64,
    call: &MethodCall,
) -> io::Result<()> {
    let n = tree.cached(id).unwrap();
    let bus = app.bus.as_str();
    match call.member.as_str() {
        "GetChildren" => {
            let paths: Vec<String> = n.children.iter().map(|&c| tree::path(c)).collect();
            let refs = paths.iter().map(|p| reference(bus, p)).collect();
            conn.reply(call, &[Arg::Array("(so)", refs)])
        }
        "GetChildAtIndex" => {
            let child = int(call, 0)
                .and_then(|i| n.children.get(usize::try_from(i).ok()?))
                .map(|&c| tree::path(c));
            match child {
                Some(path) => conn.reply(call, &[reference(bus, &path)]),
                None => conn.reply(call, &[reference("", tree::NULL_PATH)]),
            }
        }
        "GetIndexInParent" => {
            let parent = n.parent;
            let index = if id == APP || parent == node::NONE {
                -1
            } else {
                tree.get(parent)
                    .and_then(|p| p.children.iter().position(|&c| c == id))
                    .map_or(-1, |i| i as i32)
            };
            conn.reply(call, &[Arg::I32(index)])
        }
        "GetRelationSet" => {
            let mut relations = Vec::new();
            for (kind, other) in [
                (RELATION_LABELLED_BY, n.labeled_by),
                (RELATION_LABEL_FOR, n.label_for),
            ] {
                if other != node::NONE {
                    relations.push((kind, tree::path(other)));
                }
            }
            let set = relations
                .iter()
                .map(|(kind, path)| {
                    Arg::Struct(vec![
                        Arg::U32(*kind),
                        Arg::Array("(so)", vec![reference(bus, path)]),
                    ])
                })
                .collect();
            conn.reply(call, &[Arg::Array("(ua(so))", set)])
        }
        "GetRole" => conn.reply(call, &[Arg::U32(roles::role(n))]),
        "GetRoleName" | "GetLocalizedRoleName" => {
            conn.reply(call, &[Arg::Str(roles::role_name(roles::role(n)))])
        }
        "GetState" => {
            let parent = n.parent;
            tree.ensure(&[parent]);
            // ensure() may refresh the cache and drop a node the app just removed.
            let Some(n) = tree.cached(id) else {
                return conn.reply_error(call, UNKNOWN_OBJECT, "the object is gone");
            };
            let set = roles::states(n, tree.cached(parent));
            conn.reply(
                call,
                &[Arg::Array(
                    "u",
                    vec![Arg::U32(set as u32), Arg::U32((set >> 32) as u32)],
                )],
            )
        }
        "GetAttributes" => {
            let mut attributes = vec![("toolkit", "Droiduin")];
            if !n.class_name.is_empty() {
                attributes.push(("class", &n.class_name));
            }
            if let Some(view_id) = &n.view_id {
                attributes.push(("id", view_id));
            }
            let entries = attributes
                .into_iter()
                .map(|(k, v)| Arg::Entry(Box::new((Arg::Str(k), Arg::Str(v)))))
                .collect();
            conn.reply(call, &[Arg::Array("{ss}", entries)])
        }
        "GetApplication" => conn.reply(call, &[reference(bus, tree::ROOT_PATH)]),
        "GetInterfaces" => {
            let names = interfaces(n);
            conn.reply(call, &[Arg::StrArray(&names)])
        }
        _ => conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    }
}

/// The parent object reference of node `n`, as (bus, path).
fn parent_of(n: &Node, app: &App) -> (String, String) {
    match n.parent {
        _ if n.kind == Kind::Application => app.desktop.clone(),
        node::NONE => (String::new(), tree::NULL_PATH.into()),
        parent => (app.bus.clone(), tree::path(parent)),
    }
}

fn properties(
    conn: &mut Connection,
    tree: &mut Tree,
    app: &mut App,
    id: u64,
    call: &MethodCall,
) -> io::Result<()> {
    let interface = string(call, 0).unwrap_or("");
    match call.member.as_str() {
        "Get" => {
            let name = string(call, 1).unwrap_or("");
            let label = accessible_name(tree, id);
            // ensure() may refresh the cache and drop a node the app just removed.
            let Some(n) = tree.cached(id) else {
                return conn.reply_error(call, UNKNOWN_OBJECT, "the object is gone");
            };
            let parent = parent_of(n, app);
            match property(n, app, &parent, &label, interface, name) {
                Some(value) => conn.reply(call, &[Arg::Variant(Box::new(value))]),
                None => conn.reply_error(call, UNKNOWN_PROPERTY, name),
            }
        }
        "GetAll" => {
            let label = accessible_name(tree, id);
            // ensure() may refresh the cache and drop a node the app just removed.
            let Some(n) = tree.cached(id) else {
                return conn.reply_error(call, UNKNOWN_OBJECT, "the object is gone");
            };
            let parent = parent_of(n, app);
            let names: &[&str] = match interface {
                ACCESSIBLE => &[
                    "Name",
                    "Description",
                    "Parent",
                    "ChildCount",
                    "Locale",
                    "AccessibleId",
                    "HelpText",
                ],
                APPLICATION => &["ToolkitName", "Version", "AtspiVersion", "Id"],
                ACTION => &["NActions"],
                TEXT => &["CharacterCount", "CaretOffset"],
                VALUE => &[
                    "MinimumValue",
                    "MaximumValue",
                    "MinimumIncrement",
                    "CurrentValue",
                    "Text",
                ],
                _ => &[],
            };
            let entries = names
                .iter()
                .filter_map(|&name| {
                    Some((name, property(n, app, &parent, &label, interface, name)?))
                })
                .collect();
            conn.reply(call, &[Arg::Dict(entries)])
        }
        "Set" => {
            let name = string(call, 1).unwrap_or("");
            match (interface, name, call.body.get(2).map(Value::inner)) {
                (APPLICATION, "Id", Some(Value::Int(v))) => {
                    app.id = *v as i32;
                    conn.reply(call, &[])
                }
                (VALUE, "CurrentValue", Some(Value::Double(v))) => {
                    let value = (*v as f32).to_bits() as i32;
                    perform(tree, id, action::SET_PROGRESS, value, 0, None);
                    conn.reply(call, &[])
                }
                _ => conn.reply_error(call, INVALID_ARGS, name),
            }
        }
        _ => conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    }
}

/// Roles named by their content when they have no name of their own (a Compose button
/// holding a text, a list row of labels), as AT-SPI toolkits name them.
const NAMED_FROM_CONTENT: [u32; 9] = [
    role::BUTTON,
    role::LIST_ITEM,
    role::CHECK_BOX,
    role::RADIO_BUTTON,
    role::TOGGLE_BUTTON,
    role::SWITCH,
    role::PAGE_TAB,
    role::TABLE_CELL,
    role::COMBO_BOX,
];

/// The node's accessible name: its own, else (for [`NAMED_FROM_CONTENT`] roles) the names
/// of the non-interactive descendants holding its content, two levels deep.
fn accessible_name(tree: &mut Tree, id: u64) -> String {
    let Some(n) = tree.cached(id) else {
        return String::new();
    };
    if !n.name().is_empty() || !NAMED_FROM_CONTENT.contains(&roles::role(n)) {
        return n.name().to_owned();
    }
    let mut parts = Vec::new();
    content_names(tree, id, 0, &mut parts);
    parts.join(" ")
}

fn content_names(tree: &mut Tree, id: u64, depth: u32, out: &mut Vec<String>) {
    if depth == 2 {
        return;
    }
    let children = tree
        .cached(id)
        .map(|n| n.children.clone())
        .unwrap_or_default();
    tree.ensure(&children);
    for child in children {
        let Some(n) = tree.cached(child) else {
            continue;
        };
        if n.has(flag::CLICKABLE) || n.has(flag::FOCUSABLE) || n.has(flag::EDITABLE) {
            continue;
        }
        if n.name().is_empty() {
            content_names(tree, child, depth + 1, out);
        } else {
            out.push(n.name().to_owned());
        }
    }
}

/// Property `name` of `interface` on node `n`; `label` is its accessible name.
fn property<'a>(
    n: &'a Node,
    app: &'a App,
    parent: &'a (String, String),
    label: &'a str,
    interface: &str,
    name: &str,
) -> Option<Arg<'a>> {
    Some(match (interface, name) {
        (ACCESSIBLE, "Name") if n.kind == Kind::Application => Arg::Str(&app.name),
        (ACCESSIBLE, "Name") => Arg::Str(label),
        (ACCESSIBLE, "Description") => Arg::Str(n.description()),
        (ACCESSIBLE, "Parent") => reference(&parent.0, &parent.1),
        (ACCESSIBLE, "ChildCount") => Arg::I32(n.children.len() as i32),
        (ACCESSIBLE, "Locale") => Arg::Str(&app.locale),
        (ACCESSIBLE, "AccessibleId") => Arg::Str(n.view_id.as_deref().unwrap_or("")),
        (ACCESSIBLE, "HelpText") => Arg::Str(n.tooltip.as_deref().unwrap_or("")),
        (APPLICATION, "ToolkitName") => Arg::Str("Droiduin"),
        (APPLICATION, "Version") => Arg::Str(env!("CARGO_PKG_VERSION")),
        (APPLICATION, "AtspiVersion") => Arg::Str("2.1"),
        (APPLICATION, "Id") => Arg::I32(app.id),
        (ACTION, "NActions") => Arg::I32(roles::actions(n).len() as i32),
        (TEXT, "CharacterCount") => Arg::I32(text::char_count(n.contents())),
        (TEXT, "CaretOffset") => Arg::I32(caret(n)),
        (VALUE, _) => {
            let r = n.range.as_ref()?;
            match name {
                "MinimumValue" => Arg::F64(r.min as f64),
                "MaximumValue" => Arg::F64(r.max as f64),
                "CurrentValue" => Arg::F64(r.current as f64),
                "MinimumIncrement" if r.kind == RANGE_INT => Arg::F64(1.0),
                "MinimumIncrement" => Arg::F64(((r.max - r.min) / 100.0) as f64),
                "Text" => Arg::Str(n.state_description.as_deref().unwrap_or("")),
                _ => return None,
            }
        }
        _ => return None,
    })
}

/// The caret in characters: the selection's end, -1 without one.
fn caret(n: &Node) -> i32 {
    match n.selection {
        (_, end) if end >= 0 => text::char_offset(n.contents(), end),
        _ if n.has(flag::EDITABLE) => 0,
        _ => -1,
    }
}

/// Runs an action in the app and marks the cache stale.
fn perform(tree: &Tree, id: u64, action: i32, i0: i32, i1: i32, text: Option<&str>) -> bool {
    let done = (tree.host().perform)(Perform {
        id,
        action,
        i0,
        i1,
        text,
    });
    tree::invalidate();
    done
}

/// Bounds of node `id` in `coords`, as (x, y, width, height).
fn extents(tree: &mut Tree, id: u64, coords: u32) -> (i32, i32, i32, i32) {
    let Some(n) = tree.cached(id) else {
        return (0, 0, 0, 0);
    };
    let [l, t, r, b] = n.bounds;
    let (mut x, mut y) = (l, t);
    if coords == COORDS_PARENT && n.kind == Kind::View {
        let parent = n.parent;
        if let Some(p) = tree.get(parent) {
            x -= p.bounds[0];
            y -= p.bounds[1];
        }
    }
    (x, y, r - l, b - t)
}

fn contains(n: &Node, x: i32, y: i32) -> bool {
    let [l, t, r, b] = n.bounds;
    x >= l && x < r && y >= t && y < b
}

fn component(
    conn: &mut Connection,
    tree: &mut Tree,
    app: &App,
    id: u64,
    call: &MethodCall,
) -> io::Result<()> {
    let coords = |i| int(call, i).unwrap_or(0) as u32;
    match call.member.as_str() {
        "GetExtents" => {
            let (x, y, w, h) = extents(tree, id, coords(0));
            let rect = Arg::Struct(vec![Arg::I32(x), Arg::I32(y), Arg::I32(w), Arg::I32(h)]);
            conn.reply(call, &[rect])
        }
        "GetPosition" => {
            let (x, y, _, _) = extents(tree, id, coords(0));
            conn.reply(call, &[Arg::I32(x), Arg::I32(y)])
        }
        "GetSize" => {
            let (_, _, w, h) = extents(tree, id, 1);
            conn.reply(call, &[Arg::I32(w), Arg::I32(h)])
        }
        "Contains" | "GetAccessibleAtPoint" => {
            let (mut x, mut y) = (int(call, 0).unwrap_or(0), int(call, 1).unwrap_or(0));
            if coords(2) == COORDS_PARENT {
                // Relative to the parent: back to window coordinates.
                let (px, py, _, _) = extents(tree, id, 1);
                let (rx, ry, _, _) = extents(tree, id, COORDS_PARENT);
                x += px - rx;
                y += py - ry;
            }
            if call.member == "Contains" {
                let inside = tree.cached(id).is_some_and(|n| contains(n, x, y));
                return conn.reply(call, &[Arg::Bool(inside)]);
            }
            match hit(tree, id, x, y) {
                Some(found) => {
                    let path = tree::path(found);
                    conn.reply(call, &[reference(&app.bus, &path)])
                }
                None => conn.reply(call, &[reference("", tree::NULL_PATH)]),
            }
        }
        "GetLayer" => {
            let window = tree.cached(id).is_some_and(|n| n.kind != Kind::View);
            let layer = if window { LAYER_WINDOW } else { LAYER_WIDGET };
            conn.reply(call, &[Arg::U32(layer)])
        }
        "GetAlpha" => conn.reply(call, &[Arg::F64(1.0)]),
        "GrabFocus" => {
            let done = perform(tree, id, action::FOCUS, 0, 0, None);
            conn.reply(call, &[Arg::Bool(done)])
        }
        // Windows are placed by the compositor; scrolling a node into view needs its
        // container's help, which Android does not offer without a service.
        "SetExtents" | "SetPosition" | "SetSize" | "ScrollTo" | "ScrollToPoint" => {
            conn.reply(call, &[Arg::Bool(false)])
        }
        _ => conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    }
}

/// The deepest visible descendant of `id` at window point (x, y), topmost child first.
fn hit(tree: &mut Tree, id: u64, x: i32, y: i32) -> Option<u64> {
    let mut current = id;
    if !tree.cached(current).is_some_and(|n| contains(n, x, y)) {
        return None;
    }
    loop {
        let children = tree.cached(current)?.children.clone();
        tree.ensure(&children);
        let next = children.iter().rev().copied().find(|&c| {
            tree.cached(c)
                .is_some_and(|n| n.has(flag::VISIBLE) && contains(n, x, y))
        });
        match next {
            Some(child) => current = child,
            None => return Some(current),
        }
    }
}

fn action(conn: &mut Connection, tree: &mut Tree, id: u64, call: &MethodCall) -> io::Result<()> {
    let n = tree.cached(id).unwrap();
    let actions = roles::actions(n);
    let index = int(call, 0).and_then(|i| usize::try_from(i).ok());
    let chosen = index.and_then(|i| actions.get(i)).copied();
    match call.member.as_str() {
        "GetActions" => {
            let list = actions
                .iter()
                .map(|(name, _)| Arg::Struct(vec![Arg::Str(name), Arg::Str(name), Arg::Str("")]))
                .collect();
            conn.reply(call, &[Arg::Array("(sss)", list)])
        }
        "GetName" | "GetLocalizedName" | "GetDescription" => {
            conn.reply(call, &[Arg::Str(chosen.map_or("", |(name, _)| name))])
        }
        "GetKeyBinding" => conn.reply(call, &[Arg::Str("")]),
        "DoAction" => {
            let done = match chosen {
                Some((_, action)) => perform(tree, id, action, 0, 0, None),
                None => false,
            };
            conn.reply(call, &[Arg::Bool(done)])
        }
        _ => conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    }
}

fn text_call(conn: &mut Connection, tree: &mut Tree, id: u64, call: &MethodCall) -> io::Result<()> {
    let n = tree.cached(id).unwrap();
    let contents = n.contents().to_owned();
    let (sel_start, sel_end) = n.selection;
    let caret_now = caret(n);
    let arg = |i| int(call, i).unwrap_or(0);
    let triple = |conn: &mut Connection, (s, start, end): (String, i32, i32)| {
        conn.reply(call, &[Arg::Str(&s), Arg::I32(start), Arg::I32(end)])
    };
    let no_attributes = || Arg::Array("{ss}", Vec::new());
    match call.member.as_str() {
        "GetText" => conn.reply(call, &[Arg::Str(text::slice(&contents, arg(0), arg(1)))]),
        "GetTextBeforeOffset" | "GetTextAtOffset" | "GetTextAfterOffset" => {
            let side = match call.member.as_str() {
                "GetTextBeforeOffset" => Side::Before,
                "GetTextAtOffset" => Side::At,
                _ => Side::After,
            };
            triple(conn, text::segment(&contents, arg(0), arg(1) as u32, side))
        }
        "GetStringAtOffset" => triple(conn, text::unit(&contents, arg(0), arg(1) as u32)),
        "GetCharacterAtOffset" => {
            let c = text::slice(&contents, arg(0), arg(0) + 1).chars().next();
            conn.reply(call, &[Arg::I32(c.map_or(0, |c| c as i32))])
        }
        "GetNSelections" => {
            let n = (sel_start >= 0 && sel_start != sel_end) as i32;
            conn.reply(call, &[Arg::I32(n)])
        }
        "GetSelection" => {
            let (a, b) = if sel_start >= 0 {
                let (a, b) = (sel_start.min(sel_end), sel_start.max(sel_end));
                (
                    text::char_offset(&contents, a),
                    text::char_offset(&contents, b),
                )
            } else {
                (0, 0)
            };
            conn.reply(call, &[Arg::I32(a), Arg::I32(b)])
        }
        "SetCaretOffset" | "AddSelection" | "SetSelection" | "RemoveSelection" => {
            let (start, end) = match call.member.as_str() {
                "SetCaretOffset" => (arg(0), arg(0)),
                "AddSelection" => (arg(0), arg(1)),
                "SetSelection" => (arg(1), arg(2)),
                _ => (caret_now.max(0), caret_now.max(0)),
            };
            let start = text::utf16_offset(&contents, start);
            let end = text::utf16_offset(&contents, end);
            let done = perform(tree, id, action::SET_SELECTION, start, end, None);
            conn.reply(call, &[Arg::Bool(done)])
        }
        "GetAttributes" | "GetAttributeRun" => {
            let len = text::char_count(&contents);
            conn.reply(call, &[no_attributes(), Arg::I32(0), Arg::I32(len)])
        }
        "GetDefaultAttributes" | "GetDefaultAttributeSet" => conn.reply(call, &[no_attributes()]),
        "GetAttributeValue" => conn.reply(call, &[Arg::Str("")]),
        // Glyph positions stay in the app's layout: the whole node stands for each range.
        "GetCharacterExtents" | "GetRangeExtents" => {
            let coords = if call.member == "GetCharacterExtents" {
                arg(1)
            } else {
                arg(2)
            };
            let (x, y, w, h) = extents(tree, id, coords as u32);
            conn.reply(call, &[Arg::I32(x), Arg::I32(y), Arg::I32(w), Arg::I32(h)])
        }
        "GetOffsetAtPoint" => conn.reply(call, &[Arg::I32(-1)]),
        "ScrollSubstringTo" | "ScrollSubstringToPoint" => conn.reply(call, &[Arg::Bool(false)]),
        _ => conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    }
}

fn editable(conn: &mut Connection, tree: &mut Tree, id: u64, call: &MethodCall) -> io::Result<()> {
    let contents = tree.cached(id).unwrap().contents().to_owned();
    let arg = |i| int(call, i).unwrap_or(0);
    let utf16 = |chars| text::utf16_offset(&contents, chars);
    // Replaces characters start..end with `insert`.
    let replace = |start: i32, end: i32, insert: &str| {
        let mut out = text::slice(&contents, 0, start).to_owned();
        out.push_str(insert);
        out.push_str(text::slice(&contents, end, -1));
        out
    };
    let done = match call.member.as_str() {
        "SetTextContents" => {
            let new = string(call, 0).unwrap_or("");
            perform(tree, id, action::SET_TEXT, 0, 0, Some(new))
        }
        "InsertText" => {
            let insert = string(call, 1).unwrap_or("");
            let insert = text::slice(insert, 0, arg(2));
            let new = replace(arg(0), arg(0), insert);
            perform(tree, id, action::SET_TEXT, 0, 0, Some(&new))
        }
        "DeleteText" => {
            let new = replace(arg(0), arg(1), "");
            perform(tree, id, action::SET_TEXT, 0, 0, Some(&new))
        }
        "CopyText" | "CutText" | "PasteText" => {
            let (start, end, clip) = match call.member.as_str() {
                "CopyText" => (arg(0), arg(1), action::COPY),
                "CutText" => (arg(0), arg(1), action::CUT),
                _ => (arg(0), arg(0), action::PASTE),
            };
            perform(
                tree,
                id,
                action::SET_SELECTION,
                utf16(start),
                utf16(end),
                None,
            ) && perform(tree, id, clip, 0, 0, None)
        }
        _ => return conn.reply_error(call, UNKNOWN_METHOD, &call.member),
    };
    if call.member == "CopyText" {
        conn.reply(call, &[])
    } else {
        conn.reply(call, &[Arg::Bool(done)])
    }
}

#[cfg(test)]
mod tests {
    use super::super::node::{Range, tests::node};
    use super::*;

    #[test]
    fn interfaces_follow_the_node() {
        let mut edit = node("android.widget.EditText");
        edit.flags |= flag::EDITABLE;
        edit.actions = vec![(action::CLICK, None)];
        assert_eq!(
            interfaces(&edit),
            [ACCESSIBLE, COMPONENT, ACTION, TEXT, EDITABLE_TEXT]
        );
        let mut bar = node("android.widget.ProgressBar");
        bar.range = Some(Range {
            kind: RANGE_INT,
            min: 0.0,
            max: 100.0,
            current: 40.0,
        });
        assert_eq!(interfaces(&bar), [ACCESSIBLE, COMPONENT, VALUE]);
        let mut root = node("");
        root.kind = Kind::Application;
        assert_eq!(interfaces(&root), [ACCESSIBLE, APPLICATION]);
        assert_eq!(roles::role(&root), role::APPLICATION);
    }

    #[test]
    fn caret_converts_to_characters() {
        let mut edit = node("android.widget.EditText");
        edit.flags |= flag::EDITABLE;
        edit.text = Some("😀ab".into());
        edit.selection = (3, 3);
        assert_eq!(caret(&edit), 2);
        edit.selection = (-1, -1);
        assert_eq!(caret(&edit), 0);
    }
}
