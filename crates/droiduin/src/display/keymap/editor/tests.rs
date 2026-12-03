//! The editor's rules, one control at a time.

use super::{geometry::button_rect, *};

const KEYCODE_I: i32 = 37;

const SIZE: (f32, f32) = (400.0, 800.0);
const A: i32 = 29;
const B: i32 = 30;
const W: i32 = 51;

fn click(e: &mut Editor, at: (f32, f32)) -> Outcome {
    e.press(at, SIZE);
    e.release(at, SIZE, true)
}

fn button(e: &mut Editor, control: Control) -> Outcome {
    let [x, y, w, h] = button_rect(control, SIZE.0);
    click(e, (x + w / 2.0, y + h / 2.0))
}

/// What the editor is in the middle of.
#[derive(Debug, PartialEq)]
enum Mode {
    Editing,
    /// The next drag draws a swipe.
    Swipe,
    /// Recording a macro of this many steps and ms so far.
    Recording {
        steps: usize,
        ms: u32,
    },
}

fn mode(e: &Editor) -> Mode {
    match &e.recording {
        Some((i, _)) => Mode::Recording {
            steps: e.macros[*i].steps.len(),
            ms: e.macros[*i].ms(),
        },
        None if e.arming => Mode::Swipe,
        None => Mode::Editing,
    }
}

fn text(e: &Editor) -> String {
    e.layout((1, 2)).format()
}

fn editor(layout: &str) -> Editor {
    Editor::new(Some(&KeyLayout::parse(layout).unwrap()))
}

#[test]
fn a_click_adds_a_marker_and_a_key_binds_it() {
    let mut e = Editor::new(None);
    // Keys bind nothing until a marker is selected.
    assert_eq!(e.key(A), Outcome::Nothing);
    click(&mut e, (100.0, 600.0));
    assert_eq!(
        e.markers().map(|(t, s)| (t.key, s)).collect::<Vec<_>>(),
        [(0, true)]
    );
    // Not bound yet: not in the layout.
    assert_eq!(text(&e), "1:2");
    assert_eq!(e.key(A), Outcome::Changed);
    assert_eq!(text(&e), "1:2 A@0.25,0.75");
    // Bound and no longer selected: the next key is not for it.
    assert_eq!(e.key(B), Outcome::Nothing);
    assert_eq!(text(&e), "1:2 A@0.25,0.75");
}

#[test]
fn dragging_moves_a_marker_inside_the_content() {
    let mut e = editor("1:2 A@0.25,0.75");
    // Grabbed 10 px right of its center: it keeps that offset.
    e.press((110.0, 600.0), SIZE);
    assert_eq!(e.motion((210.0, 400.0), SIZE), Outcome::Changed);
    e.release((210.0, 400.0), SIZE, true);
    assert_eq!(text(&e), "1:2 A@0.5,0.5");
    // Released: motion moves nothing.
    assert_eq!(e.motion((0.0, 0.0), SIZE), Outcome::Nothing);
    // Out of the window: it stays inside. The marker was selected, but a drag is no
    // click: it keeps its key.
    e.press((200.0, 400.0), SIZE);
    e.motion((900.0, -50.0), SIZE);
    e.release((900.0, -50.0), SIZE, true);
    assert_eq!(text(&e), "1:2 A@1,0");
}

#[test]
fn a_key_already_bound_moves_to_the_selected_marker() {
    let mut e = editor("1:2 A@0.25,0.25 B@0.75,0.75");
    // Select B's marker and press A: A is here now, and its old marker is gone.
    click(&mut e, (300.0, 600.0));
    assert_eq!(e.key(A), Outcome::Changed);
    assert_eq!(text(&e), "1:2 A@0.75,0.75");
    // A new marker taking a bound key the same way.
    click(&mut e, (40.0, 80.0));
    e.key(A);
    assert_eq!(text(&e), "1:2 A@0.1,0.1");
}

