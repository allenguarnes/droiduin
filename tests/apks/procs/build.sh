#!/bin/sh
# Builds build/procs.apk with SDK build-tools only (no Gradle): an app with activities in
# three processes (main, :phoenix, :crash) that restarts itself the way ProcessPhoenix does,
# then crashes into a crash screen in another process, the way crash reporters do. Services in
# a process of their own (:worker, bound from the main process) and in :crash; two more, in :ping
# and :pong, bound to each other, a receiver in :pong for a broadcast from :ping, and runtime
# receivers in both for its answer. An android:isolatedProcess service (in :sandboxed), bound
# three times from IsolatedActivity. ChannelActivity starts a sticky service with a thread of
# its own in :channel (as a push channel's process), and with exit=kill ends its own process
# while that service runs. Thirteen more process names (:spare1..13, never started), then
# :far, the app's 20th, whose service FarActivity binds. Unsigned.
set -eu
cd "$(dirname "$0")"
. ../once.sh
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
out=build

rm -rf "$out" && mkdir -p "$out/classes"
"$bt/aapt2" link -I "$jar" --manifest AndroidManifest.xml \
    --min-sdk-version 21 --target-sdk-version 35 --version-code 1 --version-name 1.0 \
    -o "$out/procs.apk"
javac --release 8 -Xlint:-options -cp "$jar" -d "$out/classes" $(find src -name '*.java')
"$bt/d8" --lib "$jar" --min-api 21 --output "$out" $(find "$out/classes" -name '*.class')
(cd "$out" && zip -q procs.apk classes.dex)
echo "built $PWD/$out/procs.apk"
