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
#    Toast (shown through the application context; the app targets API 35, so it is drawn as
#    SystemUI draws it: a pill with the app's icon) appears near the bottom and goes away
#    after LENGTH_SHORT (2 s, plus its 333 ms in and 250 ms out animations); a long-press on
#    Popup opens an elevated (16 dp), non-focusable PopupWindow at the top: its shadow is
#    drawn around it (surface insets), and a click on the shadow reaches the Menu button
#    below; a click dismisses it and opens a full-window dialog that takes no input
#    (FLAG_NOT_TOUCHABLE set before it shows, androidx's STYLE_NO_INPUT), and a click on the
#    Menu button goes through it. Each step is checked in the app's log and in screenshots by pixel probes.
# 2b. A MediaController over a fake player: headless, Back and its timeout hide it, its
#    buttons and a media key reach the player and next listener, and the snapshot shows its bar
#    over the bottom of the window, and its screen location (from its attach on) puts it on
#    the anchor's bottom; live, a click on play reaches the player and Escape hides it.
# 2c. Screen locations in popups, headless and live: drop-down, nested drop-down and fixed
#    PopupWindows report their anchor's location plus offsets (pixels probed live there), and
#    the visible display frame is in screen coordinates in every window.
# 2d. Window sizes, headless and live: a FixedSize-themed dialog takes the theme's fixed
#    width and height; a dialog-themed Activity floats centered over the one below (dimmed),
#    wrapping its content, with its window shadow, and takes clicks in its own coordinates;
#    a dialog over a translucent Activity dims both Activities once, by its theme's amount.
#    With Droiduin's title bar, its Back finishes the dialog activity, not the task (one
#    window for both), and the main Activity stays.
# 2e. Stacking, live: a popup on the Activity is covered by a dialog opened after it (it
#    becomes a subsurface below the dialog), a popup of the dialog is over the dialog, and a
#    popup on the Activity opened after the dialog is below it; pixels are probed.
# 2f. A popup gone before the GPU renderer takes over, live on a GPU cage (skipped without
#    one) with the takeover held back (DROIDUIN_TEST_GPU_DELAY_MS): the PopupWindow opens and
#    is dismissed while raster draws; the takeover doesn't draw the destroyed popup (a
#    swapchain on its destroyed surface crashed the Vulkan driver), and the next popup draws.
# 3. Live again with the dialog opened from onCreate: it must wait for the Activity window
#    to be mapped (else the compositor sees no parent and maximizes it), then OK closes it.
#    Again while a pre-draw listener holds the Activity's draws for 1.5 s (a splash screen's
#    keep-on-screen condition): the hold ends, and the dialog shows over the Activity.
#    Again with an opaque Activity started over it in the same message: after Back the
#    dialog shows again and takes input, then the Activity does.
# 4. The framework action bar (-Dpopup.actionbar=1, Theme.Material.Light): headless, the
#    snapshot shows the bar (colorPrimary) with the up arrow, label title, subtitle, the "Add"
#    action item and the overflow button; live, the up button reports android.R.id.home, the
#    action item and an overflow item (popup over the overflow button) reach
#    onOptionsItemSelected, and the menu is first prepared after a service bound in onCreate
#    is connected. Headless, standalone Toolbars (-Dpopup.toolbar=1) log their
#    children's bounds, the height of an empty (and an empty collapsible) toolbar, and how many
#    ifRoom items get action buttons at 360 and 600 dp. Headless, the window decor
#    (-Dpopup.decor=<mode>, DecorCheck): screen_toolbar's hierarchy and bounds with the
#    action bar, hidden and in overlay mode; screen_title for a title without an action bar;
#    FrameLayout foreground padding.
# 5. Picker dialogs, live: the DatePickerDialog (calendar) takes a tapped day, the next month,
#    another day and a year from its year list, and OK delivers that date; the TimePickerDialog
#    takes an hour and a minute tapped on its clock and PM, then (again) an hour and minute
#    typed in its text input mode, and OK delivers each time. Screenshots are probed for the
#    header and the selected day and clock value. Both wrap their width, so they are 320 dp
#    wide (config_prefDialogWidth). Headless, a dialog as Compose makes one (non-floating
#    theme, WRAP_CONTENT window, content filling its width) is 320 dp wide too, not the
#    window's width.
# 6. android.preference (-Dpopup.prefs, PrefsActivity, Theme.Material.Light). Headless probe:
#    setDefaultValues fills the XML defaults once (a changed value survives), the hierarchy
#    inflates, list clicks toggle the checkbox through its change listener (stored, its
#    dependent disabled and enabled again), values set from code are stored and summarized,
#    and every store reaches the OnSharedPreferenceChangeListener; the snapshot shows the
#    checked box and the switch thumb moved on. Live, with headers: the General header opens
#    its fragment in place (single pane, header extra as argument), a click unchecks Sync (its
#    dependent Name greys out), the Color list dialog opens with the stored entry checked, a
#    refused pick (Red) keeps the value and Blue is stored, the Wi-Fi switch turns on, the nested
#    Advanced screen opens, its RingtonePreference's picker (a dialog here, "None" checked) stores
#    the default notification sound, Escape closes the nested screen, Escape returns to the
#    headers and Escape finishes; the stored file holds the values. In a large window the
#    headers and the fragment (under a bread crumb title) show side by side.
# 7. The runtime permission dialog, live, in a prefix whose default is "Ask each time":
#    Droiduin's dialog, in a process of its own outside the app's sandbox (droiduin
#    system-dialog, started by the sandbox host, which stores the answer); the location
#    dialog offers Allow, Allow privately and Don't allow, the camera one the same; the
#    answers (Allow privately, Don't allow) reach onRequestPermissionsResult, the rationale,
#    and the prefix's permission store.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
# Desktop entries of installs stay under target/, never in the user's app menu.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/popup/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject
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
# The dialog card (white) is centered: x 26..393, y 368..532; its title's "T" stem at
# (55,400) (the bar above it is unhinted, as Android draws Roboto, so it spans two rows). The
# Activity around it is dimmed by the theme's 0.6 (#fafafa to #646464). The card casts its
# window's 16 dp elevation shadow (darker below it), inside the window's 16 dp inset (y to
# 548) and past it, in the surface insets (y 552).
java "$root/Probe.java" "$root/dialog-headless.png" 60 380 "#ffffff" 4 55 400 "#212121" 40 \
    300 600 "#646464" 4 210 540 "#525252" 3 210 552 "#595959" 2 ||
    fail "headless dialog snapshot" "$root/headless.log"

