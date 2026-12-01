#!/bin/sh
# The camera APIs on a private PipeWire and a fake camera portal, never the desktop's: starts
# a PipeWire daemon of its own (own runtime dir, no D-Bus) whose only node is a video test
# source with the Camera role, a private dbus-daemon (tests/hub/bus.conf: no service
# activation) and the fake xdg-desktop-portal Camera
# (crates/dbus-lite/examples/fake_camera_portal.rs), which hands out connections to that
# PipeWire; DROIDUIN_PORTAL_BUS points the app (sandboxed, so its host process) at it. Nothing
# links streams there, so the test links each camera stream to the source itself, as
# WirePlumber would. The camera test APK (tests/apks/camera) runs once per camera answer:
# - Allow: the camera features, Camera2 characteristics, a YUV ImageReader preview (NV21
#   planes, timestamps that match the capture results, the source's colors), a JPEG still
#   next to a preview, a SurfaceTexture bound to a GL external texture sampled by a shader,
#   and the old Camera API (NV21 preview callbacks in the app's buffers, a JPEG picture, a
#   preview into a GL external texture as Telegram's camera views use it); the test window
#   is portrait, so camera 0 is turned 90 degrees as a phone's: NV21 frames are the
#   source's portrait center crop in the sensor's layout, and a Telegram-like view (display
#   orientation 90, transform matrix, a window surface on a TextureView buffer that grows)
#   shows that crop upright at the grown size, and a picture with JPEG rotation 90 is
#   portrait; one webcam behind cameras 0 and 1 is opened by one client at a time, the newest
#   (camera 1 opened while camera 0 streams disconnects camera 0 and streams the same node
#   right after, the old Camera API evicts camera 1, camera 0 evicts that); the
#   portal is asked for access and a PipeWire remote; in every run with a camera, camcorder
#   profiles exist exactly when the system FFmpeg has H.264 and AAC encoders;
# - Allow privately: the same calls see the stand-in camera's placeholder picture, and the
#   portal is never asked for access;
# - Don't allow: opening fails as on Android (SecurityException, RuntimeException).
# A run without the portal (no webcam) still has a camera, as every phone: Allow gets the
# stand-in with its placeholder picture. The stand-in autofocuses (AF modes, a trigger locks
# at once, the old API's focus modes and autoFocus, the autofocus feature); the test source
# has no focus control, so it is a fixed-focus camera. The camera features of
# hasSystemFeature and getSystemAvailableFeatures agree. Skips the PipeWire runs when
# pipewire, pw-link or dbus-daemon is missing.
# Frame rate: the Allow run ends with a CameraX-like session (a 1280x720 preview into a GL
# SurfaceTexture plus a YUV ImageAnalysis reader of the same size) and fails below
# $CAMERA_FPS_FLOOR (default 20) frames per second for either output; the test source sends
# 30. With CAMERA_PERF=1 it also prints the CameraX-like matrix (preview, + analysis,
# + JPEG stills; 720p and 1080p) with the framework's per-stage timings, against the test
# source and against a 1080p/720p MJPEG webcam (crates/droiduin/examples/mjpeg_camera.rs on a
# second private PipeWire, JPEGs made by the ffmpeg command; skipped without it).
# Hidden preview (live, inside a headless cage through tools/wl-inject, -Dcamera.only=hidden):
# a 720p preview into a SurfaceView plus a YUV analysis reader; scrolling the SurfaceView out
# of view (the compositor then sends its subsurface no frame callbacks) leaves the analysis
# at (at least 70% of) its rate. Both rates are printed.
# Selfie preview (live, the stand-in camera, -Dcamera.only=selfie, at density 2 in a 900x1600
# window, held until the checks press a key): two 600x600 boxes on black show a 640x480
# preview center-cropped, one as CameraX's PreviewView does it (a SurfaceView the camera
# resolution's size in pixels, scaled and moved by its view transform), one as Persona's
# Camera2PreviewView (a SurfaceView laid out larger than its parent); the pixels must show
# each box filled and nothing outside it, on cage's
# pixman renderer (droiduin draws in software) and on a GPU cage (Vulkan) when the machine has
# a render node (a GPU cage that cannot start is a skip).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/camera/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject
sh tests/build.sh -p dbus-lite --example fake_camera_portal
[ -z "${CAMERA_PERF:-}" ] || sh tests/build.sh -p droiduin --example mjpeg_camera

