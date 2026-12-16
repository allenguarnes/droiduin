#!/bin/sh
# End-to-end install test with a temporary prefix and XDG data home under target/ (never the
# user's ~/.droiduin or ~/.local/share):
#  1. a calc.apk whose classes.dex is garbage fails to install and leaves no app dir, data
#     dir, staging dir or packages.list line. Then install calc.apk: base.apk + classes.jar
#     in the app dir, the packages.list line, the .desktop entry (whose Exec has no
#     --framework: the prefix's framework at launch time), and hicolor icons at
#     48/96/192/512 (a monogram: calc has no icon); `list` shows it; `run com.example.calc`
#     headless writes a snapshot and records the app's AOT cache, which a detached process
#     creates once the run has exited (marked headless), and the runs after that map it.
#     Touching framework.jar (a copy) makes the cache stale: the next run records again, and
#     the new cache replaces the old one and the CDS archives of earlier versions; a run
#     started while it is being created (the lock held) waits for it and maps it.
#     A recording run that is killed has its training data discarded (the next run records
#     again); one that is stopped (`droiduin stop`) gets its cache.
#     With the shared base archive's class list beside framework.jar, a launch that finds the
#     archive missing builds it in the background; then the first run of a new cache maps
#     it and records nothing, the second records, the third maps the cache; a framework
#     update replaces the archive.
#     Reinstalling keeps the data dir, the cached translation and the cache.
#  2. two icon APKs built here from calc's resources and dex, installed concurrently (both
#     recorded once in packages.list under its lock): an adaptive icon (color
#     background, inset shape foreground) drawn through AdaptiveIconDrawable and masked, and
#     one whose adaptive icons use a <vector> foreground, drawn the same way (not its legacy
#     PNG). The adaptive one is then upgraded to version 2 with another dex: data kept,
#     retranslated, the stale AOT cache dropped.
#     The intents test app: its VIEW filters become MimeType= handlers (myscheme:,
#     examplescheme:, cctscheme:, text/plain; https:, image/* and audio/* (a string
#     resource) reported, not registered; a non-exported activity's filter left out) with `--view %u`, its static shortcuts desktop actions (the disabled
#     one left out, an icon rendered like app icons); uninstall removes the shortcut icon.
#     Its file types are listed only while no other program on the desktop (a MIME database
#     of the test's own) opens them: with a fake text editor installed, an update drops
#     text/plain; `open-files` turns them on and off again, rewriting the entry, and never
#     touches the desktop's defaults.
#  3. uninstall removes the app dir, desktop entry and icons, and the data dir unless
#     --keep-data; its permissions (answers, window mode, access log) either way. Installing
#     it again drops an entry an older version left behind.
#  4. --version; clear-data empties an installed app's data dir and forgets its permission
#     answers (keeping its window mode); setup (run from a copy of
#     the binary with a fake droiduin-hub beside it and the framework at ../framework)
#     installs both binaries, the framework and the hub's desktop entry (opening APKs and
#     .apkm/.apks/.xapk bundles, whose MIME types it defines, with `--install %f`) into a
#     fresh prefix,
#     twice (then once more from itself, framework in place, and warns when another
#     droiduin comes first on PATH), and that prefix's droiduin installs an app without
#     --framework.
#  5. app logs (`run --log`, in the setup prefix), with tests/apks/exits, which logs fake
#     credentials at debug and warning level: the log dir is 0700 and its files 0600; by
#     default the log has warnings and errors but no debug lines, credentials redacted; a
#     crash writes the debug lines before it as crash context, and its reason is recorded;
#     the app's own Full logs switch writes every line, still redacted; three runs are kept;
#     setup scrubs a log an older version wrote (filter, redaction, retention, modes, logs of
#     apps no longer installed) and changes nothing the second time; uninstall and
#     clear-data remove the app's logs.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
android_jar=$sdk/platforms/${PLATFORM:-android-37.0}/android.jar
fw=target/framework
[ -f "$fw/framework.jar" ] || sh framework/build.sh
[ -f "$fw/framework-res.apk" ] || sh framework/res/build.sh > /dev/null
sh tests/apks/calc/build.sh > /dev/null
sh tests/apks/hello/build.sh > /dev/null
sh tests/apks/exits/build.sh > /dev/null
sh tests/build.sh
# The audio backend never touches the desktop's sound server.
export DROIDUIN_AUDIO=null

work=$PWD/target/framework-tests/install
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
droiduin=$PWD/target/debug/droiduin

fail() {
    echo "FAIL: $*" >&2
    exit 1
}
# expect_file <path>... / expect_gone <path>...
expect_file() {
    for f; do [ -s "$f" ] || fail "missing $f"; done
}
expect_gone() {
    for f; do [ ! -e "$f" ] || fail "still there: $f"; done
}

cat > "$work/IconProbe.java" <<'EOF'
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/**
 * IconProbe make <png> <size> <#argb>: writes a solid square PNG.
 * IconProbe check <png> <size> (<name> <x> <y> <#argb>)...: the PNG is size x size, has
 * opaque pixels, and each point is within 12 per channel of its color.
 */
