#!/bin/sh
# End-to-end test of a Surface drawn from another process, with the xproc-surface test APK
# live inside a headless cage through tools/wl-inject (420x900, density 1). The window
# process shows a SurfaceView at (20,20) 300x200 on a #fafafa window and parcels its Surface
# over Binder to a service in a process of its own (:gpu, no window), which draws: every
# frame is one color with its top left quarter in another, so a flipped or swizzled frame
# shows. Each Space runs the next step (see the app's MainActivity):
# 0. ANativeWindow_lock/unlockAndPost on the parceled Surface (as the :gpu process connects);
# 1. Surface.lockCanvas, on the Surface the :gpu process kept;
# 2. eglCreateWindowSurface + glClear + eglSwapBuffers, GLES 3 (three paced frames, the
#    scissor test left on across the swaps);
# 3. the same with a GLES 2 context (no glBlitFramebuffer: the frame is read back);
# 4. 40 frames at swap interval 0: more than the display takes; none hangs, the last shows;
# 5. the SurfaceView becomes 200x300: the Surface the :gpu process holds follows (the size
#    ANativeWindow reports, and the frame it locks);
# 6. a new EGL window surface at that size;
# 7. 20 EGL window surfaces in one context, each destroyed while no context is current, as a
#    browser does when its window is resized: the context keeps no more textures than the
#    last surface's frames;
# 8. the :gpu process draws and dies: the window process is told (its buffers are dropped),
#    stays up with the last frame on screen, and its Surface stays valid;
# 9. the new :gpu process the binding started gets the Surface and draws.
# The session runs twice: on cage's pixman renderer, which takes no dmabufs (every frame goes
# through the shared memory), then on its GLES renderer, where EGL frames go as dmabufs if
# the compositor and the EGL driver allow (reported; skipped where cage has no GLES renderer).
# The :gpu process's EGL display must be the same in both (logged renderer).
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
unset WAYLAND_DISPLAY DISPLAY AT_SPI_BUS_ADDRESS XDG_ACTIVATION_TOKEN
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/xproc-surface/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system -p wl-inject
apk=tests/apks/xproc-surface/build/xproc-surface.apk

t=$PWD/target/framework-tests/xproc-surface
rm -rf "$t" && mkdir -p "$t"
export DROIDUIN_ROOT="$t/prefix"
# Nothing of the desktop session: no bus is reachable.
export DBUS_SESSION_BUS_ADDRESS="unix:path=$t/no-bus" DBUS_SYSTEM_BUS_ADDRESS="unix:path=$t/no-bus"
# The broker's socket: never the desktop's (the gate gives each step its own). Short: socket
# paths under it must fit in sun_path.
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    # Not under target/: a long checkout path would overflow it.
    export XDG_RUNTIME_DIR="/run/user/$(id -u)/xps-$$"
    mkdir -m 700 "$XDG_RUNTIME_DIR"
    trap 'rm -rf "$XDG_RUNTIME_DIR"' EXIT
fi
rt=$XDG_RUNTIME_DIR
d=$PWD/target/debug/droiduin
"$d" install --framework target/framework "$apk" > /dev/null 2>&1

fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}

# frame <name> <color> <corner> [x y w h]: steps checking the view's rect (default
# 20,20 300x200) shows <color> with its top left quarter <corner>.
frame() {
    x=${4:-20} y=${5:-20} w=${6:-300} h=${7:-200}
    echo "wait 700"
    echo "screenshot $t/$renderer-$1.png"
    echo "expect-pixel $((x + w / 4)) $((y + h / 4)) #$3 4"
    echo "expect-pixel $((x + w * 3 / 4)) $((y + h / 4)) #$2 4"
    echo "expect-pixel $((x + w / 4)) $((y + h * 3 / 4)) #$2 4"
    echo "expect-pixel $((x + w * 3 / 4)) $((y + h * 3 / 4)) #$2 4"
    echo "expect-pixel $((x + w - 2)) $((y + h - 2)) #$2 4"
}

