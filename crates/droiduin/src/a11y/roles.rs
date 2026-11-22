//! AT-SPI roles, states and actions of Android accessibility nodes.
//!
//! Roles come from the window kind, then from widget classes Android apps and Compose report
//! (`getAccessibilityClassName`), then from what the node can do (collections, ranges,
//! editors, checkables, clickables). Layout classes say nothing, so they fall through to the
//! node's facts. States map `AccessibilityNodeInfo` flags one to one where AT-SPI has a match.
//!
//! Spec: `atspi-constants.h` (`AtspiRole`, `AtspiStateType`) of at-spi2-core.

use super::node::{Kind, Node, RANGE_INDETERMINATE, flag};

/// `AtspiRole` values used here.
pub(crate) mod role {
    pub const CHECK_BOX: u32 = 7;
    pub const COMBO_BOX: u32 = 11;
    pub const DIALOG: u32 = 16;
    pub const FRAME: u32 = 23;
    pub const IMAGE: u32 = 27;
    pub const LABEL: u32 = 29;
    pub const LIST: u32 = 31;
    pub const LIST_ITEM: u32 = 32;
    pub const PAGE_TAB: u32 = 37;
    pub const PAGE_TAB_LIST: u32 = 38;
    pub const PANEL: u32 = 39;
    pub const PASSWORD_TEXT: u32 = 40;
    pub const PROGRESS_BAR: u32 = 42;
    pub const BUTTON: u32 = 43;
    pub const RADIO_BUTTON: u32 = 44;
    pub const SCROLL_PANE: u32 = 49;
    pub const SLIDER: u32 = 51;
    pub const TABLE: u32 = 55;
    pub const TABLE_CELL: u32 = 56;
    pub const TOGGLE_BUTTON: u32 = 62;
    pub const TOOL_BAR: u32 = 63;
    pub const WINDOW: u32 = 69;
    pub const APPLICATION: u32 = 75;
    pub const ENTRY: u32 = 79;
    pub const HEADING: u32 = 83;
    pub const DOCUMENT_WEB: u32 = 95;
    pub const SWITCH: u32 = 130;
}

/// `AtspiStateType` values used here.
pub(crate) mod state {
    pub const ACTIVE: u32 = 1;
    pub const CHECKED: u32 = 4;
    pub const COLLAPSED: u32 = 5;
    pub const DEFUNCT: u32 = 6;
    pub const EDITABLE: u32 = 7;
    pub const ENABLED: u32 = 8;
    pub const EXPANDABLE: u32 = 9;
    pub const EXPANDED: u32 = 10;
    pub const FOCUSABLE: u32 = 11;
    pub const FOCUSED: u32 = 12;
    pub const HAS_TOOLTIP: u32 = 13;
    pub const MODAL: u32 = 16;
    pub const MULTI_LINE: u32 = 17;
    pub const MULTISELECTABLE: u32 = 18;
    pub const SELECTABLE: u32 = 22;
    pub const SELECTED: u32 = 23;
    pub const SENSITIVE: u32 = 24;
    pub const SHOWING: u32 = 25;
    pub const SINGLE_LINE: u32 = 26;
    pub const VISIBLE: u32 = 30;
    pub const INDETERMINATE: u32 = 32;
    pub const REQUIRED: u32 = 33;
    pub const INVALID_ENTRY: u32 = 36;
    pub const SELECTABLE_TEXT: u32 = 38;
    pub const CHECKABLE: u32 = 41;
    pub const HAS_POPUP: u32 = 42;
    pub const READ_ONLY: u32 = 43;
}

/// `AccessibilityNodeInfo` standard action ids.
pub(crate) mod action {
    pub const FOCUS: i32 = 1;
    pub const SELECT: i32 = 4;
    pub const CLICK: i32 = 16;
    pub const LONG_CLICK: i32 = 32;
    pub const SCROLL_FORWARD: i32 = 4096;
    pub const SCROLL_BACKWARD: i32 = 8192;
    pub const COPY: i32 = 16384;
    pub const PASTE: i32 = 32768;
    pub const CUT: i32 = 65536;
    pub const SET_SELECTION: i32 = 131072;
    pub const EXPAND: i32 = 262144;
    pub const COLLAPSE: i32 = 524288;
    pub const DISMISS: i32 = 1048576;
    pub const SET_TEXT: i32 = 2097152;
    /// `android.R.id.accessibilityActionSetProgress`.
    pub const SET_PROGRESS: i32 = 0x0102003d;
}

