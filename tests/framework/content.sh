#!/bin/sh
# End-to-end content plumbing test: builds the content test APK (signed with a test key),
# installs it with `droiduin install` into a fresh prefix, runs the package, and checks its
# log: default SharedPreferences and preference XML defaults, an Android-written preference
# file (read back, rewritten byte for byte),
# array resources, plurals (CLDR categories per locale, fallback to other), external storage,
# StatFs, the system feature list, persisted URI permissions (accepted, not listed) inside the prefix, app private files
# (openFileOutput/Input, modes, getDir, databases), the window service and
# Resources.getSystem(), device-protected storage and PackageManager flags,
# Intent.parseIntent, assets (merged listing, streams, a pool thread, openFd on a stored entry
# and the compressed-entry error), raw resources (openRawResource, android.resource URIs), a
# font asset (createFromAsset measured in a TextView against Roboto, cached, styled,
# Font.Builder), runtime permissions (the default answer granted privately and stored, others
# as set in the permissions file: Don't allow with and without a rationale, notifications
# denied and dropped; undeclared ones denied; requestPermissions results posted on the main
# thread without a dialog), Intent.fillIn flags,
# Intent.resolveType through the app's provider, the provider's hidden IContentProvider
# (ContentResolver.acquireProvider, ContentProvider.getIContentProvider) hooked through a
# java.lang.reflect.Proxy whose query, call and insert reach it, recent search suggestions (a
# SearchRecentSuggestionsProvider of the app: saved, suggested, cleared), Android's built-in providers (contract URIs;
# empty cursors with the default or requested columns; contract MIME types; writes dropped;
# files never found; its contacts, allowed privately, are an empty store of its own; with its
# calendar denied and no app allowed the calendar, contacts or call log, there is no Calendar
# or Contacts Storage: no calendar or call log provider at all), DocumentsContract URI helpers, Parcel round trips (ComponentName, Intent
# with extras, ActivityInfo), PackageItemInfo labels and icons, UrlQuerySanitizer, CursorWindow's
# hidden sCursorWindowSize raised by reflection, IntentFilter matching and in-process
# broadcasts (normal, ordered with priorities one after the other in send order, abort, result
# receivers, unregister), and the
# app's own signatures as stored at install (GET_SIGNATURES, signingInfo, checkSignatures,
# hasSigningCertificate; the certificate's SHA-256 is the test key's), and the same signatures
# when the APK runs in place (never installed: read from the APK itself).
# Add checks here for: providers, resolvers, intents, permissions, resources, assets, files
# and storage, broadcasts. Synchronous lines log from onCreate in order; the permission result
# is posted and starts the broadcasts, so keep new synchronous checks in onCreate.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test; no sound out.
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/content/build.sh > /dev/null
sh tests/build.sh

