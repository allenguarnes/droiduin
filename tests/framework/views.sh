#!/bin/sh
# End-to-end view system test: builds framework.jar and framework-res.apk (if missing) and
# the views test APK, runs it with `droiduin run` at density 2 with droiduin.dump_views=1,
# and checks the dumped hierarchy bounds (fixed dp sizes: FrameLayout and LinearLayout
# gravity, weights, margins, padding, <include>, <merge>, RelativeLayout rules; the GONE
# ViewSwitcher child is left out), then the app's log: ViewSwitcher switching, Scroller
# (scroll, abort, fling distance against OverScroller's, clamping), insets animation callback
# dispatch (continue on subtree, stop), compound drawable tint
# from code and XML (pixel probes), Icon sources (resource, bitmap, data, file path) loaded
# with their tint (pixel probes), Html.fromHtml spans (tags, entities, CSS colors, compact
# mode, TagHandler), toHtml and escapeHtml, ProgressBar (determinate tints and clamping as
# pixel probes, the themed spinner's animated drawable starting on draw), ScaleGestureDetector
# (a synthetic pinch, a double-tap-drag quick scale), PointerIcon (system, bitmap, XML, resolved
# under a hover point), TextView auto-size (XML attributes, the largest size fitting a fixed
# box, presets) and paint flags, ViewStub (inflating on visibility, listener, inflated id), transient state (counted up the tree; asked on every add, so a placeholder can replace itself),
# hidden members apps reflect on (Choreographer's mHandler and mDisplayEventReceiver making its frame message, View.getViewRootImpl, the accessibility controller), TextAppearanceSpan (styles, paint, parcel),
# TextView marquee limit, cursor drawable and IME action label (stored, in the EditorInfo), line height and letter spacing (measured), OrientationEventListener (no sensors),
# TextView ems bounds and text scale X (measured widths), first/last baseline heights (as padding), justification,
# locales, size unit and text metrics params, IME private options and extras (in the EditorInfo), stored
# callbacks, select handles, highlights and search results, input filters on set text (plain and editable), setTextKeepState and the onTextChanged and
# onSelectionChanged hooks,
# TextView as Android styles and lays it out (TextViewCheck: a framework Button's text appearance,
# maxLines without ellipsizing, a hint taller than the text, the themed cursor drawable), TextView bringPointIntoView
# (sideways and down), SearchView (expand, query change and submit, close), dialog dim (theme
# flag and amount, the scrim over the Activity window as pixel probes; the decor inset gone
# with a transparent window background), a layer-list window background on a non-floating
# window (its color and centered bitmap drawn with no content, as pixel probes), pickers (DatePicker
# in calendar and spinner mode: init, update, min/max clamping, first day of week, the change
# callback; TimePicker in clock and spinner mode: hour, minute, 24-hour mode, the callback;
# NumberPicker value clamping/wrapping and displayed values; CalendarView), a ComposeShader
# of two gradients (SRC_OVER, MODULATE, an Xfermode) as pixel probes, RemoteViews applied
# in-process (actions, nested views, reapply, a pixel probe, a click PendingIntent; collections:
# fixed items, an empty view, a fill-in item click, a RemoteViewsService bound in-process), view
# members (window ids, transition alpha/visibility and the animation matrix as drawing cache
# pixels, a view at alpha 0 still drawn (its onDraw runs) but not shown, a Gallery around its selection with unselected items at the style's alpha (static
# transformations), ViewGroup's drawing-cache flags, ListView headers found before layout, getLayout of a measured TextView not laid out, setText laying out again only when the size can change,
# TextView errors, key events for characters, the circular reveal's outline clip, the
# magnifier never shown, a floating window's title layout and pixel format, drag and drop
# refused with DragEvent and the shadow builder as values, no display cutout or rounded corners
# on a window with app-made ones as values, no status or navigation bar in any source (bar
# dimens by name, root, stable and system window insets, window metrics, visible frame), ContentInfo through a Parcel, an ActionProvider on
# a menu item, temporary detach through a group, overscroll clamping, fading edge flags, the
# visible rect walk, views by content description, ViewConfiguration handwriting sizes,
# WindowManagerGlobal.mViews swapped for a list that hears a dialog come and go (Curtains),
# the decor view's parent a hidden ViewRootImpl (a parent walk as Instagram's, getView),
# ImageView.setFrame from a subclass, a KeyEvent through a Parcel, invalidation passed up
# through onDescendantInvalidated, a view still animating out of its parent moved into an
# overlay: attached again as AOSP does, with no "already attached" warning; padding in RTL
# compatibility mode: explicit left/right beat start/end, which fill missing sides; node bounds
# clipped to the ancestors, a view they hide not visible to the user), the draw path
# (a Button's state list animator: 2 dp resting elevation, 4 dp more while pressed; a
# ScrollView's scroll bar shown after a scroll, and the theme's fade timing; through the
# window's render nodes, a background projecting past its view's and parent's clip onto the
# nearest ancestor background, a view rotated about X and the default camera distance, two
# cards at one elevation drawn after both their shadows), mouse hover exit (moving
# off a view, leaving the window), SeekBar (arrow keys,
# a synthetic drag, listener order), RatingBar (star tints), a synthetic
# tap on a plain view (not handled) and on the Button (click), window focus, Tab and Enter
# through the window root (focus, click), and Back finishing the Activity. Prints the app's
# inflate and measure/layout timings.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/views/build.sh > /dev/null
sh tests/build.sh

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