# ---- 2. live sub-windows with real input ----
# In the live steps here, an expect-pixel with a time (ms) checks a change the steps before
# made (a pixel that was another color), captured again until it shows: no fixed settle time.
# Fixed waits stay before input (a window must take it) and before a pixel that must stay
# as it was.
# Buttons (200x56 dp at density 1, inset 4 dp): Dialog (124,52), Menu (124,132),
# Popup (124,212), Toast (124,292). Dialog OK is at (347,500). The edit dialog (y 345..555)
# has its Spinner at y 465 (dropdown rows Red, Green, Blue at y 464, 486, 508 over it) and OK
# at (347,507). The menu opens below the
# Menu button with Alpha, Beta, Gamma at y 185, 232, 280. The PopupWindow (200x100 dp at
# x 24, y 240; half-transparent green, #2e7d32 at alpha 0x80 over #fafafa, with 16 dp rounded
# corners showing the Activity behind) opens below the Popup button. The list's rows Two and Three are at y 416 and 466; a
# long-press opens the context menu at the pointer (header, then Edit at y 488 and Delete at
# 536). The toast is centered near the bottom (y 830): the app's icon, then its text
# (#1a1b20, system_on_surface_light) from x 172. The shadow popup (white, 200x80 dp)
# is at x 24, y 20, over the Dialog button; the Menu button is visible from y 110.
cat > "$root/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
move 300 700
wait 300
click 124 52
wait-log "^D/Popup: dialog shown"
expect-pixel 1 1 #646464 4 5000
screenshot $root/dialog.png
expect-pixel 60 380 #ffffff 4 5000
expect-pixel 55 400 #212121 40 5000
# Centered in the window (card x 26..393) with its elevation shadow at its sides and below
# it, also in the dialog surface's insets (below y 548), and the dim covers the window's
# corners.
expect-pixel 27 450 #ffffff 4 5000
expect-pixel 24 450 #585858 3 5000
expect-pixel 392 450 #ffffff 4 5000
expect-pixel 395 450 #5a5a5a 3 5000
expect-pixel 210 540 #585858 3 5000
expect-pixel 210 552 #5f5f5f 2 5000
expect-pixel 418 898 #646464 4 5000
click 347 500
wait-log "^D/Popup: dialog OK"
wait-log "^D/Popup: dialog dismissed 1"
expect-pixel 60 380 #fafafa 4 5000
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
expect-pixel 300 486 #fafafa 4 5000
screenshot $root/spinner.png
click 50 508
wait-log "^D/Popup: spinner Blue"
wait 300
click 347 507
wait-log "^D/Popup: edit OK text=abc"
expect-pixel 60 380 #fafafa 4 5000
click 124 132
wait-log "^D/Popup: menu shown"
expect-pixel 41 188 #212121 40 5000
screenshot $root/menu.png
click 56 232
wait-log "^D/Popup: menu Beta"
wait-log "^D/Popup: menu dismissed 1"
expect-pixel 41 188 #fafafa 4 5000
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
expect-pixel 100 330 #fafafa 4 5000
down 100 416
wait 900
up
wait-log "^D/Popup: context menu for 1"
expect-pixel 120 493 #212121 40 5000
screenshot $root/context.png
click 140 536
wait-log "^D/Popup: context Delete position=1 id=1 target=Two"
wait-log "^D/Popup: context menu closed"
expect-pixel 120 487 #fafafa 4 5000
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
expect-pixel 183 830 #1a1b20 40 5000
screenshot $root/toast.png
wait-log "^D/Popup: toast hidden" 5000
expect-pixel 156 830 #fafafa 4 5000
down 124 212
wait 900
up
wait-log "^D/Popup: shadow popup shown"
expect-pixel 124 40 #ffffff 4 5000
screenshot $root/shadow.png
# Its shadow, drawn in the surface insets around the content, below and left of it.
expect-pixel 124 102 #e2e2e2 6 5000
expect-pixel 22 60 #e2e2e2 6 5000
# A click on the shadow goes through the popup's input region to the Menu button below.
click 124 112
wait-log "^D/Popup: menu shown"
wait 300
key Escape
wait-log "^D/Popup: menu dismissed 3"
click 124 60
wait-log "^D/Popup: shadow popup dismissed"
# A full-window dialog that takes no input (NOT_TOUCHABLE from the start): a click goes
# through it to the Menu button below.
wait-log "^D/Popup: input-less dialog shown"
wait 500
click 124 132
wait-log "^D/Popup: input-less dialog dismissed"
wait-log "^D/Popup: menu shown"
wait 300
key Escape
wait-log "^D/Popup: menu dismissed 4"
key Escape
wait-exit 30000
STEPS

target/debug/wl-inject --size 420x900 --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk" || fail "wl-inject failed" "$log"

# ---- 2b. MediaController ----
# Headless: Back and a timeout hide it; shown again, its play/pause button, a pause key, fast
# forward (+15 s) and next reach the player and listener; its screen location, when shown
# again (attached, before its window's first measure) and once laid out, is on the anchor's
# bottom. The snapshot (taken after the steps,
# hence the longer settle) shows its bar (#cc000000 over #fafafa) at the bottom of the window,
# y 812..900, with the play icon (white) at (209,842).
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.media=1 \
    -J-Ddroiduin.snapshot_settle_ms=1500 -J-Ddroiduin.snapshot="$PWD/$root/media.png" "$apk" \
    > "$root/media.log" 2>&1 || fail "headless media controller run" "$root/media.log"