/// The node's AT-SPI role.
pub(crate) fn role(node: &Node) -> u32 {
    match node.kind {
        Kind::Application => return role::APPLICATION,
        Kind::Frame => return role::FRAME,
        Kind::Dialog => return role::DIALOG,
        Kind::Popup => return role::WINDOW,
        Kind::View => {}
    }
    let class = node.class_name.rsplit(['.', '$']).next().unwrap_or("");
    if node.has(flag::HEADING) && !node.has(flag::CLICKABLE) {
        return role::HEADING;
    }
    if let Some(role) = widget_role(class, node) {
        return role;
    }
    if let Some(c) = &node.collection {
        return if c.rows > 1 && c.columns > 1 {
            role::TABLE
        } else {
            role::LIST
        };
    }
    if node.item.is_some() {
        return role::LIST_ITEM;
    }
    if let Some(range) = &node.range {
        // Adjustable ranges are sliders; the rest only report progress.
        return if range.kind != RANGE_INDETERMINATE && node.has_action(action::SET_PROGRESS) {
            role::SLIDER
        } else {
            role::PROGRESS_BAR
        };
    }
    if node.has(flag::EDITABLE) {
        return entry(node);
    }
    if node.has(flag::CHECKABLE) {
        return role::CHECK_BOX;
    }
    if node.has(flag::CLICKABLE) || node.has_action(action::CLICK) {
        return role::BUTTON;
    }
    if node.text.as_deref().is_some_and(|t| !t.is_empty()) {
        return role::LABEL;
    }
    if node.has(flag::SCROLLABLE) {
        return role::SCROLL_PANE;
    }
    role::PANEL
}

fn entry(node: &Node) -> u32 {
    if node.has(flag::PASSWORD) {
        role::PASSWORD_TEXT
    } else {
        role::ENTRY
    }
}

/// Roles of the widget classes (simple names) apps and toolkits report. Matched by suffix so
/// AppCompat and Material subclasses (`AppCompatCheckBox`, `MaterialButton`) map too.
fn widget_role(class: &str, node: &Node) -> Option<u32> {
    const SUFFIXES: [(&str, u32); 22] = [
        ("CheckBox", role::CHECK_BOX),
        ("RadioButton", role::RADIO_BUTTON),
        ("ToggleButton", role::TOGGLE_BUTTON),
        ("Switch", role::SWITCH),
        ("SwitchCompat", role::SWITCH),
        ("SwitchMaterial", role::SWITCH),
        ("EditText", role::ENTRY),
        ("AutoCompleteTextView", role::ENTRY),
        ("Button", role::BUTTON),
        ("Chip", role::BUTTON),
        ("SeekBar", role::SLIDER),
        ("RatingBar", role::SLIDER),
        ("ProgressBar", role::PROGRESS_BAR),
        ("Spinner", role::COMBO_BOX),
        ("ImageView", role::IMAGE),
        ("ListView", role::LIST),
        ("RecyclerView", role::LIST),
        ("ScrollView", role::SCROLL_PANE),
        ("TabWidget", role::PAGE_TAB_LIST),
        ("TabLayout", role::PAGE_TAB_LIST),
        ("Toolbar", role::TOOL_BAR),
        ("WebView", role::DOCUMENT_WEB),
    ];
    let role = match class {
        "GridView" => role::TABLE,
        "TabView" => role::PAGE_TAB,
        // Plain text views: a label, unless an app made one clickable or editable.
        "TextView" | "CheckedTextView" if node.has(flag::EDITABLE) => entry(node),
        "TextView" if node.has(flag::CLICKABLE) && node.item.is_none() => role::BUTTON,
        "TextView" if node.item.is_none() => role::LABEL,
        "CheckedTextView" if node.has(flag::CHECKABLE) => role::CHECK_BOX,
        _ => SUFFIXES
            .iter()
            .find(|(suffix, _)| class.ends_with(suffix))
            .map(|&(_, role)| role)?,
    };
    Some(match role {
        role::ENTRY => entry(node),
        // Clickable images are buttons to the user (Compose `Image(onClick)`, icon views).
        role::IMAGE if node.has(flag::CLICKABLE) => role::BUTTON,
        role => role,
    })
}

