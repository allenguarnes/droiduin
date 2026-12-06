#!/bin/sh
# End-to-end animation test: builds framework.jar and framework-res.apk (if missing) and the
# animation test APK, runs it headless with `droiduin run` at density 2, and checks the app's
# log. The app drives frames by hand (Frames.doFrame at fixed times, behind a frame driver that
# only counts requests), so values are deterministic: interpolators and framework
# @android:interpolator resources at known fractions; ValueAnimator timing (pause/resume, seek,
# repeat/reverse, start delay, reverse()); ObjectAnimator by name, Property, argb, holders and
# path motion; AnimatorSet ordering; inflated keyframes and path motion; PathMeasure; animated
# vectors (rotation, trim, path morph, color) rendered at 0/50/100% and with animator
# duration scale 0 (one frame lands on the end); every animatable vector attribute at 50%
# (read back through the nodes' Property objects), no invalidation during a start delay, and
# a clip path morph, fill alpha and stroke width in pixels; Android 12+'s patterned ripple
# on a hardware canvas mid-enter (a soft-edged wave), mid-exit, after its exit and focused,
# and the Material Button background's pressed (kept inside its shape by the content mask); the framework checkbox <animated-selector> from unchecked to checked;
# framework CheckBox, RadioButton and Switch widgets clicked: mid-animation pixels differ from
# the start and the end, and the end equals a twin checked before attaching and a CheckBox
# checked in XML, both already at their end on the first frame (attaching jumps drawables);
# LayoutTransition on an attached LinearLayout, each change made in a frame callback and laid
# out in that frame (appearing, disappearing with the removed child
# drawn until it is detached, hiding, changing; values and pixels at 50%) and
# animateLayoutChanges from XML;
# a frame-animation transition; AnimationDrawable, TransitionDrawable, View.animate() (every
# property, and a rotationY flip chained through an end action); view
# animations drawn through a parent (translate with fillAfter, alpha on a hidden view with a
# listener, duration scale 0, an inflated <set>) and their per-frame allocation; the
# frame requests of the idle app; and no allocation in steady animation frames. Pixels are
# probed in PNGs replayed in the app (Debug.renderPng). Then a live phase checks that View.onDraw
# gets a hardware-accelerated canvas, clicks a framework CheckBox in a headless cage through
# tools/wl-inject and compares screenshots (see below).
# Prints the app's timings.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/animation/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/animation
# The renders go to a folder of their own: the sandbox shows the app no folder that holds its
# prefix.
rm -rf "$root" && mkdir -p "$root/out"
apk=tests/apks/animation/build/animation.apk
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 \
    -J-Danimation.out="$PWD/$root/out" "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^[DE]/Animation: ' || true)