got=$(grep '^D/Popup: media' "$root/media.log" | sed 's/^D\/Popup: //')
want='media shown=true back=false
media timeout=false
media time=01:05/02:05 button=Play
media start
media button=Pause
media pause
media seek 80000
media next
media button=Play
media at=0,812 anchor bottom=900
media at=0,812 anchor bottom=900'
[ "$got" = "$want" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "media controller steps" "$root/media.log"
}
java "$root/Probe.java" "$root/media.png" 5 820 "#323232" 6 5 805 "#fafafa" 2 \
    209 842 "#ffffff" 40 || fail "media controller snapshot" "$root/media.log"
# Live: a click on play reaches the player (and keeps it up), Escape hides it (the
# Activity stays), a second Escape ends the app.
media=$root/media-live.log
cat > "$root/steps-media" <<STEPS
wait-log "^D/Popup: media live" 30000
expect-pixel 5 820 #323232 6 5000
click 209 842
wait-log "^D/Popup: media start"
wait 300
expect-pixel 5 820 #323232 6
key Escape
expect-pixel 5 820 #fafafa 2 5000
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$media" --script "$root/steps-media" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.media=live "$apk" || fail "live media controller" "$media"
cat "$media" >> "$log"

# ---- 2c. screen locations of views in popups ----
# A red popup dropped down at (10, 7) below the Menu button (24,104 56 px high), a blue one
# at (5, 3) below the red one (40 px high), a green one at (30, 40) of the window: on screen
# each is its anchor's location plus the offsets (nested popups add up), in its window at
# 0,0, and every window's visible display frame is the Activity window in screen coordinates.
# Headless the log is checked (the snapshot, after the popups are up, ends the run); live,
# the pixels at the reported places too (the Activity
# window fills cage's output, so its screen is the output's).
want='location anchor screen=24,104 window=24,104 frame=[0,0][420,900]
location drop screen=34,167 window=0,0 frame=[0,0][420,900]
location nested screen=39,210 window=0,0 frame=[0,0][420,900]
location fixed screen=30,40 window=0,0 frame=[0,0][420,900]'
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.location=1 \
    -J-Ddroiduin.snapshot_settle_ms=1500 -J-Ddroiduin.snapshot="$PWD/$root/location.png" "$apk" \
    > "$root/location.log" 2>&1 || fail "headless location run" "$root/location.log"
got=$(grep '^D/Popup: location [a-z]* ' "$root/location.log" | sed 's/^D\/Popup: //')
[ "$got" = "$want" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "headless popup locations" "$root/location.log"
}
location=$root/location-live.log
cat > "$root/steps-location" <<STEPS
wait-log "^D/Popup: location done" 30000
expect-pixel 35 168 #ff0000 6 5000
expect-pixel 133 206 #ff0000 6 5000
expect-pixel 40 211 #0000ff 6 5000
expect-pixel 98 239 #0000ff 6 5000
expect-pixel 31 41 #00ff00 6 5000
expect-pixel 79 59 #00ff00 6 5000
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$location" --script "$root/steps-location" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.location=1 "$apk" || fail "live popup locations" "$location"
got=$(grep '^D/Popup: location [a-z]* ' "$location" | sed 's/^D\/Popup: //')
[ "$got" = "$want" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "live popup locations" "$location"
}
cat "$location" >> "$log"

# ---- 2d. window sizes: FixedSize dialogs, dialog-themed Activities ----
# Headless: a dialog on Theme.Material.Light.Dialog.FixedSize takes its fixed width (100 % in
# portrait, capped at the 320 dp it is first measured at) and height (80 % of 900, as a
# complex fraction: 719). A Theme.Material.Light.Dialog Activity started over the main one
# wraps its content (320 dp wide, its label as title) and is centered in the window
# (50,377), over the main Activity, dimmed by 0.6, with its shadow around and below its card
# (y 506..) past its window (y 377..522); its button is laid out in its own coordinates.
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.fixed=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/fixed.png" "$apk" > "$root/fixed.log" 2>&1 ||
    fail "headless fixed size dialog" "$root/fixed.log"
grep -q '^D/Popup: fixed dialog 320x719$' "$root/fixed.log" ||
    fail "fixed size dialog size" "$root/fixed.log"
want='dialog activity 320x145 at 50,377 button 66,458 288x48'
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.dialogactivity=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/dialog-activity.png" "$apk" \
    > "$root/dialog-activity.log" 2>&1 || fail "headless dialog activity" "$root/dialog-activity.log"
got=$(grep '^D/Popup: dialog activity [0-9]' "$root/dialog-activity.log" | sed 's/^D\/Popup: //')
[ "$got" = "$want" ] || {
    printf 'want:\n%s\ngot:\n%s\n' "$want" "$got" >&2
    fail "dialog activity window" "$root/dialog-activity.log"
}
java "$root/Probe.java" "$root/dialog-activity.png" 1 1 "#646464" 4 300 400 "#ffffff" 4 \
    92 425 "#212121" 40 210 510 "#515151" 3 210 530 "#5b5b5b" 3 ||
    fail "dialog activity snapshot" "$root/dialog-activity.log"
# Headless: a translucent Activity over the main one shows a dialog whose theme dims by 0.32
# (as Material 3's dialogs do): the main Activity shows through both, dimmed once by the
# theme's amount (#fafafa to #aaaaaa), not once per Activity window below the dialog.
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.translucent=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/translucent.png" "$apk" \
    > "$root/translucent.log" 2>&1 || fail "headless translucent dialog" "$root/translucent.log"
grep -q '^D/Popup: translucent dialog shown$' "$root/translucent.log" ||
    fail "translucent dialog shown" "$root/translucent.log"