/// `GetRoleName`: at-spi2-core's role names.
pub(crate) fn role_name(role: u32) -> &'static str {
    match role {
        role::CHECK_BOX => "check box",
        role::COMBO_BOX => "combo box",
        role::DIALOG => "dialog",
        role::FRAME => "frame",
        role::IMAGE => "image",
        role::LABEL => "label",
        role::LIST => "list",
        role::LIST_ITEM => "list item",
        role::PAGE_TAB => "page tab",
        role::PAGE_TAB_LIST => "page tab list",
        role::PANEL => "panel",
        role::PASSWORD_TEXT => "password text",
        role::PROGRESS_BAR => "progress bar",
        role::BUTTON => "push button",
        role::RADIO_BUTTON => "radio button",
        role::SCROLL_PANE => "scroll pane",
        role::SLIDER => "slider",
        role::TABLE => "table",
        role::TABLE_CELL => "table cell",
        role::TOGGLE_BUTTON => "toggle button",
        role::TOOL_BAR => "tool bar",
        role::WINDOW => "window",
        role::APPLICATION => "application",
        role::ENTRY => "entry",
        role::HEADING => "heading",
        role::DOCUMENT_WEB => "document web",
        role::SWITCH => "switch",
        _ => "unknown",
    }
}

/// The node's AT-SPI state set, as a bit set indexed by `AtspiStateType`. `parent` is the
/// node's parent when known (its collection makes items selectable).
pub(crate) fn states(node: &Node, parent: Option<&Node>) -> u64 {
    let mut set = 0u64;
    let mut add = |state: u32| set |= 1 << state;
    if node.kind == Kind::Application {
        return 0;
    }
    if node.has(flag::ENABLED) {
        add(state::ENABLED);
        add(state::SENSITIVE);
    }
    if node.has(flag::VISIBLE) {
        add(state::VISIBLE);
        add(state::SHOWING);
    }
    if node.kind != Kind::View {
        if node.has(flag::ACTIVE) {
            add(state::ACTIVE);
        }
        if node.has(flag::MODAL) {
            add(state::MODAL);
        }
        return set;
    }
    if node.has(flag::FOCUSABLE) || node.has_action(action::FOCUS) {
        add(state::FOCUSABLE);
    }
    if node.has(flag::FOCUSED) {
        add(state::FOCUSED);
    }
    if node.has(flag::CHECKABLE) {
        add(state::CHECKABLE);
        match node.checked {
            1 => add(state::CHECKED),
            2 => add(state::INDETERMINATE),
            _ => {}
        }
    }
    let selectable_item = parent
        .and_then(|p| p.collection.as_ref())
        .is_some_and(|c| c.selection_mode != 0);
    if selectable_item || node.has_action(action::SELECT) {
        add(state::SELECTABLE);
    }
    if node.has(flag::SELECTED) {
        add(state::SELECTED);
    }
    if node
        .collection
        .as_ref()
        .is_some_and(|c| c.selection_mode == 2)
    {
        add(state::MULTISELECTABLE);
    }
    let r = role(node);
    if node.has(flag::EDITABLE) {
        add(state::EDITABLE);
        add(state::SELECTABLE_TEXT);
        add(if node.has(flag::MULTI_LINE) {
            state::MULTI_LINE
        } else {
            state::SINGLE_LINE
        });
    } else if node.has(flag::TEXT_SELECTABLE) {
        add(state::SELECTABLE_TEXT);
        add(state::READ_ONLY);
    } else if r == role::ENTRY || r == role::PASSWORD_TEXT {
        add(state::READ_ONLY);
    }
    if node.has(flag::EXPANDED) || node.has(flag::COLLAPSED) {
        add(state::EXPANDABLE);
        add(if node.has(flag::EXPANDED) {
            state::EXPANDED
        } else {
            state::COLLAPSED
        });
    } else if node.has_action(action::EXPAND) || node.has_action(action::COLLAPSE) {
        add(state::EXPANDABLE);
        add(if node.has_action(action::COLLAPSE) {
            state::EXPANDED
        } else {
            state::COLLAPSED
        });
    }
    if node
        .range
        .as_ref()
        .is_some_and(|r| r.kind == RANGE_INDETERMINATE)
    {
        add(state::INDETERMINATE);
    }
    if node.has(flag::CAN_OPEN_POPUP) || r == role::COMBO_BOX {
        add(state::HAS_POPUP);
    }
    if node.has(flag::CONTENT_INVALID) {
        add(state::INVALID_ENTRY);
    }
    if node.has(flag::FIELD_REQUIRED) {
        add(state::REQUIRED);
    }
    if node.tooltip.is_some() {
        add(state::HAS_TOOLTIP);
    }
    set
}

