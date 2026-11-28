#!/bin/sh
# A dialog-themed Activity as its task's root (tests/apks/prompt: an app whose launcher
# activity is a small prompt), live in a headless cage (tools/wl-inject, 600x1000, density 1).
#
# 1. Launched fresh, the toplevel opens of fixed size (min = max) and is cropped to the dialog
#    and its shadow room, while the app's display stays the default window size (450x800 dp):
#    the dialog is measured as on a phone. Cage forces every toplevel to its output's size,
#    so there the crop is centered in it (on a floating desktop the window is the crop's
#    size: part 5). Back finishes it and the app ends; nothing is remembered.
# 2. Launched again, a click (landing in the dialog's own coordinates) opens the app's full
#    activity: the crop ends, the window shows the full activity at the usual size, and the
#    app's window state remembers that its dialog root went on to a full window.
# 3. Launched once more, the window opens as a normal one (no crop): the prompt floats in it.
# 4. The full activity as the root opens the prompt over itself: it floats inside that window
#    over the dim, as any dialog-themed Activity started from an app window.
# 5. When weston is installed, on its headless desktop shell (floating windows, its own
#    socket): with Droiduin's title bar the window is the dialog's card (the bar's shadow
#    stands for the dialog's), and without it the card with the dialog's shadow room.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/prompt/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

root=target/framework-tests/prompt
rm -rf "$root" && mkdir -p "$root"
apk=tests/apks/prompt/build/prompt.apk
state=$root/prefix/data/data/com.example.prompt/.droiduin_window
card='#ffffff'
app='#3366cc'
dimmed='#142952'

# run NAME PREFIX [INTENT ARGS...]: runs the prompt APK in prefix $root/PREFIX with the steps
# in $root/NAME.steps.
run() {
    name=$1
    prefix=$root/$2
    shift 2
    log=$root/$name.log
    target/debug/wl-inject --size 600x1000 --log "$log" --script "$root/$name.steps" -- \
        env DROIDUIN_ROOT="$prefix" target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.density=1 "$apk" "$@" || {
        echo "FAIL: $name: wl-inject failed; app log:" >&2
        grep -v '\[INFO\]' "$log" >&2 || true
        exit 1
    }
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log"; then
        echo "FAIL: $name: framework gaps or uncaught exceptions:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION' "$log" >&2
        exit 1
    fi
}

# expect NAME WANT: the app's lines and the display's crop lines of run NAME are WANT.
expect() {
    got=$(grep "^D/\(Prompt\|Main\): \|^I/droiduin: window 0: \(toplevel\|crop\)\|^I/Window: The dialog" \
        "$root/$1.log" | sed 's/^[DI]\/[a-zA-Z]*: //; s/ app_id=[^ ]* title="[^"]*"//')
    if [ "$got" != "$2" ]; then
        printf 'FAIL: %s:\n--- want\n%s\n--- got\n%s\n' "$1" "$2" "$got" >&2
        exit 1
    fi
}

cat > "$root/dialog.steps" << EOF
wait-log "^D/Prompt: display" 30000
wait 300
screenshot $root/dialog.png
expect-pixel 300 560 $card 4
expect-pixel 300 300 #000000 4
expect-pixel 300 700 #000000 4
key Escape
wait-exit 10000
EOF
run dialog prefix
expect dialog 'window 0: toplevel size=450x800 min=450x800 logical dialog
display 450x800 dp, window 385x198 at 32,301
window 0: crop 449x262 at 0,269, card 353x166 at 48,317 logical
destroyed'
[ "$(cut -d' ' -f4 "$state" 2> /dev/null)" != 1 ] || {
    echo "FAIL: dialog: a prompt that only finished was remembered as going on to a full window" >&2
    exit 1
}

cat > "$root/full.steps" << EOF
wait-log "^D/Prompt: display" 30000
wait 300
click 300 560
wait-log "^D/Main: size" 10000
wait 300
screenshot $root/full.png
expect-pixel 300 600 $app 8
expect-pixel 10 990 $app 8
key Escape
wait-exit 10000
EOF
run full prefix
expect full 'window 0: toplevel size=450x800 min=450x800 logical dialog
display 450x800 dp, window 385x198 at 32,301
window 0: crop 449x262 at 0,269, card 353x166 at 48,317 logical
touch 177,97
window 0: crop off
The dialog root went on to a full window; remembered
destroyed
size 600x1000 dp'
[ "$(cut -d' ' -f4 "$state")" = 1 ] || {
    echo "FAIL: full: not remembered: $(cat "$state")" >&2
    exit 1
}

cat > "$root/again.steps" << EOF
wait-log "^D/Prompt: display" 30000
wait 300
screenshot $root/again.png
expect-pixel 300 500 $card 4
key Escape
wait-exit 10000
EOF
run again prefix
expect again 'window 0: toplevel size=450x800 min=200x200 logical
display 600x1000 dp, window 580x198 at 10,401
destroyed'

cat > "$root/fromapp.steps" << EOF
wait-log "^D/Main: size" 30000
key a
wait-log "^D/Prompt: display" 10000
wait 300
screenshot $root/fromapp.png
expect-pixel 300 500 $card 4
expect-pixel 10 990 $dimmed 8
key Escape
wait-log "^D/Prompt: destroyed"
key Escape
wait-exit 10000
EOF
run fromapp prefix-app --component com.example.prompt.MainActivity
expect fromapp 'window 0: toplevel size=450x800 min=450x800 logical dialog
window 0: crop off
size 600x1000 dp
display 600x1000 dp, window 580x198 at 10,401
destroyed'

# wrun NAME WANT [ENV...]: runs the prompt APK under weston, finishing by itself (weston ends
# with it), and checks the window's last letterbox line is WANT.
wrun() {
    name=$1
    want=$2
    shift 2
    log=$root/$name.log
    timeout 120 env -u WAYLAND_DISPLAY -u DISPLAY "$@" weston -B headless --renderer=pixman \
        --no-config -S "droiduin-test-prompt-$$" --width=1200 --height=1000 -- \
        env WAYLAND_DISPLAY="droiduin-test-prompt-$$" DROIDUIN_ROOT="$root/prefix-weston" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 "$apk" \
        --component com.example.prompt.PromptActivity --ei finishAfter=1500 > "$log" 2>&1 || {
        echo "FAIL: $name: weston run failed; log:" >&2
        cat "$log" >&2
        exit 1
    }
    got=$(grep '^I/droiduin: window 0: letterbox' "$log" | tail -1 | sed 's/^I\/droiduin: //')
    if [ "$got" != "$want" ]; then
        printf 'FAIL: %s: want "%s", got "%s"\n' "$name" "$want" "$got" >&2
        exit 1
    fi
}
floating=skipped
if command -v weston > /dev/null; then
    # Weston has no decoration protocol: Droiduin's title bar is drawn unless turned off.
    wrun bar 'window 0: letterbox 450x800 at -48,-317 in 353x166 logical' DROIDUIN_CAPTION=
    wrun nobar 'window 0: letterbox 450x800 at 0,-269 in 449x262 logical' DROIDUIN_CAPTION=off
    floating=weston
fi

echo "ok: prompt (a dialog as its task's root gets a window of its own size while the app's display keeps the window's; going on to a full window ends that and is remembered; dialogs over an app window float inside it; floating: $floating)"