root=$PWD/target/framework-tests/camera
apk=$PWD/tests/apks/camera/build/camera.apk
rm -rf "$root"
mkdir -p "$root"
checks=0

# run <name> <answer|-> <expect> [VAR=value]...: one run with the camera answer stored (none
# for -), headless, or with CAMERA_LIVE set inside a headless cage (CAMERA_STEPS: its script,
# CAMERA_RENDERER: cage's renderer, CAMERA_SCALE: output scale and density); its log in
# $root/<name>.log.
run() {
    name=$1 answer=$2 expect=$3
    shift 3
    prefix=$root/$name
    mkdir -p "$prefix/data/system"
    if [ "$answer" != - ]; then
        printf '[app."com.example.camera"]\ncamera = "%s"\n' "$answer" \
            > "$prefix/data/system/permissions.toml"
    fi
    set -- env "$@" DROIDUIN_ROOT="$prefix" XDG_DATA_HOME="$prefix/xdg-data" \
        DROIDUIN_CAMERA_PERF="${CAMERA_PERF:-}" \
        target/debug/droiduin run --framework target/framework \
        -J-Dcamera.expect="$expect" ${CAMERA_PERF:+-J-Dcamera.perf=1} \
        ${CAMERA_ONLY:+-J-Dcamera.only=$CAMERA_ONLY}
    if [ -n "${CAMERA_LIVE:-}" ]; then
        printf '%s\nwait-log "^D/Camera: done" 60000\nwait-exit 30000\n' \
            "${CAMERA_STEPS:-}" > "$root/$name.steps"
        scale=${CAMERA_SCALE:-1}
        timeout -k 10 120 target/debug/wl-inject --renderer "${CAMERA_RENDERER:-pixman}" \
            --size "${CAMERA_SIZE:-420x900}" --scale "$scale" --log "$root/$name.log" \
            --script "$root/$name.steps" -- "$@" -J-Ddroiduin.density="$scale" "$apk" \
            > "$root/$name.inject" 2>&1
    else
        timeout 120 "$@" -J-Ddroiduin.headless=1 "$apk" > "$root/$name.log" 2>&1
    fi || {
        status=$?
        case $status in
            124) why="timed out" ;;
            129 | 1[3-9][0-9] | 2[0-9][0-9]) why="killed by signal $((status - 128))" ;;
            *) why="exit status $status" ;;
        esac
        echo "FAIL: droiduin run ($name) exited nonzero ($why):" >&2
        for f in "$root/$name.inject" "$root/$name.log" "$root/$name.log.compositor"; do
            [ -e "$f" ] || continue
            echo "--- $f ($(wc -c < "$f") bytes), last 40 lines:" >&2
            tail -n 40 "$f" | cut -c 1-400 >&2
        done
        exit 1
    }
}

# expect <name> <want>: the run's D/Camera lines are exactly <want>.
expect() {
    got=$(grep '^D/Camera: ' "$root/$1.log" | sed 's/^D\/Camera: //' || true)
    if [ "$got" != "$2" ]; then
        echo "FAIL: camera $1 differs" >&2
        printf '%s\n' "$2" > "$root/$1.want"
        printf '%s\n' "$got" > "$root/$1.got"
        diff -u "$root/$1.want" "$root/$1.got" >&2 || true
        echo "full log: $root/$1.log" >&2
        exit 1
    fi
    checks=$((checks + $(printf '%s\n' "$2" | wc -l)))
}

# placeholder_lines: what a run with the stand-in camera logs (no webcam, or Allow privately).
placeholder_lines() {
    cat <<'EOF'
features any=true front=true back=true autofocus=true listed=[, .any, .autofocus, .front] ids=[0, 1]
characteristics facing=1 orientation=90 level=4 af=[1, 3, 4] minFocus=10.0 flash=false yuv=true sameSizes=true jpeg=true nv21=false fps=[[15, 15], [30, 30], [15, 30]] key=android.lens.facing keys>20=true
camera1 count=2 facing=0 orientation=90 openBack=yes
camcorder matchesEncoders=true qvga=true back=true highSpeed=false
yuv frames=true 320x240 format=35 planes=3 y=320/1 u=320/2 v=320/2 ylen=76800 vulen=38399 increasing=true results=true matched=true sequence=0/0:true
yuv content corner=57 center=98 gray=true
af mode=4 first=2 trigger=4 after=4 cancel=2
yuv events=[opened, configured, active, sessionClosed, closed]
jpeg got=true format=256 planes=1 soi=true decoded=640x480 foreignTarget=IllegalArgumentException
gl frames=true timestamp=true flip=true err=0 corner=true center=true
camera1 has320=true fps=15000-30000 format=17 focus=auto focusModes=[auto, continuous-video, continuous-picture] autoFocus=true badSize=RuntimeException frames=true len=115200 corner=57 vu=128
camera1 picture=true jpeg=640x480 shutter=1
camera1 gl frames=true timestamp=true flip=true err=0 corner=true center=true
evict first=[opened, disconnected] frames=true second=[opened, disconnected] frames=true camera1=2 third=[opened, closed]
done
EOF
}