#[test]
fn a_click_on_the_selected_marker_binds_the_mouse_button() {
    let mut e = editor("1:2 A@0.25,0.25");
    // The first click selects; the second, without a move to speak of, binds.
    assert_eq!(click(&mut e, (100.0, 200.0)), Outcome::Nothing);
    e.press((100.0, 200.0), SIZE);
    assert_eq!(e.motion((102.0, 201.0), SIZE), Outcome::Nothing);
    assert_eq!(e.release((102.0, 201.0), SIZE, true), Outcome::Changed);
    assert_eq!(text(&e), "1:2 MOUSE_LEFT@0.25,0.25");
    // A finger's tap on the selected marker binds nothing.
    click(&mut e, (100.0, 200.0));
    e.press((100.0, 200.0), SIZE);
    assert_eq!(e.release((100.0, 200.0), SIZE, false), Outcome::Nothing);
    // Another button, on the selected marker only.
    let right = settings::keymap::MOUSE_RIGHT;
    assert_eq!(e.button(right, (300.0, 600.0), SIZE), Outcome::Nothing);
    assert_eq!(e.button(right, (100.0, 200.0), SIZE), Outcome::Changed);
    assert_eq!(text(&e), "1:2 MOUSE_RIGHT@0.25,0.25");
    // Not selected any more.
    assert_eq!(e.button(right, (100.0, 200.0), SIZE), Outcome::Nothing);
}

#[test]
fn delete_and_the_badge_remove_the_selected_marker() {
    let mut e = editor("1:2 A@0.25,0.25 B@0.75,0.75");
    // Nothing selected: Delete does nothing.
    assert_eq!(e.key(KEYCODE_DEL), Outcome::Nothing);
    click(&mut e, (100.0, 200.0));
    assert_eq!(e.key(KEYCODE_FORWARD_DEL), Outcome::Changed);
    assert_eq!(text(&e), "1:2 B@0.75,0.75");
    // The badge of the selected marker, pressed and released on it.
    click(&mut e, (300.0, 600.0));
    let badge = (300.0 + REMOVE_AT.0, 600.0 + REMOVE_AT.1);
    e.press(badge, SIZE);
    // Released elsewhere: nothing happens.
    assert_eq!(e.release((10.0, 700.0), SIZE, true), Outcome::Changed);
    assert_eq!(text(&e), "1:2 B@0.75,0.75");
    assert_eq!(click(&mut e, badge), Outcome::Changed);
    assert_eq!(text(&e), "1:2");
}

#[test]
fn escape_and_done_finish() {
    let mut e = Editor::new(None);
    assert_eq!(e.key(KEYCODE_ESCAPE), Outcome::Done);
    let [x, y, w, h] = button_rect(Control::Done, SIZE.0);
    let on = (x + w / 2.0, y + h / 2.0);
    assert_eq!(e.press(on, SIZE), Outcome::Changed);
    assert_eq!(e.pressed, Some(Control::Done));
    assert_eq!(e.release(on, SIZE, true), Outcome::Done);
    // Done added no marker.
    assert_eq!(e.markers().count(), 0);
}

