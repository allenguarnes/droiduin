//! Accessibility node snapshots: what the framework (`droiduin.a11y.NodeWriter`) reports of
//! one `AccessibilityNodeInfo`, and the decoder of its byte encoding.
//!
//! The encoding is big-endian (`java.io.DataOutputStream`): an `i32` node count, then per
//! node the fields of [`Node`] in declaration order. Strings are an `i32` byte length (`-1`
//! for null) and UTF-8 bytes; lists are an `i32` count and their elements.

use std::io;

/// The id of the application object: the root whose children are the windows.
pub(crate) const APP: u64 = 0;
/// No node (`-1` on the wire).
pub(crate) const NONE: u64 = u64::MAX;

/// What a node is in the window hierarchy.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(crate) enum Kind {
    View,
    /// The root view of an Activity window.
    Frame,
    /// The root view of a dialog window.
    Dialog,
    /// The root view of a popup or other sub-window.
    Popup,
    Application,
}

/// `flags` bits.
pub(crate) mod flag {
    pub const CHECKABLE: u32 = 1;
    pub const CLICKABLE: u32 = 1 << 1;
    pub const EDITABLE: u32 = 1 << 2;
    pub const ENABLED: u32 = 1 << 3;
    pub const FOCUSABLE: u32 = 1 << 4;
    pub const FOCUSED: u32 = 1 << 5;
    pub const SELECTED: u32 = 1 << 6;
    pub const SCROLLABLE: u32 = 1 << 7;
    pub const PASSWORD: u32 = 1 << 8;
    pub const VISIBLE: u32 = 1 << 9;
    pub const HEADING: u32 = 1 << 10;
    pub const MULTI_LINE: u32 = 1 << 11;
    pub const TEXT_SELECTABLE: u32 = 1 << 12;
    pub const CONTENT_INVALID: u32 = 1 << 13;
    pub const CAN_OPEN_POPUP: u32 = 1 << 14;
    pub const SHOWING_HINT: u32 = 1 << 15;
    /// The node's window has window focus.
    pub const ACTIVE: u32 = 1 << 16;
    /// A modal window (dialogs).
    pub const MODAL: u32 = 1 << 17;
    pub const EXPANDED: u32 = 1 << 18;
    pub const COLLAPSED: u32 = 1 << 19;
    pub const FIELD_REQUIRED: u32 = 1 << 20;
}

/// `AccessibilityNodeInfo.RangeInfo`.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Range {
    /// `RANGE_TYPE_INT`, `_FLOAT`, `_PERCENT` or `_INDETERMINATE`.
    pub kind: i32,
    pub min: f32,
    pub max: f32,
    pub current: f32,
}

/// `RangeInfo.RANGE_TYPE_INDETERMINATE`.
pub(crate) const RANGE_INDETERMINATE: i32 = 3;

/// `AccessibilityNodeInfo.CollectionInfo`.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Collection {
    pub rows: i32,
    pub columns: i32,
    /// `SELECTION_MODE_NONE`, `_SINGLE` or `_MULTIPLE`.
    pub selection_mode: i32,
}

/// `AccessibilityNodeInfo.CollectionItemInfo`.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Item {
    pub row: i32,
    pub column: i32,
}

/// One node as the framework described it.
#[derive(Clone, Debug, PartialEq)]
pub(crate) struct Node {
    pub id: u64,
    /// [`APP`] for window roots, [`NONE`] when unknown.
    pub parent: u64,
    pub kind: Kind,
    pub flags: u32,
    /// `CHECKED_STATE_FALSE`, `_TRUE` or `_PARTIAL`.
    pub checked: i32,
    /// Bounds in window coordinates: left, top, right, bottom.
    pub bounds: [i32; 4],
    /// Selection in UTF-16 units; negative when there is none.
    pub selection: (i32, i32),
    pub input_type: i32,
    pub class_name: String,
    pub text: Option<String>,
    pub content_description: Option<String>,
    pub hint: Option<String>,
    pub state_description: Option<String>,
    /// Pane title, or the window title of a window root.
    pub title: Option<String>,
    pub view_id: Option<String>,
    pub error: Option<String>,
    pub tooltip: Option<String>,
    /// Action ids (`AccessibilityAction.getId`) and labels.
    pub actions: Vec<(i32, Option<String>)>,
    pub children: Vec<u64>,
    pub range: Option<Range>,
    pub collection: Option<Collection>,
    pub item: Option<Item>,
    pub labeled_by: u64,
    pub label_for: u64,
}

impl Node {
    pub(crate) fn has(&self, flag: u32) -> bool {
        self.flags & flag != 0
    }

    pub(crate) fn has_action(&self, id: i32) -> bool {
        self.actions.iter().any(|(a, _)| *a == id)
    }

