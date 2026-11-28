#!/bin/sh
# The reference Android for tests/fidelity: an Android 15 (API 35) AOSP x86_64 emulator (the
# "default" image: stock AOSP framework values, no Google or Pixel overlays),
# headless, entirely under target/fidelity/ (its own SDK root, AVD home and Android user home;
# ~/Android/Sdk and existing AVDs are never touched).
#
#   tests/fidelity/emulator.sh start [CASE]    set up if needed, boot (from the configured snapshot)
#   tests/fidelity/emulator.sh stop [CASE]     stop the emulator this script started
#   tests/fidelity/emulator.sh status [CASE]   print the adb serial if it runs
#
# One AVD per size case (CASE is WxH@dpi, default the first of env.sh's CASES), whose main
# display has that size and density: zygote preloads the framework's drawables at the
# device density, and preloaded drawables used at another density round differently (a
# 320 dpi device's button insets on a 192 dpi display came out 2 px wider than on a 192 dpi
# phone). Apps run on an overlay display of the same size and density, which has no status
# or navigation bar: its whole area is the app's window, as a Droiduin window is. The first
# boot configures the device (no animations, font scale 1, light mode, airplane mode, no lock
# screen, the Material You seed Droiduin's test prefix uses), installs the r36 framework
# overlay and saves the snapshot "fidelity"; later boots load it read-only, so every run starts
# from the same state.
#
# The overlay (tests/fidelity/overlay/build.sh) gives the image's framework (android-15.0.0_r1,
# as in every API 35 emulator image) the resource values of Droiduin's (r36, as on current
# phones): Material 3 surface colors in the DeviceDefault themes, the tooltip style, a few
# layouts. It is enabled at the lowest priority, under the Material You palette SystemUI
# applies. When the overlay's sources change, the next start rebuilds it and re-saves the
# snapshot with it.
#
# Needs KVM and the Android command-line tools (sdkmanager) in ~/Android/Sdk/cmdline-tools or
# on PATH. The first setup downloads about 2 GB.
set -eu
cd "$(dirname "$0")/../.."
. tests/fidelity/env.sh
case=${2:-${CASES%% *}}
case " $CASES " in *" $case "*) ;; *) echo "emulator.sh: $case is not one of $CASES" >&2; exit 2 ;; esac
use_case "$case"
PID_FILE=$FID/emulator-$AVD.pid
LOG=$FID/emulator-$AVD.log

sdkmanager() {
    for s in "$HOME/Android/Sdk/cmdline-tools/latest/bin/sdkmanager" "$(command -v sdkmanager || true)"; do
        [ -x "$s" ] && { "$s" --sdk_root="$SDK" "$@"; return; }
    done
    echo "emulator.sh: no sdkmanager (Android command-line tools)" >&2
    exit 1
}

setup() {
    if [ ! -x "$SDK/emulator/emulator" ] || [ ! -d "$SDK/$IMAGE_DIR" ] || [ ! -x "$ADB_BIN" ]; then
        mkdir -p "$SDK"
        yes | sdkmanager --licenses > /dev/null 2>&1 || true
        sdkmanager "platform-tools" "emulator" "$IMAGE" > "$FID/sdk-install.log"
    fi
    mkdir -p "$AVD_HOME/$AVD.avd" "$ANDROID_USER_HOME"
    cat > "$AVD_HOME/$AVD.ini" <<EOF
avd.ini.encoding=UTF-8
path=$AVD_HOME/$AVD.avd
target=android-35
EOF
    cat > "$AVD_HOME/$AVD.avd/config.ini" <<EOF
AvdId=$AVD
avd.ini.displayname=$AVD
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=4
hw.ramSize=4096
disk.dataPartition.size=16G
image.sysdir.1=$IMAGE_DIR/
tag.id=default
PlayStore.enabled=false
hw.lcd.width=$(case_w "$case")
hw.lcd.height=$(case_h "$case")
hw.lcd.density=$(case_dpi "$case")
hw.keyboard=yes
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.audioInput=no
hw.audioOutput=no
hw.camera.back=none
hw.camera.front=none
hw.gps=no
showDeviceFrame=no
EOF
}

running() {
    [ "$(adb get-state 2> /dev/null)" = device ]
}