java "$root/Probe.java" "$root/translucent.png" 1 1 "#aaaaaa" 3 ||
    fail "translucent dialog dim" "$root/translucent.log"
# Live: the same window; a click on its button reaches it (input in its own coordinates),
# Escape (Back) finishes it and the main Activity shows undimmed.
dialogact=$root/dialog-activity-live.log
cat > "$root/steps-dialog-activity" <<STEPS
wait-log "^D/Popup: dialog activity [0-9]" 30000
expect-pixel 1 1 #646464 4 5000
screenshot $root/dialog-activity-live.png
expect-pixel 300 400 #ffffff 4 5000
expect-pixel 210 510 #515151 3 5000
click 210 482
wait-log "^D/Popup: dialog activity click"
key Escape
wait-log "^D/Popup: dialog activity destroyed"
expect-pixel 1 1 #fafafa 4 5000
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$dialogact" --script "$root/steps-dialog-activity" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.dialogactivity=1 "$apk" ||
    fail "live dialog activity" "$dialogact"
cat "$dialogact" >> "$log"
# Live with Droiduin's title bar (40 px; Back at 20,20): the dialog activity is in the task's
# one window, so the bar's Back finishes it and the main Activity stays, undimmed, below the
# bar; a second Back finishes the main Activity.
dialogbar=$root/dialog-activity-bar.log
cat > "$root/steps-dialog-activity-bar" <<STEPS
wait-log "^D/Popup: dialog activity [0-9]" 30000
expect-pixel 1 41 #646464 4 5000
click 20 20
wait-log "^D/Popup: dialog activity destroyed"
expect-pixel 1 41 #fafafa 4 5000
click 20 20
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$dialogbar" --script "$root/steps-dialog-activity-bar" -- \
    env DROIDUIN_CAPTION=always DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dpopup.dialogactivity=1 "$apk" ||
    fail "dialog activity: the title bar's Back" "$dialogbar"
cat "$dialogbar" >> "$log"

# ---- 2e. stacking: popups and dialogs in Android's z-order ----
# A popup on the Activity (green, 20..220 x 250..450), then a dialog (blue, 60..360 x
# 300..600) covers it; a popup of the dialog (yellow, 80..160 x 360..440) is over the dialog;
# a popup on the Activity opened after the dialog (magenta, 300..400 x 560..660) is below it.
# With the dialog gone, the covered popups show where it was.
stacking=$root/stacking.log
cat > "$root/steps-stacking" <<STEPS
wait-log "^D/Popup: stacking shown" 30000
expect-pixel 40 270 #00ff00 6 5000
expect-pixel 100 320 #0000ff 6 5000
expect-pixel 200 440 #0000ff 6 5000
expect-pixel 120 400 #ffff00 6 5000
expect-pixel 310 580 #0000ff 6 5000
expect-pixel 380 640 #ff00ff 6 5000
key Escape
wait-log "^D/Popup: stacking dialog dismissed"
expect-pixel 100 320 #00ff00 6 5000
expect-pixel 120 400 #00ff00 6 5000
expect-pixel 310 580 #ff00ff 6 5000
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$stacking" --script "$root/steps-stacking" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.stacking=1 "$apk" || fail "live stacking" "$stacking"
cat "$stacking" >> "$log"

# ---- 2f. a popup gone before the GPU renderer takes over ----
# On a GPU cage, with the GPU renderer's takeover held back 3 s: the PopupWindow opens and
# is dismissed while raster draws, then the takeover draws the shown windows again, never the
# destroyed popup (its surface is gone: a swapchain on it crashed RADV's WSI), and the Activity
# keeps drawing on the GPU renderer. Skipped without a render node or when cage can't start.
late=$root/gpu-late.log
cat > "$root/steps-gpu-late" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait 300
click 124 212
wait-log "^D/Popup: popup shown"
wait 300
click 350 700
wait-log "^D/Popup: popup dismissed"
wait-log "^I/droiduin: renderer (Vulkan|Gl) " 10000
wait 500
click 124 212
wait-log "^D/Popup: popup shown"
expect-pixel 100 330 #94bb96 6 5000
click 350 700
wait-log "^D/Popup: popup dismissed"
key Escape
wait-exit 30000
STEPS
if target/debug/wl-inject --renderer gles2 --size 420x900 --log "$late" \
    --script "$root/steps-gpu-late" -- env DROIDUIN_ROOT="$root/prefix" \
    DROIDUIN_TEST_GPU_DELAY_MS=3000 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 "$apk"; then
    gpu_late="GPU takeover after a closed popup on $(grep -o '^I/droiduin: renderer [A-Za-z]*' "$late" | tail -n 1 | cut -d' ' -f3)"
    cat "$late" >> "$log"
elif ! grep -q '^D/Popup: ' "$late"; then
    gpu_late="GPU takeover after a closed popup skipped (cage did not start)"
else
    fail "GPU takeover after a closed popup" "$late"
fi

# ---- 3. a dialog shown before the Activity window is mapped ----
early=$root/early.log
cat > "$root/steps-early" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
# The Button behind the dialog, dimmed by 0.6 (#d6d7d7 to #565656).
expect-pixel 60 300 #565656 6 5000
screenshot $root/early.png
expect-pixel 60 380 #ffffff 4 5000
click 347 500
wait-log "^D/Popup: dialog OK"
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$early" --script "$root/steps-early" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.dialog=1 "$apk" || fail "early dialog" "$early"
cat "$early" >> "$log"

# 3b. The dialog from onCreate while the Activity's draws are held (canceled by a pre-draw
# listener for 1.5 s, as a splash screen holds them): frames keep running though the dialog's
# surface waits for its parent's next commit, so the hold ends and both draw.
held=$root/held.log
cat > "$root/steps-held" <<STEPS
wait-log "^D/Popup: hold released" 30000
wait-log "^I/Window: First frame on screen" 10000
expect-pixel 60 300 #565656 6 5000
expect-pixel 60 380 #ffffff 4 5000
key Escape
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$held" --script "$root/steps-held" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.dialog=1 -J-Dpopup.hold=1500 "$apk" ||
    fail "dialog over held draws" "$held"
