#!/bin/sh
# End-to-end test of sub-windows (dialogs, popups, toasts) with the popup test APK.
#
# 1. Headless: the AlertDialog opens from onCreate (-Dpopup.dialog=1) and the snapshot
#    composites it over the Activity; its card and title text are probed.
# 2. Live, inside a headless cage through tools/wl-inject (420x900 output, density 1), with
#    real pointer and keyboard input: the AlertDialog (a subsurface inside the Activity
#    window) opens centered with the whole window dimmed behind it, OK is clicked, it opens
#    again and Escape cancels it, then again and a click outside it cancels it; a long-press
#    on Dialog opens a dialog with an EditText, where typed text arrives (keys go to the
#    dialog though the compositor focuses the Activity's surface), and a Spinner whose
#    dropdown (a popup of the dialog, attached to the Activity's toplevel) opens over it and
#    picks an item; the PopupMenu (an xdg_popup
#    with a grab) opens below its anchor and an item is clicked, then it opens again and
#    Escape dismisses it; the PopupWindow (rounded, translucent, redrawn over several frames)
#    opens, its color and transparent corners are probed, and a click outside dismisses it; a
#    long-press on a list row opens its context menu at the pointer, an item is picked
#    (AdapterContextMenuInfo of the row), then another row's menu is dismissed by Escape; a
#    right click on the Toast button opens its context menu (and doesn't click it); the
#    Toast (shown through the application context) appears near the bottom and goes away after LENGTH_SHORT (2 s); a long-press on
#    Popup opens an elevated (16 dp), non-focusable PopupWindow at the top: its shadow is
#    drawn around it (surface insets), and a click on the shadow reaches the Menu button
#    below. Each step is checked in the app's log and in screenshots by pixel probes.
# 3. Live again with the dialog opened from onCreate: it must wait for the Activity window
#    to be mapped (else the compositor sees no parent and maximizes it), then OK closes it.
# 4. The framework action bar (-Dpopup.actionbar=1, Theme.Material.Light): headless, the
#    snapshot shows the bar (colorPrimary) with the up arrow, label title, subtitle, the "Add"
#    action item and the overflow button; live, the up button reports android.R.id.home, the
#    action item and an overflow item (popup over the overflow button) reach
#    onOptionsItemSelected.
# 5. Picker dialogs, live: the DatePickerDialog (calendar) takes a tapped day, the next month,
#    another day and a year from its year list, and OK delivers that date; the TimePickerDialog
#    takes an hour and a minute tapped on its clock and PM, then (again) an hour and minute
#    typed in its text input mode, and OK delivers each time. Screenshots are probed for the
#    header and the selected day and clock value.
# 6. The runtime permission dialog, live, in a prefix whose default is "Ask each time": the
#    location dialog offers Allow, Allow privately and Don't allow, the camera one Allow
#    privately and Don't allow; the answers (Allow privately, Don't allow) reach
#    onRequestPermissionsResult, the rationale, and the prefix's permission store.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Desktop entries of installs stay under target/, never in the user's app menu.
export XDG_DATA_HOME="$PWD/target/framework-tests/xdg"
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/popup/build.sh > /dev/null
cargo build -q -p droiduin -p wl-inject
apk=tests/apks/popup/build/popup.apk

root=target/framework-tests/popup
rm -rf "$root" && mkdir -p "$root"
log=$root/app.log

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}

# ---- 1. headless snapshot with the dialog composited ----
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.dialog=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/dialog-headless.png" "$apk" > "$root/headless.log" 2>&1 ||
    fail "headless run" "$root/headless.log"
# `Probe <png> <x> <y> <rgb> <tolerance>...`: each pixel within tolerance per channel.
cat > "$root/Probe.java" <<'EOF'
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class Probe {
    public static void main(String[] a) throws Exception {
        BufferedImage img = ImageIO.read(new File(a[0]));
        for (int i = 1; i + 3 < a.length; i += 4) {
            int x = Integer.parseInt(a[i]), y = Integer.parseInt(a[i + 1]);
            int want = Integer.parseInt(a[i + 2].substring(1), 16);
            int tol = Integer.parseInt(a[i + 3]);
            int got = img.getRGB(x, y) & 0xffffff;
            for (int s = 0; s < 24; s += 8) {
                if (Math.abs((got >> s & 0xff) - (want >> s & 0xff)) > tol) {
                    System.err.printf("FAIL: %s (%d,%d) is #%06x, want %s%n", a[0], x, y, got,
                            a[i + 2]);
                    System.exit(1);
                }
            }
        }
    }
}
EOF
# The dialog card (white) is centered: x 26..393, y 368..532; its title at (51,393). The
# Activity around it is dimmed by the theme's 0.6 (#fafafa to #646464).
java "$root/Probe.java" "$root/dialog-headless.png" 60 380 "#ffffff" 4 51 393 "#212121" 40 \
    300 600 "#646464" 4 || fail "headless dialog snapshot" "$root/headless.log"

