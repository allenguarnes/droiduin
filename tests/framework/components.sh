#!/bin/sh
# End-to-end app components test: builds the components test APK, runs it headless with
# `droiduin run` in a fresh prefix, and checks its log lines: content providers created in
# initOrder between Application.attachBaseContext and onCreate, ContentResolver calls to the
# app's providers (query/insert/getType/call, observers, an AsyncQueryHandler query, unknown
# authorities), file://,
# android.resource:// and provider file streams (also from a provider with openAssetFile alone,
# written and read back), asset descriptors (typed provider opens, raw
# resources) and a batch of provider operations, the app's own PackageInfo and component
# lookups (meta-data, <property>s), the activity service, started/bound/intent services, a manifest receiver, sticky
# broadcasts (battery, the app's own, the connectivity state) and runtime-only ones, an
# alarm's PendingIntent, a JobService run (its notification posted, then removed as the job
# ends), the connectivity service, every system service by
# name and class, a CountDownTimer, an AppWidgetProvider's APPWIDGET_* broadcasts,
# the inert launcher-apps service and media routers (an app's own user route added, selected,
# its volume asked, removed), and a MediaBrowser on the app's own MediaBrowserService (root
# hints, a paged detached subscription, a missing item). A <queries> <provider> is not
# installed. The app's and a service's layout inflaters are bound to the component itself.
# The activity service reports the app's memory limit (512 MB unless the user raised it, as
# a second run checks).
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/components/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/components
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/components/build/components.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Components: ' || true)
want='D/Components: app attachBaseContext
D/Components: provider attach Early order=10 appContext=true
D/Components: provider onCreate Early context=true
D/Components: provider attach Data order=5 appContext=true
D/Components: provider onCreate Data context=true
D/Components: provider attach Files order=0 appContext=true
D/Components: provider onCreate Files context=true
D/Components: app onCreate inflater=true derivedApp=true ownApp=true
D/Components: provider insert=content://com.example.components.data/names/1 rows=1=ada 2=bob bob=1 type=vnd.android.cursor.dir/vnd.example.name changes=1 call=hi:x
D/Components: provider async token=7 cookie=c rows=2 looper=true
D/Components: provider unknown query=null type=null insert=IllegalArgument disabled=null
D/Components: streams file=file text res=raw resource fd=file text size=10 provider=file text assetOnly=blob text type=text/plain unknown=FileNotFound
D/Components: assets typed=file text,10 image=FileNotFound raw=true batch=3,4 backRef=3 unknown=IllegalArgument
D/Components: package version=4.2/42 services=5 providers=3 receivers=2 activities=null resolve=com.example.components.Providers$Data meta greeting=hello count=3 flag=true label=Label text res=true
D/Components: package property split=true/true res=true/com.example.components.Providers$Data missing=NameNotFound query=1,0
D/Components: package other=NameNotFound receivers disabled=0 default=1 services=1
D/Components: activity manager class=256 large=512 max=512 lowRam=false mem=true processes=1 monkey=false same=true
D/Components: system services n=29 bad=[ ] unknown=null/null searchable=null fingerprint=null category=7 isGame=true gameMode=0
D/Components: launcher apps=1 main=.MainActivity label=Components user=true other=0 profiles=true enabled=true/false activity=true shortcuts=0
D/Components: media router2 routes=0 same=true features=[android.media.route.feature.LIVE_AUDIO] scan=true equal=true route=true/[android.media.route.feature.REMOTE_PLAYBACK]/10 router routes=1 default=true category=System user=null
D/Components: media user routes=2 categories=2 type=1 selected=true asked=7 after=1/null events added:Kitchen selected:Kitchen volume:7 unselected:Kitchen removed:Kitchen
D/Components: importance resumed=100
D/Components: startService returned .Services$Started missing=null
D/Components: started onCreate app=true inflater=true
D/Components: started onStartCommand id=1 n=1
D/Components: started onStartCommand id=2 n=2
D/Components: started stopSelfResult(1)=false
D/Components: started onDestroy
D/Components: bindService returned true missing=false unbind=quiet,threw
D/Components: bound onBind com.example.components.BIND
D/Components: bound connected .Services$Bound answer=42 main=true regroupUnbound=refused
D/Components: bound onUnbind
D/Components: bound onDestroy
D/Components: work onHandleIntent w1 main=false
D/Components: work onDestroy
D/Components: receiver com.example.components.PING context=App:true n=3
D/Components: alarm same=true
D/Components: receiver com.example.components.ALARM context=App:true n=4
D/Components: job onStartJob id=9
D/Components: job notification npe=notification active=[77]
D/Components: job onDestroy active=[]
D/Components: sticky battery level=true scale=100 none=null app n=2
D/Components: sticky first=android.net.conn.CONNECTIVITY_CHANGE
D/Components: sticky receiver android.net.conn.CONNECTIVITY_CHANGE initial=true
D/Components: sticky receiver com.example.components.STICKY initial=true
D/Components: sticky removed=true
D/Components: sticky receiver android.net.conn.CONNECTIVITY_CHANGE initial=false
D/Components: timer onFinish ticks>0=true main=true
D/Components: widget info clone=.Widget minWidth=40 user=true
D/Components: widget onEnabled
D/Components: widget onUpdate [3, 4] manager=true
D/Components: widget onAppWidgetOptionsChanged 3 minWidth=40
D/Components: widget onRestored [1] -> [5]
D/Components: widget onUpdate [5] manager=true
D/Components: widget onDeleted [4]
D/Components: widget onDisabled
D/Components: browser connected root=root recent=true token=null
D/Components: browser children root page=c+ main=true
D/Components: browser item a error connected=false
D/Components: screen capture consent request=10 result=0 projection=null
D/Components: done'
if [ "$got" != "$want" ]; then
    echo "FAIL: components log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
# A raised memory limit (the hub's Advanced choice) reaches the VM and the activity service.
mkdir -p "$root/data/system"
printf '[app."com.example.components"]\nmax_heap = "1024"\n' >> "$root/data/system/permissions.toml"
log=$(DROIDUIN_ROOT=$root timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/components/build/components.apk 2>&1) || {
    echo "FAIL: droiduin run with a raised memory limit exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}
echo "$log" | grep -q '^D/Components: activity manager class=256 large=1024 max=1024 ' || {
    echo "FAIL: raised memory limit not seen:" >&2
    echo "$log" | grep 'activity manager' >&2
    exit 1
}
echo "ok: components ($(echo "$got" | wc -l) lines)"