public class IconProbe {
    public static void main(String[] a) throws Exception {
        int size = Integer.parseInt(a[2]);
        if (a[0].equals("make")) {
            BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
            int argb = (int) Long.parseLong(a[3].substring(1), 16);
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    img.setRGB(x, y, argb);
                }
            }
            ImageIO.write(img, "png", new File(a[1]));
            return;
        }
        BufferedImage img = ImageIO.read(new File(a[1]));
        int fails = 0;
        if (img.getWidth() != size || img.getHeight() != size) {
            System.err.printf("FAIL: %s is %dx%d, want %dx%d%n", a[1], img.getWidth(),
                    img.getHeight(), size, size);
            System.exit(1);
        }
        int opaque = 0;
        for (int y = 0; y < size; y++) {
            for (int x = 0; x < size; x++) {
                opaque += (img.getRGB(x, y) >>> 24) == 0xff ? 1 : 0;
            }
        }
        if (opaque < size * size / 4) {
            System.err.printf("FAIL: %s has only %d opaque pixels%n", a[1], opaque);
            fails++;
        }
        for (int i = 3; i + 3 < a.length; i += 4) {
            int x = Integer.parseInt(a[i + 1]), y = Integer.parseInt(a[i + 2]);
            int want = (int) Long.parseLong(a[i + 3].substring(1), 16);
            int got = img.getRGB(x, y);
            for (int shift = 0; shift < 32; shift += 8) {
                if (Math.abs((got >>> shift & 0xff) - (want >>> shift & 0xff)) > 12) {
                    System.err.printf("FAIL: %s %s (%d,%d) is #%08x, want #%08x%n", a[1], a[i],
                            x, y, got, want);
                    fails++;
                    break;
                }
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }
}
EOF
probe() {
    java "$work/IconProbe.java" "$@" || fail "icon probe: $*"
}
icon() {
    echo "$XDG_DATA_HOME/icons/hicolor/$2x$2/apps/droiduin-$1.png"
}

# --- 1. calc ---------------------------------------------------------------------------
calc=tests/apks/calc/build/calc.apk
# A copy of the framework, so touching framework.jar leaves target/framework alone.
mkdir "$work/fw"
cp "$fw/framework.jar" "$work/fw/"
ln -s "$PWD/$fw/framework-res.apk" "$work/fw/framework-res.apk"
ln -s "$PWD/$fw/org.apache.http.legacy.jar" "$work/fw/org.apache.http.legacy.jar"
[ ! -d "$fw/fonts" ] || ln -s "$PWD/$fw/fonts" "$work/fw/fonts"
fw=$work/fw

mkdir "$work/corrupt" && cp "$calc" "$work/corrupt/calc.apk"
printf 'not a dex file' > "$work/corrupt/classes.dex"
(cd "$work/corrupt" && zip -q calc.apk classes.dex)
"$droiduin" install --framework "$fw" "$work/corrupt/calc.apk" > /dev/null 2>&1 &&
    fail "installed an APK with a corrupt classes.dex"
expect_gone "$DROIDUIN_ROOT/data/app/com.example.calc" "$DROIDUIN_ROOT/data/data/com.example.calc"
[ -z "$(ls -A "$DROIDUIN_ROOT/data/app")" ] || fail "failed install left $(ls -A "$DROIDUIN_ROOT/data/app")"
! grep -qs com.example.calc "$DROIDUIN_ROOT/data/system/packages.list" ||
    fail "failed install recorded in packages.list"

out=$("$droiduin" install --framework "$fw" "$calc" 2>&1) || fail "install calc: $out"
echo "$out" | grep -q '^Installed com.example.calc 1.0 (Calculator), icon: monogram$' ||
    fail "install calc output: $out"
app=$DROIDUIN_ROOT/data/app/com.example.calc
expect_file "$app/base.apk" "$app/classes.jar" "$app/classes.jar.stamp"
cmp -s "$calc" "$app/base.apk" || fail "base.apk differs from calc.apk"
[ -d "$DROIDUIN_ROOT/data/data/com.example.calc" ] || fail "no data dir"
grep -q "^com.example.calc	1	1.0	Calculator	$app/base.apk	[0-9]*		1000[1-9][0-9]*$" \
    "$DROIDUIN_ROOT/data/system/packages.list" || fail "packages.list: $(cat "$DROIDUIN_ROOT/data/system/packages.list")"

entry=$XDG_DATA_HOME/applications/droiduin-com.example.calc.desktop
want="[Desktop Entry]
Type=Application
Version=1.5
Name=Calculator
Exec=env DROIDUIN_ROOT=$DROIDUIN_ROOT $droiduin run --log com.example.calc
TryExec=$droiduin
Icon=droiduin-com.example.calc
StartupWMClass=droiduin-com.example.calc
Terminal=false"
[ "$(cat "$entry")" = "$want" ] || {
    printf '%s\n' "$want" > "$work/want.desktop"
    diff -u "$work/want.desktop" "$entry" >&2 || true
    fail "desktop entry differs"
}
if command -v desktop-file-validate > /dev/null; then
    desktop-file-validate "$entry" || fail "desktop-file-validate"
fi
for size in 48 96 192 512; do
    # The monogram: a rounded square (transparent corner, colored edge middle) with a white
    # letter crossing the center row.
    m=$((size / 12 + 1))
    probe check "$(icon com.example.calc $size)" "$size" corner 0 0 '#00000000' \
        edge "$m" $((size / 2)) '#ff7cb342'
done

"$droiduin" list | grep -q '^com.example.calc	1.0 (1)	Calculator$' ||
    fail "list: $("$droiduin" list)"