# ---- 2. live sub-windows with real input ----
# Buttons (200x56 dp at density 1, inset 4 dp): Dialog (124,52), Menu (124,132),
# Popup (124,212), Toast (124,292). Dialog OK is at (347,500). The edit dialog (y 345..555)
# has its Spinner at y 465 (dropdown rows Red, Green, Blue at y 464, 486, 508 over it) and OK
# at (347,507). The menu opens below the
# Menu button with Alpha, Beta, Gamma at y 185, 232, 280. The PopupWindow (200x100 dp at
# x 24, y 240; half-transparent green, #2e7d32 at alpha 0x80 over #fafafa, with 16 dp rounded
# corners showing the Activity behind) opens below the Popup button. The list's rows Two and Three are at y 416 and 466; a
# long-press opens the context menu at the pointer (header, then Edit at y 488 and Delete at
# 536). The toast's text is centered near the bottom (y 830). The shadow popup (white, 200x80 dp)
# is at x 24, y 20, over the Dialog button; the Menu button is visible from y 110.
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
move 300 700
wait 300
click 124 52
wait-log "^D/Popup: dialog shown"
wait 1000
screenshot $root/dialog.png
expect-pixel 60 380 #ffffff 4
expect-pixel 51 393 #212121 40
# Centered in the window (card x 26..393), and the dim covers the window's corners.
expect-pixel 27 450 #ffffff 4
expect-pixel 24 450 #646464 4
expect-pixel 392 450 #ffffff 4
expect-pixel 395 450 #646464 4
expect-pixel 1 1 #646464 4
expect-pixel 418 898 #646464 4
click 347 500
wait-log "^D/Popup: dialog OK"
wait-log "^D/Popup: dialog dismissed 1"
wait 300
expect-pixel 60 380 #fafafa 4
click 124 52
wait-log "^D/Popup: dialog shown"
wait 500
key Escape
wait-log "^D/Popup: dialog canceled"
wait-log "^D/Popup: dialog dismissed 2"
wait 300
click 124 52
wait-log "^D/Popup: dialog shown"
wait 500
click 350 750
wait-log "^D/Popup: dialog canceled"
wait-log "^D/Popup: dialog dismissed 3"
wait 300
down 124 52
wait 900
up
wait-log "^D/Popup: edit dialog shown"
wait 500
type abc
wait 300
click 200 465
wait 500
screenshot $root/spinner.png
expect-pixel 300 486 #fafafa 4
click 50 508
wait-log "^D/Popup: spinner Blue"
wait 300
click 347 507
wait-log "^D/Popup: edit OK text=abc"
wait 300
expect-pixel 60 380 #fafafa 4
click 124 132
wait-log "^D/Popup: menu shown"
wait 500
screenshot $root/menu.png
expect-pixel 41 188 #212121 40
click 56 232
wait-log "^D/Popup: menu Beta"
wait-log "^D/Popup: menu dismissed 1"
wait 300
expect-pixel 41 188 #fafafa 4
click 124 132
wait 500
key Escape
wait-log "^D/Popup: menu dismissed 2"
wait 300
click 124 212
wait-log "^D/Popup: popup shown"
wait 500
screenshot $root/popup.png
expect-pixel 100 330 #94bb96 6
expect-pixel 25 241 #fafafa 4
expect-pixel 222 338 #fafafa 4
click 350 700
wait-log "^D/Popup: popup dismissed"
wait 300
expect-pixel 100 330 #fafafa 4
down 100 416
wait 900
up
wait-log "^D/Popup: context menu for 1"
wait 500
screenshot $root/context.png
expect-pixel 120 487 #212121 40
click 140 536
wait-log "^D/Popup: context Delete position=1 id=1 target=Two"
wait-log "^D/Popup: context menu closed"
wait 300
expect-pixel 120 487 #fafafa 4
down 100 466
wait 900
up
wait-log "^D/Popup: context menu for 2"
wait 500
key Escape
wait-log "^D/Popup: context menu closed"
wait 300
click 124 292 right
wait-log "^D/Popup: context menu for button"
wait 500
screenshot $root/context-right.png
key Escape
wait-log "^D/Popup: context menu closed"
wait 300
click 124 292
wait-log "^D/Popup: toast shown"
wait 500
screenshot $root/toast.png
expect-pixel 156 830 #212121 40
wait-log "^D/Popup: toast hidden" 4000
wait 300
expect-pixel 156 830 #fafafa 4
down 124 212
wait 900
up
wait-log "^D/Popup: shadow popup shown"
wait 500
screenshot $root/shadow.png
expect-pixel 124 40 #ffffff 4
# Its shadow, drawn in the surface insets around the content, below and left of it.
expect-pixel 124 102 #e2e2e2 6
expect-pixel 22 60 #e2e2e2 6
# A click on the shadow goes through the popup's input region to the Menu button below.
click 124 112
wait-log "^D/Popup: menu shown"
wait 300
key Escape
wait-log "^D/Popup: menu dismissed 3"
click 124 60
wait-log "^D/Popup: shadow popup dismissed"
key Escape
wait-exit 10000
STEPS