run none allow placeholder
expect none "$(placeholder_lines)"

# Selfie preview: see the header. Inside each box (100..700 x 200..800 and 100..700 x
# 900..1500): the placeholder's background at the corners, its lens (lighter) at the center;
# black just outside.
selfie_steps() {
    echo 'wait-log "^D/Camera: selfie shown" 60000'
    echo 'wait 500'
    echo "screenshot $root/$1.png"
    for top in 200 900; do
        bottom=$((top + 600)) middle=$((top + 300))
        for at in "103 $((top + 3))" "697 $((top + 3))" "103 $((bottom - 3))" \
            "697 $((bottom - 3))"; do
            echo "expect-pixel $at #303030 8"
        done
        echo "expect-pixel 400 $middle #606060 8"
        for at in "97 $middle" "703 $middle" "400 $((top - 3))" "400 $((bottom + 3))"; do
            echo "expect-pixel $at #000000 8"
        done
    done
    # Each check is a fresh capture (slow under load); the app keeps the preview up until this.
    echo 'key space'
}
# selfie <cage renderer>
selfie() {
    CAMERA_LIVE=1 CAMERA_ONLY=selfie CAMERA_SIZE=900x1600 CAMERA_SCALE=2 \
        CAMERA_RENDERER=$1 CAMERA_STEPS=$(selfie_steps "selfie-$1") \
        run "selfie-$1" allow placeholder
    if grep -q '^D/Camera: selfie no key' "$root/selfie-$1.log"; then
        echo "FAIL: selfie-$1: the key ending the preview never reached the app" >&2
        exit 1
    fi
}
selfie pixman
checks=$((checks + 1))
if ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    echo "skip: selfie preview on a GPU cage (no render node)"
elif (selfie gles2) 2> "$root/selfie-gles2.err"; then
    checks=$((checks + 1))
elif ! grep -q 'D/Camera' "$root/selfie-gles2.log" 2> /dev/null; then
    echo "skip: selfie preview on a GPU cage (cage did not start; see $root/selfie-gles2.inject)"
else
    cat "$root/selfie-gles2.err" >&2
    exit 1
fi

if ! command -v pipewire > /dev/null || ! command -v pw-link > /dev/null \
    || ! command -v dbus-daemon > /dev/null; then
    echo "skip: cameras on PipeWire (no pipewire, pw-link or dbus-daemon)"
    echo "ok: camera ($checks checks)"
    exit 0
fi

# PipeWire's videotestsrc aborts while the daemon shuts down; keep that out of the host's
# core dump store.
ulimit -c 0

# A private PipeWire: its own runtime dir (short, for the socket path), no D-Bus, and only a
# test source with the Camera role (with $2 = none: no source; a client adds one).
pw=$(mktemp -d "${TMPDIR:-/tmp}/droiduin-pw.XXXXXX")
pw_top=$pw
pw_pid=
bus_pid=
portal_pid=
mjpeg_pid=
cleanup() {
    for p in $mjpeg_pid $portal_pid $bus_pid $pw_pid; do
        kill "$p" 2> /dev/null || true
    done
    rm -rf "$pw_top"
}
trap cleanup EXIT INT TERM
# start_pipewire <runtime dir> [none]: starts the daemon; its pid in $pw_pid.
start_pipewire() {
    mkdir -p "$1"
    objects='{ factory = adapter args = {
        factory.name = videotestsrc node.name = test-camera node.description = "Test Camera"
        media.class = Video/Source media.role = Camera node.driver = true live = true } }'
    [ "${2:-}" != none ] || objects=
    cat > "$1/test.conf" <<CONF