want='D/Animation: interpolator LinearInterpolator 0.250 0.500 0.750
D/Animation: interpolator AccelerateInterpolator 0.063 0.250 0.563
D/Animation: interpolator AccelerateInterpolator 0.004 0.063 0.316
D/Animation: interpolator DecelerateInterpolator 0.438 0.750 0.938
D/Animation: interpolator AccelerateDecelerateInterpolator 0.146 0.500 0.854
D/Animation: interpolator OvershootInterpolator 0.859 1.125 1.078
D/Animation: interpolator AnticipateInterpolator -0.078 -0.125 0.141
D/Animation: interpolator AnticipateOvershootInterpolator -0.125 0.500 1.125
D/Animation: interpolator BounceInterpolator 0.630 0.702 0.901
D/Animation: interpolator CycleInterpolator 1.000 0.000 -1.000
D/Animation: interpolator PathInterpolator 0.237 0.774 0.959
D/Animation: interpolator PathInterpolator 0.438 0.750 0.938
D/Animation: interpolator PathInterpolator 0.237 0.774 0.959
D/Animation: interpolator PathInterpolator 0.576 0.838 0.963
D/Animation: interpolator AccelerateInterpolator 0.063 0.250 0.563
D/Animation: interpolator OvershootInterpolator 0.859 1.125 1.078
D/Animation: interpolator cached=true
D/Animation: duration scale 1.0 enabled=true
D/Animation: value started=true running=true value=0.0 events=[start]
D/Animation: value linear 25% = 25.0 fraction=0.250
D/Animation: value paused = 25.0 paused=true
D/Animation: value resumed = 60.000004
D/Animation: value seek 80% = 80.0
D/Animation: value end = 100.0 running=false events=[start, end]
D/Animation: repeat reverse 2 7 7 2 2 7 10 repeats=2 running=false
D/Animation: delay before=0.000 running=false after 50%=0.500
D/Animation: reverse at 60% then 80 ms = 0.200
D/Animation: playtime 75% = 0.750 running=false
D/Animation: object by name 50% = 15.000 argb=ffbababa
D/Animation: object auto-cancel name running=false start value=15.000
D/Animation: object property 50% = 57.500
D/Animation: object property end = 100.000 argb=ffffffff
D/Animation: object holders 75% = 7.500,15.000
D/Animation: object path 75% = 100.000,50.000
D/Animation: time animator total=50 delta=34
D/Animation: set duration=400 children=4
D/Animation: set play/with/after [a+0, a-100, b+100, c+100, c-200, b-300, d+300, d-400]
D/Animation: set sequentially [x+0, x-100, y+100, y-200, z+200, z-300]
D/Animation: set together [p+50, p-150, late+150, late-250]
D/Animation: set nested [o+0, o-100, i1+100, i1-200, i2+200, i2-300]
D/Animation: set end() value=5.000 [e+0, e-0] started=false
D/Animation: inflated AnimatorSet duration=2000
D/Animation: inflated keyframes 50.000 100.000 75.000
D/Animation: inflated path 50.000,0.000 100.000,0.000 100.000,50.000
D/Animation: inflated running=false
D/Animation: path measure length=110.000 pos=15.000,20.000 tan=0.600,0.800 segment=true closed=false next=false approx points=3
D/Animation: avd running=true events=[start]
D/Animation: avd invalidations while running=true after end=0 running=false events=[start, end]
D/Animation: avd reset/stop running=false events=[start, end, start, end, start, end]
D/Animation: avd scale 0 running after one frame=false
D/Animation: probe avd 0% top = ffff0000
D/Animation: probe avd 0% diagonal = ffffffff
D/Animation: probe avd 50% top = ffffffff
D/Animation: probe avd 50% diagonal = ffff0000
D/Animation: probe avd 50% other diagonal = ffffffff
D/Animation: probe avd end top = ffffffff
D/Animation: probe avd end side = ffff0000
D/Animation: probe avd reset top = ffff0000
D/Animation: probe avd stop side = ffff0000
D/Animation: probe avd scale 0 top = ffffffff
D/Animation: probe avd scale 0 side = ffff0000
D/Animation: probe morph 0% corner = ff0000ff
D/Animation: probe morph 50% center = ff00baba
D/Animation: probe morph 50% corner = ffffffff
D/Animation: probe morph 50% top = ff00baba
D/Animation: probe morph end tip = ff00ff00
D/Animation: probe morph end corner = ffffffff
D/Animation: probe trim 0% left = ffffffff
D/Animation: probe trim 50% left = ff000000
D/Animation: probe trim 50% right = ffffffff
D/Animation: probe trim end right = ff000000
D/Animation: vector props g 50%: rotation=45.000 pivotX=5.000 pivotY=3.000 scaleX=2.000 scaleY=0.500 translateX=2.000 translateY=0.000
D/Animation: vector props p 50%: strokeWidth=2.000 strokeColor=ffbababa strokeAlpha=0.500 fillColor=ffba00ba fillAlpha=0.500 trimPathStart=0.100 trimPathEnd=0.800 trimPathOffset=0.250
D/Animation: vector props root 50%: alpha=0.500
D/Animation: vector props invalidations delay=0 running=true after end=0 running=false rotation=90.000
D/Animation: probe clip 0% at 12.5 = ffffffff
D/Animation: probe clip 50% at 12.5 = ff8080ff
D/Animation: probe clip 50% at 17.5 = ffffffff
D/Animation: probe fill alpha 0% blue=ff0000ff 50% half blue=true
D/Animation: probe stroke 0% at 16 = ffffffff
D/Animation: probe stroke 50% at 16 = ff000000
D/Animation: probe stroke 50% at 17 = ffffffff
D/Animation: ripple canvas accelerated=true
D/Animation: ripple invalidations pressed=true after exit=0
D/Animation: ripple mid core blue=true opaque=true
D/Animation: ripple mid soft edge=true corner fainter=true
D/Animation: ripple mid gradient shades>20=true
D/Animation: ripple exit fading blue=true red~149=true
D/Animation: probe ripple exited center = ffffffff
D/Animation: ripple focus center blue=true red=204 (20%: ~204)
D/Animation: button ripple RippleDrawable normal=ffd6d7d7 pressed red~171=true
D/Animation: probe button ripple inset normal = ffffffff
D/Animation: probe button ripple inset pressed = ffffffff
D/Animation: checkbox AnimatedStateListDrawable 64x64
D/Animation: checkbox unchecked shows VectorDrawable; checked changed=true shows AnimatedVectorDrawable running=true
D/Animation: checkbox after transition running=false
D/Animation: checkbox settled shows VectorDrawable
D/Animation: checkbox unchecking shows AnimatedVectorDrawable running=true
D/Animation: selector transition AnimationDrawable mid frame=ff00ff00 settled=VectorDrawable
D/Animation: probe checkbox unchecked inside transparent=true edge drawn=true
D/Animation: probe checkbox end filled=true matches settled=true
D/Animation: widget checkbox checked=true mid differs start=true end=true; end exact=true twin first frame at end=true
D/Animation: widget radio checked=true mid differs start=true end=true; end exact=true twin first frame at end=true
D/Animation: widget switch checked=true mid differs start=true end=true; end exact=true twin first frame at end=true
D/Animation: widget xml checkbox checked=true first frame at end=true
D/Animation: layout add 50% b alpha=0.500 a top=20 running=true
D/Animation: probe layout add b half blue=true a moved=ffff0000 below=ffffffff
D/Animation: layout add end b alpha=1.000 a top=40 running=false events=[b+2, a+0, b-2, a-0]
D/Animation: layout remove 50% children=1 b parent kept=true attached=true alpha=0.500 a top=20
D/Animation: probe layout remove b half blue=true a at 50=ffff0000
D/Animation: layout remove end b parent=null attached=false a top=0 top pixel=ffff0000 events=[b+3, a+1, b-3, a-1]
D/Animation: layout hide 50% a alpha=0.500 b top=20
D/Animation: layout hide end a child=true attached=true visibility=8 b top=0 events=[a+3, b+1, a-3, b-1]
D/Animation: layout change 50% b bottom=60
D/Animation: layout change end b bottom=80 events=[b+4, b-4]
D/Animation: layout xml animateLayoutChanges transition=true
D/Animation: frames 3 oneshot=true running=true: ffff0000 ff00ff00 ff0000ff running=true
D/Animation: transition crossfade=true first=ffff0000 second=ff0000ff reset=ffff0000
D/Animation: view animate mid=0.750,20.000 end=0.500,40.000
D/Animation: view animate by end=0.000
D/Animation: view animate transform mid=15.000,10.000,1.500,0.750,4.000 end=30.000,20.000,2.000,0.500,8.000
D/Animation: view animate flip half=45.000 edge=90.000 back half=-45.000 end=0.000
D/Animation: view anim set=true started=false
D/Animation: view anim translate mid: at 25 ffff0000 at 5 ffffffff; end: at 45 ffff0000 at 25 ffffffff
D/Animation: view anim fillAfter kept=true ended=true events=[start, end] view=start end
D/Animation: view anim alpha mid near half red=true end=ffffffff cleared=true events=[start, end] view=start end
D/Animation: view anim scale 0 ended=true events=[start, end] at 45 ffff0000
D/Animation: view anim xml 4 children duration=300 fillAfter=true mid=1.500,32.500,-10.000 alpha=0.750 end=0.000,-1.000,0.000 ended=true
D/Animation: view anim steady draw allocation under 32 bytes=true
D/Animation: steady frame allocation under 16 bytes=true
D/Animation: idle frame requests=0 animators=0'
if [ "$got" != "$want" ]; then
    echo "FAIL: app log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi

