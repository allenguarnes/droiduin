#!/bin/sh
# End-to-end startup plumbing test: builds the plumbing test APK, runs it with `droiduin run`
# in a fresh prefix, and checks its log lines: default SharedPreferences and preference XML
# defaults, array resources, external storage inside the prefix, process name, override
# configurations, HandlerThread, stored window transitions, the window service,
# Resources.getSystem(), rectangular regions, Matrix math (SkMatrix results), JobScheduler
# bookkeeping (schedule, namespaces, pending, cancel), the inert Wi-Fi service,
# device-protected storage, PackageManager flags, Intent.parseIntent, dynamic shortcuts
# (ShortcutManager), install-time permissions (manifest requests granted, others denied;
# requestPermissions results posted on the main thread), a framework AsyncTaskLoader through
# the Activity's LoaderManager (loads off the main thread, delivers on it; restart, destroy),
# AsyncTask (pre-execute, progress and result on the main thread in order; cancel while
# running), the user (UserHandle, UserManager, calling/creator handles), Intent.fillIn flags,
# SAX through org.xmlpull.v1.sax2.Driver (prefix mappings, entities, CDATA), org.json round
# trips and errors, XmlSerializer output (namespaces, escaping, indent) and Xml.parse,
# Formatter file sizes, the inert audio and widget services, a Canvas drawing into a bitmap
# (setBitmap, matrix and clip carried across flushes, immutable bitmap rejected; draws batched
# until the pixels are read, path/difference clips exact across reads, a worker thread), long
# colors and color spaces (a long paint color, a drawn shadow layer), the inert telephony,
# subscription and telecom services, IntentFilter
# matching, assets (merged listing, streams, a pool thread, openFd on a stored entry and the
# compressed-entry error), raw resources (openRawResource, android.resource URIs), a font
# asset (createFromAsset measured in a TextView against Roboto, cached, styled, Font.Builder),
# and in-process broadcasts (normal, ordered with priorities, abort, result receivers,
# unregister), LruCache, Path.op (bounds, a drawn difference), TextClock formats, a Toolbar and the decor action bar, StrictMode policies (stored only), Intent.resolveType through a
# provider, app private files (openFileOutput/Input, modes, getDir), the inert device policy service, TaskDescription, the Activity title from its label, DateFormat (Android patterns, skeletons), and the default uncaught exception handler (a second run crashes a thread).
set -eu
cd "$(dirname "$0")/../.."
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/plumbing/build.sh > /dev/null
cargo build -q