# Window 420x900 dp at density 2 = 840x1800 px; every size below is dp x 2. The decor holds
# AOSP's screen_simple (a LinearLayout with the content; its action mode stub is gone).
got=$(echo "$log" | grep '^D/ViewRoot: .*\]$' || true)
want='D/ViewRoot: droiduin.view.DecorView [0,0][840,1800]
D/ViewRoot:   android.widget.LinearLayout [0,0][840,1800]
D/ViewRoot:     android.widget.FrameLayout android:id/content [0,0][840,1800]
D/ViewRoot:       android.widget.LinearLayout app:id/root [0,0][840,1800]
D/ViewRoot:         android.widget.LinearLayout app:id/row [20,20][820,120]
D/ViewRoot:           android.view.View app:id/w1 [20,20][250,120]
D/ViewRoot:           android.view.View app:id/w2 [270,20][730,120]
D/ViewRoot:           android.view.View app:id/fixed [740,80][820,120]
D/ViewRoot:         android.widget.FrameLayout app:id/frame [20,136][820,336]
D/ViewRoot:           android.view.View app:id/tl [28,148][88,208]
D/ViewRoot:           android.view.View app:id/center [404,222][444,262]
D/ViewRoot:           android.view.View app:id/br [796,312][816,332]
D/ViewRoot:         android.widget.FrameLayout app:id/inc [20,336][820,416]
D/ViewRoot:           android.view.View app:id/inc_child [720,351][820,401]
D/ViewRoot:         android.widget.LinearLayout app:id/merge_row [20,416][820,446]
D/ViewRoot:           android.view.View app:id/m1 [20,416][60,446]
D/ViewRoot:           android.view.View app:id/m2 [60,416][120,436]
D/ViewRoot:         android.widget.LinearLayout app:id/col [354,446][486,506]
D/ViewRoot:           android.view.View app:id/c1 [360,452][480,472]
D/ViewRoot:           android.view.View app:id/c2 [420,480][480,500]
D/ViewRoot:         android.widget.Button app:id/button [300,526][540,622]
D/ViewRoot:         android.widget.RelativeLayout app:id/relative [20,622][820,1740]
D/ViewRoot:           android.view.View app:id/r_tl [30,632][110,672]
D/ViewRoot:           android.view.View app:id/r_next [128,632][188,672]
D/ViewRoot:           android.view.View app:id/r_below [720,682][820,702]
D/ViewRoot:           android.view.View app:id/r_span [30,702][820,722]
D/ViewRoot:           android.view.View app:id/r_center [400,1161][440,1201]
D/ViewRoot:           android.widget.ViewSwitcher app:id/switcher [320,1680][520,1740]
D/ViewRoot:             android.view.View app:id/s0 [320,1680][520,1740]
D/ViewRoot:         android.view.View app:id/bottom [20,1740][820,1780]'
check "view dump" "$want" "$got"

# The RemoteViews click's broadcast arrives at no fixed point in the sequence.
check "remote click" 'D/Views: remote click bounds=true' \
    "$(echo "$log" | grep '^D/Views: remote click ' || true)"
# So do the collection's fill-in broadcast and the service's items.
check "remote async" 'D/Views: remote async fillIn n=two bounds=true
D/Views: remote async service count=3 first=s0 id=12' \
    "$(echo "$log" | grep '^D/Views: remote async ' | sort || true)"