# run_calc <expected JVM start summary> [option...]: a headless run with a snapshot.
run_calc() {
    want=$1
    shift
    log=$("$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 "$@" \
        "-J-Ddroiduin.snapshot=$work/calc.png" com.example.calc 2>&1) ||
        fail "run com.example.calc: $log"
    echo "$log" | grep -q "JVM start [0-9]* ms ($want)" || fail "run: want AOT '$want': $log"
}
# wait_cache: until the detached creation has consumed the training data and let go of the
# lock.
wait_cache() {
    i=0
    while [ -e "$app/aot.aotconf" ]; do
        i=$((i + 1))
        [ $i -lt 600 ] || fail "no AOT cache: $(cat "$app/aot.log")"
        sleep 0.1
    done
    flock "$app/aot.lock" true
    caches=$(find "$app" -name 'aot-*.aot')
    [ "$(echo "$caches" | wc -w)" = 1 ] || fail "AOT caches: $caches; $(cat "$app/aot.log")"
}
run_calc 'recording the AOT cache'
expect_file "$work/calc.png"
echo "$log" | grep -q 'translate [0-9]* ms (cached)' || fail "run retranslated: $log"
echo "$log" | grep -e '^I/droiduin: ' -e '^I/Launcher: ' | sed 's/^/  run: /'
wait_cache
[ -e "$app/aot.headless" ] || fail "the AOT cache is not marked headless"
cache=$caches
grep '^I/droiduin: AOT cache: created' "$app/aot.log" | sed 's/^/  creation: /'
run_calc 'AOT cache'
run_calc 'AOT cache'
echo "$log" | grep -e '^I/droiduin: JVM' | sed 's/^/  run (warm): /'
# A framework update makes the cache stale; the next creation replaces it and the class data
# sharing archives of earlier versions.
: > "$app/app.jsa"
mkdir -p "$DROIDUIN_ROOT/data/dalvik-cache"
: > "$DROIDUIN_ROOT/data/dalvik-cache/framework-0-0.jsa"
touch "$fw/framework.jar"
run_calc 'recording the AOT cache'
wait_cache
expect_gone "$cache" "$app/app.jsa" "$DROIDUIN_ROOT/data/dalvik-cache"
# A launch while the cache is being created waits for it: here a creation that holds the lock
# for a second with the training data there (not empty: a recording run starts with an empty
# file), then puts the cache in place and deletes it.
cache=$caches
mv "$cache" "$cache.held"
echo x > "$app/aot.aotconf"
flock "$app/aot.lock" sh -c "sleep 1; mv '$cache.held' '$cache'; rm '$app/aot.aotconf'" &
held=$!
sleep 0.2
run_calc 'AOT cache, waited [0-9]* ms for it'
wait "$held"
echo "$log" | grep -e '^I/droiduin: JVM' | sed 's/^/  run (waited): /'
# A stop during a recording run (`droiduin stop`: SIGTERM) lets its VM write the training
# data: the cache is created from it. A recording run that is killed leaves none, or a part:
# it is discarded, and the next run records again.
touch "$fw/framework.jar"
# run_calc_until <signal>: a recording run that stays, ended once its activity is up.
run_calc_until() {
    "$droiduin" run --framework "$fw" -J-Ddroiduin.headless=1 com.example.calc \
        > "$work/stop.log" 2>&1 &
    run=$!
    i=0
    until grep -q '^I/Launcher: Resumed' "$work/stop.log"; do
        i=$((i + 1))
        [ $i -lt 600 ] || fail "calc did not start: $(cat "$work/stop.log")"
        sleep 0.1
    done
    grep -q 'JVM start [0-9]* ms (recording the AOT cache)' "$work/stop.log" ||
        fail "the run does not record: $(cat "$work/stop.log")"
    code=0
    case $1 in
        TERM) "$droiduin" stop com.example.calc > /dev/null || fail "stop failed" ;;
        KILL) kill -KILL $run ;;
    esac
    wait $run 2> /dev/null || code=$?
}
run_calc_until KILL
[ "$code" = 137 ] || fail "a killed run exited with $code"
flock "$app/aot.lock" true
expect_gone "$app/aot.aotconf" "$app/aot.failed"
run_calc_until TERM
[ "$code" = 143 ] || fail "a stopped run exited with $code"
wait_cache
[ "$caches" != "$cache" ] || fail "a stopped recording run made no new AOT cache"
run_calc 'AOT cache'

# The shared base archive, with its class list beside framework.jar: a launch that finds it
# missing records as before and builds it in the background. Then the first run of a new
# cache maps it and records nothing, the next records, the one after maps the cache; a
# framework update makes another archive, which replaces the old one.
cp target/framework/aot-base.classlist "$fw/"
touch "$fw/framework.jar"
run_calc 'recording the AOT cache'
# wait_base: until the detached build has let go of its lock; one archive.
wait_base() {
    flock "$fw/aot-base.lock" true
    bases=$(find "$fw" -name 'aot-base-*')
    [ "$(echo "$bases" | wc -w)" = 1 ] || fail "base archives: $bases; $(cat "$fw/aot-base.log")"
}
wait_base
sed 's/^/  base: /' "$fw/aot-base.log"
base=$bases
wait_cache
rm "$caches"
run_calc 'no AOT cache yet: its first run; the next records it, shared base archive' -J-Xlog:cds
echo "$log" | grep -q 'Mapped static .*(ReadOnly)' || fail "the base archive is not mapped: $log"
echo "$log" | grep -e '^I/droiduin: JVM' | sed 's/^/  run (first): /'
expect_gone "$app/aot.aotconf"
[ -z "$(find "$app" -name 'aot-*.aot')" ] || fail "the first run made an AOT cache"
run_calc 'recording the AOT cache'
wait_cache
run_calc 'AOT cache'
touch "$fw/framework.jar"
run_calc 'recording the AOT cache'
wait_base
[ "$bases" != "$base" ] || fail "framework.jar changed, the base archive did not"
wait_cache

