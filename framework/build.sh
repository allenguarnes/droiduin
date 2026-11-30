#!/bin/sh
# Builds target/framework/framework.jar: handwritten framework/src plus the
# stubs apigen generates into framework/gen from the AOSP API files that
# make up the public SDK (android.jar). Files are cached in target/aosp.
# After javac, `apigen check` fails the build when a handwritten class lacks
# or changes an API member, and warns about extra public members.
set -eu
cd "$(dirname "$0")/.."
# Waits for an install.sh or gate run in this checkout (they hold the lock and set
# DROIDUIN_BUILD_LOCK for the builds they run themselves).
if [ -z "${DROIDUIN_BUILD_LOCK:-}" ]; then
    mkdir -p target
    flock -n target/.build.lock true ||
        echo "Waiting for another build or test run in this checkout to finish..." >&2
    DROIDUIN_BUILD_LOCK=1 exec flock -o target/.build.lock sh framework/build.sh "$@"
fi
tag=android-15.0.0_r36
out=target/framework
start=$(date +%s%N)

# "<project> <path>" of every non-empty public API file in android.jar:
# frameworks/base api/Android.bp `frameworks-base-api` bootclasspath modules
# plus the non-updatable framework. libcore's java.*/javax.* packages are
# left out by apigen in favor of the host JDK. framework-graphics has no
# source at this tag; its file comes from the finalized SDK 35 prebuilts.
apis='
platform/frameworks/base core/api/current.txt
platform/frameworks/base location/api/current.txt
platform/frameworks/base nfc/api/current.txt
platform/libcore api/current.txt
platform/external/icu android_icu4j/api/public/current.txt
platform/external/conscrypt api/public/current.txt
platform/packages/modules/IPsec api/current.txt
platform/packages/modules/AdServices adservices/framework/api/current.txt
platform/packages/modules/AdServices sdksandbox/framework/api/current.txt
platform/packages/modules/AppSearch framework/api/current.txt
platform/packages/modules/Bluetooth framework/api/current.txt
platform/packages/modules/ConfigInfrastructure framework/api/current.txt
platform/packages/modules/Connectivity framework/api/current.txt
platform/packages/modules/Connectivity framework-t/api/current.txt
platform/packages/modules/Connectivity Tethering/common/TetheringLib/api/current.txt
platform/packages/modules/DeviceLock framework/api/current.txt
platform/packages/modules/HealthFitness framework/api/current.txt
platform/packages/modules/Media apex/framework/api/current.txt
platform/packages/modules/OnDevicePersonalization framework/api/current.txt
platform/packages/modules/Permission framework-s/api/current.txt
platform/packages/modules/Profiling framework/api/current.txt
platform/packages/modules/SdkExtensions java/android/os/ext/api/current.txt
platform/packages/modules/StatsD framework/api/current.txt
platform/packages/modules/Wifi framework/api/current.txt
platform/packages/providers/MediaProvider apex/framework/api/current.txt
platform/packages/providers/MediaProvider pdf/framework/api/current.txt
platform/packages/providers/MediaProvider pdf/framework-v/api/current.txt
platform/packages/providers/MediaProvider photopicker/framework/api/current.txt
platform/prebuilts/sdk 35/public/api/framework-graphics.txt
'