context.properties = { support.dbus = false core.daemon = true core.name = pipewire-0 }
context.spa-libs = {
    video.convert.* = videoconvert/libspa-videoconvert
    videotestsrc = videotestsrc/libspa-videotestsrc
    support.* = support/libspa-support
}
context.modules = [
    { name = libpipewire-module-protocol-native }
    { name = libpipewire-module-access }
    { name = libpipewire-module-metadata }
    { name = libpipewire-module-client-node }
    { name = libpipewire-module-adapter }
    { name = libpipewire-module-spa-node-factory }
    { name = libpipewire-module-link-factory }
]
context.objects = [ $objects ]
CONF
    env -u DBUS_SESSION_BUS_ADDRESS XDG_RUNTIME_DIR="$1" PIPEWIRE_RUNTIME_DIR="$1" \
        pipewire -c "$1/test.conf" > "$1/daemon.log" 2>&1 &
    pw_pid=$!
    for _ in $(seq 50); do [ -S "$1/pipewire-0" ] && break; sleep 0.1; done
}
start_pipewire "$pw"

# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-camera-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$root/bus.conf"
dbus-daemon --config-file="$root/bus.conf" --nofork > /dev/null 2>&1 &
bus_pid=$!
sleep 0.3
portal_log=$root/portal.log
# start_portal <pipewire runtime dir>: the fake portal handing out that daemon.
start_portal() {
    target/debug/examples/fake_camera_portal "$addr" "$1/pipewire-0" > "$portal_log" 2>&1 &
    portal_pid=$!
    for _ in $(seq 50); do grep -q ready "$portal_log" 2> /dev/null && break; sleep 0.1; done
}
start_portal "$pw"
source_port=test-camera:capture_1

# camera_run <name> <answer> <expect>: a run against the fake portal, linking each camera
# stream to the source ($source_port) while it lasts.
camera_run() {
    : > "$portal_log.mark"
    lines=$(wc -l < "$portal_log")
    # The host restricts the portal's connection from one of its own, to the same daemon.
    run "$@" DROIDUIN_PORTAL_BUS="$addr" PIPEWIRE_RUNTIME_DIR="$pw" PIPEWIRE_REMOTE=pipewire-0 &
    app=$!
    pwenv="env PIPEWIRE_RUNTIME_DIR=$pw timeout 5"
    while kill -0 "$app" 2> /dev/null; do
        for port in $($pwenv pw-link -i 2> /dev/null | grep '^droiduin-camera:' || true); do
            $pwenv pw-link "$source_port" "$port" > /dev/null 2>&1 || true
        done
        sleep 0.05
    done
    wait "$app"
    tail -n +"$((lines + 1))" "$portal_log" | sort -u | tr '\n' ' ' > "$root/$1.portal"
}