cat "$held" >> "$log"

# 3c. The dialog from onCreate with an opaque Activity started over this one in the same
# message (-Dpopup.cover=create): Back finishes it, and the dialog, hidden while its Activity
# was stopped, shows again over it (dimmed) and takes input; once dismissed, the Activity
# takes input again (its Dialog button opens the dialog).
covered=$root/covered.log
cat > "$root/steps-covered" <<STEPS
wait-log "^D/Popup: cover resumed" 30000
wait 1000
key Escape
expect-pixel 60 300 #565656 6 5000
screenshot $root/covered.png
expect-pixel 60 380 #ffffff 4 5000
click 347 500
wait-log "^D/Popup: dialog OK"
wait-log "^D/Popup: dialog dismissed 1"
wait 300
click 124 52
wait-log "^D/Popup: dialog shown"
wait 500
key Escape
wait-log "^D/Popup: dialog dismissed 2"
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$covered" --script "$root/steps-covered" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.cover=create "$apk" ||
    fail "dialog after a covering Activity" "$covered"
cat "$covered" >> "$log"

# ---- 4. the framework action bar ----
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.actionbar=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/actionbar-headless.png" "$apk" > "$root/actionbar.log" 2>&1 ||
    fail "headless action bar run" "$root/actionbar.log"
# Bar (#f5f5f5, 56 dp) over the content (#fafafa), laid out as AOSP's Toolbar: the up arrow
# centered in the 56 dp navigation button (its bar at y 27), the title's P stem at the 72 dp
# inset, the subtitle under it, ADD (the action item's text appearance is all caps, as on
# Android; the first D's stem), overflow dots.
java "$root/Probe.java" "$root/actionbar-headless.png" 300 40 "#f5f5f5" 1 300 70 "#fafafa" 1 \
    28 27 "#202020" 40 74 18 "#202020" 40 83 42 "#626262" 40 352 27 "#202020" 40 \
    397 21 "#202020" 40 || fail "headless action bar snapshot" "$root/actionbar.log"
# Standalone Toolbars (ToolbarCheck), bounds as AOSP's Toolbar and ActionMenuView lay them out
# at 420 dp: the 56 dp navigation button, the title and subtitle block at the 72 dp inset and
# centered, two 48 dp action items and the 40 dp overflow button (24 dp icon, 6 + 10 dp
# padding) at the end; an empty toolbar keeps its minHeight unless collapsible; five ifRoom
# items get ActionBarPolicy's max action buttons less the overflow's slot (3 - 1 at 360 dp,
# 4 - 1 at 600 dp).
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.toolbar=1 "$apk" \
    > "$root/toolbar.log" 2>&1 || fail "headless toolbar run" "$root/toolbar.log"
for want in "toolbar full 420x56" "toolbar full ImageButton 0 0 56 56" \
    "toolbar full TextView\[Title\] 72 4 112 32" "toolbar full TextView\[Subtitle\] 72 32 126 54" \
    "toolbar full ActionMenuView 284 0 420 56" \
    "toolbar full menu/ActionMenuItemView\[One\] 284 4 332 52" \
    "toolbar full menu/ActionMenuItemView\[Two\] 332 4 380 52" \
    "toolbar full menu/OverflowMenuButton\[More options\] 380 4 420 52" \
    "toolbar empty height 56" "toolbar collapsible height 0" "toolbar actions 360dp 2 600dp 3"; do
    grep -q "^D/Popup: $want\$" "$root/toolbar.log" || fail "toolbar: $want" "$root/toolbar.log"
done
# The window decor as AOSP's PhoneWindow builds it (DecorCheck, headless, 420x900 at density
# 1). Theme.DeviceDefault.Light's action bar gets screen_toolbar: an ActionBarOverlayLayout
# with the ActionBarContainer (56 dp, actionBarSize) holding the Toolbar and the gone
# ActionBarContextView. The app targets SDK 35, so edge-to-edge enforcement keeps the decor
# from fitting system windows and the content lays out under the bar, as on Android 15;
# a theme opting out (windowOptOutEdgeToEdgeEnforcement) gets it below the bar, unless a view
# asks for SYSTEM_UI_FLAG_LAYOUT_STABLE (256), which the window then reports to every view.
# ActionBar.hide() animates the container away, then it is gone. FEATURE_ACTION_BAR_OVERLAY
# lays the content under the bar, which keeps its elevation shadow. Theme.Light (a title, no action bar) gets
# screen_title: the action mode stub, the 25 dp title bar (windowTitleSize, gray title_bar
# background whose padding insets the title) and the content. A FrameLayout takes its
# fill-gravity foreground's padding (10, 20, 30, 40) as AOSP's does: its single match_parent
# child is measured inside the view's own padding and placed at the foreground's.
# A theme's fitsSystemWindows reaches every view: edge to edge the outermost content view takes
# the (zero) insets as its padding and consumes them, so the views inside keep theirs; where the
# window fits the decor itself, the decor consumes them before the content. The decor keeps its
# background's padding either way.
# An Activity's window is active once it is resumed, a Dialog's never (React Native's modal asks
# for it); of the windows in one container only the last one made active is.
for mode in toolbar optout stable overlay title foreground fits fitsoptout active; do
    DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.decor=$mode \
        $(case $mode in overlay|title) echo "-J-Ddroiduin.snapshot=$PWD/$root/decor-$mode.png" ;; esac) \
        "$apk" > "$root/decor-$mode.log" 2>&1 || fail "headless decor $mode run" "$root/decor-$mode.log"
