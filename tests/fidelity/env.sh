# Sourced by the tests/fidelity scripts (from the checkout root): where the reference emulator
# and the reports live, and the size cases.
FID=$PWD/target/fidelity
SDK=$FID/sdk
AVD_HOME=$FID/avd
IMAGE="system-images;android-35;default;x86_64"
IMAGE_DIR=system-images/android-35/default/x86_64
ADB_BIN=$SDK/platform-tools/adb
# Not ANDROID_HOME: the test APKs build with the SDK in ~/Android/Sdk.
export ANDROID_AVD_HOME="$AVD_HOME" ANDROID_USER_HOME="$FID/android-user" ANDROID_EMULATOR_HOME="$FID/android-user"
# Size cases, WxH@dpi: on the emulator, an AVD of that size and density (its own, so zygote
# preloads the framework's drawables at that density, as on a phone) whose app runs on an
# overlay display of the same size and density; on Droiduin, the cage output and density
# factor (dpi / 160).
CASES="540x960@192 720x1280@320"
# The Material You seed on both sides (#RRGGBB without #).
ACCENT=4285F4
mkdir -p "$FID"

# use_case <case>: the AVD, its adb port and serial for that case.
use_case() {
    AVD=fidelity35aosp-$(echo "$1" | tr @ -)
    i=0
    for k in $CASES; do
        [ "$k" = "$1" ] && break
        i=$((i + 1))
    done
    PORT=$((5600 + 2 * i))
    SERIAL=emulator-$PORT
}

adb() {
    "$ADB_BIN" -s "$SERIAL" "$@"
}

case_w() { c=${1%%@*}; echo "${c%x*}"; }
case_h() { c=${1%%@*}; echo "${c#*x}"; }
case_dpi() { echo "${1#*@}"; }