#[test]
fn the_joystick_is_added_moved_sized_and_bound() {
    let mut e = editor("1:2 W@0.5,0.1");
    assert_eq!(button(&mut e, Control::AddStick), Outcome::Changed);
    // W is taken: up has no key yet, and is the direction the next key binds.
    assert_eq!(text(&e), "1:2 W@0.5,0.1 STICK:-,A,S,D@0.25,0.75,0.12");
    assert_eq!(e.sticks().next().unwrap().1, Some(UP));
    // Its center is at (100,600), its ring 48 from it. Dragging the center moves it.
    e.press((100.0, 600.0), SIZE);
    e.motion((200.0, 400.0), SIZE);
    e.release((200.0, 400.0), SIZE, true);
    // Dragging the ring sets the radius: 100 of the 400 px shorter side.
    e.press((248.0, 400.0), SIZE);
    e.motion((200.0, 300.0), SIZE);
    e.release((200.0, 300.0), SIZE, true);
    assert_eq!(text(&e), "1:2 W@0.5,0.1 STICK:-,A,S,D@0.5,0.5,0.25");
    // Keys bind the directions in turn; W leaves its marker, B is bound twice and
    // keeps its last direction; the fourth key ends the turn.
    for key in [W, B, B, A] {
        assert_eq!(e.key(key), Outcome::Changed);
    }
    assert_eq!(text(&e), "1:2 STICK:W,-,B,A@0.5,0.5,0.25");
    assert_eq!(e.sticks().next().unwrap().1, None);
    assert_eq!(e.key(B), Outcome::Nothing);
    // A controller's stick drives it while it is selected, and only then.
    assert_eq!(e.pad(PadStick::Left), None);
    click(&mut e, (200.0, 400.0));
    assert_eq!(e.pad(PadStick::Hat), Some(Outcome::Changed));
    assert_eq!(e.pad(PadStick::Hat), Some(Outcome::Nothing));
    assert_eq!(text(&e), "1:2 STICK:W,-,B,A,PAD_HAT@0.5,0.5,0.25");
    // Selected again from its center, and removed.
    click(&mut e, (40.0, 700.0));
    e.key(KEYCODE_ESCAPE);
    click(&mut e, (200.0, 400.0));
    assert_eq!(e.key(KEYCODE_DEL), Outcome::Changed);
    assert_eq!(e.sticks().count(), 0);
    assert_eq!(e.pad(PadStick::Left), None);
}

#[test]
fn joysticks_are_added_until_the_layout_is_full() {
    let mut e = Editor::new(None);
    for _ in 0..4 {
        button(&mut e, Control::AddStick);
    }
    // Three, each at a place and on keys of its own; the fourth click added none.
    assert_eq!(
        text(&e),
        "1:2 STICK:W,A,S,D@0.25,0.75,0.12 \
         STICK:DPAD_UP,DPAD_LEFT,DPAD_DOWN,DPAD_RIGHT@0.75,0.75,0.12 \
         STICK:I,J,K,L@0.5,0.75,0.12"
    );
    assert!(e.sticks_full());
    // The last added is the one selected: W is its up now, and no longer the first's.
    let next: Vec<_> = e.sticks().map(|(_, next)| next).collect();
    assert_eq!(next, [None, None, Some(UP)]);
    e.key(W);
    assert_eq!(
        e.sticks().map(|(s, _)| s.keys[UP]).collect::<Vec<_>>(),
        [0, 19, W]
    );
    // Each is selected by its own center and removed by itself: the second, at (300,600).
    click(&mut e, (300.0, 600.0));
    assert_eq!(e.key(KEYCODE_DEL), Outcome::Changed);
    assert_eq!(
        text(&e),
        "1:2 STICK:-,A,S,D@0.25,0.75,0.12 STICK:W,J,K,L@0.5,0.75,0.12"
    );
    // The next takes the place that is free again, and that place's keys.
    button(&mut e, Control::AddStick);
    let (last, next) = e.sticks().last().unwrap();
    assert_eq!(((last.x, last.y), next), ((0.75, 0.75), Some(UP)));
    assert_eq!(last.keys, [19, 21, 20, 22]);
    // Keys something has are not taken from it: a joystick on I, J, K and L came first.
    let mut e = editor("1:2 STICK:I,J,K,L@0.5,0.2,0.1 I@0.1,0.1");
    assert_eq!(e.sticks().next().unwrap().0.keys[UP], 0);
    button(&mut e, Control::AddStick);
    button(&mut e, Control::AddStick);
    button(&mut e, Control::AddStick);
    assert_eq!(e.sticks().count(), 3);
    assert_eq!(e.sticks().last().unwrap().0.keys, [19, 21, 20, 22]);
    assert_eq!(e.markers().next().unwrap().0.key, KEYCODE_I);
}