done
check_decor() {
    mode=$1
    shift
    for want in "$@"; do
        grep -q "^D/Popup: decor $want\$" "$root/decor-$mode.log" ||
            fail "decor $mode: $want" "$root/decor-$mode.log"
    done
}
check_decor toolbar "0 DecorView 0 0 420 900" \
    "1 ActionBarOverlayLayout#decor_content_parent 0 0 420 900" \
    "2 FrameLayout#content 0 0 420 900" "2 ActionBarContainer#action_bar_container 0 0 420 56" \
    "3 Toolbar#action_bar 0 0 420 56" "4 TextView 16 14 68 42" \
    "3 ActionBarContextView#action_context_bar 0 0 0 0 gone" \
    "hidden showing=false container=8 content 0"
check_decor optout "2 FrameLayout#content 0 56 420 900" \
    "2 ActionBarContainer#action_bar_container 0 0 420 56"
check_decor stable "2 FrameLayout#content 0 0 420 900" "stable window=256"
check_decor overlay "2 FrameLayout#content 0 0 420 900" \
    "2 ActionBarContainer#action_bar_container 0 0 420 56" "3 Toolbar#action_bar 0 0 420 56"
check_decor title "1 LinearLayout 0 0 420 900" "2 ViewStub#action_mode_bar_stub 0 0 0 0 gone" \
    "2 FrameLayout 0 0 420 25" "3 TextView#title 6 1 414 23" "2 FrameLayout#content 0 25 420 900"
check_decor foreground "foreground child 10 20 430 920"
check_decor fits "fits outer 0 0 0 0 inner 1 2 3 4 decor 10 20 30 40"
check_decor fitsoptout "fits outer 1 2 3 4 inner 1 2 3 4 decor 10 20 30 40"
check_decor active "active created=false resumed=true dialog=false" \
    "active children=true false true"
# Overlay: the bar's surface, its shadow over the content, the title's D; screen_title: the
# gray title bar, its white title text, the white content.
java "$root/Probe.java" "$root/decor-overlay.png" 300 30 "#f1f0f7" 2 300 58 "#e7e6ec" 3 \
    300 200 "#eeedf4" 2 22 22 "#1a1b20" 40 || fail "decor overlay snapshot" "$root/decor-overlay.log"
java "$root/Probe.java" "$root/decor-title.png" 300 12 "#8a8a8a" 4 8 12 "#fafafa" 40 \
    300 100 "#ffffff" 2 || fail "decor title snapshot" "$root/decor-title.log"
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
expect-pixel 300 40 #fafafa 1 5000
screenshot $root/overflow.png
click 265 24
wait-log "^D/Popup: option Settings"
expect-pixel 300 40 #f5f5f5 1 5000
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$bar" --script "$root/steps-actionbar" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.actionbar=1 "$apk" || fail "live action bar" "$bar"
# The Activity bound a local service in onCreate: as on Android, its first frame (where the
# decor's queued menu preparation is posted) comes after the connection, so the menu is first
# prepared with the service connected.
grep -m1 '^D/Popup: options menu prepared' "$bar" | grep -q 'connected true$' ||
    fail "menu prepared before the service connected" "$bar"
cat "$bar" >> "$log"

# ---- 5. date and time picker dialogs ----
# The DatePickerDialog (opened on 2025-03-14) wraps its width, so it is measured at
# config_prefDialogWidth first (320 dp, AOSP ViewRootImpl): a card x 66..354, y 203..696: the
# header (#008577) with the year at (108,228); the month grid with next month at (316,330),
# day 14 at (278,494), 21 at (278,534); OK at (309,665). April 2025 has day 10 at (243,454).
# The year list centers the selected year at y 408, 2027 at y 510.
dates=$root/dates.log
cat > "$root/steps-date" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: date picker shown"
expect-pixel 100 250 #008577 6 5000
expect-pixel 265 494 #008577 6 5000
screenshot $root/date.png
expect-pixel 255 494 #ffffff 4
click 278 534
expect-pixel 265 534 #008577 6 5000
expect-pixel 265 494 #ffffff 4 5000
click 316 330
wait 1000
click 243 454
expect-pixel 230 454 #008577 6 5000
screenshot $root/date-april.png
click 108 228
wait 1000
screenshot $root/date-years.png
expect-pixel 210 356 #ffffff 4
click 210 510
wait 1000
click 309 665
wait-log "^D/Popup: date set 2027-4-10" 5000
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$dates" --script "$root/steps-date" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.picker=date "$apk" || fail "date picker dialog" "$dates"
cat "$dates" >> "$log"

# The TimePickerDialog (9:30 AM, 12-hour), measured at 320 dp too, is a card x 66..354,
# y 250..650: the header (#008577) with PM at (307,314), the clock centered at (210,477) with
# hour 3 at (299,477) (then minutes: 45 at (120,477)), the keyboard toggle at (101,619), OK at
# (309,619). In text input mode the hour field is at (110,478), the minute field at (160,478)
# and OK at (309,553).
times=$root/times.log
cat > "$root/steps-time" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: time picker shown"
expect-pixel 340 270 #008577 6 5000
expect-pixel 107 477 #008577 6 5000
screenshot $root/time.png
click 299 477
wait 1000
click 120 477
wait 600
click 307 314
wait 600
screenshot $root/time-set.png
expect-pixel 107 477 #008577 6
expect-pixel 286 477 #eeeeee 6
click 309 619
wait-log "^D/Popup: time set 15:45" 5000
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$times" --script "$root/steps-time" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.picker=time "$apk" || fail "time picker dialog" "$times"
cat "$times" >> "$log"
cat > "$root/steps-time-input" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Popup: time picker shown"
wait 1000
click 101 619
wait 1000
click 110 478
wait 300
key BackSpace
key BackSpace
type 11
wait 300
click 160 478
wait 300
key BackSpace
key BackSpace
type 05
wait 600
screenshot $root/time-input.png
click 309 553
wait-log "^D/Popup: time set 11:5" 5000
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$times" --script "$root/steps-time-input" -- \
    env DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.picker=time "$apk" || fail "time picker text input" "$times"
