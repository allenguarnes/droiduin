#!/bin/sh
# End-to-end shared library test (tests/apks/sharedlibs): in a fresh prefix, an app declaring
# org.apache.http.legacy (and an optional library we lack, skipped) gets the jar on its class
# path and in ApplicationInfo.sharedLibraryFiles, its translation sees the library (no partial
# jar), and it POSTs an InputStreamEntity through DefaultHttpClient to a local server; an app
# targeting API 27 gets the library without declaring it; one targeting 35 without it gets
# ClassNotFoundException; one requiring a library we lack fails to install. Every app sees
# getSystemSharedLibraryNames and getSharedLibraries list what we ship, and a GET with chunked
# streaming set (as the Facebook SDK sends) succeeds, as on Android. An app requiring
# com.android.location.provider gets it and makes a location provider with it.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/com.android.location.provider.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/sharedlibs/build.sh > /dev/null
sh tests/build.sh -p droiduin

t=$PWD/target/framework-tests/sharedlibs
rm -rf "$t"
export DROIDUIN_ROOT="$t/prefix" XDG_DATA_HOME="$t/xdg-data"
d=target/debug/droiduin
apks=tests/apks/sharedlibs/build
fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}
# run <variant>: installs and runs it headless, prints its lines.
run() {
    pkg=com.example.sharedlibs.$1
    $d install --framework target/framework "$apks/$1.apk" > "$t/$1.install.log" 2>&1
    log=$(timeout 120 $d run --framework target/framework -J-Ddroiduin.headless=1 "$pkg" 2>&1) || {
        echo "FAIL: droiduin run $1 exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" > "$t/$1.log"
    echo "$log" | grep -e '^D/SharedLibs: ' -e '^E/SharedLibs: ' || true
    [ -e "$t/prefix/data/app/$pkg/classes.jar.partial" ] && echo "partial translation"
    true
}
mkdir -p "$t"

check uses "D/SharedLibs: system=[androidx.window.extensions, androidx.window.sidecar, com.android.location.provider, org.apache.http.legacy] libs=androidx.window.extensions:0:android androidx.window.sidecar:0:android com.android.location.provider:0:android org.apache.http.legacy:0:android files=[org.apache.http.legacy.jar]
D/SharedLibs: get 200 GET
D/SharedLibs: http 200 got hello" "$(run uses)"
check legacy "D/SharedLibs: system=[androidx.window.extensions, androidx.window.sidecar, com.android.location.provider, org.apache.http.legacy] libs=androidx.window.extensions:0:android androidx.window.sidecar:0:android com.android.location.provider:0:android org.apache.http.legacy:0:android files=[org.apache.http.legacy.jar]
D/SharedLibs: get 200 GET
D/SharedLibs: http 200 got hello" "$(run legacy)"
check none "D/SharedLibs: system=[androidx.window.extensions, androidx.window.sidecar, com.android.location.provider, org.apache.http.legacy] libs=androidx.window.extensions:0:android androidx.window.sidecar:0:android com.android.location.provider:0:android org.apache.http.legacy:0:android files=null
D/SharedLibs: get 200 GET
D/SharedLibs: InputStreamEntity ClassNotFoundException
partial translation" "$(run none)"

# com.android.location.provider (microG requires it): a network location provider made with
# it, as far as Droiduin has one (no system service binds it: reports go nowhere).
check location "D/SharedLibs: system=[androidx.window.extensions, androidx.window.sidecar, com.android.location.provider, org.apache.http.legacy] libs=androidx.window.extensions:0:android androidx.window.sidecar:0:android com.android.location.provider:0:android org.apache.http.legacy:0:android files=[org.apache.http.legacy.jar, com.android.location.provider.jar]
D/SharedLibs: get 200 GET
D/SharedLibs: http 200 got hello
D/SharedLibs: location provider binder=true allowed=false network=true power=1 accuracy=2" "$(run location)"

if $d install --framework target/framework "$apks/missing.apk" > "$t/missing.log" 2>&1; then
    echo "FAIL: missing: installed an app requiring a library we lack" >&2
    fail=1
fi
check missing "droiduin: com.example.sharedlibs.missing: INSTALL_FAILED_MISSING_SHARED_LIBRARY: \
it requires the shared library com.example.missing, which is not available" "$(cat "$t/missing.log")"
check "missing: nothing installed" "" "$(ls "$t/prefix/data/app" | grep missing || true)"

[ "$fail" = 0 ] && echo "sharedlibs: OK"
exit "$fail"
