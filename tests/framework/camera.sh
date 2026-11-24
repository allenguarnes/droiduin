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
#   portrait; the
#   portal is asked for access and a PipeWire remote; in every run with a camera, camcorder
#   profiles exist exactly when the system FFmpeg has H.264 and AAC encoders;
# - Allow privately: the same calls see the stand-in camera's placeholder picture, and the
#   portal is never asked for access;
# - Don't allow: opening fails as on Android (SecurityException, RuntimeException).
# A run without the portal sees no cameras and no camera features. Skips the PipeWire runs
# when pipewire, pw-link or dbus-daemon is missing. Timings (D/CameraPerf) are printed, not
# compared.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/camera/build.sh > /dev/null
cargo build -q -p droiduin
cargo build -q -p dbus-lite --example fake_camera_portal

root=$PWD/target/framework-tests/camera
apk=$PWD/tests/apks/camera/build/camera.apk
rm -rf "$root"
mkdir -p "$root"
checks=0

# run <name> <answer|-> <expect> [VAR=value]...: one run with the camera answer stored (none
# for -); prints its D/Camera lines.
run() {
    name=$1 answer=$2 expect=$3
    shift 3
    prefix=$root/$name
    mkdir -p "$prefix/data/system"
    if [ "$answer" != - ]; then
        printf '[app."com.example.camera"]\ncamera = "%s"\n' "$answer" \
            > "$prefix/data/system/permissions.toml"
    fi
    env "$@" DROIDUIN_ROOT="$prefix" XDG_DATA_HOME="$prefix/xdg-data" timeout 120 \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        -J-Dcamera.expect="$expect" ${CAMERA_PERF:+-J-Dcamera.perf=1} "$apk" \
        > "$root/$name.log" 2>&1 || {
        echo "FAIL: droiduin run ($name) exited nonzero:" >&2
        cat "$root/$name.log" >&2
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

run none - placeholder
expect none "features any=false front=false back=false ids=[]
camera1 count=0
done"

if ! command -v pipewire > /dev/null || ! command -v pw-link > /dev/null \
    || ! command -v dbus-daemon > /dev/null; then
    echo "skip: cameras on PipeWire (no pipewire, pw-link or dbus-daemon)"
    echo "ok: camera ($checks checks)"
    exit 0
fi

# A private PipeWire: its own runtime dir (short, for the socket path), no D-Bus, and only a
# test source with the Camera role.
pw=$(mktemp -d "${TMPDIR:-/tmp}/droiduin-pw.XXXXXX")
pw_pid=
bus_pid=
portal_pid=
cleanup() {
    for p in $portal_pid $bus_pid $pw_pid; do
        kill "$p" 2> /dev/null || true
    done
    rm -rf "$pw"
}
trap cleanup EXIT INT TERM
cat > "$pw/test.conf" <<'CONF'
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
context.objects = [
    { factory = adapter args = {
        factory.name = videotestsrc node.name = test-camera node.description = "Test Camera"
        media.class = Video/Source media.role = Camera node.driver = true live = true } }
]
CONF
env -u DBUS_SESSION_BUS_ADDRESS XDG_RUNTIME_DIR="$pw" PIPEWIRE_RUNTIME_DIR="$pw" \
    pipewire -c "$pw/test.conf" > "$pw/daemon.log" 2>&1 &
pw_pid=$!
for _ in $(seq 50); do [ -S "$pw/pipewire-0" ] && break; sleep 0.1; done

# Abstract socket: no path length limit, nothing to clean up.
addr="unix:abstract=droiduin-camera-test-$$"
sed "s|<listen>.*</listen>|<listen>$addr</listen>|" tests/hub/bus.conf > "$root/bus.conf"
dbus-daemon --config-file="$root/bus.conf" --nofork > /dev/null 2>&1 &
bus_pid=$!
sleep 0.3
portal_log=$root/portal.log
target/debug/examples/fake_camera_portal "$addr" "$pw/pipewire-0" > "$portal_log" 2>&1 &
portal_pid=$!
for _ in $(seq 50); do grep -q ready "$portal_log" 2> /dev/null && break; sleep 0.1; done

# camera_run <name> <answer> <expect>: a run against the fake portal, linking each camera
# stream to the test source while it lasts.
camera_run() {
    : > "$portal_log.mark"
    lines=$(wc -l < "$portal_log")
    run "$@" DROIDUIN_PORTAL_BUS="$addr" &
    app=$!
    pwenv="env PIPEWIRE_RUNTIME_DIR=$pw timeout 5"
    while kill -0 "$app" 2> /dev/null; do
        for port in $($pwenv pw-link -i 2> /dev/null | grep '^droiduin-camera:' || true); do
            $pwenv pw-link test-camera:capture_1 "$port" > /dev/null 2>&1 || true
        done
        sleep 0.05
    done
    wait "$app"
    tail -n +"$((lines + 1))" "$portal_log" | sort -u | tr '\n' ' ' > "$root/$1.portal"
}

camera_run allow allow source
expect allow "features any=true front=true back=true ids=[0, 1]
characteristics facing=1 orientation=90 level=4 af=[0] flash=false yuv=true sameSizes=true jpeg=true nv21=false fps=[[15, 15], [24, 24], [25, 25], [30, 30], [15, 30]] key=android.lens.facing keys>20=true
camera1 count=2 facing=0 orientation=90 openBack=yes
camcorder matchesEncoders=true qvga=true back=true highSpeed=false
yuv frames=true 320x240 format=35 planes=3 y=320/1 u=320/2 v=320/2 ylen=76800 vulen=38399 increasing=true results=true matched=true sequence=0/0:true
yuv content bars=true colors=true
yuv events=[opened, configured, active, sessionClosed, closed]
jpeg got=true format=256 planes=1 soi=true decoded=640x480 foreignTarget=IllegalArgumentException
gl frames=true timestamp=true flip=true err=0 varied=true
camera1 has320=true fps=15000-30000 format=17 focus=fixed badSize=RuntimeException frames=true len=115200 nonzero=true
camera1 picture=true jpeg=640x480 shutter=1
camera1 gl frames=true timestamp=true flip=true err=0 varied=true
camera1 portrait display=90 shown=true size=120x160 bars=cyan,green,magenta jpeg=480x640
done"
grep -q 'AccessCamera' "$root/allow.portal" && grep -q 'OpenPipeWireRemote' "$root/allow.portal" || {
    echo "FAIL: Allow did not ask the portal for the camera: $(cat "$root/allow.portal")" >&2
    exit 1
}
grep '^D/CameraPerf: ' "$root/allow.log" || true

camera_run private private placeholder
expect private "features any=true front=true back=true ids=[0, 1]
characteristics facing=1 orientation=90 level=4 af=[0] flash=false yuv=true sameSizes=true jpeg=true nv21=false fps=[[15, 15], [30, 30], [15, 30]] key=android.lens.facing keys>20=true
camera1 count=2 facing=0 orientation=90 openBack=yes
camcorder matchesEncoders=true qvga=true back=true highSpeed=false
yuv frames=true 320x240 format=35 planes=3 y=320/1 u=320/2 v=320/2 ylen=76800 vulen=38399 increasing=true results=true matched=true sequence=0/0:true
yuv content corner=57 center=98 gray=true
yuv events=[opened, configured, active, sessionClosed, closed]
jpeg got=true format=256 planes=1 soi=true decoded=640x480 foreignTarget=IllegalArgumentException
gl frames=true timestamp=true flip=true err=0 corner=true center=true
camera1 has320=true fps=15000-30000 format=17 focus=fixed badSize=RuntimeException frames=true len=115200 corner=57 vu=128
camera1 picture=true jpeg=640x480 shutter=1
camera1 gl frames=true timestamp=true flip=true err=0 corner=true center=true
done"
if grep -q 'AccessCamera\|OpenPipeWireRemote' "$root/private.portal"; then
    echo "FAIL: Allow privately reached the camera portal: $(cat "$root/private.portal")" >&2
    exit 1
fi

camera_run denied deny denied
expect denied "features any=true front=true back=true ids=[0, 1]
characteristics facing=1 orientation=90 level=4 af=[0] flash=false yuv=true sameSizes=true jpeg=true nv21=false fps=[[15, 15], [30, 30], [15, 30]] key=android.lens.facing keys>20=true
camera1 count=2 facing=0 orientation=90 openBack=refused
camcorder matchesEncoders=true qvga=true back=true highSpeed=false
denied check=-1 camera2=SecurityException camera1=RuntimeException
done"
if grep -q 'AccessCamera\|OpenPipeWireRemote' "$root/denied.portal"; then
    echo "FAIL: Don't allow reached the camera portal: $(cat "$root/denied.portal")" >&2
    exit 1
fi
echo "ok: camera ($checks checks)"