#[test]
fn mouse_look_is_added_bound_and_tuned() {
    let mut e = Editor::new(None);
    assert_eq!(button(&mut e, Control::AddLook), Outcome::Changed);
    assert_eq!(text(&e), "1:2 LOOK:GRAVE,1,PAD_RIGHT@0.7,0.45,0.25");
    assert_eq!(e.look().map(|(_, selected)| selected), Some(true));
    // Its anchor is at (280,360). The + and − under it, while it is selected.
    let faster = (280.0 + SPEED_AT.0, 360.0 + SPEED_AT.1);
    let slower = (280.0 - SPEED_AT.0, 360.0 + SPEED_AT.1);
    click(&mut e, faster);
    click(&mut e, faster);
    assert_eq!(text(&e), "1:2 LOOK:GRAVE,1.2,PAD_RIGHT@0.7,0.45,0.25");
    for _ in 0..20 {
        click(&mut e, slower);
    }
    assert_eq!(text(&e), "1:2 LOOK:GRAVE,0.1,PAD_RIGHT@0.7,0.45,0.25");
    // The next key is its toggle, and ends its turn: the − is empty space again.
    assert_eq!(e.key(A), Outcome::Changed);
    assert_eq!(text(&e), "1:2 LOOK:A,0.1,PAD_RIGHT@0.7,0.45,0.25");
    click(&mut e, slower);
    assert_eq!(e.markers().count(), 1);
    e.key(KEYCODE_DEL);
    // Its ring (100 from the anchor) sets its reach.
    e.press((280.0, 460.0), SIZE);
    e.motion((280.0, 560.0), SIZE);
    e.release((280.0, 560.0), SIZE, true);
    assert_eq!(text(&e), "1:2 LOOK:A,0.1,PAD_RIGHT@0.7,0.45,0.5");
    // A marker taking its toggle leaves it without one.
    click(&mut e, (40.0, 80.0));
    e.key(A);
    assert_eq!(text(&e), "1:2 A@0.1,0.1 LOOK:-,0.1,PAD_RIGHT@0.7,0.45,0.5");
    // Selected from its center, and removed by its badge.
    click(&mut e, (280.0, 360.0));
    click(&mut e, (280.0 + REMOVE_AT.0, 360.0 + REMOVE_AT.1));
    assert_eq!(text(&e), "1:2 A@0.1,0.1");
}

/// The centers of the options under `item`: its controller stick, Invert X and Invert Y.
fn options(e: &Editor, item: Item) -> [(f32, f32); 3] {
    option_cells(e.options_row(item, SIZE).unwrap()).map(|[x, y, w, h]| (x + w / 2.0, y + h / 2.0))
}

#[test]
fn the_options_pick_the_controller_stick_and_invert() {
    // The joystick at (200,200), the look's anchor at (200,600).
    let mut e = editor("1:2 STICK:W,A,S,D,PAD_LEFT@0.5,0.25,0.25 LOOK:GRAVE,1@0.5,0.75,0.25");
    let stick = |e: &Editor| e.sticks().next().unwrap().0;
    let [source, invert_x, invert_y] = options(&e, Item::Stick(0));
    // Not selected: the options are not there (the click is on empty space: a marker).
    click(&mut e, invert_y);
    assert_eq!((stick(&e).invert, e.markers().count()), ((false, false), 1));
    e.key(KEYCODE_DEL);
    click(&mut e, (200.0, 200.0));
    assert_eq!(click(&mut e, invert_y), Outcome::Changed);
    click(&mut e, invert_x);
    assert_eq!(stick(&e).invert, (true, true));
    click(&mut e, invert_x);
    assert_eq!(
        text(&e),
        "1:2 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.5,0.25,0.25 LOOK:GRAVE,1@0.5,0.75,0.25"
    );
    // Its controller stick: the next one, then none, then from the first again.
    let mut seen = Vec::new();
    for _ in 0..4 {
        click(&mut e, source);
        seen.push(stick(&e).pad);
    }
    let (left, right, hat) = (PadStick::Left, PadStick::Right, PadStick::Hat);
    assert_eq!(seen, [Some(right), Some(hat), None, Some(left)]);
    // The look's own options: a click skips the stick the joystick has.
    click(&mut e, (200.0, 600.0));
    let [source, _, invert_y] = options(&e, Item::Look);
    let mut seen = Vec::new();
    for _ in 0..4 {
        click(&mut e, source);
        seen.push(e.look().unwrap().0.pad);
    }
    assert_eq!(seen, [Some(right), Some(hat), None, Some(right)]);
    click(&mut e, invert_y);
    assert_eq!(
        text(&e),
        "1:2 STICK:W,A,S,D,PAD_LEFT,INVERT_Y@0.5,0.25,0.25 \
         LOOK:GRAVE,1,PAD_RIGHT,INVERT_Y@0.5,0.75,0.25"
    );
    // A stick pushed for the look turns it, and drives the joystick no more.
    assert_eq!(e.pad(left), Some(Outcome::Changed));
    assert_eq!(e.pad(left), Some(Outcome::Nothing));
    assert_eq!(
        text(&e),
        "1:2 STICK:W,A,S,D,INVERT_Y@0.5,0.25,0.25 LOOK:GRAVE,1,PAD_LEFT,INVERT_Y@0.5,0.75,0.25"
    );
    // A new look starts on the right stick only while nothing has it.
    let mut e = editor("1:2 STICK:PAD_RIGHT@0.5,0.25,0.25");
    button(&mut e, Control::AddLook);
    assert_eq!(e.look().unwrap().0.pad, None);
}

