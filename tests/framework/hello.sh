#!/bin/sh
# End-to-end views + graphics test without a compositor: runs the hello APK headless at
# density 2 with -Ddroiduin.snapshot, which rasterizes the first drawn frame to a PNG and
# finishes the Activity, then probes pixels: the bottom corners are the theme's windowBackground (the top is its action bar)
# and the centered "Hello from Droiduin" has text-colored pixels. Runs twice: as built (no
# manifest theme: Theme.DeviceDefault.Light.DarkActionBar) and with
# android:theme="@android:style/Theme.Material" on the activity, which checks that the
# manifest theme reaches the Activity. Also snapshots the views APK and probes two of its
# colored views. Prints the launch and frame timings.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
sdk=${ANDROID_HOME:-$HOME/Android/Sdk}
bt=$sdk/build-tools/${BUILD_TOOLS:-36.0.0}
fw=target/framework
[ -f "$fw/framework.jar" ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f "$fw/framework-res.apk" ] || sh framework/res/build.sh > /dev/null
sh tests/apks/hello/build.sh > /dev/null
sh tests/apks/views/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/hello
rm -rf "$root" && mkdir -p "$root"

# The hello APK with a theme on its activity: relink the compiled resources with an edited
# manifest and add the same dex.
hello=tests/apks/hello/build
sed 's|<activity |<activity android:theme="@android:style/Theme.Material" |' \
    tests/apks/hello/AndroidManifest.xml > "$root/AndroidManifest.xml"
"$bt/aapt2" link -I "$sdk/platforms/${PLATFORM:-android-37.0}/android.jar" \
    --manifest "$root/AndroidManifest.xml" --min-sdk-version 21 --target-sdk-version 35 \
    -o "$root/themed.apk" "$hello/res.zip"
(cd "$hello" && zip -q "$OLDPWD/$root/themed.apk" classes.dex)

# Expected colors from framework-res: windowBackground is ?attr/colorBackground in both
# themes; TextView's default text appearance (Small) uses ?attr/textColorTertiary.
color() {
    "$bt/aapt2" dump resources "$fw/framework-res.apk" | grep -A1 " color/$1\( \|$\)" |
        sed -n '2s/^ *() *//p'
}
resolve() { # follows @color/ references to a #aarrggbb value
    v=$(color "$1")
    while :; do
        case $v in @color/*) v=$(color "${v#@color/}") ;; *) break ;; esac
    done
    echo "$v"
}
light_bg=$(resolve system_surface_container_light)
light_text=$(resolve system_outline_light)
dark_bg=$(resolve background_material_dark)

# Pixel probes. `Probe <png> <bg> <text>`: the four corners equal bg, and the centered text
# band has >= 200 pixels within 16 per channel of text. `Probe <png> rect <x> <y> <argb>...`:
# each point equals its color.
cat > "$root/Probe.java" <<'EOF'
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class Probe {
    static int fails;

    static void expect(String what, int got, int want) {
        if (got != want) {
            System.err.printf("FAIL: %s is #%08x, want #%08x%n", what, got, want);
            fails++;
        }
    }

    static boolean near(int a, int b) {
        for (int s = 0; s < 32; s += 8) {
            if (Math.abs((a >> s & 0xff) - (b >> s & 0xff)) > 16) return false;
        }
        return true;
    }

    public static void main(String[] a) throws Exception {
        BufferedImage img = ImageIO.read(new File(a[0]));
        int w = img.getWidth(), h = img.getHeight();
        if (a[1].equals("rect")) {
            for (int i = 2; i + 2 < a.length; i += 3) {
                int x = Integer.parseInt(a[i]), y = Integer.parseInt(a[i + 1]);
                expect(a[0] + " (" + x + "," + y + ")", img.getRGB(x, y),
                        (int) Long.parseLong(a[i + 2].substring(1), 16));
            }
        } else {
            int bg = (int) Long.parseLong(a[1].substring(1), 16);
            int text = (int) Long.parseLong(a[2].substring(1), 16);
            // The bottom corners: the top ones are under the theme's action bar.
            int[][] corners = {{1, h - 2}, {w - 2, h - 2}};
            for (int[] c : corners) {
                expect(a[0] + " corner " + c[0] + "," + c[1], img.getRGB(c[0], c[1]), bg);
            }
            int count = 0;
            for (int y = h / 2 - h / 40; y < h / 2 + h / 40; y++) {
                for (int x = w / 4; x < 3 * w / 4; x++) {
                    if (near(img.getRGB(x, y), text)) count++;
                }
            }
            if (count < 200) {
                System.err.printf("FAIL: %s: %d text-colored pixels in the center band%n",
                        a[0], count);
                fails++;
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }
}
EOF

# snapshot <name> <apk>: runs it headless at density 2 and writes $root/<name>.png.
snapshot() {
    log=$(DROIDUIN_ROOT=$root/prefix XDG_DATA_HOME=$root/xdg target/debug/droiduin run --framework "$fw" \
        -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 \
        "-J-Ddroiduin.snapshot=$PWD/$root/$1.png" "$2" 2>&1) || {
        echo "FAIL: droiduin run $2 exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    [ -f "$root/$1.png" ] || {
        echo "FAIL: no snapshot for $2:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" | grep -e '^I/Launcher: ' -e '^I/Window: ' | sed 's/^/  /'
}

snapshot hello "$hello/hello.apk"
snapshot themed "$root/themed.apk"
snapshot views tests/apks/views/build/views.apk
probe() { java "$root/Probe.java" "$@"; }
probe "$root/hello.png" "$light_bg" "$light_text"
# Theme.Material's textColorTertiary is a color state list (secondary_text_material_dark):
# white at 70% alpha, #c1c1c1 over its #303030 background.
probe "$root/themed.png" "$dark_bg" "#ffc1c1c1"
# views: w1 is red and w2 green (dp x 2, see views.sh).
probe "$root/views.png" rect 135 70 "#ffff0000" 500 70 "#ff00ff00"
echo "ok: hello (3 snapshots)"