boot() { # boot [emulator args...]
    env -u WAYLAND_DISPLAY -u DISPLAY -u DBUS_SESSION_BUS_ADDRESS QT_QPA_PLATFORM=offscreen \
        ANDROID_SDK_ROOT="$SDK" ANDROID_HOME="$SDK" \
        "$SDK/emulator/emulator" -avd "$AVD" -port "$PORT" -no-window -no-audio -no-boot-anim \
        -gpu swiftshader_indirect -no-metrics "$@" > "$LOG" 2>&1 &
    echo $! > "$PID_FILE"
    adb wait-for-device
    i=0
    until [ "$(adb shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = 1 ]; do
        i=$((i + 1))
        [ $i -lt 300 ] || { echo "emulator.sh: no boot; see $LOG" >&2; exit 1; }
        sleep 1
    done
}

configure() {
    adb root > /dev/null
    sleep 2
    adb wait-for-device
    displays="$(case_w "$case")x$(case_h "$case")/$(case_dpi "$case"),own_content_only"
    # The seed Droiduin's test prefix gets (env.sh ACCENT), tonal spot like Droiduin.
    adb shell "settings put global window_animation_scale 0
        settings put global transition_animation_scale 0
        settings put global animator_duration_scale 0
        settings put system font_scale 1.0
        settings put system time_12_24 24
        settings put secure show_ime_with_hard_keyboard 0
        settings put system screen_off_timeout 2147483647
        settings put global stay_on_while_plugged_in 7
        settings put global hidden_api_policy 1
        settings put secure theme_customization_overlay_packages '{\"android.theme.customization.system_palette\":\"$ACCENT\",\"android.theme.customization.theme_style\":\"TONAL_SPOT\",\"android.theme.customization.color_source\":\"preset\"}'
        cmd uimode night no
        locksettings set-disabled true
        svc wifi disable
        svc data disable
        cmd connectivity airplane-mode enable
        settings put global overlay_display_devices '$displays'
        input keyevent KEYCODE_WAKEUP
        wm dismiss-keyguard" > /dev/null
    sleep 10
}

OVERLAY=droiduin.fidelity.r36
OVERLAY_APK=$FID/overlay/r36-overlay.apk

# Builds the overlay against the device's framework-res when its sources changed; prints its hash.
overlay_build() {
    if [ ! -f "$OVERLAY_APK" ] || [ tests/fidelity/overlay/gen.py -nt "$OVERLAY_APK" ] \
        || [ tests/fidelity/overlay/build.sh -nt "$OVERLAY_APK" ] \
        || [ -n "$(find framework/res/overlay -newer "$OVERLAY_APK")" ]; then
        adb pull -q /system/framework/framework-res.apk "$FID/framework-res-r1.apk" > /dev/null
        sh tests/fidelity/overlay/build.sh "$FID/framework-res-r1.apk" > "$FID/overlay-build.log" 2>&1 ||
            { echo "emulator.sh: overlay build failed; see $FID/overlay-build.log" >&2; exit 1; }
    fi
    sha256sum < "$OVERLAY_APK" | cut -d' ' -f1
}

overlay_install() {
    adb install -r --no-incremental "$OVERLAY_APK" > /dev/null
    adb shell "cmd overlay enable --user 0 $OVERLAY && cmd overlay set-priority $OVERLAY lowest" > /dev/null
    sleep 5
}

case "${1:-}" in
    start)
        if running; then
            exit 0
        fi
        setup
        if [ -f "$FID/snapshot-ready-$AVD" ]; then
            boot -snapshot fidelity -no-snapshot-save
            adb root > /dev/null 2>&1 || true
            sleep 2
            adb wait-for-device
            sum=$(overlay_build)
            if [ "$(cat "$FID/snapshot-ready-$AVD")" != "$sum" ]; then
                overlay_install
                adb emu avd snapshot save fidelity > /dev/null
                echo "$sum" > "$FID/snapshot-ready-$AVD"
            fi
        else
            boot -no-snapshot-load
            configure
            sum=$(overlay_build)
            overlay_install
            adb emu avd snapshot save fidelity > /dev/null
            echo "$sum" > "$FID/snapshot-ready-$AVD"
        fi
        echo "$SERIAL"
        ;;
    stop)
        if running; then
            adb emu kill > /dev/null 2>&1 || true
        fi
        if [ -f "$PID_FILE" ]; then
            pid=$(cat "$PID_FILE")
            i=0
            while kill -0 "$pid" 2> /dev/null && [ $i -lt 30 ]; do sleep 1; i=$((i + 1)); done
            kill "$pid" 2> /dev/null || true
            rm -f "$PID_FILE"
        fi
        ;;
    status)
        running && echo "$SERIAL"
        ;;
    *)
        echo "usage: tests/fidelity/emulator.sh start | stop | status [WxH@dpi]" >&2
        exit 2
        ;;
esac
