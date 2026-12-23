#!/bin/sh
# End-to-end runtime and system-service test: builds the system test APK, runs it with
# `droiduin run` in a fresh prefix, and checks its log: process name, HandlerThread, override
# configurations, stored window transitions, JobScheduler bookkeeping (schedule, namespaces,
# pending, cancel), the Wi-Fi service's fixed answers (no optional features, permission checks), the always-off Bluetooth adapter (enable
# request declined, nearby-devices permissions granted), dynamic shortcuts (ShortcutManager), the user
# (UserHandle, UserManager, calling/creator handles), the inert audio and widget services, the
# communication audio for VoIP calls (mode, speakerphone, SCO off, the speaker as the
# communication device, output properties, no platform pre-processing effects, device
# callbacks, microphone mute, no proximity wake lock, a CallStyle notification's extras,
# ringtone vibration attributes), PixelCopy of a window
# not laid out yet, the
# inert telephony, subscription and telecom services (identifiers refused, no cells, SMS
# unsupported), phone number utilities (AOSP's formatters, no libphonenumber), MediaStore's
# helpers over a media provider with nothing to index, a PatternPathMotion path, the inert device policy service,
# TaskDescription, a TextView editor action, the input method service (the desktop's input method listed), input devices (per-device fling limits) and the input service, the Activity title from its label, LruCache, AtomicFile (commit, fail, legacy backup),
# StrictMode policies (stored only), TextClock formats, a Toolbar and the decor action bar,
# the display (Context.getDisplay, DisplayManager, window metrics), settings intents (hub
# pages and desktop modules, logged with stand-in programs, nothing started headless),
# default sounds (RingtoneManager, Ringtone on the null sink), storage volumes (StorageManager,
# Environment; hidden StorageVolume/StorageManager members by reflection), AudioManager's
# VolumeGroupCallback (system API, by reflection), StatsEvent and StatsLog.write (system API, by
# reflection, as Cronet logs its metrics), accessibility services without an AT
# (AccessibilityServiceInfo through a Parcel), keyboard shortcut data (KeyboardShortcutGroup/Info) and Window.Callback
# defaults on a Dialog, empty and null paths (StatFs, FileObserver), FileObserver (inotify events in the data dir, a shared watch, one
# watcher thread), the sensor service without sensors (and its rotation math), the battery
# service (host sysfs, values only range-checked), app ops (install-time grant; installing
# packages follows the hub switch, and signature permissions are never held), RemoteCallbackList,
# usage stats (none), ART's hidden VMRuntime by reflection (exemptions a no-op, raw
# addresses refused), the hidden ServiceManager and Context.getThemeResId by reflection, the op package, memory callbacks and reportFullyDrawn (one line), ResolveInfo labels, icons and order, system UI visibility listeners, the uimode service (normal type, night mode from the store), UI
# contexts, the vibrator (none) and camera services (the stand-in camera), storage stats (prefix volume, app dirs),
# the VM system properties as ART reports them, android.system.Os (a socketpair, int socket options and poll too, and a LocalServerSocket connection passing a
# descriptor; descriptor,
# memory map and process calls on libc) and StatFs on Android
# paths, process figures (android.os.Debug), text to speech without an engine, the sync framework without accounts, the
# wallpaper service, the default trust manager's key exchange names, device facts a Play client reports (resource locales, shared libraries,
# ConfigurationInfo, web-link domains, archived packages, packages holding permissions), a widget host without bound widgets (the app's own provider listed;
# generated widget previews stored per category), a service bound through one Context wrapper
# and unbound through another, one bound with an executor,
# the app's attribution source, a work source, the notification delegate, overlays (denied),
# attribution and device contexts (another device or user refused), intents to and from URIs
# (intent:, android-app: and legacy forms) and the small Intent helpers,
# the window root views and password dots, component settings in bulk, a class loaded by its
# JNI-style name, a screen capture callback (never called), the Android Keystore (RSA/OAEP and AES-GCM keys
# read back, user authentication refused, deletion; wrapped keys imported), AndroidCAStore (the host's CA bundle,
# read-only, Android's system:<hash>.<n> aliases), the platform TLS provider (AndroidOpenSSL,
# found by its class name, over SunJSSE; the default context's), the WebView feature (absent without the
# component),
# the media scanner (files that are not there scan to null), hard-coded Android paths (/sdcard,
# /storage/emulated/0, /data/data) opened with java.io reaching the prefix, a device without
# accounts of a type it has no authenticator for (futures failing as with no authenticator),
# accounts of its own authenticator's type (explicit add, password, user data, cached tokens,
# a listener, rename, visibility, removal), the role and grammatical inflection
# services, the master sync switch, pipes and socket pairs (through a Parcel too), shared
# memory (memfd mappings, narrowed protection, parceled), features a desktop lacks (no biometric
# hardware, no fingerprint, print, content capture, translation or credential service,
# captioning off, no USB device, no Vulkan features headless; PrintedPdfDocument pages; a
# scroll capture target),
# logcat (the process's own lines in its formats, filtered by tag, level, buffer and pid; a
# bad option on stderr; following new lines up to -m; destroyed), pm (its own path, none for
# a package it can't see, the packages it sees, third-party ones with paths; other commands
# refused), getprop, logcat and pm run by a shell (sh -c),
# <extra> tags into a Bundle, the default
# uncaught exception handler, app core members (navigation sound constants, searchable meta-data
# and default_searchable, a ResourcesLoader table from a memfd overriding a color, the
# Activity's media controller, docking and accessibility event, package answers, a <fragment>
# layout tag, a TabHost, shared element snapshots, a ShareActionProvider sub-menu (with the
# host's share handler), a backup agent with helpers, DownloadManager over a loopback server),
# scan-ranked leftovers (reliable descriptor pairs and socket descriptors, GNSS answers without a
# receiver, standard notification views, a vsync callback), setVisible(false) from onCreate undone after it as in AOSP
# (the window added once resuming completes), then a framework
# AsyncTaskLoader through the Activity's LoaderManager (loads off the main thread, delivers on
# it; restart, destroy) and AsyncTask (pre-execute, progress and
# result on the main thread in order; cancel while running). A second run crashes a thread
# through the app's handler into the framework's default one; a third kills its own process.
# A fourth follows the network in a network namespace of the test's own (no Wi-Fi, so
# getDhcpInfo is all zeros): offline, a dummy
# Ethernet link with a default route, a second address, the link down.
# Then the device identity: Droiduin's own, a phone profile chosen in permissions.toml, and a
# change of it stopping the running app.
# Add checks here for: system services, jobs, alarms, users, telephony, threads, loaders,
# configuration, window, small android.util/android.os classes. Synchronous lines log from
# onCreate before the loader chain; keep new checks there so the async order stays stable.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
# Account secrets in the prefix's file, never the desktop's keyring.
export DROIDUIN_KEYRING=file
unset DROIDUIN_KEYRING_BUS
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/system/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/system
apk=tests/apks/system/build/system.apk
rm -rf "$root"
# Installed, not run from the APK: droiduin-system's account manager knows an app's
# authenticators from its install.
DROIDUIN_ROOT=$root target/debug/droiduin install --framework target/framework "$apk" \
    > /dev/null
