# Sourced by the tests/fidelity scripts (from the checkout root): where the reference emulator
# and the reports live, and the size cases.
FID=$PWD/target/fidelity
SDK=$FID/sdk
AVD=fidelity35
AVD_HOME=$FID/avd
IMAGE="system-images;android-35;google_apis;x86_64"
IMAGE_DIR=system-images/android-35/google_apis/x86_64
PORT=5600
SERIAL=emulator-$PORT
ADB_BIN=$SDK/platform-tools/adb
# Not ANDROID_HOME: the test APKs build with the SDK in ~/Android/Sdk.
export ANDROID_AVD_HOME="$AVD_HOME" ANDROID_USER_HOME="$FID/android-user" ANDROID_EMULATOR_HOME="$FID/android-user"
# Size cases, WxH@dpi: the overlay displays on the emulator, the cage output and density
# factor (dpi / 160) on Droiduin. Overlay display N is the Nth case.
CASES="540x960@192 720x1280@320"
# The Material You seed on both sides (#RRGGBB without #).
ACCENT=4285F4
mkdir -p "$FID"

adb() {
    "$ADB_BIN" -s "$SERIAL" "$@"
}

case_w() { c=${1%%@*}; echo "${c%x*}"; }
case_h() { c=${1%%@*}; echo "${c#*x}"; }
case_dpi() { echo "${1#*@}"; }