    /// The accessible name: the content description, else the text (not a password's), else
    /// the hint of an empty editor, else a window title.
    pub(crate) fn name(&self) -> &str {
        let text = self.text.as_deref().filter(|_| !self.has(flag::PASSWORD));
        let text = text.filter(|_| !self.has(flag::EDITABLE));
        nonempty(&self.content_description)
            .or(text.filter(|t| !t.is_empty()))
            .or_else(|| nonempty(&self.title))
            .or_else(|| {
                self.has(flag::EDITABLE)
                    .then(|| nonempty(&self.hint))
                    .flatten()
            })
            .unwrap_or("")
    }

    /// The accessible description: the state description, else a tooltip, else the error.
    pub(crate) fn description(&self) -> &str {
        nonempty(&self.state_description)
            .or_else(|| nonempty(&self.tooltip))
            .or_else(|| nonempty(&self.error))
            .unwrap_or("")
    }

    /// The text interface's contents: an editor's text (empty while it shows its hint),
    /// else the node's text.
    pub(crate) fn contents(&self) -> &str {
        if self.has(flag::SHOWING_HINT) {
            return "";
        }
        self.text.as_deref().unwrap_or("")
    }
}

fn nonempty(s: &Option<String>) -> Option<&str> {
    s.as_deref().filter(|s| !s.is_empty())
}

/// Decodes a framework snapshot into its nodes.
pub(crate) fn decode(bytes: &[u8]) -> io::Result<Vec<Node>> {
    let mut r = Reader { bytes, pos: 0 };
    let count = r.len()?;
    let mut nodes = Vec::with_capacity(count);
    for _ in 0..count {
        nodes.push(r.node()?);
    }
    Ok(nodes)
}

struct Reader<'a> {
    bytes: &'a [u8],
    pos: usize,
}

impl Reader<'_> {
    fn take<const N: usize>(&mut self) -> io::Result<[u8; N]> {
        let bytes = self
            .bytes
            .get(self.pos..self.pos + N)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "truncated node snapshot"))?;
        self.pos += N;
        Ok(bytes.try_into().unwrap())
    }

    fn i32(&mut self) -> io::Result<i32> {
        Ok(i32::from_be_bytes(self.take()?))
    }

    fn f32(&mut self) -> io::Result<f32> {
        Ok(f32::from_be_bytes(self.take()?))
    }

    fn id(&mut self) -> io::Result<u64> {
        Ok(i64::from_be_bytes(self.take()?) as u64)
    }

    fn len(&mut self) -> io::Result<usize> {
        usize::try_from(self.i32()?)
            .map_err(|_| io::Error::new(io::ErrorKind::InvalidData, "negative count"))
    }

    fn str(&mut self) -> io::Result<Option<String>> {
        let len = self.i32()?;
        if len < 0 {
            return Ok(None);
        }
        let end = self.pos + len as usize;
        let bytes = self
            .bytes
            .get(self.pos..end)
            .ok_or_else(|| io::Error::new(io::ErrorKind::InvalidData, "truncated string"))?;
        self.pos = end;
        Ok(Some(String::from_utf8_lossy(bytes).into_owned()))
    }

    fn node(&mut self) -> io::Result<Node> {
        let id = self.id()?;
        let parent = self.id()?;
        let kind = match self.i32()? {
            1 => Kind::Frame,
            2 => Kind::Dialog,
            3 => Kind::Popup,
            4 => Kind::Application,
            _ => Kind::View,
        };
        let flags = self.i32()? as u32;
        let checked = self.i32()?;
        let bounds = [self.i32()?, self.i32()?, self.i32()?, self.i32()?];
        let selection = (self.i32()?, self.i32()?);
        let input_type = self.i32()?;
        let class_name = self.str()?.unwrap_or_default();
        let text = self.str()?;
        let content_description = self.str()?;
        let hint = self.str()?;
        let state_description = self.str()?;
        let title = self.str()?;
        let view_id = self.str()?;
        let error = self.str()?;
        let tooltip = self.str()?;
        let mut actions = Vec::with_capacity(self.len()?.min(64));
        for _ in 0..actions.capacity() {
            actions.push((self.i32()?, self.str()?));
        }
        let mut children = Vec::with_capacity(self.len()?.min(1 << 16));
        for _ in 0..children.capacity() {
            children.push(self.id()?);
        }
        let range_kind = self.i32()?;
        let (min, max, current) = (self.f32()?, self.f32()?, self.f32()?);
        let range = (range_kind >= 0).then_some(Range {
            kind: range_kind,
            min,
            max,
            current,
        });
        let (rows, columns, selection_mode) = (self.i32()?, self.i32()?, self.i32()?);
        let collection = (rows >= 0).then_some(Collection {
            rows,
            columns,
            selection_mode,
        });
        let (row, column) = (self.i32()?, self.i32()?);
        let item = (row >= 0).then_some(Item { row, column });
        let labeled_by = self.id()?;
        let label_for = self.id()?;
        Ok(Node {
            id,
            parent,
            kind,
            flags,
            checked,
            bounds,
            selection,
            input_type,
            class_name,
            text,
            content_description,
            hint,
            state_description,
            title,
            view_id,
            error,
            tooltip,
            actions,
            children,
            range,
            collection,
            item,
            labeled_by,
            label_for,
        })
    }
}

#[cfg(test)]
pub(crate) mod tests {
    use super::*;