target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" || fail "wl-inject failed" "$log"

# ---- 3. a dialog shown before the Activity window is mapped ----
early=$root/early.log
cat > "$root/steps-early" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait 1000
screenshot $root/early.png
expect-pixel 60 380 #ffffff 4
# The Button behind the dialog, dimmed by 0.6 (#d6d7d7 to #565656).
expect-pixel 60 300 #565656 6
click 347 500
wait-log "^D/Popup: dialog OK"
wait 300
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$early" --script "$root/steps-early" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.dialog=1 "$apk" || fail "early dialog" "$early"
cat "$early" >> "$log"

# ---- 4. the framework action bar ----
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.actionbar=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/actionbar-headless.png" "$apk" > "$root/actionbar.log" 2>&1 ||
    fail "headless action bar run" "$root/actionbar.log"
# Bar (#f5f5f5, 56 dp) over the content (#fafafa); up arrow, title, subtitle, Add, overflow dots.
java "$root/Probe.java" "$root/actionbar-headless.png" 300 40 "#f5f5f5" 1 300 70 "#fafafa" 1 \
    11 21 "#202020" 40 74 10 "#202020" 40 74 37 "#626262" 40 347 22 "#202020" 40 \
    397 21 "#202020" 40 || fail "headless action bar snapshot" "$root/actionbar.log"
bar=$root/actionbar-live.log
cat > "$root/steps-actionbar" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: options menu created"
wait 300
click 12 28
wait-log "^D/Popup: option home"
click 355 28
wait-log "^D/Popup: option Add"
click 398 28
wait 500
screenshot $root/overflow.png
expect-pixel 300 40 #fafafa 1
click 265 24
wait-log "^D/Popup: option Settings"
wait 300
expect-pixel 300 40 #f5f5f5 1
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$bar" --script "$root/steps-actionbar" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.actionbar=1 "$apk" || fail "live action bar" "$bar"
cat "$bar" >> "$log"

# ---- 5. date and time picker dialogs ----
# The DatePickerDialog (opened on 2025-03-14) is a card x 36..383, y 200..700: the header
# (#008577) with the year at (78,226); the month grid with next month at (342,335), day 14 at
# (298,499), 21 at (298,539); OK at (340,668). April 2025 has day 10 at (254,459). The year
# list centers the selected year at y 412, 2027 at y 518.
dates=$root/dates.log
cat > "$root/steps-date" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: date picker shown"
wait 1000
screenshot $root/date.png
expect-pixel 100 250 #008577 6
expect-pixel 285 499 #008577 6
expect-pixel 241 499 #ffffff 4
click 298 539
wait 600
expect-pixel 285 539 #008577 6
expect-pixel 285 499 #ffffff 4
click 342 335
wait 1000
click 254 459
wait 600
screenshot $root/date-april.png
expect-pixel 241 459 #008577 6
click 78 226
wait 1000
screenshot $root/date-years.png
expect-pixel 210 356 #ffffff 4
click 210 518
wait 1000
click 340 668
wait-log "^D/Popup: date set 2027-4-10" 5000
wait 300
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$dates" --script "$root/steps-date" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.picker=date "$apk" || fail "date picker dialog" "$dates"
cat "$dates" >> "$log"