root=target/framework-tests/content
apk=tests/apks/content/build/content.apk
rm -rf "$root" "$root-inplace"
DROIDUIN_ROOT=$root XDG_DATA_HOME=$root/xdg target/debug/droiduin install \
    --framework target/framework "$apk" > /dev/null 2>&1 || {
    echo "FAIL: droiduin install failed" >&2
    exit 1
}
# Answers the hub would store (the install recorded the declared groups).
perms=$root/data/system/permissions.toml
printf '%s\n' 'calendar = "deny"' 'sms = "deny_fixed"' 'notifications = "deny"' >> "$perms"
cert=$(keytool -exportcert -keystore target/test-keys/content.p12 -storepass droiduin \
    -alias content 2>/dev/null | sha256sum | cut -d' ' -f1)
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 com.example.content 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Content: ' || true)
want='D/Content: prefs com.example.content_preferences flag=true name=7 choice=b many=[a, b] kept=false again=false readAgain=true
D/Content: prefs aosp s=plain i=-42 l=1099511627776 f=1.5E-7 b=true empty=[] set=[x, y&z] eset=[] mid=true esc=true size=10 rewrite=true
D/Content: arrays [one, two, three] [1, -2, 48] two typed=3 ffff0000 4 text string=NotFound
D/Content: plurals en=1 file|0 files|%d files ru=1 файл|2 файла|5 файлов|11 файлов|21 файл|22 файла|112 файлов| ar=%d files|%d file|%d files one=just one missing=Plural resource ID #N quantity=3 item=other
D/Content: storage ext=/storage/emulated/0 mounted download=/storage/emulated/0/Download files=/storage/emulated/0/Android/data/com.example.content/files/Pictures true cache=/storage/emulated/0/Android/data/com.example.content/cache obb=/storage/emulated/0/Android/obb/com.example.content data=/data/user/0/com.example.content system=/system
D/Content: statfs sizes=true blocks=true bad=IllegalArgument features=audio.output,bluetooth,camera,camera.any,camera.autofocus,camera.front,ethernet,faketouch,location,location.gps,location.network,microphone,screen.landscape,screen.portrait,touchscreen,touchscreen.multitouch,touchscreen.multitouch.distinct,touchscreen.multitouch.jazzhand,wifi,android.software.credentials, agree=true persisted=0
D/Content: files read=one+two list=[a.txt] path=true world=MODE_WORLD_READABLE no longer supported sep=IllegalArgument missing=FileNotFound deleted=truefalse dir=<data>/app_blobs,true noBackup=<data>/no_backup dirs=true,true,true,true db=true,<data>/databases/f.db,true
D/Content: display modes=1 system=OK systemHasApp=false
D/Content: protected true base=false sameDir=true flags=5,3
D/Content: intent android.intent.action.VIEW https://example.org/x [com.example.CAT] .MainActivity s=hi n=3 b=true
D/Content: assets same=true root=[aosp_prefs.xml, dir, fonts, greeting.txt, packed.txt, stored.bin] system=true dir=[nested] nested=[deep.txt] missing=0
D/Content: assets open=hello assets avail=13 skip=6 rest=assets thread=deep missing=FileNotFound
D/Content: assets fd len=12 offset=true text=stored-bytes compressed=This file can not be opened as a file descriptor; it is probably compressed
D/Content: raw raw note name=raw note id=raw note
D/Content: fonts wider=true cached=true family=null weight=400 bold=true,true builder=700 font=400 missing=Font asset not found fonts/missing.ttf
D/Content: permissions camera=0 contacts=0 audio=-1 pm=0,-1 calling=-1 callingOrSelf=0 rationale=false info=android,NameNotFound enforce=mic: Neither user 10001 nor current process has android.permission.RECORD_AUDIO.
D/Content: permissions calendar=-1,true sms=-1,false notifications=-1,false posted=0
D/Content: permissions requested
D/Content: fillIn plain=311 act x:/y [C] pkg=p cmp=null id=id bounds=[1,2][3,4] flags=10000000 k=own f=1 forced=317 act own:/z cmp=p/.A blocked=0 selector=64 sel setPackage=IllegalArgument
D/Content: type content=vnd.content/item explicit=text/plain file=null ifNeeded=vnd.content/item,null
D/Content: icp same=true query=9 call=ping:x insert=content://com.example.content.types/items/9/new hooked=createCancellationSignal,query,call,insert released=false,true
D/Content: recentSuggestions suggested=lofi beats cleared=true
D/Content: providers uris unset=0 content://com.android.contacts/contacts content://com.android.contacts/data/phones content://call_log/calls?allow_voicemails=true content://media/external/images/media content://media/external/file/3 content://media/external/audio/playlists/2/members internal content://com.android.calendar/instances/when content://sms/inbox content://com.android.contacts/contacts/lookup/key/4
D/Content: providers query contacts=0,true phones=0,true lookup=0,true calls=null images=0,true words=0,true events=null blocked=0,true sms=0,true
D/Content: providers projection=[_id, word, custom] first=false types=vnd.android.cursor.dir/contact,vnd.android.cursor.item/contact,null,vnd.android.cursor.dir/phone_v2,vnd.android.cursor.dir/image,vnd.android-dir/sms,null insert=null update=0 delete=0 bulk=0 file=FileNotFound unknown=null blockedOk=false
D/Content: documents doc=content://com.x.docs/document/root%3Aa%20b id=root:a b tree=content://com.x.docs/tree/root%3A/document/root%3Ac treeId=root:,root:c isTree=true,false children=content://com.x.docs/document/d/children search=q x root=r isDocument=false bad=IllegalArgument
D/Content: parcels cn=true null=null intent=true act.X x://y/z [cat.A] flags=10000000 extras=str,7,true selector=act.SEL activity=com.example.content.MainActivity,true,-1 left=0
D/Content: labels app=Content activity=Content bare=com.example.content icon=true,true logo=null
D/Content: urlQuery a=2 b=two_words c=_b_ skip=true set=[a, b, c, skip] first=1 u=___ reg=<x>,false unescape=a b/c%zz
D/Content: cursorWindow before=false after=true
D/Content: signatures n=1 sha256='"$cert"' copy=true chars=true,true none=true scheme=3 multiple=false past=false signers=true history=true keys=1 check=0,-4,0 has=true,true,false,false
D/Content: permissions result 42 [android.permission.CAMERA, android.permission.RECORD_AUDIO, android.permission.READ_SMS] [0, -1, -1] onMain=true
D/Content: filter text=true image=-1 action=-3
D/Content: sent
D/Content: recv r2 A ordered=false
D/Content: recv r1 A ordered=false
D/Content: recv r2 A ordered=true code=5 data=0
D/Content: recv r1 A ordered=true code=5 data=02
D/Content: recv resultA A ordered=false code=5 data=021
D/Content: recv bHigh B ordered=true code=7 data=x abort
D/Content: recv resultB B ordered=false code=7 data=x
D/Content: unregistered r1, again=IllegalArgument
D/Content: recv r2 A ordered=false'
if [ "$got" != "$want" ]; then
    echo "FAIL: content log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