    /// A plain enabled, visible view node of `class` for other modules' tests.
    pub(crate) fn node(class: &str) -> Node {
        Node {
            id: 7,
            parent: 1,
            kind: Kind::View,
            flags: flag::ENABLED | flag::VISIBLE,
            checked: 0,
            bounds: [0, 0, 10, 10],
            selection: (-1, -1),
            input_type: 0,
            class_name: class.into(),
            text: None,
            content_description: None,
            hint: None,
            state_description: None,
            title: None,
            view_id: None,
            error: None,
            tooltip: None,
            actions: Vec::new(),
            children: Vec::new(),
            range: None,
            collection: None,
            item: None,
            labeled_by: NONE,
            label_for: NONE,
        }
    }

    /// The framework encoding of plain view nodes, given as (id, parent, children).
    pub(crate) fn encode(nodes: &[(u64, u64, &[u64])]) -> Vec<u8> {
        let mut b = Vec::new();
        let i32s = |b: &mut Vec<u8>, v: &[i32]| v.iter().for_each(|v| b.extend(v.to_be_bytes()));
        i32s(&mut b, &[nodes.len() as i32]);
        for &(id, parent, children) in nodes {
            b.extend(id.to_be_bytes());
            b.extend(parent.to_be_bytes());
            i32s(
                &mut b,
                &[0, flag::ENABLED as i32, 0, 0, 0, 10, 10, -1, -1, 0],
            );
            for _ in 0..9 {
                put_str(&mut b, None);
            }
            i32s(&mut b, &[0, children.len() as i32]);
            children.iter().for_each(|c| b.extend(c.to_be_bytes()));
            i32s(&mut b, &[-1, 0, 0, 0, -1, 0, 0, -1, 0]);
            b.extend(NONE.to_be_bytes());
            b.extend(NONE.to_be_bytes());
        }
        b
    }

    fn put_str(out: &mut Vec<u8>, s: Option<&str>) {
        match s {
            Some(s) => {
                out.extend_from_slice(&(s.len() as i32).to_be_bytes());
                out.extend_from_slice(s.as_bytes());
            }
            None => out.extend_from_slice(&(-1i32).to_be_bytes()),
        }
    }

    #[test]
    fn decodes_the_framework_encoding() {
        let mut b = Vec::new();
        let i32s = |b: &mut Vec<u8>, v: &[i32]| v.iter().for_each(|v| b.extend(v.to_be_bytes()));
        i32s(&mut b, &[1]);
        b.extend(5i64.to_be_bytes());
        b.extend((-1i64).to_be_bytes());
        i32s(&mut b, &[1, (flag::ENABLED | flag::CHECKABLE) as i32, 1]);
        i32s(&mut b, &[1, 2, 30, 40, -1, -1, 0]);
        put_str(&mut b, Some("android.widget.CheckBox"));
        put_str(&mut b, Some("Wi-Fi ✓"));
        for _ in 0..7 {
            put_str(&mut b, None);
        }
        i32s(&mut b, &[1, 16]);
        put_str(&mut b, None);
        i32s(&mut b, &[2]);
        b.extend(8i64.to_be_bytes());
        b.extend(9i64.to_be_bytes());
        i32s(&mut b, &[0]);
        for f in [0f32, 100.0, 25.5] {
            b.extend(f.to_be_bytes());
        }
        i32s(&mut b, &[-1, 0, 0, 3, 0]);
        b.extend((-1i64).to_be_bytes());
        b.extend(4i64.to_be_bytes());

        let nodes = decode(&b).unwrap();
        assert_eq!(nodes.len(), 1);
        let n = &nodes[0];
        assert_eq!((n.id, n.parent, n.kind), (5, NONE, Kind::Frame));
        assert!(n.has(flag::CHECKABLE) && !n.has(flag::FOCUSED));
        assert_eq!(n.bounds, [1, 2, 30, 40]);
        assert_eq!(n.name(), "Wi-Fi ✓");
        assert_eq!(n.actions, [(16, None)]);
        assert_eq!(n.children, [8, 9]);
        assert_eq!(n.range.as_ref().map(|r| r.current), Some(25.5));
        assert_eq!(n.collection, None);
        assert_eq!(n.item, Some(Item { row: 3, column: 0 }));
        assert_eq!((n.labeled_by, n.label_for), (NONE, 4));
        assert!(decode(&b[..b.len() - 1]).is_err());
    }

    #[test]
    fn names_prefer_descriptions_and_hide_passwords() {
        let mut n = node("android.widget.EditText");
        n.flags |= flag::EDITABLE;
        n.text = Some("typed".into());
        n.hint = Some("Your name".into());
        assert_eq!(n.name(), "Your name");
        n.content_description = Some("Name".into());
        assert_eq!(n.name(), "Name");
        let mut p = node("android.widget.TextView");
        p.text = Some("secret".into());
        p.flags |= flag::PASSWORD;
        assert_eq!(p.name(), "");
        p.flags &= !flag::PASSWORD;
        assert_eq!(p.name(), "secret");
    }
}
