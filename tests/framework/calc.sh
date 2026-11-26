#!/bin/sh
# End-to-end calculator test: builds framework.jar and framework-res.apk (if missing) and the
# calc APK, then runs it twice headless at density 2.
#  1. With -Dcalc.script, the app drives itself through the window root's input entry
#     points (mouse clicks on keys, key presses, hover, a wheel step, a resize) and logs the
#     result after each sequence: arithmetic, chaining, division by zero, the keyboard,
#     Backspace and C; hover state on keys; ACTION_SCROLL routed to the view under the
#     pointer; a pre-draw listener canceling one draw; and the GridLayout keypad (spans,
#     weights, default margins) before and after a resize, which keeps the state. Escape
#     clears; once the app stops handling it, it falls back to Back, which closes the app.
#  2. With -Ddroiduin.snapshot, the first frame, probed for the key backgrounds in their
#     grid cells (plain, tinted, spanning two and four columns) and the gaps between them.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
fw=target/framework
[ -f "$fw/framework.jar" ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f "$fw/framework-res.apk" ] || sh framework/res/build.sh > /dev/null
sh tests/apks/calc/build.sh > /dev/null
sh tests/build.sh

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/calc
rm -rf "$root" && mkdir -p "$root"
apk=tests/apks/calc/build/calc.apk

# Key labels: digits . + - * / % = C BS (backspace) NEG (±); k:NAME is a key press; "?" logs.
script='1 2 + 7 = ?
C 1 / 0 = ? 5 ?
C 0 . 1 + 0 . 2 = ?
C 9 * 9 - 1 = ?
k:ESCAPE k:5 k:SHIFT+8 k:6 k:ENTER ?
k:7 k:PERIOD k:5 k:MINUS k:NUMPAD_2 k:NUMPAD_ENTER ?
C 1 2 3 BS ? C ?
2 + 3 * 4 = ?
1 / 3 = ?
5 0 + 1 0 % = ?
8 NEG * 2 = ?
hover:5 hover:6 unhover scroll predraw layout resize:1200x700 layout ?
k:ESCAPE ? noesc k:ESCAPE'
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework "$fw" \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 "-J-Dcalc.script=$script" \
    "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Calc: ' || true)
# Window 420x900 dp at density 2 = 840x1800 px; after the resize 1200x700 px. Keys are
# inset by the 4dp (8 px) default margins from their cells.
want='D/Calc: observer floating merged=true same=true globalLayouts=1
D/Calc: [12+7=] display=19 expr=12 + 7 =
D/Calc: [C1/0=] display=Error expr=1 ÷ 0 =
D/Calc: [5] display=5 expr=
D/Calc: [C0.1+0.2=] display=0.3 expr=0.1 + 0.2 =
D/Calc: [C9*9-1=] display=80 expr=81 − 1 =
D/Calc: [k:ESCAPE k:5 k:SHIFT+8 k:6 k:ENTER ] display=30 expr=5 × 6 =
D/Calc: [k:7 k:PERIOD k:5 k:MINUS k:NUMPAD_2 k:NUMPAD_ENTER ] display=5.5 expr=7.5 − 2 =
D/Calc: [C123BS] display=12 expr=
D/Calc: [C] display=0 expr=
D/Calc: [2+3*4=] display=20 expr=5 × 4 =
D/Calc: [1/3=] display=0.333333333333333 expr=1 ÷ 3 =
D/Calc: [50+10%=] display=55 expr=50 + 5 =
D/Calc: [8NEG*2=] display=-16 expr=-8 × 2 =
D/Calc: hover digit5 handled=true hovered: 5 state_hovered=true
D/Calc: hover digit6 handled=true hovered: 6 state_hovered=true
D/Calc: hover display handled=false hovered: none
D/Calc: scroll handled=true display got ACTION_SCROLL vscroll=-1.0 at 396,75
D/Calc: drawn after 2 pre-draws
D/Calc: layout keypad [24,249][816,1776] clear [32,257][214,495] divide [626,257][808,495] digit7 [32,511][214,749] negate [32,1275][214,1514] digit0 [230,1275][610,1514] point [626,1275][808,1514] equals [32,1530][808,1768]
D/Calc: resized to 1200x700 display=-16
D/Calc: layout keypad [24,249][1176,676] clear [32,257][304,312] divide [896,257][1168,312] digit7 [32,328][304,383] negate [32,541][304,597] digit0 [320,541][880,597] point [896,541][1168,597] equals [32,613][1168,668]
D/Calc: [] display=-16 expr=-8 × 2 =
D/Calc: [k:ESCAPE ] display=0 expr=
D/Calc: touchModeChanges=2
D/Calc: onBackPressed'
if [ "$got" != "$want" ]; then
    echo "FAIL: app log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi

# Snapshot of the first frame, probed at points inside keys (view bounds above, minus the
# Material button insets) and in a gap between keys.
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework "$fw" \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 \
    "-J-Ddroiduin.snapshot=$PWD/$root/calc.png" "$apk" 2>&1) || {
    echo "FAIL: snapshot run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
cat > "$root/Probe.java" <<'EOF'
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Probe <png> (<name> <x> <y> <#argb>)...: each point has its color. */
public class Probe {
    public static void main(String[] a) throws Exception {
        BufferedImage img = ImageIO.read(new File(a[0]));
        int fails = 0;
        for (int i = 1; i + 3 < a.length; i += 4) {
            int x = Integer.parseInt(a[i + 1]), y = Integer.parseInt(a[i + 2]);
            int want = (int) Long.parseLong(a[i + 3].substring(1), 16);
            int got = img.getRGB(x, y);
            if (got != want) {
                System.err.printf("FAIL: %s (%d,%d) is #%08x, want #%08x%n", a[i], x, y, got,
                        want);
                fails++;
            }
        }
        System.exit(fails == 0 ? 0 : 1);
    }
}
EOF
key='#ffd6d7d7'      # colorButtonNormal of Theme.Material.Light
operator='#ffffd8a8' # @color/operator (backgroundTint)
equals='#ffe8710a'   # @color/equals
java "$root/Probe.java" "$root/calc.png" \
    digit7 60 560 "$key" \
    divide 650 300 "$operator" \
    digit0-left 250 1300 "$key" \
    digit0-right 590 1300 "$key" \
    equals-left 50 1560 "$equals" \
    equals-right 790 1560 "$equals" \
    gap 222 600 '#fffafafa'

echo "$log" | grep -e '^I/droiduin: ' -e '^I/Launcher: ' | sed 's/^/  /'
echo "ok: calc ($(echo "$want" | wc -l) app steps, 7 pixel probes)"