# ---- live: the framework CheckBox clicked under cage ----
# Density 1, animations 10 times slower (the app sets the scale): the CheckBox (32x32) is at
# (200,200), its twin checked from the start at (400,200); the pointer leaves after the
# click. Mid-animation pixels differ from
# the start and the end, the end equals the twin, and the transition drew many frames.
live=$root/live
mkdir -p "$live"
cat > "$live/steps" <<STEPS
wait-log "^I/Window: First frame on screen" 30000
wait-log "^D/Animation: live box 200 200 32 32 twin 400 200\$" 10000
move 10 10
wait 300
screenshot $live/start.png
click 216 216
wait-log "^D/Animation: live checked=true\$"
move 10 10
wait 1200
screenshot $live/mid.png
wait-log "^D/Animation: live animated frames=" 20000
# The press ripple (Android 12+'s: a 450 ms enter, then a 375 ms exit) and hover highlight
# behind the box fade out, also 10 times slower: gone 8.25 s after the click.
wait 8000
screenshot $live/end.png
key Escape
wait-exit 30000
STEPS
target/debug/wl-inject --log "$live/app.log" --script "$live/steps" -- \
    env DROIDUIN_ROOT="$live/prefix" target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.density=1 -J-Danimation.live=1 "$apk" || {
    echo "FAIL: live checkbox: wl-inject failed; app log:" >&2
    grep -v '\[INFO\]' "$live/app.log" >&2 || true
    exit 1
}
# `Region <a.png> <ax> <ay> <b.png> <bx> <by> <w> <h>`: prints "same" or "differs".
cat > "$live/Region.java" <<'JAVA'
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