/// The node's actions for the Action interface, in order: the AT-SPI name, and the
/// Android action id behind it. Click comes first: screen readers' default action is the
/// first one.
pub(crate) fn actions(node: &Node) -> Vec<(&str, i32)> {
    const NAMED: [(i32, &str); 12] = [
        (action::CLICK, "click"),
        (action::LONG_CLICK, "long-click"),
        (action::FOCUS, "focus"),
        (action::SELECT, "select"),
        (action::EXPAND, "expand"),
        (action::COLLAPSE, "collapse"),
        (action::DISMISS, "dismiss"),
        (action::SCROLL_FORWARD, "scroll-forward"),
        (action::SCROLL_BACKWARD, "scroll-backward"),
        (action::COPY, "copy"),
        (action::CUT, "cut"),
        (action::PASTE, "paste"),
    ];
    let mut out: Vec<(&str, i32)> = NAMED
        .iter()
        .filter(|(id, _)| node.has_action(*id))
        .map(|&(id, name)| (name, id))
        .collect();
    // App-defined actions (resource ids) carry their own labels.
    for (id, label) in &node.actions {
        if let Some(label) = label.as_deref().filter(|_| *id > 0x00ff_ffff)
            && !label.is_empty()
        {
            out.push((label, *id));
        }
    }
    out
}

#[cfg(test)]
mod tests {
    use super::super::node::{Collection, Item, Range, tests::node};
    use super::*;

    fn has(set: u64, s: u32) -> bool {
        set & (1 << s) != 0
    }

    #[test]
    fn widget_classes_map_to_roles() {
        let cases = [
            ("android.widget.Button", role::BUTTON),
            (
                "com.google.android.material.button.MaterialButton",
                role::BUTTON,
            ),
            (
                "androidx.appcompat.widget.AppCompatCheckBox",
                role::CHECK_BOX,
            ),
            ("android.widget.CheckBox", role::CHECK_BOX),
            ("android.widget.RadioButton", role::RADIO_BUTTON),
            ("android.widget.Switch", role::SWITCH),
            ("android.widget.ToggleButton", role::TOGGLE_BUTTON),
            ("android.widget.EditText", role::ENTRY),
            ("android.widget.ImageView", role::IMAGE),
            ("android.widget.TextView", role::LABEL),
            ("android.widget.ListView", role::LIST),
            ("android.widget.GridView", role::TABLE),
            ("androidx.recyclerview.widget.RecyclerView", role::LIST),
            ("android.widget.ScrollView", role::SCROLL_PANE),
            ("android.widget.HorizontalScrollView", role::SCROLL_PANE),
            ("android.widget.SeekBar", role::SLIDER),
            ("android.widget.ProgressBar", role::PROGRESS_BAR),
            ("android.widget.Spinner", role::COMBO_BOX),
            ("android.widget.LinearLayout", role::PANEL),
            ("android.view.View", role::PANEL),
        ];
        for (class, expected) in cases {
            assert_eq!(role(&node(class)), expected, "{class}");
        }
    }