cat "$times" >> "$log"

# A Compose-style wrapped dialog: measured at config_prefDialogWidth first (AOSP
# ViewRootImpl.measureHierarchy), which its content fills.
wrap=$root/wrap.log
DROIDUIN_ROOT="$root/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.wrapdialog=1 \
    -J-Ddroiduin.snapshot="$PWD/$root/wrap.png" "$apk" > "$wrap" 2>&1 ||
    fail "headless wrapped dialog" "$wrap"
grep -q '^D/Popup: wrap dialog width=320$' "$wrap" || fail "wrapped dialog width" "$wrap"

# ---- 6. android.preference ----
prefs=$root/prefs.log
DROIDUIN_ROOT="$root/prefs-probe" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=1 -J-Dpopup.prefs=probe \
    -J-Ddroiduin.snapshot="$PWD/$root/prefs-headless.png" "$apk" > "$prefs" 2>&1 ||
    fail "headless preference probe" "$prefs"
want='stored sync=true
stored days=[wed, mon]
stored name=Ann
stored color=g
stored debug=false
stored wifi=false
defaults {color=g, days=[mon, wed], debug=false, name=Ann, sync=true, wifi=false}
stored name=Zed
defaults again name=Zed
stored name=Ann
inflated root=2 rows=8 nested=2,CheckBoxPreference sync=true,Syncing/Not syncing name=Ann,true color=g,Color: Green days=[mon, wed] file=com.example.popup_preferences
change sync=false
stored sync=false
click sync
sync clicked checked=false stored=false nameEnabled=false
change sync=true
stored sync=true
click sync
sync clicked checked=true nameEnabled=true
stored wifi=true
stored color=b
stored name=Bob
stored days=[tue]
set wifi=true color=b,Color: Blue,Blue name=Bob days=[tue]
destroyed'
got=$(sed -n 's/^D\/Prefs: //p' "$prefs")
[ "$got" = "$want" ] || {
    printf '%s\n' "$want" > "$root/prefs-want.txt"
    printf '%s\n' "$got" > "$root/prefs-got.txt"
    diff -u "$root/prefs-want.txt" "$root/prefs-got.txt" >&2 || true
    fail "preference probe log" "$prefs"
}
# Action bar, the checked Sync box, the Wi-Fi switch thumb on the right of its track.
java "$root/Probe.java" "$root/prefs-headless.png" 300 40 "#f5f5f5" 1 382 122 "#008577" 4 \
    395 357 "#008275" 4 376 357 "#b9dbd8" 4 || fail "preference snapshot" "$prefs"

# Rows (density 1): header General at y 83; in the fragment Sync (box at 382,122) y 128, Name
# y 193, Color y 258 (its dialog, 95% of the window wide: Red, Green, Blue at y 398, 446, 494,
# radio buttons at x 62), Wi-Fi y 358 (thumb at 395 when on), Advanced y 478; the nested
# screen's Debug box at (380,83), its Ringtone y 138 (the picker dialog: Default ringtone
# y 422, None y 470).
cat > "$root/steps-prefs" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
expect-pixel 25 73 #212121 40 5000
click 100 83
wait-log "^D/Prefs: fragment from=header"
expect-pixel 382 122 #008577 4 5000
screenshot $root/prefs-fragment.png
expect-pixel 18 193 #535353 40 5000
expect-pixel 376 357 #ececec 4 5000
click 100 128
wait-log "^D/Prefs: click sync"
expect-pixel 382 122 #fafafa 4 5000
expect-pixel 20 190 #c8c8c8 40 5000
click 100 258
wait-log "^D/Prefs: click color"
expect-pixel 300 700 #646464 4 5000
screenshot $root/prefs-list.png
expect-pixel 60 380 #ffffff 4 5000
expect-pixel 62 446 #008577 4 5000
click 90 398
wait-log "^D/Prefs: change color=r refused"
expect-pixel 300 700 #fafafa 4 5000
click 100 258
wait-log "^D/Prefs: click color"
wait 800
click 90 494
wait-log "^D/Prefs: stored color=b"
wait 800
click 100 358
wait-log "^D/Prefs: stored wifi=true"
expect-pixel 395 357 #008275 4 5000
click 100 478
wait-log "^D/Prefs: click nested"
expect-pixel 380 83 #646464 30 5000
screenshot $root/prefs-nested.png
expect-pixel 30 160 #fafafa 4 5000
click 100 138
wait-log "^D/Prefs: click tone"
expect-pixel 300 700 #646464 4 5000
screenshot $root/prefs-ringtone.png
expect-pixel 62 470 #008577 4 5000
click 100 422
wait-log "^D/Prefs: stored tone="
expect-pixel 300 700 #fafafa 4 5000
key Escape
expect-pixel 395 357 #008275 4 5000
key Escape
wait-log "^D/Prefs: back headers=false"
expect-pixel 25 73 #212121 40 5000
key Escape
wait-log "^D/Prefs: back headers=true"
wait-exit 30000
STEPS
prefs=$root/prefs-live.log
target/debug/wl-inject --size 420x900 --log "$prefs" --script "$root/steps-prefs" -- \
    env DROIDUIN_ROOT="$root/prefs-live" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dpopup.prefs=live "$apk" ||
    fail "live preferences" "$prefs"