# session <renderer>: the whole walk on cage's <renderer>; its log is $t/<renderer>.log.
session() {
    renderer=$1
    log=$t/$renderer.log
    {
        echo 'wait-log "^I/Window: First frame on screen" 60000'
        echo 'wait-log "^D/Xproc: step 0: lock 300x200$" 60000'
        frame lock e53935 1e88e5
        echo 'expect-pixel 10 10 #fafafa 4'
        echo 'expect-pixel 340 100 #fafafa 4'
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 1: canvas 300x200$" 20000'
        frame canvas 43a047 ff9800
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 2: egl3 300x200$" 20000'
        frame egl3 ff9800 8e24aa
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 3: egl2 300x200$" 20000'
        frame egl2 3949ab c0ca33
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 4: unpaced 300x200$" 30000'
        frame unpaced 6d4c41 00acc1
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 5: resized 200x300$" 20000'
        frame resized 00897b fdd835 20 20 200 300
        echo 'expect-pixel 270 100 #fafafa 4'
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 6: egl3 200x300$" 20000'
        frame egl-resized 5e35b1 f4511e 20 20 200 300
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 7: recreate ok$" 20000'
        frame recreated 7cb342 8e24aa 20 20 200 300
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 8: die 200x300$" 20000'
        echo 'wait-log "^D/Xproc: disconnected, surface valid true$" 20000'
        echo "wait-log \"^I/droiduin: a Surface's producer process died\" 20000"
        frame died 546e7a ffb300 20 20 200 300
        echo 'wait-log "^D/Xproc: connected 2$" 60000'
        echo 'key space'
        echo 'wait-log "^D/Xproc: step 9: recovered 200x300$" 20000'
        frame recovered d81b60 3949ab 20 20 200 300
        echo 'key Escape'
        echo 'wait-log "^D/Xproc: destroyed$" 20000'
        echo 'wait-exit 60000'
    } > "$t/$renderer.steps"
    # The app runs on the cage's display (an absolute path) with the test's runtime dir, so
    # its broker and the :gpu process it starts stay the test's.
    timeout -k 10 400 target/debug/wl-inject --renderer "$renderer" --size 420x900 \
        --log "$log" --script "$t/$renderer.steps" -- sh -c '
        WAYLAND_DISPLAY="$XDG_RUNTIME_DIR/$WAYLAND_DISPLAY" XDG_RUNTIME_DIR="$1" \
            exec "$2" run --framework target/framework -J-Ddroiduin.density=1 com.example.xproc' \
        sh "$rt" "$d"
}

checks() { # checks <log>: what every session's log must (not) hold
    if grep -q 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|^E/droiduin: remote' "$1"; then
        echo "FAIL: framework gaps, uncaught exceptions or failed posts:" >&2
        grep -B2 -A6 'NotImplemented\|^Exception in thread\|FATAL EXCEPTION\|^E/droiduin: remote' "$1" >&2
        exit 1
    fi
    # Two :gpu processes, neither the window's.
    [ "$(grep -c 'D/XprocGpu: bound, pid ' "$1")" = 2 ] || fail "two :gpu processes" "$1"
    grep -q '^I/XprocNative: egl: GLES 3 on ' "$1" || fail "the :gpu process's EGL" "$1"
}

session pixman || fail "wl-inject failed (pixman)" "$t/pixman.log"
checks "$t/pixman.log"
grep -q '^I/droiduin: remote Surface: EGL frames are read back' "$t/pixman.log" ||
    fail "frames read back on a compositor without dmabufs" "$t/pixman.log"
gpu=$(sed -n 's/^I\/XprocNative: egl: GLES 3 on //p' "$t/pixman.log" | head -n 1)

dmabuf="not exercised (cage has no GLES renderer here)"
if session gles2; then
    checks "$t/gles2.log"
    if grep -q '^I/droiduin: remote Surface: EGL frames go as dmabufs' "$t/gles2.log"; then
        dmabuf="dmabufs (no CPU copy)"
    else
        dmabuf="read back ($(sed -n 's/^I\/droiduin: remote Surface: EGL frames are read back, not dmabufs: //p' "$t/gles2.log" | head -n 1))"
    fi
elif grep -q '^D/Xproc: step 0' "$t/gles2.log" 2> /dev/null; then
    fail "wl-inject failed (gles2)" "$t/gles2.log"
fi

echo "ok: xproc-surface (a Surface parceled to another process: ANativeWindow lock, Canvas," \
    "EGL GLES 3 and 2, unpaced swaps, resize, surfaces made again, producer death and a new producer; on pixman" \
    "through shared memory; on GLES: $dmabuf; :gpu EGL on $gpu)"