log=$(XDG_CURRENT_DESKTOP=KDE DROIDUIN_ROOT=$root target/debug/droiduin run \
    --framework target/framework -J-Ddroiduin.headless=1 -J-Ddroiduin.hub=hub \
    -J-Ddroiduin.desktop_settings=settings com.example.system 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

# The Activity hidden in onCreate (setVisible) still gets its window after resuming; that line
# lands among the loader's, in either order.
visible='D/System: visible atResume=false attachedAfter=true'
if ! echo "$log" | grep -qxF "$visible"; then
    echo "FAIL: setVisible(false) in onCreate kept the window from attaching after resume:" >&2
    echo "$log" >&2
    exit 1
fi
# The finished download's broadcast arrives at no fixed point among the asynchronous lines.
complete='D/System: appCore downloadComplete id=1'
if ! echo "$log" | grep -qxF "$complete"; then
    echo "FAIL: no DownloadManager completion broadcast:" >&2
    echo "$log" >&2
    exit 1
fi
# The vsync callback runs on the first frame, at no fixed point among the asynchronous lines.
vsync='D/System: longTail vsync timelines=1 later=true deadline=true id=true'
if ! echo "$log" | grep -qxF "$vsync"; then
    echo "FAIL: no Choreographer vsync callback with a frame timeline:" >&2
    echo "$log" >&2
    exit 1
fi
# Speech recognition errors and frame commit callbacks are posted: no fixed point either.
for async in 'D/System: longTail speech available=false error=5' \
        'D/System: longTail frameCommit ran unregistered=true' \
        'D/System: osServices accountsListener heard=true'; do
    if ! echo "$log" | grep -qxF "$async"; then
        echo "FAIL: missing posted line: $async" >&2
        echo "$log" >&2
        exit 1
    fi
done
got=$(echo "$log" | grep '^D/System: ' | grep -vxF -e "$visible" -e "$complete" -e "$vsync" \
    -e 'D/System: longTail speech available=false error=5' \
    -e 'D/System: longTail frameCommit ran unregistered=true' \
    -e 'D/System: osServices accountsListener heard=true' || true)
want='D/System: process com.example.system com.example.system pid=true tid=true isolated=false app=true
D/System: transition running=false
D/System: small shadow=2.0,1.0,3.0,ff112233 single=true hint=true cells=0 sms=false playback=0 localeMin=false bounds=true replace=^2 and y ^1 broadcastOptions=ns:k
D/System: ems max=-1 min=-1
D/System: addView guarded=true
D/System: handlerThread before=true prepared=true own=true ran=Worker tid=true quit=true alive=false after=true
D/System: override wrapper=true base=false created=true again=IllegalState
D/System: transitions feature=true return=Fade reenter=Slide auto=3 sequential
D/System: transitionXml count=5 ordering=1 duration=250 fade=2 delay=10 clip=true target=true edge=3 reparent=false arc=45.0 scene=true,true,true same=true
D/System: jobs schedule=true pending=(job:7/com.example.system/.Jobs) all=1 reason=9 period=900000 same=true cancelled=null sync=1 all=0
D/System: wifi scans=0 scan=false ssid=<unknown ssid> mac=02:00:00:00:00:00 5ghz=false locks=true,false,under,false dhcpIp=true
D/System: wifi features wpa3=false tdls=false staAp=false passpoint=false pno=false multiInternet=0 maxSuggestions=1024 addNull=-1 tdlsSessions=0 suggest=Security hotspot=Security autojoin=Security result=2,-1
D/System: bluetooth same=true feature=true le=false enabled=false state=10 enable=false discovery=false,false bonded=0 address=02:00:00:00:00:00 scanner=null valid=true,false device=00:11:22:AA:BB:CC,null,10 socket=IOException parcel=true gatt=0
D/System: accounts all=0 byType=0 authenticators=1 same=true updates=0
D/System: trust chain=1,true same=true user=false auth=UNKNOWN rejected
D/System: trustAuthTypes GENERIC=ok RSA=ok ECDHE_ECDSA=ok =IllegalArgumentException
D/System: deviceInfo locales=true,true,true,true,false,true libs=4 config=3,1,0,3.2 archived=null holding=[com.example.system],0 domains={system.example.com=0},true,com.example.system other=NameNotFound
D/System: shortcuts [a:3d, b:1d, c:2d] pkg=true label=Label a action=android.intent.action.VIEW noAction=IllegalArgument afterRemove=2 cleared=0 max=15 pin=true same=true
D/System: users me=UserHandle{0} hidden=0,0 parcel=true forUid=true binder=true creator=true service=true unlocked=true profiles=[UserHandle{0}] managed=false name=Owner
D/System: audio music=5/15 set=9 clamped=15 focus=1,1,true,1 music=false ringer=2 devices=2 same=true stream=-2147483648,3 widgets ids=0 pin=false providers=1 same=true
D/System: call mode=0,3 heard=3 speaker=false,true sco=false,false comm=2,[2],true props=48000,240 effects=false,false,false,9,true,7b491460-8d4d-11e0-bd61-0002a5d5c51b focus=1 mute=true,false devices=2,2 proximity=false,null callState=0 telecom=false style=1,true,Ada,true vibration=33,1,true
D/System: pixelcopy immutable=IllegalArgumentException unlaid=3,true
D/System: telephony type=0 sim=1 operator=[] line1=null voice=false sms=false country=true sub=true same=true subs=0,0 defaults=-1,-1,-1,-1 from=true dialer=null inCall=false
D/System: telephony2 deviceId=SecurityException imei=SecurityException subscriber=SecurityException carrier=-1,null signal=null service=null cells=0 activity=0 emergency=false privileges=false sms=Sms is not supported smsSub=-1 number=SecurityException
D/System: phoneNumbers watcher=650-253-0000 strip=65025300001 normalize=+165025356937 us=650-253-0000 jp=03-1234-5678 de=030 1234567 e164=+16502530000,null compare=true,false nonSeparator=false,true network=+1650 emergency=false
D/System: mediaStore thumbs=null,null mini=0 micro=96x96 bitmap=FileNotFoundException open=FileNotFoundException other=IllegalArgumentException
D/System: pathMotion length=141 mid=60,60 end=110,10
D/System: services2 admin same=true active=false admins=null camera=false encryption=5 owner=false,false quality=0 task L ff112233 ff445566 80000001 2 icon=null old=O translucent=A TaskDescription`s primary color should be opaque editorAction=3 title=System
D/System: lru keys=[a, d] size=4 created=CX miss=null removed=33 keys=[] evict:b evict:a drop:d evict:cx LruCache[maxSize=1,hits=1,misses=2,hitRate=33%]
D/System: atomicFile pending=true,false committed=one,false failed=one,false backup=bak base=state.json modified=true true deleted=false missing=FileNotFound
D/System: strict lax=true old=true relaxed=true back=true vm=true
D/System: clock defaults=h:mm_a,HH:mm default=true zone=UTC text=true
D/System: toolbar T/S menu=2 setActionBar=IllegalState bar=null,true
D/System: display id=0 default=true displays=1 presentation=0 rotation=0 rate=60.0 modes=1 mode=1,true,true real=true cutout=null hdr=false,0 current=true max=true
D/System: settings started=7/7 resolve=true
D/System: ringtones default=content://settings/system/alarm_alert type=2 isDefault=true,false actual=true playing=true stopped=true missing=false title=sound silent=null
D/System: storage same=true volumes=1 primary=true dir=true desc=Internal shared storage uuid=null flags=true,true,false state=mounted ofFile=true,null tree=android.intent.action.OPEN_DOCUMENT_TREE content://com.android.externalstorage.documents/root/primary pathUuid=true free=true quota=true alloc=false env=mounted,true,true
D/System: hiddenStorage volumes=1,1 path=true file=true paths=true label=null id=emulated;0 state=mounted,unknown
D/System: volumeGroups abstract=true changed=void register=void unregister=void
D/System: statsEvent atom=100 bytes=22 logStart=false
D/System: a11yServices enabled=0 feedback=[FEEDBACK_SPOKEN, FEEDBACK_HAPTIC] timeout=100,7 packages=[com.example.system] flag=FLAG_REQUEST_TOUCH_EXPLORATION_MODE id=null
D/System: keyboardShortcuts Edit Copy:31:-:4096 Find:0:f:4096 bad=IllegalArgument dialogDefaults=0
D/System: ime same=true show=false hide=false active=false,false methods=1 anchor=1-3,12.0,RectF(1.0, 2.0, 3.0, 4.0),null editor=[lo |world|]
D/System: input devices=[-1, 0] seat keyboard=true mouse=true virtual=false x=0.0 synthesized=true none=null
D/System: fling x=true,true rotary=2147483647,-2147483648
D/System: input manager same=true ids=[-1, 0] seat=true none=null
D/System: fileObserver dir=C:a.txt,W:a.txt,D:a.txt deleteOnly=D:a.txt after=C:b.txt,W:b.txt,D:b.txt self=M:null stopped= threads=1
D/System: emptyPaths statFs=IllegalArgument:Invalid path: ,ENOENT statFs=NullPointer statFs=IllegalArgument:Invalid path: /no/such/dir,ENOENT observer=ok observerNull=NullPointer
D/System: sensors same=true all=0 accel=null,null register=false flush=false dynamic=false,0 trigger=IllegalArgument rotation=true [1.0, -0.0, 0.0, 0.0, 1.0, -0.0, 0.0, 0.0, 1.0] azimuth=-0.0 remapped=[1.0, -0.0, -0.0, 0.0, 0.0, 1.0, 0.0, -1.0, 0.0]
D/System: battery same=true capacity=true status=true charging=true unsupported=-2147483648,null remaining=-1
D/System: appOps same=true usage=0 camera=0 contacts=1 alert=0 pip=0 other=1 started=0 active=true,false watch=+- op=android:camera,null unknown=IllegalArgument hidden=156,0,26,CAMERA,700,ignore
D/System: nsd same=true started=_probe._udp stopped unregistered=probe busy=listener already in use protocol=Unsupported protocol unknown=listener not registered
D/System: usageStats same=true events=false,false type=0 stats=0 bucket=10 inactive=false
D/System: vmRuntime is64Bit=true vmInstructionSet=x86_64 vmVersion=2.1.0 getTargetSdkVersion=35 isJavaDebuggable=false exempt=ok same=true nonMovable=UnsupportedOperationException addressOf=UnsupportedOperationException
D/System: serviceManager get=android.view.IWindowManager check=null list=3 themeResId=true,0
D/System: reports op=com.example.system,true referrer=null launchedFrom=null,-1
D/System: referrer named=android-app://x.y
D/System: sysUi heard=4
D/System: resolve label=System icon=true sorted=Alpha,System
D/System: uiMode same=true type=1 night=1 config=16 contrast=0.0
D/System: callbacks replaced=true broadcast=2 cookies=[-, again] after=1 again=IllegalState killed=false,0
D/System: uiContext activity=true wrapper=true config=true app=false window=true display=false device=0,0 listener=ok
D/System: vibrator has=false amplitude=false same=true default=true ids=0 effects=[2] bad=IllegalArgument
D/System: camera ids=2
D/System: camera same=true unknown=IllegalArgument
D/System: storageStats total=true free=true app=true cache=true data=true uid=true other=NameNotFound uuid=IOException
D/System: vm Dalvik 2.1.0 The Android Project spec=0.9 runtime=Android Runtime arch=x86_64 agent=Dalvik/2.1.0 (Linux; U; Android 15; Droiduin Build/AP4A) jdk=ok cleartext=true
D/System: os env=1,true,null path=true stat=5,true,true,true lstat=true dir=true,700 link=os.txt access=true missing=2 stat failed: ENOENT (No such file or directory)
D/System: os pid=true uid=true tid=true page=4096 cpus=true uname=Linux,x86_64,true errno=EAGAIN statfs=true,true statvfs=true
D/System: os socketpair valid=true,true read=hi bad=EAFNOSUPPORT poll=0,0,1,true sockopt=1,EBADF
D/System: os localSocket read=ok left=1 passed=1,!# app=true connected=true,true timeout=1500 twice=Address already in use name=true
D/System: os fd wrote=5,2 seek=0 read=ho,5 pread=lo size=7 allocated=4096 mapped=true dup=true rdwr=true valid=false pipe=ok,ESPIPE tty=false missing=open failed: ENOENT (No such file or directory) prctl=true
D/System: debug heap=true,true pss=true,true cpu=true gc=true unknown=null classes=true
D/System: tts init=-1 lang=-2 set=-2 speak=-1 voices=null rate=0 engines=0 speaking=false recognition=false
D/System: packages label=System instant=false
D/System: packages installed=4,com.example.system apps=4 installer=null android=android,OK webview=NameNotFound installs=false signature=-1,-1 installOp=3
D/System: pfd distinct=true detachedOpen=true
D/System: pfd owners dir=true original=true afterStream=true collected=true afterGc=true closed=true
D/System: sync master=true auto=false active=false current=0 badExtra=IllegalArgument wallpaper same=true colors=null supported=false
D/System: widgetHost ids=1,true bound=false providers=1 provider=true min=110x40 period=1800000 resize=3 category=1 configure=.MainActivity label=Widget view=2,true,0 padding=8 forPackage=0 afterDelete=0
D/System: widgetPreview set=true both=true listed=3 afterRemove=true empty=0
D/System: bindWrappers bound=true again=IllegalArgument executor=true webview=false,false
D/System: components setting=2,2 slashedClass=true,true screenCapture=ok
D/System: attribution pkg=com.example.system uid=true tag=null parcel=true trusted=true work=true,false delegate=com.example.delegate,null overlays=true windows=0 password=•••,true
D/System: contexts tag=probe,probe,probe own=null pkg=com.example.system device=0,IllegalArgument otherUser=Security
D/System: intentUris plain=https://x.org/p?q=1#Intent;action=com.example.GO;category=com.example.CAT;launchFlags=0x10000001;component=com.example.system/.X;i.n=7;S.s=a%20b%3Bc;B.t=true;end scheme=intent://x.org/p?q=1#Intent;scheme=https;action=com.example.GO;category=com.example.CAT;launchFlags=0x10000001;component=com.example.system/.X;i.n=7;S.s=a%20b%3Bc;B.t=true;end back=com.example.GO,https://x.org/p?q=1,[com.example.CAT],10000000,com.example.system.X,a b;c,7,true,true unsafe=10000001 app=com.example.app,https://x.org/path,android.intent.action.VIEW,v,android-app://com.example.app/https/x.org/path#Intent;S.k=v;end old=com.example.OLD,content://c/1,2,v,3 web=android.intent.action.VIEW,https://x.org/ bad=uri end not found selector=[android.intent.category.APP_MUSIC] mime=text/html,http://x.org chooser=content://c/2,1 filter=true icon=com.example.system,android:drawable/ic_menu_add fds=false
D/System: keystore init=IllegalArgument subject=CN=fake serial=1 rsa=pin aes=AES,note,iv12,note auth=InvalidAlgorithmParameter store=Unsupported aliases=[aes] deleted=true
D/System: caStore some=true named=true back=true set=Unsupported
D/System: platformTls com.android.org.conscrypt.OpenSSLProvider engine=true socket=true default=AndroidOpenSSL
D/System: keystore legacy type=EC subject=CN=legacy serial=7 verify=true
D/System: keystore wrapped aes=AES,w ec=EC,true,CN=Android Keystore Key tampered=Failed to import wrapped key. Keystore error code: -30 missing=Failed to import wrapped key. Keystore error code: 7 bad=false
D/System: mediaScanner notConnected=IllegalState finished=true connected=true,false connected main=false scanned /sdcard/a.png,null static /sdcard/b.mp3,null
D/System: androidPaths external=true storage=sdcard primary=true data=true
D/System: osServices accounts service=true userData=SecurityException added=false removed=SecurityException visibility=SecurityException token=AuthenticatorException:account ada of type com.example.system not found callback=true features=null,null choose=android/.accounts.ChooseTypeAndAccountActivity
D/System: osServices ownAccounts auth=1:com.example.system.account,com.example.system,false added=true,false password=pw2 userData=v token=t1,null,null renamed=robert,bob,1 visibility=1,true,1 removed=true left=0
D/System: osServices role=false,false grammar=0,2,0 masterSync=false adapters=0
D/System: osServices fds pipe=hi parcelDup=true socket=yo
D/System: osServices extras keys=[b, f, i, s] s=text b=true i=7 f=1.5
D/System: osServices appInfo category=Games description=null compare=0
D/System: osServices shm size=4096 shared=42 readOnly=EPERM copy=42
D/System: osServices bundle strip=[b]
D/System: osServices absent biometric=true,12 fingerprint=null print=null,0 pdf=595x841,[36,72][559,769],2 capture=null,null translation=null credential=true captions=false,null,1.0,ffffffff,true usb=0,null nfc=false,null,null sip=false,null identity=null vulkan=false,false,false,0 scroll=0,0,true
D/System: osServices logcat brief=--------- beginning of main|I/SysLogcat(pid): first|I/SysLogcat(pid): second|0 time=--------- beginning of main|<time> W/SysOther(pid): other|0 otherPid=0 crash=0 bad=1,logcat: Unknown option '\''-x'\''. follow=--------- beginning of main|I/SysFollow: a|E/SysFollow: b|0 destroyed=143,-1
D/System: osServices pm path=package:/data/app/com.example.system/base.apk|0 none=1 list=package:com.example.system|package:android|package:droiduin.browser|package:droiduin.ime|0 third=package:/data/app/com.example.system/base.apk=com.example.system|0 install=255,Exception occurred while executing '\''install'\'':|java.lang.SecurityException: pm install needs the shell'\''s permissions
D/System: osServices shell getprop=true logcat=--------- beginning of main|I/SysShell: line|0 pm=package:/data/app/com.example.system/base.apk|0
D/System: appCore sounds=3,4,2,7,6 bad=IllegalArgument
D/System: appCore search hint=Find notes activity=.MainActivity input=1 ime=3 rewrite=true,false voice=true,true,false,3 suggest=com.example.system.suggest,null, ?,2,null parcel=true,com.example.system.suggest redirect=.MainActivity none=null
D/System: appCore loader before=ff112233 added=ff445566 close=IllegalState emptied=ff112233 refilled=ff445566 removed=ff112233 providers=0
D/System: appCore activity media=true dock=true,false a11y=true,com.example.system.MainActivity,com.example.system,[System]
D/System: appCore packages target=35 suspended=false,NameNotFound archive=com.example.system autoRevoke=true
D/System: appCore fragmentTag found=true inflated=true view=tagged tag=inflated same=true
D/System: appCore widgets tabs=b,1,2,B,page b,ab snapshot=true,ImageView,5x2,ff00ff00,View share=true,true,2,Plain share backup=null
D/System: appCore download text=hello world row=Hello,11,text/plain,hello.txt failed=16,404 bad=IllegalArgument removed=2,false left=0
D/System: longTail pfd before=ok read=hi after=IOException:Remote error: boom closed=ok detached=FileDescriptorDetachedException:null detects=true socket=true datagram=true unconnected=null listener=ok
D/System: longTail gnss gpsStatus=Unsupported measurements=true nmea=false
D/System: longTail notification small=Title/Short big=Big title/Long text headsUp=Title/Short
D/System: longTail health type=UidHealthStats cpu=true measurements=2 timers=0 gps=IndexOutOfBounds other=Security
D/System: longTail memoryFile length=16 back=hello stream=h purging=false closed=IOException
D/System: crashHandler=true
D/System: loader 1 finished first@background onMain=true started=true
D/System: loader 1 finished second@background onMain=true started=true
D/System: loader 1 reset
D/System: loader destroyed get=null reset=true
D/System: async pre main=true
D/System: async progress 1 main=true
D/System: async progress 2 main=true
D/System: async post work@background main=true status=RUNNING get=work@background
D/System: async cancel=true again=false
D/System: async cancelled main=true isCancelled=true'
if [ "$got" != "$want" ]; then
    echo "FAIL: system log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
lines=$(echo "$got" | wc -l)

# reportFullyDrawn, called twice, logs once.
fully=$(echo "$log" | grep -c '^I/Activity: Fully drawn com.example.system/.MainActivity$' || true)
[ "$fully" = 1 ] || {
    echo "FAIL: reportFullyDrawn logged $fully times (want 1)" >&2
    exit 1
}

# Bluetooth stays off: the enable request is declined (RESULT_CANCELED, no data), and the
# nearby-devices permissions are granted (privately, the default) with the normal ones.
want='D/Bluetooth: result 7 0 null
D/Bluetooth: permissions 8 [0, 0] normal=0,0'
got=$(echo "$log" | grep '^D/Bluetooth: ' || true)
[ "$got" = "$want" ] || {
    echo "FAIL: Bluetooth results differ:" >&2
    echo "$got" >&2
    exit 1
}

# The enable request first, then settings intents: hub pages for what Droiduin owns, desktop modules (KDE here) for what the
# desktop owns, nothing for the rest; headless, nothing is started.
want='I/HostIntents: Bluetooth stays off; declined android.bluetooth.adapter.action.REQUEST_ENABLE
I/HostIntents: Opening hub page app:com.example.system with hub
I/HostIntents: Headless: not running hub --page app:com.example.system
I/HostIntents: Opening hub page app:com.example.system with hub
I/HostIntents: Headless: not running hub --page app:com.example.system
I/HostIntents: Opening hub page apps with hub
I/HostIntents: Headless: not running hub --page apps
I/HostIntents: Opening hub page preferences with hub
I/HostIntents: Headless: not running hub --page preferences
I/HostIntents: Opening desktop settings kcm_networkmanagement with settings
I/HostIntents: Headless: not running settings kcm_networkmanagement
I/HostIntents: Opening hub page privacy with hub
I/HostIntents: Headless: not running hub --page privacy
I/HostIntents: No settings page for android.settings.SOMETHING_NEW here; ignored'
got=$(echo "$log" | grep '^I/HostIntents: ' || true)
if [ "$got" != "$want" ]; then
    echo "FAIL: settings intents differ" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    exit 1
fi

# An uncaught exception on a background thread goes through the app's handler to the
# framework's default one, which logs it as Android does and ends the process with 10.
set +e
crash=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dsystem.crash=1 "$apk" 2>&1)
code=$?
set -e
want='D/System: crash chained crasher system crash
E/AndroidRuntime: FATAL EXCEPTION: crasher
E/AndroidRuntime: Process: com.example.system, PID: N
E/AndroidRuntime: java.lang.IllegalStateException: system crash'
got=$(echo "$crash" | grep '^D/System: crash\|^E/AndroidRuntime: [A-Za-z]' | sed 's/PID: [0-9]*$/PID: N/')
if [ $code -ne 10 ] || [ "$got" != "$want" ]; then
    echo "FAIL: crash: exit $code (want 10), log:" >&2
    echo "$crash" >&2
    exit 1
fi

# Process.killProcess(myPid()) ends the process at once, as SIGKILL does (status 137), and,
# the app's own choice, the app's exit is clean (0): Android shows no crash for it. Before
# that, the run reads back the component state the first run set (kept across runs).
set +e
kill=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dsystem.kill=1 "$apk" 2>&1)
code=$?
set -e
got=$(echo "$kill" | grep '^D/System: ')
if [ $code -ne 0 ] || [ "$got" != 'D/System: killing myself stored=1' ] ||
    ! echo "$kill" | grep -q '^I/droiduin: process com.example.system (pid [0-9]*) exited with 137$' ||
    ! grep -qx 'status 0' "$root/data/data/com.example.system/.droiduin_exit" ||
    ! echo "$kill" | grep -q '^E/droiduin: process ended by Process.killProcess(myPid()) at com\.example\.system\.MainActivity\.onCreate(MainActivity\.java\(:[0-9]*\)\{0,1\})$'; then
    echo "FAIL: killProcess: exit $code (want 0, the process 137, named), log:" >&2
    echo "$kill" >&2
    exit 1
fi

# The app's own System.exit(3): clean for the app, as Android shows no crash for it, but the
# log names the call and the app frames that made it.
set +e
quit=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Dsystem.exit=3 "$apk" 2>&1)
code=$?
set -e
want='E/droiduin: process ended by System.exit(3) at com.example.system.MainActivity.quit(MainActivity.java)
	at com.example.system.MainActivity.onCreate(MainActivity.java)'
got=$(echo "$quit" | grep -A1 '^E/droiduin: process ended by' | sed 's/java:[0-9]*)$/java)/')
if [ $code -ne 0 ] || [ "$got" != "$(printf "$want")" ] ||
    ! echo "$quit" | grep -q '^I/droiduin: process com.example.system (pid [0-9]*) exited with 3$'; then
    echo "FAIL: System.exit: exit $code (want 0, the process 3, named), log:" >&2
    echo "$quit" >&2
    exit 1
fi

# The network, in a user, mount and network namespace of the test's own (the host's links,
# routes and rfkill are never touched): offline at first; then a dummy link with an address
# and a default route (Ethernet: the default-network callback, CONNECTIVITY_ACTION (sticky:
# the offline state arrives at registration as the initial sticky broadcast), a
# Wi-Fi-only request left unsatisfied); a second address (link properties); the link down
# (lost). The callback runs on Android's ConnectivityThread, not the main thread (an app
# registering while its main thread is busy hears the network at once). sysfs is mounted
# again so it shows only the namespace's links (so no Wi-Fi), IPv6 is off (no link-local
# address appearing late) and resolv.conf is a fixture, whose search domain the sandboxed
# app doesn't see (its resolv.conf has none: they name the user's networks). The app sees
# the link as wlan0 (its sandbox mirrors the default link under that name).
printf 'nameserver 10.9.0.53\nsearch test.example\n' > "$root/resolv.conf"
net=$root/network.log
set +e
DROIDUIN_ROOT=$root NET_LOG=$net NET_RESOLV=$root/resolv.conf NET_APK=$apk \
    unshare -rnm sh -eu -c '
    mount -t sysfs sysfs /sys
    mount --bind "$NET_RESOLV" /etc/resolv.conf
    echo 1 > /proc/sys/net/ipv6/conf/all/disable_ipv6
    echo 1 > /proc/sys/net/ipv6/conf/default/disable_ipv6
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        -J-Dsystem.network=1 "$NET_APK" > "$NET_LOG" 2>&1 &
    app=$!
    wait_for() {
        i=0
        until grep -q "$1" "$NET_LOG"; do
            i=$((i + 1))
            [ $i -lt 600 ] || { echo "never logged: $1" >&2; kill $app; exit 1; }
            sleep 0.05
        done
    }
    wait_for "^D/System: net broadcast connected=false type=9 none=true initial=true"
    ip link add d0 type dummy
    ip addr add 10.9.0.2/24 dev d0
    ip link set d0 up
    ip route add default via 10.9.0.1 dev d0
    wait_for "^D/System: net broadcast connected=true"
    ip addr add 10.9.0.3/24 dev d0
    wait_for "^D/System: net link 100 wlan0 addrs=\[10.9.0.3/24, 10.9.0.2/24\]"
    ip link set d0 down
    wait $app
'
code=$?
set -e
want='D/System: net initial active=null info=null wifi=false ethernet=false mobile=null all=0 radio=false,1 conn=DISCONNECTED,-1,<unknown ssid>,null,02:00:00:00:00:00 set=false dhcp=ipaddr 0.0.0.0 gateway 0.0.0.0 netmask 0.0.0.0 dns1 0.0.0.0 dns2 0.0.0.0 DHCP server 0.0.0.0 lease 0 seconds
D/System: net ready sticky=android.net.conn.CONNECTIVITY_CHANGE
D/System: net broadcast connected=false type=9 none=true initial=true
D/System: net available 100 active=true type=ETHERNET metered=false thread=ConnectivityThread
D/System: net caps 100 ethernet=true wifi=false vpn=false internet=true notVpn=true notMetered=true
D/System: net link 100 wlan0 addrs=[10.9.0.2/24] dns=[/10.9.0.53] domains=null mtu=1500 same=true
D/System: net blocked 100 false
D/System: net broadcast connected=true type=9 none=false initial=false
D/System: net link 100 wlan0 addrs=[10.9.0.3/24, 10.9.0.2/24] dns=[/10.9.0.53] domains=null mtu=1500 same=true
D/System: net lost 100 active=null caps=null ethernet=false
D/System: net broadcast connected=false type=9 none=true initial=false'
# The callbacks (ConnectivityThread) and the receiver (main thread) each in their own order.
ordered() {
    printf '%s\n' "$1" | grep -v '^D/System: net broadcast' || true
    printf '%s\n' "$1" | grep '^D/System: net broadcast' || true
}
want=$(ordered "$want")
got=$(ordered "$(grep '^D/System: net' "$net" || true)")
if [ $code -ne 0 ] || [ "$got" != "$want" ]; then
    echo "FAIL: network: exit $code" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    cat "$net" >&2
    exit 1
fi

# Device identity: Droiduin's own by default; the profile chosen for the app (over the
# default's) in permissions.toml, as the hub writes it, in Build, the hidden
# SystemProperties and both user agents. Changing it while the app runs stops the app.
identity() {
    DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 -J-Dsystem.build="$1" "$apk" 2>&1
}
check_identity() {
    got=$(echo "$2" | grep '^D/System: build')
    if [ "$got" != "$3" ]; then
        echo "FAIL: identity ($1) differs" >&2
        printf '%s\n' "$3" > "$root/want.txt"
        printf '%s\n' "$got" > "$root/got.txt"
        diff -u "$root/want.txt" "$root/got.txt" >&2 || true
        echo "$2" >&2
        exit 1
    fi
}
check_identity droiduin "$(identity 1)" 'D/System: build model=Droiduin maker=Droiduin brand=droiduin device=droiduin product=droiduin board=droiduin hardware=droiduin bootloader=unknown display=droiduin id=AP4A tags=release-keys type=user soc=unknown,unknown abi=x86_64
D/System: build fingerprint=droiduin/droiduin/droiduin:15/AP4A/0:user/release-keys release=15 sdk=35 incremental=0 patch=2026-11-01
D/System: build props model=Droiduin vendor=Droiduin fingerprint=true sdk=35 unset=true set=RuntimeException
D/System: build agent=Dalvik/2.1.0 (Linux; U; Android 15; Droiduin Build/AP4A) web=Linux; Android 15; Droiduin; wv'
perms=$root/data/system/permissions.toml
printf '\n[default]\ndevice = "galaxy_s24"\n\n[app."com.example.system"]\ndevice = "pixel_9"\n' >> "$perms"
check_identity pixel_9 "$(identity 1)" 'D/System: build model=Pixel 9 maker=Google brand=google device=tokay product=tokay board=tokay hardware=tokay bootloader=unknown display=BP1A.250505.005 id=BP1A.250505.005 tags=release-keys type=user soc=Google,Tensor G4 abi=x86_64
D/System: build fingerprint=google/tokay/tokay:15/BP1A.250505.005/13277524:user/release-keys release=15 sdk=35 incremental=13277524 patch=2025-05-05
D/System: build props model=Pixel 9 vendor=Pixel 9 fingerprint=true sdk=35 unset=true set=RuntimeException
D/System: build agent=Dalvik/2.1.0 (Linux; U; Android 15; Pixel 9 Build/BP1A.250505.005) web=Linux; Android 15; Pixel 9; wv'
out=$root/identity.log
identity wait > "$out" &
app=$!
i=0
until grep -q '^D/System: build agent' "$out"; do
    i=$((i + 1))
    [ $i -lt 600 ] || { kill $app; echo "FAIL: identity wait run never logged" >&2; cat "$out" >&2; exit 1; }
    sleep 0.05
done
sed -i 's/^device = "pixel_9"$/device = "droiduin"/' "$perms"
set +e
wait $app
code=$?
set -e
if [ $code -ne 0 ] || ! grep -q '^I/Permissions: Device identity changed; stopping the app$' "$out"; then
    echo "FAIL: identity change: exit $code (want 0: the app ends itself, no crash), log:" >&2
    cat "$out" >&2
    exit 1
fi
# The speech helper the runs started (text to speech without an engine) leaves once their
# processes are gone, not minutes later.
speech_helpers() {
    pgrep -f "droiduin-speech --listen-fd [0-9]+ --prefix ($PWD/)?$root\$" || true
}
i=0
while [ -n "$(speech_helpers)" ] && [ $i -lt 50 ]; do
    i=$((i + 1))
    sleep 0.2
done
left=$(speech_helpers)
if [ -n "$left" ]; then
    echo "FAIL: droiduin-speech of the test's prefix still runs after its apps ended: $left" >&2
    kill $left 2> /dev/null || true
    exit 1
fi
echo "ok: system ($lines lines, crash, kill, exit, network, identity)"