want='headers 2 General multiPane=false
stored sync=true
stored days=[wed, mon]
stored name=Ann
stored color=g
stored debug=false
stored wifi=false
fragment from=header prefs=2
change sync=false
stored sync=false
click sync
click color
change color=r refused
click color
change color=b
stored color=b
change wifi=true
stored wifi=true
click wifi
click nested
click tone
change tone=content://settings/system/notification_sound
stored tone=content://settings/system/notification_sound
back headers=false
back headers=true
destroyed'
got=$(sed -n 's/^D\/Prefs: //p' "$prefs")
[ "$got" = "$want" ] || {
    printf '%s\n' "$want" > "$root/prefs-want.txt"
    printf '%s\n' "$got" > "$root/prefs-got.txt"
    diff -u "$root/prefs-want.txt" "$root/prefs-got.txt" >&2 || true
    fail "live preference log" "$prefs"
}
stored=$root/prefs-live/data/data/com.example.popup/shared_prefs/com.example.popup_preferences.xml
for value in '<boolean name="sync" value="false" />' '<string name="color">b</string>' \
    '<boolean name="wifi" value="true" />' '<string name="name">Ann</string>' \
    '<string name="tone">content://settings/system/notification_sound</string>'; do
    grep -qF "$value" "$stored" || fail "stored preferences lack $value" "$prefs"
done
cat "$prefs" >> "$log"
# Two panes in a large window (1400x1000 dp: smallest width 720 dp and xlarge): the headers on
# the left with General selected, its fragment on the right under a bread crumb title; a click
# unchecks Sync (box at 1354,202) and Escape finishes.
cat > "$root/steps-prefs-wide" <<STEPS
wait-log "^D/Prefs: fragment from=header"
wait-log "^I/Window: First frame on screen" 30000
expect-pixel 300 98 #008577 4 5000
expect-pixel 1354 202 #008577 4 5000
screenshot $root/prefs-wide.png
expect-pixel 700 500 #fafafa 4
click 700 208
wait-log "^D/Prefs: stored sync=false"
# The Android 12+ ripple (450 ms enter, 375 ms exit) fades before the switch reads
# unchecked.
expect-pixel 1354 202 #fafafa 4 5000
key Escape
wait-log "^D/Prefs: back headers=true"
wait-exit 30000
STEPS
prefs=$root/prefs-wide.log
target/debug/wl-inject --size 1400x1000 --log "$prefs" --script "$root/steps-prefs-wide" -- \
    env DROIDUIN_ROOT="$root/prefs-wide" target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.density=1 -J-Dpopup.prefs=live "$apk" ||
    fail "two-pane preferences" "$prefs"
grep -q '^D/Prefs: headers 2 General multiPane=true$' "$prefs" || fail "not two panes" "$prefs"
cat "$prefs" >> "$log"

# ---- 7. the permission dialog ----
# With "Ask each time", requestPermissions asks for location (Allow, Allow privately, Don't
# allow) and then camera (the same three answers), each in Droiduin's dialog (naming the app
# by its package: an APK run without an install has no label in packages.list; 320 dp wide,
# a two-line message and hint, then the answers: Allow privately at y 515, Don't allow at
# y 569 in the dialog centered on the 420x900 screen). The answers reach
# onRequestPermissionsResult and the prefix's store; the app pauses while asked and gets the
# results before it resumes.
perms=$root/permissions.log
mkdir -p "$root/prefix-ask/data/system"
printf '%s\n' '[default]' 'new_requests = "ask"' > "$root/prefix-ask/data/system/permissions.toml"
cat > "$root/steps-permission" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^I/Permissions: Asking for location: allow, private, deny"
wait-log "^I/SystemDialog: showing .com.example.popup: permission. .Allow com.example.popup to access this device’s location..: Allow, Allow privately, Don’t allow"
wait 600
screenshot $root/permission-location.png
expect-pixel 60 300 #f2f0f7 6
click 209 515
wait-log "^I/Permissions: Asking for camera: allow, private, deny"
wait-log "^I/SystemDialog: showing .com.example.popup: permission. .Allow com.example.popup to take pictures and record video..: Allow, Allow privately, Don’t allow"
wait 600
screenshot $root/permission-camera.png
click 209 569
wait-log "^D/Popup: permissions 7"
wait 300
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --size 420x900 --log "$perms" --script "$root/steps-permission" -- \
    env DROIDUIN_ROOT="$root/prefix-ask" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Dpopup.permission=1 "$apk" || fail "permission dialog" "$perms"
grep -q '^D/Popup: permissions 7 \[android.permission.ACCESS_FINE_LOCATION, android.permission.CAMERA\] \[0, -1\] location=0 rationale=true$' \
    "$perms" || fail "permission results" "$perms"
# Under the dialogs, as under GrantPermissionsActivity: paused once for the whole request
# (both groups), the results before onResume.
got=$(grep -e '^D/Popup: resume$' -e '^D/Popup: pause$' -e '^D/Popup: permissions ' "$perms" |
    sed 's/^D\/Popup: \([a-z]*\).*/\1/' | head -n 4 | tr '\n' ' ')
[ "$got" = "resume pause permissions resume " ] ||
    fail "lifecycle around the permission dialog: $got" "$perms"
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
# LENGTH_SHORT is 2 s, plus 333 ms for the in animation; onToastHidden comes after the
# 250 ms out animation (2583 ms on Android). Allow for the frame and log latency.
shown=$(sed -n 's/^D\/Popup: toast hidden after \([0-9]*\) ms$/\1/p' "$log")
[ "$shown" -ge 2500 ] && [ "$shown" -le 3200 ] || fail "toast shown for $shown ms" "$log"
echo "ok: popup (headless dialog snapshot; dialog centered/dim/OK/Escape/outside click, dialog typing and Spinner popup, menu item/Escape, popup outside" \
    "click, context menu item/Escape, right-click context menu, toast ${shown} ms; $gpu_late; media controller headless/live; popup screen locations headless/live; FixedSize dialog size, dialog-themed activity window headless/live, title bar Back; dialog from onCreate, again after a covering Activity; action bar; window decor layouts" \
    "snapshot, up/action/overflow item; date picker day/month/year, time picker clock and text input; wrapped dialog 320 dp;" \
    "preferences: defaults, inflation, listeners, dependency, headers, list dialog, nested screen, ringtone, Back, two panes;" \
    "permission dialog answers)"