camera_run allow allow source
expect allow "features any=true front=true back=true autofocus=false listed=[, .any, .front] ids=[0, 1]
characteristics facing=1 orientation=90 level=4 af=[0] minFocus=0.0 flash=false yuv=true sameSizes=true jpeg=true nv21=false fps=[[15, 15], [24, 24], [25, 25], [30, 30], [15, 30]] key=android.lens.facing keys>20=true
camera1 count=2 facing=0 orientation=90 openBack=yes
camcorder matchesEncoders=true qvga=true back=true highSpeed=false
yuv frames=true 320x240 format=35 planes=3 y=320/1 u=320/2 v=320/2 ylen=76800 vulen=38399 increasing=true results=true matched=true sequence=0/0:true
yuv content bars=true colors=true
af mode=0 first=0 trigger=0 after=0 cancel=0
yuv events=[opened, configured, active, sessionClosed, closed]
jpeg got=true format=256 planes=1 soi=true decoded=640x480 foreignTarget=IllegalArgumentException
gl frames=true timestamp=true flip=true err=0 varied=true
camera1 has320=true fps=15000-30000 format=17 focus=fixed focusModes=[fixed] autoFocus=true badSize=RuntimeException frames=true len=115200 nonzero=true
camera1 picture=true jpeg=640x480 shutter=1
camera1 gl frames=true timestamp=true flip=true err=0 varied=true
camera1 portrait display=90 shown=true size=120x160 bars=cyan,green,magenta jpeg=480x640
evict first=[opened, disconnected] frames=true second=[opened, disconnected] frames=true camera1=2 third=[opened, closed]
done"
grep -q 'AccessCamera' "$root/allow.portal" && grep -q 'OpenPipeWireRemote' "$root/allow.portal" || {
    echo "FAIL: Allow did not ask the portal for the camera: $(cat "$root/allow.portal")" >&2
    exit 1
}
# fps_floor <log>: the CameraX-like 720p preview + analysis keeps up.
fps_floor() {
    line=$(grep '^D/CameraPerf: 1280x720 preview+analysis ' "$1" | head -1)
    floor=${CAMERA_FPS_FLOOR:-20}
    rates=$(printf '%s\n' "$line" | sed -n 's/.* preview=\([0-9.]*\)fps analysis=\([0-9.]*\)fps.*/\1 \2/p')
    # shellcheck disable=SC2086
    set -- $rates
    if [ $# -ne 2 ] || ! awk -v a="$1" -v b="$2" -v f="$floor" 'BEGIN { exit !(a >= f && b >= f) }'; then
        echo "FAIL: camera frame rate under $floor fps: ${line:-no CameraPerf line}" >&2
        echo "full log: $1" >&2
        exit 1
    fi
    checks=$((checks + 1))
}
fps_floor "$root/allow.log"
grep '^D/CameraPerf: \|camera perf:' "$root/allow.log" || true

CAMERA_LIVE=1 CAMERA_ONLY=hidden camera_run hidden allow source
if ! grep -qx 'D/Camera: hidden valid=true fullRate=true' "$root/hidden.log"; then
    echo "FAIL: a hidden SurfaceView preview holds the camera back:" >&2
    grep '^D/Camera\|^E/' "$root/hidden.log" >&2 || cat "$root/hidden.inject" "$root/hidden.log" >&2
    exit 1
fi
checks=$((checks + 1))
grep '^D/CameraPerf: hidden' "$root/hidden.log"

camera_run private private placeholder
expect private "$(placeholder_lines)"
if grep -q 'AccessCamera\|OpenPipeWireRemote' "$root/private.portal"; then
    echo "FAIL: Allow privately reached the camera portal: $(cat "$root/private.portal")" >&2
    exit 1
fi

camera_run denied deny denied
expect denied "features any=true front=true back=true autofocus=true listed=[, .any, .autofocus, .front] ids=[0, 1]
characteristics facing=1 orientation=90 level=4 af=[1, 3, 4] minFocus=10.0 flash=false yuv=true sameSizes=true jpeg=true nv21=false fps=[[15, 15], [30, 30], [15, 30]] key=android.lens.facing keys>20=true
camera1 count=2 facing=0 orientation=90 openBack=refused
camcorder matchesEncoders=true qvga=true back=true highSpeed=false
denied check=-1 camera2=SecurityException camera1=RuntimeException
done"
if grep -q 'AccessCamera\|OpenPipeWireRemote' "$root/denied.portal"; then
    echo "FAIL: Don't allow reached the camera portal: $(cat "$root/denied.portal")" >&2
    exit 1
fi
if [ -n "${CAMERA_PERF:-}" ]; then
    if command -v ffmpeg > /dev/null; then
        # A webcam's MJPEG (4:2:2, moving bars) at 1080p and 720p, alone on a second daemon.
        jpegs=$root/jpegs
        mkdir -p "$jpegs"
        for size in 1920x1080 1280x720; do
            ffmpeg -v error -f lavfi -i "testsrc2=size=$size:rate=30" -frames:v 30 \
                -pix_fmt yuvj422p -q:v 4 "$jpegs/$size-%02d.jpg"
        done
        kill "$portal_pid" 2> /dev/null || true
        wait "$portal_pid" 2> /dev/null || true
        kill "$pw_pid" 2> /dev/null || true
        wait "$pw_pid" 2> /dev/null || true
        pw=$pw/mjpeg
        start_pipewire "$pw" none
        target/debug/examples/mjpeg_camera "$pw/pipewire-0" "$jpegs" > "$root/mjpeg.log" 2>&1 &
        mjpeg_pid=$!
        for _ in $(seq 50); do grep -q ready "$root/mjpeg.log" 2> /dev/null && break; sleep 0.1; done
        source_port=$(env PIPEWIRE_RUNTIME_DIR="$pw" timeout 5 pw-link -o | grep '^mjpeg-camera:' | head -1)
        start_portal "$pw"
        CAMERA_ONLY=perf camera_run mjpeg allow source
        echo "MJPEG webcam:"
        grep '^D/CameraPerf: \|camera perf:' "$root/mjpeg.log" || true
    else
        echo "skip: MJPEG camera performance (no ffmpeg)"
    fi
fi
echo "ok: camera ($checks checks)"