# The TimePickerDialog (9:30 AM, 12-hour) is a card x 16..403, y 250..650: the header
# (#008577) with PM at (310,311), the clock centered at (210,477) with hour 3 at (299,477)
# (then minutes: 45 at (120,477)), the keyboard toggle at (52,619), OK at (360,618). In text
# input mode the hour field is at (80,481), the minute field at (130,481) and OK at (360,559).
times=$root/times.log
cat > "$root/steps-time" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: time picker shown"
wait 1000
screenshot $root/time.png
expect-pixel 385 270 #008577 6
expect-pixel 107 477 #008577 6
click 299 477
wait 1000
click 120 477
wait 600
click 310 311
wait 600
screenshot $root/time-set.png
expect-pixel 107 477 #008577 6
expect-pixel 286 477 #eeeeee 6
click 360 618
wait-log "^D/Popup: time set 15:45" 5000
wait 300
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$times" --script "$root/steps-time" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.picker=time "$apk" || fail "time picker dialog" "$times"
cat "$times" >> "$log"
cat > "$root/steps-time-input" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: time picker shown"
wait 1000
click 52 619
wait 1000
click 80 481
wait 300
key BackSpace
key BackSpace
type 11
wait 300
click 130 481
wait 300
key BackSpace
key BackSpace
type 05
wait 600
screenshot $root/time-input.png
click 360 559
wait-log "^D/Popup: time set 11:5" 5000
wait 300
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$times" --script "$root/steps-time-input" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.picker=time "$apk" || fail "time picker text input" "$times"
cat "$times" >> "$log"

# ---- 6. the permission dialog ----
# With "Ask each time", requestPermissions asks for location (Allow, Allow privately, Don't
# allow; Allow privately at y 537) and then camera (no real source: Allow privately, Don't
# allow at y 564). The answers reach onRequestPermissionsResult and the prefix's store.
perms=$root/permissions.log
mkdir -p "$root/prefix-ask/data/system"
printf '%s\n' '[default]' 'new_requests = "ask"' > "$root/prefix-ask/data/system/permissions.toml"
cat > "$root/steps-permission" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^I/Permissions: Asking for location: allow, private, deny"
wait 500
screenshot $root/permission-location.png
expect-pixel 60 300 #f2f0f7 6
click 209 537
wait-log "^I/Permissions: Asking for camera: private, deny"
wait 500
click 209 564
wait-log "^D/Popup: permissions 7"
wait 300
key Escape
wait-exit 10000
STEPS
target/debug/wl-inject --size 420x900 --log "$perms" --script "$root/steps-permission" -- \
    env DROIDUIN_ROOT="$root/prefix-ask" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.permission=1 "$apk" || fail "permission dialog" "$perms"
grep -q '^D/Popup: permissions 7 \[android.permission.ACCESS_FINE_LOCATION, android.permission.CAMERA\] \[0, -1\] location=0 rationale=true$' \
    "$perms" || fail "permission results" "$perms"
toml=$root/prefix-ask/data/system/permissions.toml
grep -q '^location = "private"$' "$toml" && grep -q '^camera = "deny"$' "$toml" ||
    fail "stored answers: $(cat "$toml")" "$perms"
cat "$perms" >> "$log"

if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
    echo "FAIL: framework gaps or uncaught exceptions:" >&2
    grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
    exit 1
fi
[ "$(grep -c '^D/Popup: toast shown' "$log")" = 1 ] || fail "right click clicked the button" "$log"
# LENGTH_SHORT is 2 s; allow for the frame and log latency.
shown=$(sed -n 's/^D\/Popup: toast hidden after \([0-9]*\) ms$/\1/p' "$log")
[ "$shown" -ge 1900 ] && [ "$shown" -le 2600 ] || fail "toast shown for $shown ms" "$log"
echo "ok: popup (headless dialog snapshot; dialog centered/dim/OK/Escape/outside click, dialog typing and Spinner popup, menu item/Escape, popup outside" \
    "click, context menu item/Escape, right-click context menu, toast ${shown} ms; dialog from onCreate; action bar" \
    "snapshot, up/action/overflow item; date picker day/month/year, time picker clock and text input;" \
    "permission dialog answers)"