#[test]
fn a_swipe_is_drawn_bound_timed_and_reshaped() {
    let mut e = Editor::new(None);
    assert_eq!(button(&mut e, Control::AddSwipe), Outcome::Changed);
    assert_eq!(mode(&e), Mode::Swipe);
    // The next drag draws it; not bound yet, it is not in the layout.
    e.press((200.0, 600.0), SIZE);
    e.motion((200.0, 200.0), SIZE);
    e.release((200.0, 200.0), SIZE, true);
    assert_eq!(mode(&e), Mode::Editing);
    assert_eq!(text(&e), "1:2");
    assert_eq!(e.swipes().map(|(_, s)| s).collect::<Vec<_>>(), [true]);
    // The + and − under its start change its time by 25 ms.
    let more = (200.0 + SPEED_AT.0, 600.0 + SPEED_AT.1);
    let less = (200.0 - SPEED_AT.0, 600.0 + SPEED_AT.1);
    click(&mut e, more);
    click(&mut e, more);
    click(&mut e, less);
    // Its key, which ends its turn.
    assert_eq!(e.key(A), Outcome::Changed);
    assert_eq!(text(&e), "1:2 SWIPE:A@0.5,0.75,0.5,0.25,175");
    assert_eq!(e.key(B), Outcome::Nothing);
    // Either end is dragged by itself.
    e.press((200.0, 200.0), SIZE);
    e.motion((300.0, 400.0), SIZE);
    e.release((300.0, 400.0), SIZE, true);
    e.press((200.0, 600.0), SIZE);
    e.motion((100.0, 600.0), SIZE);
    e.release((100.0, 600.0), SIZE, true);
    assert_eq!(text(&e), "1:2 SWIPE:A@0.25,0.75,0.75,0.5,175");
    // A second swipe placed by a click goes a quarter of the height up; it takes A from
    // the first, which stays without a trigger and is not kept.
    button(&mut e, Control::AddSwipe);
    click(&mut e, (40.0, 400.0));
    e.key(A);
    assert_eq!(text(&e), "1:2 SWIPE:A@0.1,0.5,0.1,0.25,150");
    assert_eq!(e.swipes().count(), 2);
    // Removed by Delete while selected.
    click(&mut e, (40.0, 400.0));
    assert_eq!(e.key(KEYCODE_DEL), Outcome::Changed);
    assert_eq!(e.swipes().count(), 1);
}