[ -d "$root/data/media/0/Android/data/com.example.content/files/Pictures" ] || {
    echo "FAIL: getExternalFilesDir() was not created under the prefix" >&2
    exit 1
}
echo "$log" | grep -q '^I/NotificationManager: Notification 7 dropped: notifications are not allowed$' || {
    echo "FAIL: the notification was not dropped" >&2
    exit 1
}
want='[app."com.example.content"]
declared = "contacts calendar sms camera notifications"
contacts = "private"
calendar = "deny"
sms = "deny_fixed"
camera = "private"
notifications = "deny"'
got_perms=$(sed -n '/^\[app\./,$p' "$perms")
[ "$got_perms" = "$want" ] || {
    echo "FAIL: stored permissions differ:" >&2
    printf '%s\n' "$want" > "$root/want-permissions.txt"
    printf '%s\n' "$got_perms" > "$root/got-permissions.txt"
    diff -u "$root/want-permissions.txt" "$root/got-permissions.txt" >&2 || true
    exit 1
}
# Run in place, the package has the APK's own signers, as an installed one has.
inplace=$(DROIDUIN_ROOT=$root-inplace XDG_DATA_HOME=$root-inplace/xdg target/debug/droiduin \
    run --framework target/framework -J-Ddroiduin.headless=1 "$apk" 2>&1) || true
want_sig=$(echo "$got" | grep '^D/Content: signatures ')
echo "$inplace" | grep -qxF "$want_sig" || {
    echo "FAIL: signatures of the APK run in place differ: want" >&2
    echo "$want_sig" >&2
    echo "$inplace" | grep -E '^D/Content: signatures|signer' >&2 || true
    exit 1
}
echo "ok: content ($(echo "$got" | wc -l) lines; signatures in place)"
