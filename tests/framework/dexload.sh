#!/bin/sh
# End-to-end runtime dex loading test: builds the dexload test APK, whose assets carry a
# second dex (plugin.dex, and plugin.jar with a resource), and runs it twice headless in
# one fresh prefix. Its launcher activity is in a third dex (entry.dex) that the application
# loads in attachBaseContext and its android:appComponentFactory creates the activity from,
# as Meta's apps start: the factory gives the class loader, then the application, then the
# activity. The app loads the plugin with DexClassLoader (reflection, a plugin class
# through an interface the app defines, getResource on the jar, findLibrary, toString),
# reads its own translated classes as resources (served from the mapped translated jar),
# InMemoryDexClassLoader, DelegateLastClassLoader (own classes before the parent's) and
# DexFile, and checks its own loader is a PathClassLoader that loads array classes by name
# (as ART's does; Chromium's JNI code asks it for [B). Then what Meta's dextricks does
# through Android's private loader fields: reads BaseDexClassLoader.pathList's dexElements
# (the app's own dex file), appends an element made with DexPathList.makeDexElements to a
# loader, adds one made from dex bytes with DexPathList.makeInMemoryDexElements (as app
# protectors that decrypt their dex do, through JNI), adds dex and a native library
# directory with the two hidden DexPathList.makePathElements forms (split installers such
# as TikTok's; no loader given, yet the classes are the loader's own), and splices a loader in as the app
# loader's ClassLoader.parent that defines app and plugin classes in the app's loader. The first run translates entry.dex and the plugin
# (two distinct inputs: the jar, and the dex shared by the other loaders); the second finds every
# translation in the code cache, from which it removed another translator version's jars and
# the older flat layout's. Prints the translation and loader timings.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/dexload/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/dexload
rm -rf "$root"
want='D/DexLoad: factory [classLoader com.example.dexload, application com.example.dexload.DexApp true, attach, activity com.example.dexload.EntryActivity true com.example.dexload.EntryActivity] loader=true entry=true
D/DexLoad: app pathLoader=true path=true lib=null arrays=true,true
D/DexLoad: dex reflect=plugin iface=plugin greets app (app, greeter) own=true greeter=true
D/DexLoad: resource hello from the plugin jar missing=null lib=true noLib=null
D/DexLoad: toString dalvik.system.DexClassLoader[DexPathList[[zip file "<files>/plugin.jar"],nativeLibraryDirectories=[<files>/libs]]]
D/DexLoad: classResource magic=cafebabe length=true jar=true dir=true noDir=null plugin=1
D/DexLoad: memory plugin greets app (app, greeter) position=0 dalvik.system.InMemoryDexClassLoader[DexPathList[[dex file "InMemoryDexFile[0]"],nativeLibraryDirectories=[]]]
D/DexLoad: delegateLast plugin greets app (plugin, greeter) shared=true string=true greeter=true parentFirst=app
D/DexLoad: dexFile [com.example.dexload.Plugin, com.example.dexload.Shared] defined=true missing=null name=true
D/DexLoad: dexElements base=true cookie=true added=1 failed=0 own=true plugin greets app (app, greeter) path=true
D/DexLoad: memoryElements added=1 failed=0 own=true plugin greets app (app, greeter) position=0
D/DexLoad: pathElements added=1 failed=0 own=true plugin greets app (app, greeter) lib=null,true
D/DexLoad: splice system=true parent=true plugin=true plugin greets app (app, greeter) late=true seen=true again=true'

# run <n> <cold> <cached>: runs the app, checks its lines and the number of cold and
# cached translations.
run() {
    log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 tests/apks/dexload/build/dexload.apk 2>&1) || {
        echo "FAIL: run $1: droiduin run exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    got=$(echo "$log" | grep '^D/DexLoad: ' | grep -v '^D/DexLoad: timing' || true)
    if [ "$got" != "$want" ]; then
        echo "FAIL: run $1: unexpected output:" >&2
        echo "$log" >&2
        exit 1
    fi
    cold=$(echo "$log" | grep -c '^I/droiduin: dex load .* cold' || true)
    cached=$(echo "$log" | grep -c '^I/droiduin: dex load .* cached' || true)
    if [ "$cold" != "$2" ] || [ "$cached" != "$3" ]; then
        echo "FAIL: run $1: $cold cold and $cached cached translations, want $2 and $3:" >&2
        echo "$log" >&2
        exit 1
    fi
    echo "  run $1:"
    echo "$log" | sed -n -e 's/^I\/droiduin: dex load .*\/\(.*\.jar\)/    \1/p' \
        -e 's/^D\/DexLoad: timing/    loaders:/p'
}

run 1 3 6
cache=$root/data/data/com.example.dexload/code_cache/dex2class
mkdir -p "$cache/v0" && touch "$cache/v0/0000000000000000.jar" "$cache/0000000000000000.jar"
run 2 0 9
left=$(ls "$cache")
case $left in
v[0-9]*) [ "$(echo "$left" | wc -l)" = 1 ] ;;
*) false ;;
esac || {
    echo "FAIL: the code cache kept other versions' jars: $left" >&2
    exit 1
}
echo "ok: dexload"