#[test]
fn the_pinch_is_added_bound_sized_and_its_wheel_chosen() {
    let mut e = editor("1:2 A@0.1,0.1");
    assert_eq!(button(&mut e, Control::AddPinch), Outcome::Changed);
    // By Ctrl and the wheel from the start: kept without keys.
    assert_eq!(text(&e), "1:2 A@0.1,0.1 PINCH:CTRL_WHEEL@0.5,0.5,0.3");
    assert_eq!(e.pinch().unwrap().1, Some(0));
    // Two keys in turn: zoom in, zoom out. A leaves its marker.
    e.key(B);
    assert_eq!(e.pinch().unwrap().1, Some(1));
    e.key(A);
    assert_eq!(e.pinch().unwrap().1, None);
    assert_eq!(text(&e), "1:2 PINCH:B,A,CTRL_WHEEL@0.5,0.5,0.3");
    // Its wheel button, while it is selected: the wheel alone, none, Ctrl again.
    click(&mut e, (200.0, 400.0));
    let wheel = (200.0 + WHEEL_AT.0, 400.0 + WHEEL_AT.1);
    click(&mut e, wheel);
    assert_eq!(text(&e), "1:2 PINCH:B,A,WHEEL@0.5,0.5,0.3");
    click(&mut e, wheel);
    assert_eq!(text(&e), "1:2 PINCH:B,A@0.5,0.5,0.3");
    // Its ring (120 from the center) sets its radius, its center moves it.
    e.press((200.0, 520.0), SIZE);
    e.motion((200.0, 600.0), SIZE);
    e.release((200.0, 600.0), SIZE, true);
    e.press((200.0, 400.0), SIZE);
    e.motion((100.0, 200.0), SIZE);
    e.release((100.0, 200.0), SIZE, true);
    assert_eq!(text(&e), "1:2 PINCH:B,A@0.25,0.25,0.5");
    // Nothing drives it: not kept.
    e.key(KEYCODE_ESCAPE);
    click(&mut e, (40.0, 700.0));
    e.key(A);
    click(&mut e, (60.0, 760.0));
    e.key(B);
    assert_eq!(text(&e), "1:2 A@0.1,0.875 B@0.15,0.95");
}

/// A press at `from` at `t0` ms released at `to` at `t1`.
fn stroke(e: &mut Editor, from: (f32, f32), t0: u64, to: (f32, f32), t1: u64) -> Outcome {
    e.clock(t0);
    e.press(from, SIZE);
    e.motion(to, SIZE);
    e.clock(t1);
    e.release(to, SIZE, true)
}

#[test]
fn a_macro_is_recorded_with_its_timing_and_bound() {
    let mut e = editor("1:2 A@0.75,0.75");
    assert_eq!(button(&mut e, Control::AddMacro), Outcome::Changed);
    assert_eq!(mode(&e), Mode::Recording { steps: 0, ms: 0 });
    assert_eq!(e.buttons().len(), 2);
    stroke(&mut e, (200.0, 400.0), 1000, (200.0, 400.0), 1050);
    // Keys bind nothing meanwhile.
    assert_eq!(e.key(B), Outcome::Nothing);
    stroke(&mut e, (100.0, 600.0), 1250, (100.0, 200.0), 1400);
    stroke(&mut e, (300.0, 200.0), 1500, (300.0, 200.0), 1530);
    assert_eq!(mode(&e), Mode::Recording { steps: 5, ms: 530 });
    // Undo takes the last tap and the wait before it; the next step waits the usual gap.
    button(&mut e, Control::Undo);
    assert_eq!(mode(&e), Mode::Recording { steps: 3, ms: 400 });
    // A click on a marker is a tap of the macro, not a selection.
    stroke(&mut e, (300.0, 600.0), 5000, (300.0, 600.0), 5040);
    // Stop: it is selected, and the next key is its trigger.
    assert_eq!(button(&mut e, Control::Stop), Outcome::Changed);
    assert_eq!(mode(&e), Mode::Editing);
    assert_eq!(text(&e), "1:2 A@0.75,0.75");
    assert_eq!(e.key(B), Outcome::Changed);
    assert_eq!(
        text(&e),
        "1:2 A@0.75,0.75 MACRO:B@tap(0.5,0.5,50);wait(200);swipe(0.25,0.75,0.25,0.25,150);\
         wait(100);tap(0.75,0.75,40)"
    );
    // Its marker is on its first step: dragging it moves every step.
    e.press((200.0, 400.0), SIZE);
    e.motion((240.0, 480.0), SIZE);
    e.release((240.0, 480.0), SIZE, true);
    assert_eq!(
        text(&e),
        "1:2 A@0.75,0.75 MACRO:B@tap(0.6,0.6,50);wait(200);swipe(0.35,0.85,0.35,0.35,150);\
         wait(100);tap(0.85,0.85,40)"
    );
    // Its trigger taken by a marker: it stays, unbound, and is not kept.
    click(&mut e, (40.0, 80.0));
    e.key(B);
    assert_eq!(text(&e), "1:2 A@0.75,0.75 B@0.1,0.1");
    assert_eq!(e.macros().count(), 1);
    // Selected and removed.
    click(&mut e, (240.0, 480.0));
    assert_eq!(e.key(KEYCODE_FORWARD_DEL), Outcome::Changed);
    assert_eq!(e.macros().count(), 0);
}