root=target/framework-tests/plumbing
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 tests/apks/plumbing/build/plumbing.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Plumbing: ' || true)
want='D/Plumbing: prefs com.example.plumbing_preferences flag=true name=7 choice=b many=[a, b] kept=false again=false readAgain=true
D/Plumbing: arrays [one, two, three] [1, -2, 48] two typed=3 ffff0000 4 text string=NotFound
D/Plumbing: storage ext=data/media/0 mounted download=data/media/0/Download files=data/media/0/Android/data/com.example.plumbing/files/Pictures true cache=data/media/0/Android/data/com.example.plumbing/cache obb=data/media/0/Android/obb/com.example.plumbing data=data/data/com.example.plumbing system=system
D/Plumbing: process com.example.plumbing com.example.plumbing pid=true tid=true
D/Plumbing: handlerThread before=true prepared=true own=true ran=Worker tid=true quit=true alive=false after=true
D/Plumbing: override wrapper=true base=false created=true again=IllegalState
D/Plumbing: transitions feature=true return=Fade reenter=Slide auto=3 sequential
D/Plumbing: display modes=1 system=OK systemHasApp=false
D/Plumbing: graphics region=[5,5][10,10] xfermode=true
D/Plumbing: matrix FILL=[2,0,0,0,4,0,0,0,1] START=[2,0,0,0,2,0,0,0,1] CENTER=[2,0,0,0,2,50,0,0,1] END=[2,0,0,0,2,100,0,0,1] empty=falsetrue poly2=[0,-2,0,2,0,0,0,0,1] poly3=[2,1,1,0,3,1,0,0,1] poly4=truetruefalse poly5=IllegalArgument inv=true[0.5,0,-5,0,0.25,-5,0,0,1] mapRect=true[-20.0,0.0][0.0,10.0] skew=false[0.0,0.0][20.0,10.0] sincos=[0,-1,10,1,0,0,0,0,1] vec=1.0,0.0 eq=truetrue stays=false
D/Plumbing: jobs schedule=true pending=(job:7/com.example.plumbing/.Jobs) all=1 reason=9 period=900000 same=true cancelled=null sync=1 all=0
D/Plumbing: wifi enabled=false state=1 scans=0 scan=false ssid=<unknown ssid> 5ghz=false
D/Plumbing: protected true base=false sameDir=true flags=5,3
D/Plumbing: intent android.intent.action.VIEW https://example.org/x [com.example.CAT] .MainActivity s=hi n=3 b=true
D/Plumbing: shortcuts [a:3d, b:1d, c:2d] pkg=true label=Label a action=android.intent.action.VIEW noAction=IllegalArgument afterRemove=2 cleared=0 max=15 pin=false same=true
D/Plumbing: assets same=true root=[dir, fonts, greeting.txt, packed.txt, stored.bin] system=true dir=[nested] nested=[deep.txt] missing=0
D/Plumbing: assets open=hello assets avail=13 skip=6 rest=assets thread=deep missing=FileNotFound
D/Plumbing: assets fd len=12 offset=true text=stored-bytes compressed=This file can not be opened as a file descriptor; it is probably compressed
D/Plumbing: raw raw note name=raw note id=raw note
D/Plumbing: fonts wider=true cached=true family=null weight=400 bold=true,true builder=700 font=400 missing=Font asset not found fonts/missing.ttf
D/Plumbing: permissions camera=0 contacts=0 audio=-1 pm=0,-1 calling=-1 callingOrSelf=0 rationale=false info=android,NameNotFound enforce=mic: Neither user 10000 nor current process has android.permission.RECORD_AUDIO.
D/Plumbing: permissions requested
D/Plumbing: users me=UserHandle{0} hidden=0,0 parcel=true forUid=true binder=true creator=true service=true unlocked=true profiles=[UserHandle{0}] managed=false name=Owner
D/Plumbing: fillIn plain=311 act x:/y [C] pkg=p cmp=null id=id bounds=[1,2][3,4] flags=10000000 k=own f=1 forced=317 act own:/z cmp=p/.A blocked=0 selector=64 sel setPackage=IllegalArgument
D/Plumbing: sax pm(p=urn:p) <|root> <urn:p|p:item n=1> [a&<b>] </p:item> <|item> </item> </root> /pm(p) end
D/Plumbing: json a=1 b=4,true,true,2.5,true long=9007199254740993 str={"a":1,"b":[true,null,2.5,"x\"y(e)"],"c":{"d":9007199254740993},"e":1,"f":"<\/t>\n","g":9223372036854775807,"h":0.1} indent={|  "k": [|    1,|    {}|  ]|} opt=-1,1,null,1.0 err=No value for missing err2=Value </t>| at f of type java.lang.String cannot be converted to int err3=Expected `:` after bad at character 4 of {bad stringer={"n":3,"l":[false]}
D/Plumbing: xml doc=<?xml version=`1.0` encoding=`utf-8` standalone=`yes` ?>|<map a:k=`v"&lt;&amp;&#9;` xmlns:a="urn:a">|  <string name="x">a&lt;b&amp;c&gt;(e)</string>|  <n0:e n0:q="1" xmlns:n0="urn:b" /><!-- hi --><![CDATA[x]]]]><![CDATA[>y]]>|</map> writer=<t>&#233;&#128512;</t> parse=<a1<b0[t] end
D/Plumbing: formatter 0 B/0 B 899 B/899 B 0.90 kB/0.90 kB 1.50 kB/1.5 kB 10.50 MB/11 MB 123 MB/123 MB -2.05 kB/-2.0 kB ip=192.168.0.1 null=true
D/Plumbing: audio music=5/15 set=9 clamped=15 focus=1,1,true,1 music=false ringer=2 devices=0 same=true stream=-2147483648,3 widgets ids=0 pin=false providers=0 same=true
D/Plumbing: canvas empty=0x0 size=4x4 pixels ff0000ff ffff0000 ffff0000 ff0000ff ffffff00 ff0000ff ffffff00 small=ff0000ff immutable=IllegalState
D/Plumbing: compat lru keys=[a, d] size=4 created=CX miss=null removed=33 keys=[] evict:b evict:a drop:d evict:cx LruCache[maxSize=1,hits=1,misses=2,hitRate=33%] strict lax=true old=true relaxed=true back=true vm=true type content=vnd.plumbing/item explicit=text/plain file=null ifNeeded=vnd.plumbing/item,null pathOp intersect=true[2.0,2.0][4.0,4.0] difference=[0.0,0.0][4.0,4.0] union=[0.0,0.0][6.0,6.0] empty=true xor=[0.0,0.0][6.0,6.0] pixels ff00ff00 0 ff00ff00 clock defaults=null,null default=true zone=UTC text=true toolbar T/S menu=2 setActionBar=IllegalState bar=Plumbing,true crashHandler=true
D/Plumbing: canvas batch many=ff000000,ff0001f3 clip=ffffffff,ffffffff,ffff0000 inSave=ffffffff,ff0000ff after=ffffffff,ffffffff,ff00ff00 gen pending=true flushed=true worker=ff123456,ff123456 errors=0
D/Plumbing: colors srgb=true red=0.2 argb=ff336699 p3=Display P3,false,true p3red=ffff0000 valueOf=7 convert=Color(0.91748047, 0.20031738, 0.1385498, 1.0, Display P3) linear=0.2140 paint=ffff0000,true,true shadow=1.0,8.0,ff0000ff drawn=ffff0000,e80000ff,0 cleared=0.0
D/Plumbing: telephony type=0 sim=1 operator=[] line1=null voice=false sms=false country=true sub=true same=true subs=0,0 defaults=-1,-1,-1,-1 from=true dialer=null inCall=false
D/Plumbing: files read=one+two list=[a.txt] path=true world=MODE_WORLD_READABLE no longer supported sep=IllegalArgument missing=FileNotFound deleted=truefalse dir=<data>/app_blobs,true noBackup=<data>/no_backup dirs=true,true,true,true db=true,<data>/databases/f.db,true
D/Plumbing: services2 admin same=true active=false admins=null camera=false encryption=5 owner=false,false quality=0 task L ff112233 ff445566 80000001 2 icon=null old=O translucent=A TaskDescription`s primary color should be opaque editorAction=3 title=Plumbing
D/Plumbing: dateFormat [2024-03-05 19:08:09] [Tuesday, March 5, 24 7:08 PM at +0000 UTC] [Tue Tue Mar M 3 7 PM] spanned=true long=2024 date=2024 en-US:MMMd=MMM d en-US:hm=h:mm a en-US:Hm=HH:mm en-US:jms=h:mm:ss a en-US:dMMMMyyyy=MMMM d, yyyy de-DE:dMMMMyyyy=d. MMMM yyyy en-GB:yMd=dd/MM/y en-US:EEEEMMMMd=EEEE, MMMM d fr-FR:MMMEd=E d MMM order=Mdy time=h:mm a short=M/d/yy medium=MMM d, y long=MMMM d, y
D/Plumbing: permissions result 42 [android.permission.CAMERA, android.permission.RECORD_AUDIO] [0, -1] onMain=true
D/Plumbing: loader 1 finished first@background onMain=true started=true
D/Plumbing: loader 1 finished second@background onMain=true started=true
D/Plumbing: loader 1 reset
D/Plumbing: loader destroyed get=null reset=true
D/Plumbing: async pre main=true
D/Plumbing: async progress 1 main=true
D/Plumbing: async progress 2 main=true
D/Plumbing: async post work@background main=true status=RUNNING get=work@background
D/Plumbing: async cancel=true again=false
D/Plumbing: async cancelled main=true isCancelled=true
D/Plumbing: filter text=true image=-1 action=-3
D/Plumbing: sent
D/Plumbing: recv r2 A ordered=false
D/Plumbing: recv r1 A ordered=false
D/Plumbing: recv r2 A ordered=true code=5 data=0
D/Plumbing: recv bHigh B ordered=true code=7 data=x abort
D/Plumbing: recv r1 A ordered=true code=5 data=02
D/Plumbing: recv resultB B ordered=false code=7 data=x
D/Plumbing: recv resultA A ordered=false code=5 data=021
D/Plumbing: unregistered r1, again=IllegalArgument
D/Plumbing: recv r2 A ordered=false'
if [ "$got" != "$want" ]; then
    echo "FAIL: plumbing log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
[ -d "$root/data/media/0/Android/data/com.example.plumbing/files/Pictures" ] || {
    echo "FAIL: getExternalFilesDir() was not created under the prefix" >&2
    exit 1
}
echo "$log" | grep '^I/Plumbing: ' | sed 's/^/  /' || true
lines=$(echo "$got" | wc -l)

# An uncaught exception on a background thread goes through the app's handler to the
# framework's default one, which logs it as Android does and ends the process with 10.
set +e
crash=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dplumbing.crash=1 tests/apks/plumbing/build/plumbing.apk 2>&1)
code=$?
set -e
want='D/Plumbing: crash chained crasher plumbing crash
E/AndroidRuntime: FATAL EXCEPTION: crasher
E/AndroidRuntime: Process: com.example.plumbing, PID: N
E/AndroidRuntime: java.lang.IllegalStateException: plumbing crash'
got=$(echo "$crash" | grep '^D/Plumbing: crash\|^E/AndroidRuntime: [A-Za-z]' | sed 's/PID: [0-9]*$/PID: N/')
if [ $code -ne 10 ] || [ "$got" != "$want" ]; then
    echo "FAIL: crash: exit $code (want 10), log:" >&2
    echo "$crash" >&2
    exit 1
fi
echo "ok: plumbing ($lines lines, crash)"