got=$(echo "$log" | grep '^D/Views: ' | grep -v -e '^D/Views: setContentView ' \
    -e '^D/Views: remote click ' -e '^D/Views: remote async ' || true)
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
D/Views: insets animation pP cP sP pS cS sS pG cG sG pE cE sE  upper=300 inset=200 fraction=0.5 mode=0
D/Views: tint code=ff0000ff mode=SRC_IN; xml=ff00ff00 mode=SRC_IN padding=8
D/Views: probe tint code = ff0000ff xml = ff00ff00
D/Views: icon types=2,1,3,4 res=com.example.views:true getResId=IllegalState probes res=ffff0000 bitmap=ff00ff00 data=ff0000ff file=ff000080 adaptive=true other=null
D/Views: html bold it u s 2i m StyleSpan1[0,4] StyleSpan2[5,7] UnderlineSpan[8,9] StrikethroughSpan[10,11] SuperscriptSpan[12,13] SubscriptSpan[13,14] TypefaceSpanmonospace[15,16]
D/Views: html One & two||three <4> ©© x|| RelativeSizeSpan1.25[6,9]
D/Views: html red l g TypefaceSpanserif[0,3] ForegroundColorSpanffff0000[0,3] URLSpanhttps://x.org[4,5] BackgroundColorSpanff0000ff[6,7] ForegroundColorSpanff00ff00[6,7]
D/Views: html Head||a||b||q||tail|end RelativeSizeSpan1.5[0,4] StyleSpan1[0,4] BulletSpan[6,8] BulletSpan[9,11] QuoteSpan[12,14]
D/Views: html c||s ￼ x StandardALIGN_CENTER[0,2] RelativeSizeSpan0.8[3,4] ImageSpanpic[5,6]
D/Views: html unclosed bold both after &bogus; 1 < 2 StyleSpan2[14,18] StyleSpan1[9,18]
D/Views: html compact a|b|c| BulletSpan[4,6]
D/Views: html tags +html@0 +body@0 +custom@1 -custom@2 -body@3 -html@3 -> xyz UnderlineSpan[1,2]
D/Views: html toHtml <p dir="ltr"><span style="color:#112233;">plain</span> <b>bold</b> &lt;&amp;&gt; <a href="https://x.org">link</a></p> escape=a&lt;b&gt;&amp;"c" &#233;&nbsp; d
D/Views: progress horizontal indeterminate=false max=200 progress=100 secondary=150 probes ffff0000 ff8ccebd ffbdbdff
D/Views: progress clamped min=50 progress=200 secondary=50 probe ffff0000
D/Views: progress spinner indeterminate=true drawable=AnimationScaleListDrawable current=AnimatedVectorDrawable running=true afterDetach=false
D/Views: seekbar keys=1 drag=8 events=2c 3u 2u 1u start 5u 8u stop thumb=true offset=18
D/Views: ratingbar probes star1=ffff0000 star5=ff0000ff
D/Views: ratingbar stars=5 rating=3.5 progress=7/10 indicator=false
D/Views: scale pinch begin@400,500 end scale=1.82 quick=true begin@200,300 end up=true
D/Views: pointer shared=true equal=true/false hash=true outside=IllegalArgument loaded=PointerIcon{type=-1, hotspotX=2.0, hotspotY=3.0} button=true w1=PointerIcon{type=1007, hotspotX=0.0, hotspotY=0.0} get=true
D/Views: autosize xml=1,20,80,4,16 box size=32 fits=true next=false ignored=true short=true presets=[10, 20, 30] step=-1 picked=30 none=0,-1,7 bad=IllegalArgument flags aa=true strike=true paint=true
D/Views: stub visibility=8 ids=true,true inflater=true shown=true,true,Stubbed,40x60 parent=null children=2 hidden=8 nolayout=IllegalArgument code=1,true detached=IllegalState
D/Views: transient set=true,true nested=true removed=false,false readded=true cleared=false placeholder=true,1,2,null
D/Views: hidden choreographer=true,true,true vsyncMessage=true viewRoot=true,true,null a11y=true,true
D/Views: appearance family=monospace style=1 size=20 color=ff112233 locales=[fr-FR] paint size=20.0 color=ff112233 link=ff00ff00 fakeBold=false spacing=0.1 features=smcp shadow=2.0,1.0,3.0,ff0000ff large size=44 color=true plain=serif,2,30 parcel=20,monospace,ff112233,[fr-FR],0.1 type=17
D/Views: textMembers lineHeight=40,40,60 letterSpacing=0.5,+20 break=0 hyphenation=1
D/Views: textMembers imeAction=Add,42 editorInfo=Add,42,2
D/Views: textMembers marquee=3,-1 cursor=true,true,null orientation=false hintOffset=0
D/Views: textMembers scrollFeedback=true
D/Views: textMembers exclusion=[Rect(1, 2 - 3, 4)] keepClear=true,[] webviewLoader=glue
D/Views: textLayout ems max=true min=true both=true modes=4,4,-1,-1 pixels=4,-1,30 minWins=true
D/Views: textLayout scaleX=2.0 width x2.0
D/Views: textLayout baselines first=50,53 last=30,31 negative=IllegalArgument
D/Views: textLayout justify=1,0 elegant=true locale=ja-JP,2,ja-JP unit=0,2
D/Views: textLayout params size=20.0 scaleX=1.5 break=0 hyphenation=2 lineBreak=0 copy=true applied=20.0,1.5,0,2 equal=true
D/Views: textState hooks=sel:0-0 text: sel:0-0 text:hello sel:2-4 text:hello! sel:0-0 text:hey sel:2-3 kept=2-3 ime=com.example.views.noMic,com.example.views.noMic extras=true,7 suggestions=true,false imeTarget=false filtered=abc,0
D/Views: textState callbacks=true,true,true handles=true,true classifier=true highlights=2,[5, 8, 9, 13] search=-1,[5, 8, 15, 18],1,ff112233,ffff9632 badIndex=IllegalArgument touchFocus=false
D/Views: scroll single end=true,true start=true,0 again=false scrollable=true multi y=true scrollable=false,true padding=0,0
D/Views: searchView iconified=true expanded=true hint=Find textHint=true query=typed events=open change:abc change:abcd submit:abcd change:typed submit:typed change: close after=true searchButton=true
D/Views: dim before=ffeeedf4 flag=true amount=0.6 dimmed=ff5f5f62 quarter=ffb2b1b7 after=ffeeedf4 cleared=ffeeedf4 inset=32,32/0,0
D/Views: windowBackground LayerDrawable corner=ff2050a0 center=ffff0000
D/Views: datePicker calendar init=2024-2-29 updated=2025-3-3 min=2025-3-10 max=2025-4-20 firstDay=2 events=2025-3-3,2025-3-10,2025-5-5,2025-4-20 drawn=true
D/Views: datePicker spinner init=2024-2-29 updated=2025-3-3 min=2025-3-10 max=2025-4-20 firstDay=2 events=2025-3-3,2025-5-5 drawn=true
D/Views: timePicker clock time=9:5 24h=false after=23:45 24h=true events=21:5,21:45,23:45 drawn=true
D/Views: timePicker spinner time=9:5 24h=false after=23:45 24h=true events=21:5,21:45,23:45 drawn=true
D/Views: numberPicker value=5 clamped=6,12 wrap=true,false shortWrap=false displayed=Mar events= drawn=true
D/Views: calendarView date=2024-7-14 firstDay=1 drawn=true
D/Views: composeShader topLeft=fffb0202 topRight=ff0202fb middle=ff3e8140 bottom=ff02fd00 multiply=ff0000ff dst=fffd0002
D/Views: remote parent=null title=Hello,ff00ff00,2,false,0.5 hidden=Tap,8 image=true,60 res=true icon=true progress=10,4 padding=1234 box=1,nested probe=ffff0000 reapplied=Again clone=true bad=ActionException click=true
D/Views: remote collection count=2 ids=1,2 stable=true types=1 first=one empty=true itemClick=true types=IllegalArgument
D/Views: windowId same=true detached=null
D/Views: transitions cache=ffff0000 alpha0=0,true alpha=1.0 matrix=0,ffff0000 visibility=4,false reused=true disabled=null
D/Views: gallery children=3 selected=1 pixels=ffff0000,d8ff0000,d8ff0000 caches=true,false,false,3
D/Views: listHeaders byId=true,true byTag=true
D/Views: measuredLayout before=null laidOut=false text=two words lines=3
D/Views: textRelayout sameHeight=false,0:02 taller=true fixedHeight=false,2 wrapWidth=true
D/Views: error set=Bad,true,Bad cleared=null,null,null
D/Views: keyEvents aB=29d 29u 59ds 30ds 30us 59u none=null
D/Views: reveal clip=true,false start=Rect(0, 0 - 0, 0) provider=true
D/Views: magnifier position=null size=80x40 zoom=1.25 source=64
D/Views: dialogTitle title=Titled format=-3
D/Views: drag started=false shadow=230x100@115,50 view=true event=3,12.5,7.0,true,text,label,null permissions=null
D/Views: cutout window=null,null top=80 rects=[Rect(400, 0 - 680, 80)] left=true waterfall=Insets{left=0, top=0, right=0, bottom=0} path=null old=60,300 built=false,true corner=1,40,Point(1040, 40)
D/Views: systemBars dimens=0,0,0,0,0,0,0 showNav=false root=Insets{left=0, top=0, right=0, bottom=0},Insets{left=0, top=0, right=0, bottom=0},true stable=true system=true metrics=true cutout=null,null frame=true
D/Views: contentInfo 1,1,https://x.org/a,3 parcel=pasted,1,https://x.org/a,3 copy=0,true badSource=IllegalArgument
D/Views: actionProvider view=true subMenu=false default=false changes=false itemVisible=false itemView=true
D/Views: detachAndScroll detach=start:true finish:false now=false overScroll=true,0,120,01 fading=true,false found=1 visibleRect=true,true,Point(20, 20) overlapping=false,true handwriting=true,true cache=true
D/Views: imageFrame changed=true,false size=40x30 drawable=Rect(0, 0 - 40, 30)
D/Views: keyParcel 5,9,0,96,2,1,3,40,8,1025 gamepad=true,false media=true,false
D/Views: windowSurface dirty=true covered=true sensitive=false,true,1 thumb=true root=true
D/Views: descendantInvalidated heard=true,true innerDirty=true
D/Views: rootViews windows=true heard= +DecorView -DecorView
D/Views: windowRoot decorParent=true getView=true depth=6
D/Views: overlayMove attached=2 detached=0 now=true moved=true
D/Views: rtlPadding left=8,10 start=12,2
D/Views: clippedNodes half=80-100,true out=false unclipped=true
D/Views: nodeText CANCEL own=Cancel
D/Views: transformedLocation window=true screen=true surface=true global=true local=true detached=0,0 at=165,38/165,38
D/Views: scrollCapture none=- page=child@0,40:[0,0][200,260] excluded=- descendants=- gone=- cleared=-
D/Views: textAppearance button weight=500 bold=false caps=true shown=OK boldCaps weight=700 bold=true caps=true direct weight=400 bold=false caps=false
D/Views: textMaxLines lines=4,4 height=true,true maxLines=2 maxHeight=-1
D/Views: textHint taller=true height=true lines=1
D/Views: textHint cleared=true text=ab
D/Views: stateListAnimator animator=true restingZ=4.0 pressedZ=12.0 releasedZ=4.0
D/Views: scrollBars vertical=true width=8 before=ffffffff after=true beside=ffffffff fade=400+250
D/Views: projected inside=ff00ff00 pastClip=ff00ff00 outside=ffffffff
D/Views: rotationX camera=2560.0 top=ffffffff middle=ffff0000
D/Views: shadows cardA=ff0000ff under=true
D/Views: nestedScroll horizontal=false vertical=true axes=0 pre=true,5 parent=false heard=start start stop
D/Views: hover enter=true moved=false back=true leave=false
D/Views: tap w1 at 135,70 handled=false,false pressed=false
D/Views: tap button at 420,574 handled=true,true pressed=true
D/Views: onWindowFocusChanged true
D/Views: clicked button
D/Views: after tab: focused=button inTouchMode=false
D/Views: clicked button
D/Views: textCursor width=true line=true,true at=true accent=true
D/Views: onBackPressed
D/Views: onDestroy'
check "app log" "$want" "$got"
if echo "$log" | grep -q '^W/View: Attaching .*, already attached'; then
    echo "FAIL: a view was attached twice:" >&2
    echo "$log" | grep -A6 '^W/View: Attaching ' >&2
    exit 1
fi

echo "$log" | grep -e '^D/Views: setContentView ' -e '^D/ViewRoot: first measure' \
    -e '^I/Views: ' | sed 's/^/  /'
echo "ok: views ($(echo "$want" | wc -l) app steps)"