# --log: the output goes to log/<pkg>.log (nothing on stderr), the run before to .log.1.
applog=$DROIDUIN_ROOT/log/com.example.calc.log
for i in 1 2; do
    out=$("$droiduin" run --log --framework "$fw" -J-Ddroiduin.headless=1 \
        "-J-Ddroiduin.snapshot=$work/calc.png" com.example.calc 2>&1) || fail "run --log: $out"
    [ -z "$out" ] || fail "run --log printed: $out"
done
grep -Eq "^I/droiduin: com.example.calc log \($("$droiduin" --version)\), started" "$applog" || fail "log: $(cat "$applog")"
grep -q '^I/droiduin: JVM start' "$applog.1" || fail "previous log: $(cat "$applog.1")"

# Reinstall the same APK: data kept, translation and AOT cache still current.
echo kept > "$DROIDUIN_ROOT/data/data/com.example.calc/marker"
stamp=$(cat "$app/classes.jar.stamp")
"$droiduin" install --framework "$fw" "$calc" > /dev/null 2>&1 || fail "reinstall calc"
expect_file "$DROIDUIN_ROOT/data/data/com.example.calc/marker" "$caches"
[ "$(cat "$app/classes.jar.stamp")" = "$stamp" ] || fail "reinstall changed the stamp"
[ "$(grep -c '^com.example.calc	' "$DROIDUIN_ROOT/data/system/packages.list")" = 1 ] ||
    fail "reinstall duplicated the packages.list line"

# --- 2. icon APKs ----------------------------------------------------------------------
# build_icon_apk <dir> <package> <version> <dex dir> <icon xml> [round icon xml]
build_icon_apk() {
    d=$work/$1
    mkdir -p "$d/res/values" "$d/res/mipmap-anydpi-v26" "$d/res/drawable" \
        "$d/res/mipmap-mdpi" "$d/res/mipmap-xxxhdpi"
    cat > "$d/AndroidManifest.xml" <<EOF
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$2">
    <application android:label="@string/app_name" android:icon="@mipmap/ic_launcher"
        android:roundIcon="@mipmap/ic_launcher_round" android:appCategory="productivity">
        <activity android:name="com.example.calc.MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
EOF
    cat > "$d/res/values/values.xml" <<'EOF'
<resources>
    <string name="app_name">Icon Test</string>
    <color name="icon_bg">#ff1565c0</color>
</resources>
EOF
    cat > "$d/res/drawable/vector_fg.xml" <<'EOF'
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp"
    android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#ffffffff" android:pathData="M36,36h36v36h-36z" />
</vector>
EOF
    printf '%s\n' "$5" > "$d/res/mipmap-anydpi-v26/ic_launcher.xml"
    printf '%s\n' "${6:-$5}" > "$d/res/mipmap-anydpi-v26/ic_launcher_round.xml"
    # Legacy icons: the highest density is the one to fall back to.
    probe make "$d/res/mipmap-mdpi/ic_launcher.png" 48 '#fff44336'
    probe make "$d/res/mipmap-xxxhdpi/ic_launcher.png" 192 '#ff4caf50'
    probe make "$d/res/mipmap-mdpi/ic_launcher_round.png" 48 '#fff44336'
    "$bt/aapt2" compile --dir "$d/res" -o "$d/res.zip"
    "$bt/aapt2" link -I "$android_jar" --manifest "$d/AndroidManifest.xml" \
        --min-sdk-version 21 --target-sdk-version 35 --version-code "$3" \
        --version-name "$3.0" -o "$d/app.apk" "$d/res.zip"
    (cd "$4" && zip -q "$d/app.apk" classes.dex)
}
adaptive='<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/icon_bg" />
    <foreground>
        <inset android:inset="33.3%">
            <shape><solid android:color="#ffffc107" /></shape>
        </inset>
    </foreground>
</adaptive-icon>'
vector='<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/icon_bg" />
    <foreground android:drawable="@drawable/vector_fg" />
</adaptive-icon>'
build_icon_apk adaptive com.example.icons 1 tests/apks/calc/build "$adaptive"
build_icon_apk adaptive2 com.example.icons 2 tests/apks/hello/build "$adaptive"
build_icon_apk vector com.example.vectoricon 1 tests/apks/calc/build "$vector"

# Concurrently: packages.list gets both under its lock.
"$droiduin" install --framework "$fw" "$work/adaptive/app.apk" > "$work/adaptive.out" 2>&1 &
p1=$!
"$droiduin" install --framework "$fw" "$work/vector/app.apk" > "$work/vector.out" 2>&1 &
p2=$!
wait $p1 || fail "install adaptive: $(cat "$work/adaptive.out")"
wait $p2 || fail "install vector: $(cat "$work/vector.out")"
grep -q '^Installed com.example.icons 1.0 (Icon Test), icon: icon$' "$work/adaptive.out" ||
    fail "install adaptive output: $(cat "$work/adaptive.out")"