files=
nl='
'
for entry in $apis; do
    case $entry in platform/*) project=$entry; continue ;; esac
    file=target/aosp/$project/$entry
    files="$files$file$nl"
    [ -s "$file" ] && continue
    mkdir -p "$(dirname "$file")"
    curl -sSfL --retry 5 -o "$file.b64" \
        "https://android.googlesource.com/$project/+/refs/tags/$tag/$entry?format=TEXT"
    base64 -d "$file.b64" > "$file.tmp"
    rm "$file.b64"
    mv "$file.tmp" "$file"
done

# shellcheck disable=SC2086 # one path per line, no spaces
(IFS=$nl; cargo run -q -p apigen --release -- gen framework/src framework/gen $files)

# Keep other build outputs here (framework-res.apk).
rm -rf "$out/classes" "$out/framework.jar" && mkdir -p "$out/classes"
find framework/src framework/gen -name '*.java' > "$out/sources.txt"
javac --release 21 -XDstringConcat=inline -encoding UTF-8 -implicit:none -Xmaxerrs 100000 \
    -d "$out/classes" "@$out/sources.txt"
# shellcheck disable=SC2086
(IFS=$nl; cargo run -q -p apigen --release -- check framework/src "$out/classes" $files)
# The http: handler that checks the cleartext traffic policy (droiduin.security.http.Handler)
# extends the JDK's internal handler: compiled on its own, without --release, which can't see
# JDK internals, for the JDK droiduin requires.
javac -encoding UTF-8 -implicit:none --add-exports java.base/sun.net.www.protocol.http=ALL-UNNAMED \
    -cp "$out/classes" -d "$out/classes" $(find framework/jdk-http/src -name '*.java')
# Service registrations (e.g. the lenient charset name provider) ship in the jar as-is.
cp -R framework/src/META-INF "$out/classes/"
jar --create --file "$out/framework.jar" -C "$out/classes" .
# The classes of the shared base archive apps map until they have their own AOT cache
# (crates/droiduin/src/cds/base.rs).
cp framework/aot-base.classlist "$out/"

# Optional shared libraries, one jar each beside framework.jar: on an app's class path only
# when its manifest asks (<uses-library>, see crates/droiduin/src/manifest.rs).
# org.apache.http.legacy: framework/apache-http, from AOSP external/apache-http.
# com.android.location.provider: framework/location-provider, from AOSP
# frameworks/base/location/lib.
# androidx.window.extensions: framework/window-extensions, Jetpack WindowManager's window
# extensions (AOSP frameworks/base/libs/WindowManager/Jetpack and its androidx interfaces).
# androidx.window.sidecar: framework/window-sidecar, their legacy predecessor, with the
# extensions' common classes (androidx/window/common) in its jar too, as AOSP builds both.
# com.android.providers.calendar: framework/calendar-provider, the code of Calendar Storage
# (AOSP packages/providers/CalendarProvider with frameworks/opt/calendar's calendarcommon2),
# whose package framework/res/build.sh builds and every prefix gets preinstalled.
# com.android.providers.contacts: framework/contacts-provider, the code of Contacts Storage
# (AOSP packages/providers/ContactsProvider: ContactsProvider2 and CallLogProvider), preinstalled
# the same way. Both providers link AOSP's android-common (framework/android-common,
# frameworks/ex/common) into their jars, as AOSP's static_libs does. No shared libraries: each
# jar goes beside its APK (priv-app/CalendarProvider.jar, priv-app/ContactsProvider.jar), on
# that package's class path only (crates/droiduin/src/manifest.rs). The framework also loads
# them into an app allowed its calendar, contacts or call log privately, as that app's own
# store (droiduin.app.PrivateStores, each provider's PrivateStore).
# A library's compile-only/ holds stand-ins (annotations) its sources need only to compile.
libs="org.apache.http.legacy:apache-http com.android.location.provider:location-provider
androidx.window.extensions:window-extensions androidx.window.sidecar:window-sidecar
com.android.providers.calendar:calendar-provider
com.android.providers.contacts:contacts-provider"
lib_jar() { # lib_jar <lib>: where its jar goes
    case $1 in
    com.android.providers.calendar) echo "$out/priv-app/CalendarProvider.jar" ;;
    com.android.providers.contacts) echo "$out/priv-app/ContactsProvider.jar" ;;
    *) echo "$out/$1.jar" ;;
    esac
}
for entry in $libs; do
    lib=${entry%%:*}
    dir=framework/${entry#*:}
    srcs=$dir/src
    stubs=$dir/compile-only
    if [ "$lib" = androidx.window.sidecar ]; then
        srcs="$srcs framework/window-extensions/src/androidx/window/common"
        stubs=framework/window-extensions/compile-only
    fi
    case $lib in com.android.providers.*) srcs="$srcs framework/android-common/src" ;; esac
    jar=$(lib_jar "$lib")
    rm -rf "$out/$lib" "$out/$lib.jar" "$jar" "$out/$lib.compile-only" && mkdir -p "$out/$lib"
    cp=$out/framework.jar
    if [ -d "$stubs" ]; then
        javac --release 21 -encoding UTF-8 -nowarn -implicit:none -d "$out/$lib.compile-only" \
            $(find "$stubs" -name '*.java')
        cp=$cp:$out/$lib.compile-only
    fi
    # shellcheck disable=SC2086 # source dirs without spaces
    find $srcs -name '*.java' > "$out/$lib.sources.txt"
    javac --release 21 -XDstringConcat=inline -encoding UTF-8 -nowarn -implicit:none \
        -cp "$cp" -d "$out/$lib" "@$out/$lib.sources.txt"
    # framework.jar comes first on the class path: a class in both would be silently shadowed.
    dup=$(cd "$out/$lib" && find . -name '*.class' -exec test -e "../classes/{}" \; -print)
    [ -z "$dup" ] || { echo "$lib duplicates framework classes: $dup" >&2; exit 1; }
    mkdir -p "$(dirname "$jar")"
    jar --create --file "$jar" -C "$out/$lib" .
done

ms=$(( ($(date +%s%N) - start) / 1000000 ))
echo "$out/framework.jar: $(stat -c %s "$out/framework.jar") bytes, ${ms} ms"
for entry in $libs; do
    lib=${entry%%:*}
    jar=$(lib_jar "$lib")
    echo "$jar: $(stat -c %s "$jar") bytes"
done