#[test]
fn a_recording_ends_by_escape_or_at_its_caps() {
    // Escape stops the recording, not the editing; a macro without a step is dropped.
    let mut e = Editor::new(None);
    button(&mut e, Control::AddMacro);
    assert_eq!(e.key(KEYCODE_ESCAPE), Outcome::Changed);
    assert_eq!((mode(&e), e.macros().count()), (Mode::Editing, 0));
    assert_eq!(e.key(KEYCODE_ESCAPE), Outcome::Done);
    // Delete takes back a step while recording.
    button(&mut e, Control::AddMacro);
    stroke(&mut e, (100.0, 100.0), 0, (100.0, 100.0), 30);
    assert_eq!(e.key(KEYCODE_DEL), Outcome::Changed);
    assert_eq!(mode(&e), Mode::Recording { steps: 0, ms: 0 });
    // The step that would pass ten seconds ends it, without that step.
    stroke(&mut e, (100.0, 100.0), 1000, (100.0, 100.0), 1030);
    stroke(&mut e, (100.0, 100.0), 12_000, (100.0, 100.0), 12_030);
    assert_eq!(mode(&e), Mode::Editing);
    e.key(A);
    assert_eq!(text(&e), "1:2 MACRO:A@tap(0.25,0.125,30)");
    // The 32nd step ends it too: 16 taps and the waits between them.
    button(&mut e, Control::AddMacro);
    for i in 0..20 {
        stroke(
            &mut e,
            (100.0, 100.0),
            i * 100,
            (100.0, 100.0),
            i * 100 + 30,
        );
    }
    assert_eq!(mode(&e), Mode::Editing);
    e.key(B);
    let layout = e.layout((1, 2));
    assert_eq!(layout.macros[1].steps.len(), 31);
}

#[test]
fn the_toolbar_takes_its_clicks_and_lights_under_the_pointer() {
    let mut e = Editor::new(None);
    let [x, y, w, h] = button_rect(Control::AddPinch, SIZE.0);
    let on = (x + w / 2.0, y + h / 2.0);
    // The button under the pointer lights up, once.
    assert_eq!(e.motion(on, SIZE), Outcome::Changed);
    assert_eq!(e.hover, Some(Control::AddPinch));
    assert_eq!(e.motion((on.0 + 1.0, on.1), SIZE), Outcome::Nothing);
    assert_eq!(e.motion((200.0, 400.0), SIZE), Outcome::Changed);
    assert_eq!(e.hover, None);
    // A selected control's own buttons are not the toolbar's: no light for them.
    click(&mut e, (200.0, 400.0));
    let remove = (200.0 + REMOVE_AT.0, 400.0 + REMOVE_AT.1);
    assert_eq!(e.motion(remove, SIZE), Outcome::Nothing);
    e.key(A);
    // A click on the toolbar between its buttons adds no key under it.
    let [tx, ty, ..] = geometry::toolbar_rect(false, SIZE.0);
    assert_eq!(e.press((tx + 2.0, ty + 2.0), SIZE), Outcome::Nothing);
    e.release((tx + 2.0, ty + 2.0), SIZE, true);
    assert_eq!(e.markers().count(), 1);
    // A key that is under its edge already can still be taken hold of.
    let mut e = editor("1:2 A@0.5,0.02");
    assert_eq!(e.press((200.0, 16.0), SIZE), Outcome::Changed);
    assert_eq!(e.markers().map(|(_, s)| s).collect::<Vec<_>>(), [true]);
}