public class Region {
    public static void main(String[] a) throws Exception {
        BufferedImage p = ImageIO.read(new File(a[0]));
        BufferedImage q = ImageIO.read(new File(a[3]));
        int px = Integer.parseInt(a[1]), py = Integer.parseInt(a[2]);
        int qx = Integer.parseInt(a[4]), qy = Integer.parseInt(a[5]);
        int w = Integer.parseInt(a[6]), h = Integer.parseInt(a[7]);
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if (p.getRGB(px + x, py + y) != q.getRGB(qx + x, qy + y)) {
                    System.out.println("differs");
                    return;
                }
            }
        }
        System.out.println("same");
    }
}
JAVA
# region <a> <ax> <b> <bx>: the 32x32 squares at y 200 of screenshots a and b.
region() {
    java "$live/Region.java" "$live/$1.png" "$2" 200 "$live/$3.png" "$4" 200 32 32
}
if ! grep -q '^D/Animation: live onDraw accelerated=true$' "$live/app.log"; then
    echo "FAIL: live: View.onDraw's canvas is not hardware accelerated" >&2
    exit 1
fi
frames=$(sed -n 's/^D\/Animation: live animated frames=//p' "$live/app.log")
got="mid vs start $(region mid 200 start 200), mid vs end $(region mid 200 end 200)"
got="$got, end vs twin $(region end 200 end 400)"
got="$got, frames over 10 $([ "${frames:-0}" -gt 10 ] && echo yes || echo no)"
want_live="mid vs start differs, mid vs end differs, end vs twin same, frames over 10 yes"
if [ "$got" != "$want_live" ]; then
    echo "FAIL: live checkbox: $got (want $want_live; ${frames:-no} frames)" >&2
    echo "screenshots in $live" >&2
    exit 1
fi

echo "$log" | grep '^I/Animation: ' | sed 's/^/  /'
echo "  live checkbox: $frames frames drawn during the transition (10x slower)"
echo "ok: animation ($(echo "$want" | wc -l) checks + live checkbox, renders in $root)"
