#!/bin/sh
# End-to-end view system test: builds framework.jar and framework-res.apk (if missing) and
# the views test APK, runs it with `droiduin run` at density 2 with droiduin.dump_views=1,
# and checks the dumped hierarchy bounds (fixed dp sizes: FrameLayout and LinearLayout
# gravity, weights, margins, padding, <include>, <merge>, RelativeLayout rules; the GONE
# ViewSwitcher child is left out), then the app's log: ViewSwitcher switching, Scroller
# (scroll, abort, fling distance against OverScroller's, clamping), compound drawable tint
# from code and XML (pixel probes), Icon sources (resource, bitmap, data, file path) loaded
# with their tint (pixel probes), a synthetic
# tap on a plain view (not handled) and on the Button (click), window focus, Tab and Enter
# through the window root (focus, click), and Back finishing the Activity. Prints the app's
# inflate and measure/layout timings.
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/views/build.sh > /dev/null
cargo build -q

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/views
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.dump_views=1 -J-Ddroiduin.density=2 \
    tests/apks/views/build/views.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

# check <name> <want> <got>
check() {
    if [ "$3" != "$2" ]; then
        echo "FAIL: $1 differs" >&2
        printf '%s\n' "$2" > "$root/want.txt"
        printf '%s\n' "$3" > "$root/got.txt"
        diff -u "$root/want.txt" "$root/got.txt" >&2 || true
        echo "full log:" >&2
        echo "$log" >&2
        exit 1
    fi
}

# Window 420x900 dp at density 2 = 840x1800 px; every size below is dp x 2.
got=$(echo "$log" | grep '^D/ViewRoot: .*\]$' || true)
want='D/ViewRoot: droiduin.view.DecorView [0,0][840,1800]
D/ViewRoot:   android.widget.FrameLayout android:id/content [0,0][840,1800]
D/ViewRoot:     android.widget.LinearLayout app:id/root [0,0][840,1800]
D/ViewRoot:       android.widget.LinearLayout app:id/row [20,20][820,120]
D/ViewRoot:         android.view.View app:id/w1 [20,20][250,120]
D/ViewRoot:         android.view.View app:id/w2 [270,20][730,120]
D/ViewRoot:         android.view.View app:id/fixed [740,80][820,120]
D/ViewRoot:       android.widget.FrameLayout app:id/frame [20,136][820,336]
D/ViewRoot:         android.view.View app:id/tl [28,148][88,208]
D/ViewRoot:         android.view.View app:id/center [404,222][444,262]
D/ViewRoot:         android.view.View app:id/br [796,312][816,332]
D/ViewRoot:       android.widget.FrameLayout app:id/inc [20,336][820,416]
D/ViewRoot:         android.view.View app:id/inc_child [720,351][820,401]
D/ViewRoot:       android.widget.LinearLayout app:id/merge_row [20,416][820,446]
D/ViewRoot:         android.view.View app:id/m1 [20,416][60,446]
D/ViewRoot:         android.view.View app:id/m2 [60,416][120,436]
D/ViewRoot:       android.widget.LinearLayout app:id/col [354,446][486,506]
D/ViewRoot:         android.view.View app:id/c1 [360,452][480,472]
D/ViewRoot:         android.view.View app:id/c2 [420,480][480,500]
D/ViewRoot:       android.widget.Button app:id/button [300,526][540,622]
D/ViewRoot:       android.widget.RelativeLayout app:id/relative [20,622][820,1740]
D/ViewRoot:         android.view.View app:id/r_tl [30,632][110,672]
D/ViewRoot:         android.view.View app:id/r_next [128,632][188,672]
D/ViewRoot:         android.view.View app:id/r_below [720,682][820,702]
D/ViewRoot:         android.view.View app:id/r_span [30,702][820,722]
D/ViewRoot:         android.view.View app:id/r_center [400,1161][440,1201]
D/ViewRoot:         android.widget.ViewSwitcher app:id/switcher [320,1680][520,1740]
D/ViewRoot:           android.view.View app:id/s0 [320,1680][520,1740]
D/ViewRoot:       android.view.View app:id/bottom [20,1740][820,1780]'
check "view dump" "$want" "$got"

got=$(echo "$log" | grep '^D/Views: ' | grep -v '^D/Views: setContentView ' || true)
want='D/Views: button clickable=true text=Tap
D/Views: switcher displayed=0 visibility=0,8
D/Views: switcher displayed=1 visibility=8,0
D/Views: switcher displayed=0 visibility=0,8
D/Views: factory children=2 next=1
D/Views: scroller start finished=false final=110,0 duration=400
D/Views: scroller abort finished=true curr=200,0 more=false
D/Views: scroller 0 ms more=true curr=30 finished=true
D/Views: scroller fling final=1295 overscroller=1294 duration=924 velocity>0=true
D/Views: scroller fling clamped final=0
D/Views: tint code=ff0000ff mode=SRC_IN; xml=ff00ff00 mode=SRC_IN padding=8
D/Views: probe tint code = ff0000ff xml = ff00ff00
D/Views: icon types=2,1,3,4 res=com.example.views:true getResId=IllegalState probes res=ffff0000 bitmap=ff00ff00 data=ff0000ff file=ff000080 adaptive=true other=null
D/Views: tap w1 at 135,70 handled=false,false pressed=false
D/Views: tap button at 420,574 handled=true,true pressed=true
D/Views: onWindowFocusChanged true
D/Views: clicked button
D/Views: after tab: focused=button inTouchMode=false
D/Views: clicked button
D/Views: onBackPressed
D/Views: onDestroy'
check "app log" "$want" "$got"

echo "$log" | grep -e '^D/Views: setContentView ' -e '^D/ViewRoot: first measure' \
    -e '^I/Views: ' | sed 's/^/  /'
echo "ok: views ($(echo "$want" | wc -l) app steps)"