    #[test]
    fn node_facts_decide_generic_views() {
        // Compose nodes are android.view.View unless their semantics name a widget role.
        let mut n = node("android.view.View");
        n.text = Some("5".into());
        assert_eq!(role(&n), role::LABEL);
        n.flags |= flag::CLICKABLE;
        assert_eq!(role(&n), role::BUTTON);
        n.item = Some(Item { row: 0, column: 0 });
        assert_eq!(role(&n), role::LIST_ITEM);
        let mut list = node("android.view.View");
        list.collection = Some(Collection {
            rows: 9,
            columns: 1,
            selection_mode: 0,
        });
        assert_eq!(role(&list), role::LIST);
        list.collection.as_mut().unwrap().columns = 9;
        assert_eq!(role(&list), role::TABLE);
        let mut bar = node("android.view.View");
        bar.range = Some(Range {
            kind: 0,
            min: 0.0,
            max: 1.0,
            current: 0.5,
        });
        assert_eq!(role(&bar), role::PROGRESS_BAR);
        bar.actions.push((action::SET_PROGRESS, None));
        assert_eq!(role(&bar), role::SLIDER);
        let mut heading = node("android.widget.TextView");
        heading.flags |= flag::HEADING;
        assert_eq!(role(&heading), role::HEADING);
        let mut password = node("android.widget.EditText");
        password.flags |= flag::PASSWORD | flag::EDITABLE;
        assert_eq!(role(&password), role::PASSWORD_TEXT);
        let mut icon = node("android.widget.ImageView");
        icon.flags |= flag::CLICKABLE;
        assert_eq!(role(&icon), role::BUTTON);
        for (kind, expected) in [
            (Kind::Frame, role::FRAME),
            (Kind::Dialog, role::DIALOG),
            (Kind::Popup, role::WINDOW),
            (Kind::Application, role::APPLICATION),
        ] {
            let mut w = node("com.android.internal.policy.DecorView");
            w.kind = kind;
            assert_eq!(role(&w), expected);
        }
    }

    #[test]
    fn flags_map_to_states() {
        let mut n = node("android.widget.CheckBox");
        n.flags |= flag::CHECKABLE | flag::FOCUSABLE | flag::FOCUSED;
        n.checked = 1;
        let set = states(&n, None);
        for s in [
            state::ENABLED,
            state::SENSITIVE,
            state::VISIBLE,
            state::SHOWING,
            state::FOCUSABLE,
            state::FOCUSED,
            state::CHECKABLE,
            state::CHECKED,
        ] {
            assert!(has(set, s), "state {s}");
        }
        n.checked = 2;
        n.flags &= !(flag::ENABLED | flag::VISIBLE);
        let set = states(&n, None);
        assert!(has(set, state::INDETERMINATE) && !has(set, state::CHECKED));
        assert!(!has(set, state::ENABLED) && !has(set, state::SHOWING));

        let mut edit = node("android.widget.EditText");
        edit.flags |= flag::EDITABLE;
        let set = states(&edit, None);
        assert!(has(set, state::EDITABLE) && has(set, state::SINGLE_LINE));
        edit.flags |= flag::MULTI_LINE;
        assert!(has(states(&edit, None), state::MULTI_LINE));

        let mut list = node("android.widget.ListView");
        list.collection = Some(Collection {
            rows: 3,
            columns: 1,
            selection_mode: 2,
        });
        let mut item = node("android.widget.LinearLayout");
        item.flags |= flag::SELECTED;
        let set = states(&item, Some(&list));
        assert!(has(set, state::SELECTABLE) && has(set, state::SELECTED));
        assert!(has(states(&list, None), state::MULTISELECTABLE));

        let mut frame = node("DecorView");
        frame.kind = Kind::Dialog;
        frame.flags |= flag::ACTIVE | flag::MODAL | flag::FOCUSED;
        let set = states(&frame, None);
        assert!(has(set, state::ACTIVE) && has(set, state::MODAL));
        assert!(!has(set, state::FOCUSED));
    }

    #[test]
    fn actions_put_click_first_and_keep_labeled_custom_ones() {
        let mut n = node("android.widget.Button");
        n.actions = vec![
            (action::FOCUS, None),
            (action::LONG_CLICK, None),
            (action::CLICK, None),
            (0x7f0a0001, Some("Archive".into())),
            (0x7f0a0002, None),
            (action::SET_TEXT, None),
        ];
        assert_eq!(
            actions(&n),
            [
                ("click", action::CLICK),
                ("long-click", action::LONG_CLICK),
                ("focus", action::FOCUS),
                ("Archive", 0x7f0a0001),
            ]
        );
    }
}