grep -q '^Installed com.example.vectoricon 1.0 (Icon Test), icon: icon$' "$work/vector.out" ||
    fail "install vector output: $(cat "$work/vector.out")"
[ "$(cut -f1 "$DROIDUIN_ROOT/data/system/packages.list")" = "com.example.calc
com.example.icons
com.example.vectoricon" ] || fail "packages.list: $(cat "$DROIDUIN_ROOT/data/system/packages.list")"
grep -qx 'Categories=Office;' "$XDG_DATA_HOME/applications/droiduin-com.example.icons.desktop" ||
    fail "no Office category"
for size in 48 96 192 512; do
    # Icon area: [m, size-m] with m = size/12. The foreground square covers the central
    # 36/72 of it; outside is the background; the corner is masked away.
    m=$((size / 12))
    probe check "$(icon com.example.icons $size)" "$size" corner "$m" "$m" '#00000000' \
        background $((size / 2)) $((m + size / 16 + 1)) '#ff1565c0' \
        foreground $((size / 2)) $((size / 2)) '#ffffc107'
done

for size in 48 96 192 512; do
    # As the adaptive icon, with the vector's white square (36..72 of 108) in the middle.
    m=$((size / 12))
    probe check "$(icon com.example.vectoricon $size)" "$size" corner "$m" "$m" '#00000000' \
        background $((size / 2)) $((m + size / 16 + 1)) '#ff1565c0' \
        foreground $((size / 2)) $((size / 2)) '#ffffffff'
done

# Upgrade to version 2 with another dex: data kept, retranslated, the AOT cache dropped.
icons_app=$DROIDUIN_ROOT/data/app/com.example.icons
echo kept > "$DROIDUIN_ROOT/data/data/com.example.icons/marker"
stamp=$(cat "$icons_app/classes.jar.stamp")
: > "$icons_app/aot-0.aot"
"$droiduin" install --framework "$fw" "$work/adaptive2/app.apk" > /dev/null 2>&1 ||
    fail "upgrade icons"
expect_file "$DROIDUIN_ROOT/data/data/com.example.icons/marker"
expect_gone "$icons_app/aot-0.aot"
[ "$(cat "$icons_app/classes.jar.stamp")" != "$stamp" ] || fail "upgrade kept the old translation"
"$droiduin" list | grep -q '^com.example.icons	2.0 (2)	Icon Test$' ||
    fail "list after upgrade: $("$droiduin" list)"

# Handlers and shortcut actions: the intents test app's VIEW filters and static shortcuts.
# The desktop's MIME database is the test's own, empty at first.
export XDG_DATA_DIRS=$work/xdg-sys XDG_CONFIG_HOME=$work/config XDG_CONFIG_DIRS=$work/config-sys
sh tests/apks/intents/build.sh > /dev/null
# An install into existing hicolor size dirs bumps the theme dir's mtime, which GTK and GNOME
# Shell rescan a theme without icon-theme.cache by (as xdg-icon-resource does); removal too.
hicolor=$XDG_DATA_HOME/icons/hicolor
theme_touched() { [ "$(stat -c %Y "$hicolor")" -gt 1000000000 ] || fail "$1: $hicolor mtime kept"; }
touch -d @1000000000 "$hicolor"
out=$("$droiduin" install --framework "$fw" tests/apks/intents/build/intents.apk 2>&1) ||
    fail "install intents: $out"
theme_touched "install intents"
echo "$out" | grep -qx 'Opens text/plain x-scheme-handler/cctscheme x-scheme-handler/examplescheme x-scheme-handler/myscheme' || fail "handlers: $out"
echo "$out" | grep -q '^Not registered for audio/\* http https image/\* (web links stay with the browser' ||
    fail "skipped handlers: $out"
ientry=$XDG_DATA_HOME/applications/droiduin-com.example.intents.desktop
irun="env DROIDUIN_ROOT=$DROIDUIN_ROOT $droiduin run --log com.example.intents"
want="[Desktop Entry]
Type=Application
Version=1.5
Name=Intents
Exec=$irun --view %u
TryExec=$droiduin
Icon=droiduin-com.example.intents
StartupWMClass=droiduin-com.example.intents
Terminal=false
MimeType=text/plain;x-scheme-handler/cctscheme;x-scheme-handler/examplescheme;x-scheme-handler/myscheme;
Actions=compose;new-20note;

[Desktop Action compose]
Name=Compose
Exec=$irun --shortcut compose
Icon=droiduin-com.example.intents.shortcut.compose

[Desktop Action new-20note]
Name=New note
Exec=$irun --shortcut \"new note\""
[ "$(cat "$ientry")" = "$want" ] || {
    printf '%s\n' "$want" > "$work/want-intents.desktop"
    diff -u "$work/want-intents.desktop" "$ientry" >&2 || true
    fail "intents desktop entry differs"
}
if command -v desktop-file-validate > /dev/null; then
    desktop-file-validate "$ientry" || fail "desktop-file-validate intents"
fi
# Open supported files: on while nothing else opens text/plain.
[ "$("$droiduin" open-files com.example.intents)" = "on
text/plain" ] || fail "open-files: $("$droiduin" open-files com.example.intents)"
mkdir -p "$XDG_DATA_DIRS/applications"
printf '[Desktop Entry]\nType=Application\nName=Editor\nExec=editor %%f\nMimeType=text/plain;\n' \
    > "$XDG_DATA_DIRS/applications/editor.desktop"
schemes='MimeType=x-scheme-handler/cctscheme;x-scheme-handler/examplescheme;x-scheme-handler/myscheme;'
out=$("$droiduin" install --framework "$fw" tests/apks/intents/build/intents.apk 2>&1) ||
    fail "update intents: $out"
grep -qx "$schemes" "$ientry" || fail "text/plain listed with an editor installed: $(grep MimeType "$ientry")"
[ "$("$droiduin" open-files com.example.intents | head -1)" = off ] || fail "open-files default"
"$droiduin" open-files com.example.intents on > /dev/null || fail "open-files on"
grep -qx 'MimeType=text/plain;x-scheme-handler/cctscheme;x-scheme-handler/examplescheme;x-scheme-handler/myscheme;' \
    "$ientry" || fail "open-files on: $(grep MimeType "$ientry")"
grep -qx 'open_files = "true"' "$DROIDUIN_ROOT/data/system/permissions.toml" || fail "open_files not stored"
"$droiduin" open-files com.example.intents off > /dev/null || fail "open-files off"
grep -qx "$schemes" "$ientry" || fail "open-files off: $(grep MimeType "$ientry")"
[ ! -e "$XDG_CONFIG_HOME/mimeapps.list" ] || fail "the desktop's defaults changed"
unset XDG_DATA_DIRS XDG_CONFIG_HOME XDG_CONFIG_DIRS
# The shortcut icon: the pink shape drawable, like app icons.
probe check "$XDG_DATA_HOME/icons/hicolor/96x96/apps/droiduin-com.example.intents.shortcut.compose.png" \
    96 center 48 48 '#ffe91e63'
touch -d @1000000000 "$hicolor"
"$droiduin" uninstall com.example.intents > /dev/null || fail "uninstall intents"
theme_touched "uninstall intents"
expect_gone "$ientry" "$XDG_DATA_HOME/icons/hicolor/96x96/apps/droiduin-com.example.intents.shortcut.compose.png"

# --- 3. uninstall ----------------------------------------------------------------------
perms=$DROIDUIN_ROOT/data/system/permissions.toml
access=$DROIDUIN_ROOT/data/system/permission_access.toml
# remember <package>: a permission answer, a window mode and a real access, as the hub and
# the app would write them (nothing else writes the files now).
remember() {
    printf '\n[app."%s"]\nlocation = "allow"\nwindow = "resizable"\n' "$1" >> "$perms"
    printf '\n[app."%s"]\nlocation = "1"\n' "$1" >> "$access"
}
remember com.example.calc
remember com.example.icons
"$droiduin" uninstall com.example.calc > /dev/null || fail "uninstall calc"
expect_gone "$app" "$DROIDUIN_ROOT/data/data/com.example.calc" "$entry"
for size in 48 96 192 512; do expect_gone "$(icon com.example.calc $size)"; done
"$droiduin" uninstall --keep-data com.example.icons > /dev/null || fail "uninstall icons"
expect_gone "$icons_app" "$XDG_DATA_HOME/applications/droiduin-com.example.icons.desktop"
expect_file "$DROIDUIN_ROOT/data/data/com.example.icons/marker"
# Its permissions go with it, data kept or not.
! grep -qE 'com\.example\.(calc|icons)' "$perms" "$access" ||
    fail "uninstall kept permissions: $(cat "$perms" "$access")"
# An entry an older version left behind is gone when the app is installed again.
remember com.example.icons
"$droiduin" install --framework "$fw" "$work/adaptive2/app.apk" > /dev/null 2>&1 ||
    fail "reinstall icons"
awk '/^\[app."com.example.icons"\]/ { on = 1; next } /^\[/ { on = 0 } on' "$perms" |
    grep -qE '^(location|window) ' && fail "reinstall kept answers: $(cat "$perms")"
grep -q 'com.example.icons' "$access" && fail "reinstall kept the access log: $(cat "$access")"
"$droiduin" uninstall com.example.icons > /dev/null || fail "uninstall icons again"
"$droiduin" uninstall com.example.calc > /dev/null 2>&1 && fail "uninstalled twice"
"$droiduin" uninstall ../x > /dev/null 2>&1 && fail "accepted a bad package name"
[ "$("$droiduin" list)" = "com.example.vectoricon	1.0 (1)	Icon Test" ] ||
    fail "list after uninstall: $("$droiduin" list)"

# --- 4. --version, clear-data, setup ---------------------------------------------------
# A semantic version, with the short commit on development builds (0.1.0-1a2b3c4d).
"$droiduin" --version | grep -Eqx 'droiduin [0-9]+\.[0-9]+\.[0-9]+(-[0-9a-f]{7,})?' ||
    fail "--version: $("$droiduin" --version)"
[ "$("$droiduin" -V)" = "$("$droiduin" --version)" ] || fail "-V differs from --version"

vdata=$DROIDUIN_ROOT/data/data/com.example.vectoricon
mkdir -p "$vdata/shared_prefs" && echo x > "$vdata/shared_prefs/p.xml" && echo x > "$vdata/f"
remember com.example.vectoricon
"$droiduin" clear-data com.example.vectoricon > /dev/null || fail "clear-data"
[ -d "$vdata" ] && [ -z "$(ls -A "$vdata")" ] || fail "clear-data left: $(ls -A "$vdata")"
# Clear data forgets the app's answers and access log; the hub's window mode stays.
grep -q '^location = "allow"' "$perms" && fail "clear-data kept answers: $(cat "$perms")"
grep -q '^window = "resizable"' "$perms" || fail "clear-data dropped the window mode: $(cat "$perms")"
grep -q 'com.example.vectoricon' "$access" && fail "clear-data kept the access log: $(cat "$access")"
"$droiduin" clear-data com.example.calc > /dev/null 2>&1 && fail "cleared an uninstalled app"

dist=$work/dist
mkdir -p "$dist/bin"
cp "$droiduin" "$dist/bin/droiduin"
printf '#!/bin/sh\necho hub\n' > "$dist/bin/droiduin-hub" && chmod +x "$dist/bin/droiduin-hub"
ln -s "$fw" "$dist/framework"
DROIDUIN_ROOT=$work/setup
sfw=$DROIDUIN_ROOT/system/framework
hub_entry=$XDG_DATA_HOME/applications/droiduin-hub.desktop
for i in 1 2; do
    out=$(PATH=/usr/bin:/bin "$dist/bin/droiduin" setup 2>&1) || fail "setup $i: $out"
    cmp -s "$droiduin" "$DROIDUIN_ROOT/bin/droiduin" || fail "setup $i: bin/droiduin differs"
    cmp -s "$dist/bin/droiduin-hub" "$DROIDUIN_ROOT/bin/droiduin-hub" || fail "setup $i: hub"
    [ -x "$DROIDUIN_ROOT/bin/droiduin-hub" ] || fail "setup $i: hub not executable"
    cmp -s "$fw/framework.jar" "$sfw/framework.jar" || fail "setup $i: framework.jar"
    cmp -s "$fw/framework-res.apk" "$sfw/framework-res.apk" || fail "setup $i: framework-res.apk"
    cmp -s "$fw/org.apache.http.legacy.jar" "$sfw/org.apache.http.legacy.jar" ||
        fail "setup $i: org.apache.http.legacy.jar"
    if [ -d "$fw/fonts" ]; then
        diff -r "$fw/fonts" "$sfw/fonts" > /dev/null || fail "setup $i: fonts"
    fi
    grep -qx "Exec=env DROIDUIN_ROOT=$DROIDUIN_ROOT $DROIDUIN_ROOT/bin/droiduin-hub --install %f" \
        "$hub_entry" || fail "setup $i: hub entry: $(cat "$hub_entry")"
    grep -qx "TryExec=$DROIDUIN_ROOT/bin/droiduin-hub" "$hub_entry" ||
        fail "setup $i: hub entry has no TryExec: $(cat "$hub_entry")"
    grep -qx 'MimeType=application/vnd.android.package-archive;application/x-apkm;application/x-apks;application/x-xapk;' \
        "$hub_entry" || fail "setup $i: hub entry opens no APKs or bundles: $(cat "$hub_entry")"
    if command -v update-mime-database > /dev/null; then
        for b in apkm apks xapk; do
            grep -q ":application/x-$b:\*\.$b\$" "$XDG_DATA_HOME/mime/globs2" ||
                fail "setup $i: no MIME type for .$b"
        done
    fi
    # The hint names a release package's /usr/bin/droiduin when the machine has one.
    if other=$(PATH=/usr/bin:/bin command -v droiduin); then
        hint="^$other comes first on PATH and is not this installation"
    else
        hint="^Add $DROIDUIN_ROOT/bin to PATH"
    fi
    echo "$out" | grep -q "$hint" || fail "setup $i: no PATH hint: $out"
    # setup starts the shared AOT base archive's build in the background (cds/base.rs), which
    # may still be writing its aot-base-*.jsa.tmp: only setup's own files must be done.
    [ -z "$(find "$DROIDUIN_ROOT" "$XDG_DATA_HOME/applications" -name '*.tmp' ! -name 'aot-base-*.jsa.tmp')" ] ||
        fail "setup $i left temporary files"
done
if command -v desktop-file-validate > /dev/null; then
    desktop-file-validate "$hub_entry" || fail "desktop-file-validate hub entry"
fi
out=$(PATH="$DROIDUIN_ROOT/bin:/usr/bin:/bin" \
    "$DROIDUIN_ROOT/bin/droiduin" setup --framework "$sfw" 2>&1) || fail "setup on PATH: $out"
echo "$out" | grep -q 'to PATH' && fail "PATH hint although bin is on PATH: $out"
# Another droiduin earlier on PATH (an old `cargo install`) shadows the installation.
mkdir -p "$work/shadow" && printf '#!/bin/sh\n' > "$work/shadow/droiduin" && chmod +x "$work/shadow/droiduin"
out=$(PATH="$work/shadow:$DROIDUIN_ROOT/bin:/usr/bin:/bin" \
    "$DROIDUIN_ROOT/bin/droiduin" setup --framework "$sfw" 2>&1) || fail "setup shadowed: $out"
echo "$out" | grep -q "^$work/shadow/droiduin comes first on PATH" ||
    fail "setup shadowed: no warning: $out"
out=$("$DROIDUIN_ROOT/bin/droiduin" install "$calc" 2>&1) || fail "install after setup: $out"
[ "$("$DROIDUIN_ROOT/bin/droiduin" list)" = "com.example.calc	1.0 (1)	Calculator" ] ||
    fail "list after setup: $("$DROIDUIN_ROOT/bin/droiduin" list)"

# --- 5. app logs ------------------------------------------------------------------------
logs=$DROIDUIN_ROOT/log
"$droiduin" install --framework "$fw" tests/apks/exits/build/exits.apk > /dev/null 2>&1 ||
    fail "install exits"
edata=$DROIDUIN_ROOT/data/data/com.example.exits
elog=$logs/com.example.exits.log
mkdir -p "$edata/files"
# exits_run <mode>: a headless launch as the desktop does it, with the log's own rules (no
# DROIDUIN_VERBOSE).
exits_run() {
    echo "$1" > "$edata/files/mode"
    env -u DROIDUIN_VERBOSE timeout 120 "$droiduin" run --log --framework "$fw" \
        -J-Ddroiduin.headless=1 com.example.exits > /dev/null 2>&1 || true
}
# context <log>: its crash context's lines; outside <log>: the others.
context() { sed -n '/^I\/droiduin: crash context: /,/^I\/droiduin: end of crash context$/p' "$1"; }
outside() { sed '/^I\/droiduin: crash context: /,/^I\/droiduin: end of crash context$/d' "$1"; }
exits_run 300
[ "$(stat -c %a "$logs") $(stat -c %a "$elog")" = "700 600" ] ||
    fail "log modes: $(stat -c '%a %n' "$logs" "$elog")"
grep -qx 'W/Exits: Authorization: ‹redacted›' "$elog" || fail "standard log: $(cat "$elog")"
grep -q '^I/droiduin: com.example.exits log (droiduin .*), started at .*, warnings and errors only$' "$elog" ||
    fail "standard log: no start line: $(cat "$elog")"
grep -q '^D/' "$elog" && fail "standard log has debug lines: $(cat "$elog")"
exits_run crash
grep -qx 'reason java.lang.IllegalStateException: exits: crashing on start as asked' \
    "$edata/.droiduin_exit" || fail "crash reason: $(cat "$edata/.droiduin_exit")"
context "$elog" | grep -qx 'D/Exits: mode crash, Auth=‹redacted›' || fail "crash context: $(cat "$elog")"
outside "$elog" | grep -q '^D/' && fail "debug lines outside the crash context: $(cat "$elog")"
[ "$(grep -n 'crash context: ' "$elog" | cut -d: -f1)" -lt \
    "$(grep -n 'FATAL EXCEPTION' "$elog" | cut -d: -f1)" ] || fail "context after the crash: $(cat "$elog")"
# The app's own switch (the hub's Advanced section) for the next hour.
printf '\n[app."com.example.exits"]\nfull_logs_until = "%s"\n' $(($(date +%s) + 3600)) \
    >> "$DROIDUIN_ROOT/data/system/permissions.toml"
exits_run 300
grep -qx 'D/Exits: mode 300, Auth=‹redacted›' "$elog" || fail "full log: $(cat "$elog")"
grep -q '^I/droiduin: com.example.exits log (droiduin .*), started at .*, full$' "$elog" ||
    fail "full log: no start line: $(cat "$elog")"
grep -rq PlantedFakeToken "$logs" && fail "a credential reached the logs: $(grep -r PlantedFakeToken "$logs")"
exits_run 300
[ -e "$elog.2" ] && [ ! -e "$elog.3" ] || fail "kept runs: $(ls "$logs")"

# An older version's logs: every line, credentials, nine runs, readable by all; an app
# since uninstalled; Detailed logs off.
calclog=$logs/com.example.calc.log
printf '%s\n' 'I/droiduin: com.example.calc log, started at 1 (Unix time)' \
    'D/Calc: token=PlantedFakeToken0123456789' 'W/Calc: Set-Cookie: SID=PlantedFakeToken0123456789' \
    > "$calclog"
echo old > "$calclog.7" && echo old > "$logs/com.example.gone.log"
chmod 644 "$calclog" "$calclog.7" && chmod 755 "$logs"
printf '[droiduin]\ndetailed_logs = "0"\n' >> "$DROIDUIN_ROOT/data/system/settings.toml"
for i in 1 2; do
    out=$("$DROIDUIN_ROOT/bin/droiduin" setup --framework "$sfw" 2>&1) || fail "setup scrub $i: $out"
    [ "$(cat "$calclog")" = "I/droiduin: com.example.calc log, started at 1 (Unix time)
W/Calc: Set-Cookie: ‹redacted›" ] || fail "setup scrub $i: $(cat "$calclog")"
    [ "$(stat -c %a "$logs") $(stat -c %a "$calclog")" = "700 600" ] || fail "setup scrub $i: modes"
    expect_gone "$calclog.7" "$logs/com.example.gone.log"
    grep -q detailed_logs "$DROIDUIN_ROOT/data/system/settings.toml" && fail "detailed_logs kept"
done
"$droiduin" clear-data com.example.calc > /dev/null || fail "clear-data calc"
expect_gone "$calclog"
"$droiduin" uninstall com.example.exits > /dev/null || fail "uninstall exits"
[ -z "$(ls "$logs")" ] || fail "uninstall left logs: $(ls "$logs")"

echo "ok: install (failed install, calc, AOT cache, concurrent installs, adaptive and vector icons, upgrade, uninstall, permissions on uninstall, clear-data, setup, app logs)"
