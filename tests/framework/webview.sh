#!/bin/sh
# End-to-end WebView test with the WebView test APK (tests/apks/webview), in two phases.
#
# 1. Without the CEF component (always; no network, no CEF): headless at density 2 with a
#    snapshot, in a fresh prefix. The WebView draws its placeholder (#eeeeee), logs that the
#    component is missing, and the app's own tap on it goes through the hub launcher, which
#    does not start the hub in a headless run. No crash, no NotImplemented. The AndroidX
#    WebKit support library's glue is reached as that library does it: algorithmic darkening
#    is listed and set through it, and a call it doesn't have throws
#    UnsupportedOperationException.
# 2. With real CEF (opt-in): only when a component is cached at target/cef-cache/component/
#    <version>/; pass --fetch to download CEF's newest stable Linux minimal build once into
#    target/cef-cache (about 340 MB, checked against the index's SHA-1). Runs the app inside a
#    headless cage through tools/wl-inject (1280x720, density 1) with a private D-Bus bus
#    (tests/hub/bus.conf) and DROIDUIN_AUDIO=null: the page's red box (expect-pixel), a click
#    on its link reaching shouldOverrideUrlLoading with a gesture, evaluateJavascript("6*7")
#    returning 42, its print adapter writing a 1-page A4 PDF, typing into its <input> (the page
#    sets its title to what was typed, and loads a hidden https iframe, which must not reach
#    shouldOverrideUrlLoading), clipboard text from cage's Wayland selection pasted
#    into it with Ctrl+V, Ctrl+A Ctrl+C putting its text on that selection, and the right-click
#    context menu's Paste replacing the selection, its
#    <select> popup opened and an option picked by clicks, and the JavaScript bridge
#    (addJavascriptInterface: values both ways on the JavaBridge thread, unannotated methods
#    hidden, exceptions, DOM storage off, the round-trip time of 1000 calls). Renderers must
#    run sandboxed (/proc: no_new_privs, seccomp filter, nested PID and user namespaces).
#    Cookies with Expires are set before any WebView exists; then a page from a local server
#    (127.0.0.1, server.log) loads with an extra header, the cookie and DOM storage turned
#    on. A checks run with two WebViews: bridge isolation, the page's cursor, a WebSocket,
#    and the features built on DevTools methods (see there). A second run pretends user
#    namespaces are missing: the server's page and a WebSocket to it are refused, while the
#    app's loadDataWithBaseURL page at file:////android_asset/ (a slash too many) loads.
#    The first page is local (a data: URL); the link's navigation is cancelled. Its profile
#    starts with a dead helper's Chromium singleton files (lock, socket, cookie), which must
#    not keep the page from loading.
#    Then a WebView of MATCH_PARENT x WRAP_CONTENT in a ScrollView loads the server's page
#    through a redirect: onPageFinished fires for it, the view's height follows the page's
#    content height as it loads and grows, and a WebView destroyed before its browser exists
#    does not crash the helper.
#    The sweep run covers find in page, JavaScript dialogs, WebStorage, postWebMessage, zoom,
#    hit testing, postUrl, the session history, HTTP authentication and a certificate error
#    (a second server, over TLS with a self-signed certificate).
#    The look run checks how an unstyled page looks at density 2 (fonts, sizes, device
#    pixel ratio, viewport, scrollbars, the theme's color scheme and darkening).
#    The taps run (MainActivity -> Taps) checks that pages see a touchscreen as on a phone
#    (touch events, maxTouchPoints, a coarse pointer and no hover) and that a click reaches
#    a canvas game set up as Cocos Creator's (Lazada's games), while a right click stays a mouse.
#    The identity run checks what a page on that TLS server sees of the WebView (Android
#    WebView's user agent and client hints from the first request on, X-Requested-With, no
#    window.chrome, no extensions)
#    and an HttpOnly Secure cookie read back with getCookie in onPageFinished, and the helper's
#    I/WebView lines for subresources: each XHR/fetch with its status (a 500 too), and the
#    names, never the values, of the cookies a response sets.
#    The sign-in run walks a flow set up like Aurora Store's Google sign-in across two local
#    sites: window.open and a target=_blank form POST loading in place, a cross-site frame's
#    identity, a POST redirect setting a cookie, credential API probes, an unknown scheme,
#    onCreateWindow, and the helper's I/WebView diagnostic lines (no queries in them).
#    Then the repaint check: frames drawn straight from the helper's triple-buffered shared
#    memory stay correct while consecutive frames change different rectangles (180 frames
#    as fast as Chromium paints; each box must show its last color), followed by 240 timed
#    script changes (latency and CPU per frame, printed). It runs on cage's pixman renderer,
#    and once more on a GPU cage (--renderer gles2, droiduin on Vulkan) when the machine has
#    a render node; a GPU cage that cannot start is a skip. WEBVIEW_TEST_RENDERER=gles2 runs
#    the main real-CEF run on the GPU cage too.
#    The recover run (MainActivity -> Recover) starts the helper from a thread that ends (the
#    helper must outlive it), stops the helper (SIGSTOP) once the page shows: a click on a
#    native button that floods the WebView with requests is handled within 1 s, a cookie read
#    times out once and is then answered at once, and nothing is "not responding"; then kills
#    it: onRenderProcessGone fires and the page shows again in a new helper.
#    The WebGL run (MainActivity -> Gpu) draws a WebGL canvas on a GPU cage (when there is a
#    render node): WebGL 1 and 2, and the canvas's last clear color on screen; told to render
#    without the GPU (DROIDUIN_RENDERER=raster), the app's pages get neither WebGL nor WebGPU.
#    The media run (MainActivity -> Media) asks for the camera and the microphone: the app's
#    onPermissionRequest decides, the page's <video> shows the app's (placeholder) camera on
#    pixman and on a GPU cage, a client without the override denies, and an app without
#    CAMERA cannot grant it (see there).
#    The sound runs (MainActivity -> Sound) play a page's tone and record its microphone
#    through the app's own audio, on a private PipeWire (see there; skipped without
#    pipewire, its tools or python3).
#    The cookies run (MainActivity -> Cookies, headless) starts its helper 4 s late:
#    CookieManager calls made meanwhile still apply in call order, each seen by the next
#    (set then get, removeAllCookies then hasCookies, a removeAllCookies callback after it);
#    a URL without a scheme (as apps pass them) means http, and setCookie's callback says true.
#    The restart run (MainActivity -> Restart) ends the main process with
#    Process.killProcess(myPid()) and starts it again: the first process's launcher, helper
#    and Chromium processes are gone before the second one's page has finished, and that page
#    loads (the profile is not left "in use").
#    The drag run (MainActivity -> scroll) drags the page with the primary button: a finger,
#    forwarded as touches, so it scrolls and flings as on a phone.
#    The intercept run (MainActivity -> Intercept) checks shouldInterceptRequest (see there).
#    The listeners run (MainActivity -> Listeners) checks AndroidX WebKit's web message
#    listeners (see there).
#    The scripts run (MainActivity -> Scripts) turns JavaScript on after evaluateJavascript has
#    brought up the browser (the page's script runs), then off for a reload (it does not, and
#    the page's <noscript> shows).
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
fetch=
[ "${1:-}" = "--fetch" ] && fetch=1
[ -f target/framework/framework.jar ] || sh framework/build.sh > /dev/null
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/webview/build.sh > /dev/null
sh tests/build.sh -p droiduin -p wl-inject -p webview
apk=tests/apks/webview/build/webview.apk

root=target/framework-tests/webview
rm -rf "$root" && mkdir -p "$root"

# fail <what> <log>
fail() {
    echo "FAIL: $1; app log:" >&2
    grep -v '\[INFO\]' "$2" >&2 || true
    exit 1
}
# check <log> <what> <regex>
check() {
    grep -q "$3" "$1" || fail "$2: no line matches $3" "$1"
}

# Phase 1: no component.
log=$root/placeholder.log
DROIDUIN_ROOT=$root/empty timeout 120 target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 -J-Dwebtest.tap=1 \
    -J-Ddroiduin.hub=/nonexistent/droiduin-hub "-J-Ddroiduin.snapshot=$PWD/$root/placeholder.png" \
    "$apk" > "$log" 2>&1 || fail "droiduin run exited nonzero" "$log"
check "$log" "missing component" '^W/WebView: The WebView component is not installed; showing a placeholder$'
check "$log" "tap" '^I/WebView: Opening the hub.s Components page$'
[ "$(grep -c '^I/WebView: Opening the hub' "$log")" = 1 ] ||
    fail "only the tap on the placeholder's text opens the hub" "$log"
check "$log" "hub launcher" '^I/HostIntents: Opening hub page components with /nonexistent/droiduin-hub$'
check "$log" "headless" '^I/HostIntents: Headless: not running /nonexistent/droiduin-hub --page components$'
check "$log" "support library glue" \
    '^D/WebTest: support library listed=true false -> true/true other=unsupported$'
if grep -q -e 'Exception' -e 'NotImplemented' -e 'FATAL' "$log"; then
    fail "an exception was logged" "$log"
fi
cat > "$root/Probe.java" <<'EOF'
import java.io.File;
import javax.imageio.ImageIO;

public class Probe {
    public static void main(String[] a) throws Exception {
        var img = ImageIO.read(new File(a[0]));
        int got = img.getRGB(Integer.parseInt(a[1]), Integer.parseInt(a[2]));
        if (got != (int) Long.parseLong(a[3].substring(1), 16)) {
            System.err.printf("FAIL: %s (%s,%s) is #%08x, want %s%n", a[0], a[1], a[2], got, a[3]);
            System.exit(1);
        }
    }
}
EOF
java "$root/Probe.java" "$root/placeholder.png" 4 4 "#ffeeeeee"
echo "ok: placeholder"

# Phase 2: real CEF.
cache=target/cef-cache
if [ -n "$fetch" ] && ! ls "$cache"/component/*/libcef.so > /dev/null 2>&1; then
    mkdir -p "$cache"
    curl -sSfL -o "$cache/index.json" "${DROIDUIN_CEF_INDEX:-https://cef-builds.spotifycdn.com/index.json}"
    # name, sha1 and version of the newest stable linux64 minimal build.
    set -- $(python3 -I -c '
import json, sys
v = [x for x in json.load(open(sys.argv[1]))["linux64"]["versions"] if x["channel"] == "stable"]
key = lambda x: tuple(int(n) for n in x["cef_version"].split("+")[0].split(".") if n.isdigit())
b = max(v, key=key)
f = [f for f in b["files"] if f["type"] == "minimal"][0]
print(f["name"], f["sha1"], b["cef_version"])' "$cache/index.json")
    name=$1 sha1=$2 version=$3
    curl -sSfL -o "$cache/$name" "https://cef-builds.spotifycdn.com/$(echo "$name" | sed 's/+/%2B/g')"
    echo "$sha1  $cache/$name" | sha1sum -c --quiet
    rm -rf "$cache/extract" && mkdir -p "$cache/extract" "$cache/component"
    tar -xjf "$cache/$name" -C "$cache/extract"
    dir="$cache/component/$version"
    mkdir -p "$dir"
    cp -r "$cache"/extract/*/Release/* "$cache"/extract/*/Resources/* "$dir/"
    rm -rf "$cache/extract"
    strip --strip-debug "$dir/libcef.so" 2> /dev/null || true
fi
component=$(ls -d "$cache"/component/*/ 2> /dev/null | head -1)
if [ -z "$component" ] || [ ! -f "$component/libcef.so" ]; then
    echo "skip: no CEF component in $cache/component (pass --fetch to download one)"
    exit 0
fi
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
version=$(basename "$component")
target/debug/droiduin-webview --check "$component" > /dev/null

prefix=$PWD/$root/prefix
mkdir -p "$prefix/components/cef"
ln -s "$PWD/$component" "$prefix/components/cef/$version"
echo "$version" > "$prefix/components/cef/current"

pids=
# (The recover run adds the helper it stops: CONT lets a stopped one act on the signal.)
trap 'kill $pids 2> /dev/null || true; kill -CONT $pids 2> /dev/null || true' EXIT
dbus-daemon --config-file=tests/hub/bus.conf --nofork --print-address=3 3> "$root/bus" &
pids="$pids $!"
i=0
until grep -q unix: "$root/bus" 2> /dev/null; do
    i=$((i + 1))
    [ $i -lt 100 ] || { echo "FAIL: no private D-Bus bus" >&2; exit 1; }
    sleep 0.05
done
bus=$(head -1 "$root/bus")

# A local HTTP server (127.0.0.1 only): /page answers with a small page, and every request's
# line and headers go to server.log.
cat > "$root/server.py" <<'EOF'
import http.server, ssl, sys, threading
log = open(sys.argv[1], "a", buffering=1)
PAGE = (b"<html><head><title>server</title></head><body>served<script>"
        b"droid.log('server storage on ' + (window.localStorage !== null))</script></body></html>")
# The checks run's WebView B (MainActivity.Checks).
B = (b"<html><body style=height:100vh onclick=\"console.log('go')\">b<script>b.log('B sees a=' + typeof window.a + ' b=' + typeof window.b);"
     b"setInterval(function() { console.log('tick') }, 50);"
     b"document.addEventListener('visibilitychange',"
     b" function() { console.log('visibility ' + document.visibilityState) });"
     b"new WebSocket('ws://' + location.host + '/ws');</script></body></html>")
cached = 0

# The intercept run's page (MainActivity -> Intercept): its script is the app's, then one
# fetch of /plain and 100 timed ones, one after another.
ICEPT = (b"<html><body><script src=/icept.js></script><script>"
         b"function log(s) { console.log('page ' + s) }"
         b"fetch('/plain').then(function(r) { return r.text() }).then(function(t) {"
         b" log('plain ' + t); var n = 0, t0 = performance.now();"
         b" (function next() { if (n++ == 100) { log('bench ' + ((performance.now() - t0) / 100).toFixed(2)); return }"
         b" fetch('/plain?' + n).then(function(r) { return r.text() }).then(next) })() })"
         b"</script></body></html>")

# The listeners run's pages (MainActivity -> Listeners). SEES logs the listener objects a frame
# has; a posted message's answer is logged too, and the main page says when it heard of all.
SEES = """<script>function log(s) { console.log(s) }
function sees(who) { log(who + ' sees app=' + typeof window.app + ' any=' + typeof window.any
    + ' other=' + typeof window.other) }
function post(o, data) { o.onmessage = function(e) { log('reply ' + e.data); parent.postMessage('ok', '*') };
    o.postMessage(data) }</script>"""
WML = """<html><head><script>var heard = 0;
addEventListener('message', function() { if (++heard == 45) console.log('all answered') })</script>
SEES<script>sees('main'); post(app, 'main');
app.addEventListener('message', function(e) { log('listener ' + e.data) });
try { app.postMessage({}) } catch (e) { log('object ' + e.name) }
addEventListener('load', function() { post(any, 'loaded') });</script></head><body>
<iframe src="http://localhost:PORT/wmlf?cross"></iframe>
<iframe sandbox=allow-scripts src="/wmlf?sandboxed"></iframe>
<script>
var f = document.createElement('iframe');
f.srcdoc = document.scripts[1].outerHTML + "<script>sees('srcdoc'); post(app, 'srcdoc')</" + "script>";
document.body.append(f);
for (var i = 0; i < 40; i++) {
    var e = document.createElement('iframe');
    e.src = '/wmle?' + i;
    document.body.append(e);
}</script></body></html>""".replace("SEES", SEES)
WMLF = SEES + "<script>var w = location.search.slice(1); sees(w); post(any, w)</script>"
WMLE = "<script>app.onmessage = function() { parent.postMessage('ok', '*') }; app.postMessage('early ' + location.search)</script>"
WML2 = SEES + "<script>sees('second'); app.onmessage = function(e) { log('second heard ' + e.data) }</script>"

# The popups run's pages (MainActivity.Popups).
POPUPS = b"""<html><head><title>popups</title></head><body style=margin:0>
<button id=b1 style="display:block;width:100%;height:60px">1</button>
<button id=b2 style="display:block;width:100%;height:60px">2</button>
<button id=b3 style="display:block;width:100%;height:60px">3</button>
<button id=b4 style="display:block;width:100%;height:60px">4</button>
<button id=b5 style="display:block;width:100%;height:60px">5</button>
<script>
window.addEventListener('message', function(e) {
    console.log('msg ' + e.data);
});
document.getElementById('b1').onclick = function() {
    window.open('/popup-msg');
};
document.getElementById('b2').onclick = function() {
    var w = window.open('/popup-declined');
    if (!w) { console.log('declined closed'); return; }
    var t = setInterval(function() {
        if (w.closed) { clearInterval(t); console.log('declined closed'); }
    }, 50);
};
document.getElementById('b3').onclick = function() {
    window.open('');
};
document.getElementById('b4').onclick = function() {
    window.open('/popup-interleaved');
};
document.getElementById('b5').onclick = function() {
    var w = window.open('');
    w.document.body.style.background = '#00ff00';
    setTimeout(function() { w.alert('early'); console.log('late alert returned'); }, 300);
};
console.log('ready');
</script></body></html>"""
POPUP_MSG = b"""<html><body><script src=/popup-sub.js></script><script>
var br = typeof window.popupBridge === 'object' ? popupBridge.ping('ok') : 'missing';
var st = window.localStorage === null;
window.opener.postMessage('stage1 bridge=' + br + ' storageOff=' + st + ' ic=' + window.__intercepted, '*');
window.close();
</script></body></html>"""
POPUP_INTERLEAVED = b"""<html><body><script>
window.opener.postMessage('stage4 ok', '*');
window.close();
</script></body></html>"""

# The sweep run's pages (MainActivity.Sweep).
FIND = (b"<html><body style=margin:0><a href=tel:5551234 style=display:block;height:40px>call</a>"
        b"<p>apple banana apple cherry apple</p><script>addEventListener('message',"
        b" function(e) { console.log('message ' + e.data) })</script></body></html>")

# The identity run's page (MainActivity.Identity), served over TLS; HTTP is the plain server's port.
ID = """<html><head><title>identity</title></head><body style=margin:0>
<button id=agree style="display:block;width:100%;height:100px">I agree</button><script>
function r(s) { console.log('identity ' + s) }
r('ua ' + navigator.userAgent);
r('platform ' + navigator.platform);
var d = navigator.userAgentData;
r('uad ' + (d ? JSON.stringify({brands: d.brands, mobile: d.mobile, platform: d.platform}) : 'none'));
if (d) d.getHighEntropyValues(['architecture', 'bitness', 'formFactors', 'fullVersionList',
    'model', 'platformVersion', 'wow64']).then(function(h) { r('uah ' + JSON.stringify(h)) });
r('chrome ' + typeof window.chrome + (window.chrome ? ' ' + Object.keys(window.chrome).sort() : ''));
r('extension nodes ' + document.querySelectorAll('[src*="-extension:"],[href*="-extension:"]').length);
new Worker(URL.createObjectURL(new Blob(["fetch('" + location.origin + "/worker').then(function() {"
    + "postMessage(navigator.userAgent + ' platform=' + "
    + "(navigator.userAgentData ? navigator.userAgentData.platform : '')) })"]))).onmessage =
    function(e) { r('worker ' + e.data) };
var f = document.createElement('iframe');
f.src = '/frame';
document.body.appendChild(f);
fetch('http://127.0.0.1:HTTP_PORT/cors').then(function(x) { return x.text() })
    .then(function(t) { r('cors ' + t) }, function(e) { r('cors failed ' + e) });
// Same-origin requests, a cross-origin image (no-cors) and a sandboxed frame's fetch of its
// own server (from an opaque origin: cross-origin, in CORS mode).
var so = new XMLHttpRequest();
so.open('GET', '/so-xhr');
so.onloadend = function() { r('same-origin xhr ' + so.status) };
so.send();
fetch('/so-fetch').then(function(x) { r('same-origin fetch ' + x.status) },
    function(e) { r('same-origin fetch failed ' + e) });
[['same-origin', '/so-img'], ['cross-origin', 'http://127.0.0.1:HTTP_PORT/xo-img']].forEach(function(i) {
    var img = new Image();
    img.onload = function() { r(i[0] + ' image ' + img.naturalWidth) };
    img.onerror = function() { r(i[0] + ' image failed') };
    img.src = i[1];
});
var s = document.createElement('iframe');
s.sandbox = 'allow-scripts';
s.src = '/sbx';
document.body.appendChild(s);
var x = new XMLHttpRequest();
x.open('GET', '/fail?k=s3cr3t');
x.onloadend = function() { r('xhr ' + x.status) };
x.send();
document.getElementById('agree').onclick = function() {
    // As Google's sign-in: the cookie comes with an XHR's response and the page changes its
    // URL in place (the app then sends it on to /agreed).
    fetch('/agree', {method: 'POST'}).then(function() {
        history.pushState(null, '', '/pushed');
        location.hash = 'consent';
    });
};
r('ready');
</script></body></html>"""
HTTP = 0
TLS = 0
# A 1x1 GIF.
GIF = (b"GIF89a\x01\x00\x01\x00\x80\x00\x00\x00\x00\x00\xff\xff\xff!\xf9\x04\x01\x00\x00\x00\x00"
       b",\x00\x00\x00\x00\x01\x00\x01\x00\x00\x02\x02D\x01\x00;")

# The sign-in run's pages (MainActivity.SignIn): start (TLS, 127.0.0.1), consent (plain,
# localhost: another site), frame (TLS, inside consent: a cross-site frame).
START = """<html><head><title>start</title></head><body style=margin:0>
<button id=agree style="display:block;width:100%;height:100px">I agree</button><script>
function r(s) { console.log('signin ' + s) }
document.cookie = 'tp=1; Path=/; Secure; SameSite=None';
r('apis credentials=' + typeof navigator.credentials + ' publickey=' + typeof window.PublicKeyCredential
    + ' identity=' + typeof window.IdentityCredential + ' notification=' + typeof window.Notification);
var probes = 0;
function probe(name, f) {
    var settled = false;
    probes++;
    function end(s) { settled = true; r('probe ' + name + ' ' + s); if (--probes == 0) r('ready') }
    try {
        var p = f();
    } catch (e) {
        // After this script, once every probe has started (one that throws counts too).
        return Promise.resolve().then(function() { end('threw ' + e.name) });
    }
    setTimeout(function() { if (!settled) end('pending') }, 4000);
    p.then(function(v) { if (!settled) end('resolved ' + v) },
           function(e) { if (!settled) end('rejected ' + e.name) });
}
probe('uvpaa', function() { return PublicKeyCredential.isUserVerifyingPlatformAuthenticatorAvailable() });
probe('conditional', function() { return PublicKeyCredential.isConditionalMediationAvailable() });
probe('webauthn', function() { return navigator.credentials.get({publicKey:
    {challenge: new Uint8Array(16), timeout: 2000, rpId: '127.0.0.1'}}) });
probe('webauthn-create', function() { return navigator.credentials.create({publicKey: {challenge: new Uint8Array(16),
    rp: {name: 'x'}, user: {id: new Uint8Array(4), name: 'x', displayName: 'x'},
    pubKeyCredParams: [{type: 'public-key', alg: -7}]}}) });
probe('password', function() { return navigator.credentials.get({password: true, mediation: 'silent'}) });
r('credentials natives ' + [navigator.credentials.get, navigator.credentials.create].map(function(f) {
    return f.name + ' ' + (Function.prototype.toString.call(f) == 'function ' + f.name + '() { [native code] }') }));
probe('fedcm', function() { return navigator.credentials.get({identity: {providers:
    [{configURL: location.origin + '/fedcm.json', clientId: 'x'}]}}) });
probe('notification', function() { return Notification.requestPermission() });
probe('geolocation', function() { return new Promise(function(ok, no) {
    navigator.geolocation.getCurrentPosition(function() { ok('position') },
        function(e) { no({name: 'code' + e.code}) }) }) });
probe('storage-access', function() { return document.requestStorageAccess() });
var consent = decodeURIComponent(location.search.split('consent=')[1]);
document.getElementById('agree').onclick = function() {
    var w = window.open(consent + 'consent');
    r('open returned ' + (w === null ? 'null' : w === window ? 'this window' : 'another window'));
};
</script></body></html>"""
CONSENT = """<html><head><title>consent</title></head><body style=margin:0>
<button id=go style="display:block;width:100%;height:100px">Continue</button>
<form id=f method=post action=/approve target=_blank><input type=hidden name=consent value=yes></form>
<script>
function r(s) { console.log('signin ' + s) }
var f = document.createElement('iframe');
f.src = 'https://127.0.0.1:TLS_PORT/sframe';
document.body.appendChild(f);
fetch('/xr').then(function(x) { return x.text() })
    .then(function(t) { r('redirected fetch ' + t) }, function(e) { r('redirected fetch failed ' + e) });
document.getElementById('go').onclick = function() { document.getElementById('f').submit() };
// A WebAuthn request this origin may make (localhost is a secure context and a valid RP ID),
// as Google's passkey challenge does: it must not leave the page waiting.
var webauthn = new Promise(function(done) {
    setTimeout(function() { done('pending') }, 4000);
    try {
        navigator.credentials.get({publicKey: {challenge: new Uint8Array(16), timeout: 2000,
            rpId: 'localhost', userVerification: 'preferred'}})
            .then(function(v) { done('resolved ' + v) }, function(e) { done('rejected ' + e.name) });
    } catch (e) {
        done('threw ' + e.name);
    }
}).then(function(s) { r('consent webauthn ' + s) });
f.onload = function() {
    Promise.all([webauthn, new Promise(function(ok) { setTimeout(ok, 500) })])
        .then(function() { r('consent ready') });
};
</script></body></html>"""
FRAME = b"""<script>
function r(s) { console.log('signin ' + s) }
r('frame ua ' + navigator.userAgent);
var d = navigator.userAgentData;
r('frame uad ' + (d ? d.platform + ' mobile=' + d.mobile : 'none'));
r('frame chrome ' + typeof window.chrome);
r('frame cookie ' + (document.cookie.indexOf('tp=1') >= 0));
</script>"""

class Handler(http.server.BaseHTTPRequestHandler):
    def do_POST(self):
        body = self.rfile.read(int(self.headers.get("Content-Length", "0")))
        log.write(self.requestline + "\n" + str(self.headers) + "body " + body.decode() + "\n")
        if self.path == "/agree":
            cookie = "oauth_token=tok-123; Path=/; Secure; HttpOnly"
            return self.reply(200, b"ok", {"Set-Cookie": cookie})
        if self.path == "/approve":
            return self.reply(302, b"", {"Location": "https://127.0.0.1:%d/signed" % TLS})
        self.reply(200, b"<html><head><title>posted</title></head><body>posted</body></html>")

    def do_OPTIONS(self):
        log.write(self.requestline + "\n" + str(self.headers))
        self.reply(403, b"")

    def reply(self, status, body, headers={}, kind="text/html"):
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        for k, v in headers.items():
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        global cached
        log.write(self.requestline + "\n" + str(self.headers))
        if self.path.startswith("/start?"):
            return self.reply(200, START.encode())
        if self.path == "/consent":
            return self.reply(200, CONSENT.replace("TLS_PORT", str(TLS)).encode())
        if self.path == "/sframe":
            return self.reply(200, FRAME)
        if self.path == "/xr":
            return self.reply(302, b"", {"Location": "http://127.0.0.1:%d/cors" % HTTP})
        if self.path == "/signed":
            cookie = "oauth_token=tok-456; Path=/; Secure; HttpOnly"
            return self.reply(200, b"<html><body>signed in</body></html>", {"Set-Cookie": cookie})
        if self.path == "/id":
            return self.reply(200, ID.replace("HTTP_PORT", str(HTTP)).encode())
        if self.path == "/worker":
            return self.reply(200, b"ok")
        if self.path in ("/so-xhr", "/so-fetch"):
            return self.reply(200, b"ok")
        if self.path in ("/so-img", "/xo-img"):
            return self.reply(200, GIF, kind="image/gif")
        if self.path == "/sbx":
            return self.reply(200, b"<script>fetch('/sbx-fetch').then(function(x) { return x.text() })"
                b".then(function(t) { console.log('identity sandboxed fetch ' + t) },"
                b" function(e) { console.log('identity sandboxed fetch failed ' + e) })</script>")
        if self.path == "/sbx-fetch":
            return self.reply(200, b"ok", {"Access-Control-Allow-Origin": "*"})
        if self.path == "/frame":
            return self.reply(200, b"<script>console.log('identity frame chrome ' + typeof window.chrome)</script>")
        if self.path.startswith("/fail?"):
            return self.reply(500, b"failed")
        wml = {"/wml": WML, "/wml2": WML2, "/wmlf": WMLF, "/wmle": WMLE}.get(self.path.split("?")[0])
        if wml:
            return self.reply(200, wml.replace("PORT", str(HTTP)).encode())
        if self.path == "/icept":
            return self.reply(200, ICEPT)
        if self.path == "/popups":
            return self.reply(200, POPUPS)
        if self.path == "/popup-msg":
            return self.reply(200, POPUP_MSG)
        if self.path == "/popup-interleaved":
            return self.reply(200, POPUP_INTERLEAVED)
        if self.path.startswith("/plain"):
            return self.reply(200, b"plain", kind="text/plain")
        if self.path == "/agreed":
            return self.reply(200, b"<html><body>agreed</body></html>")
        if self.path == "/cors":
            return self.reply(200, b"ok", {"Access-Control-Allow-Origin": "*"})
        if self.path in ("/find", "/secure"):
            return self.reply(200, FIND if self.path == "/find" else b"<html><body>secure</body></html>")
        if self.path == "/auth":
            if self.headers.get("Authorization") == "Basic dTpw":
                return self.reply(200, b"<html><body>authed</body></html>")
            return self.reply(401, b"", {"WWW-Authenticate": 'Basic realm="r"'})
        body, kind, extra = {"/page": PAGE, "/b": B, "/b2": B}.get(self.path), "text/html", {}
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "/tall")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if self.path == "/tall":
            body = b"<html><body style=margin:0><div id=t style=height:1500px;background:#0f0></div></body></html>"
        if self.path == "/cached":
            cached += 1
            body, kind, extra = str(cached).encode(), "text/plain", {"Cache-Control": "max-age=3600"}
        self.send_response(200 if body is not None else 404)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body or b"")))
        for k, v in extra.items():
            self.send_header(k, v)
        self.end_headers()
        if body:
            self.wfile.write(body)

    def log_message(self, *args):
        pass

server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
HTTP = server.server_address[1]
open(sys.argv[2], "w").write(str(HTTP))
# A TLS server with a self-signed certificate (the sweep run's certificate error).
tls = http.server.HTTPServer(("127.0.0.1", 0), Handler)
context = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
context.load_cert_chain(sys.argv[3], sys.argv[4])
tls.socket = context.wrap_socket(tls.socket, server_side=True)
TLS = tls.server_address[1]
open(sys.argv[5], "w").write(str(TLS))
threading.Thread(target=tls.serve_forever, daemon=True).start()
server.serve_forever()
EOF
openssl req -x509 -newkey rsa:2048 -nodes -days 1 -subj /CN=droiduin-test \
    -addext subjectAltName=IP:127.0.0.1 -keyout "$root/tls.key" -out "$root/tls.crt" 2> /dev/null
python3 -I "$root/server.py" "$PWD/$root/server.log" "$PWD/$root/port" \
    "$PWD/$root/tls.crt" "$PWD/$root/tls.key" "$PWD/$root/tls-port" &
pids="$pids $!"
i=0
until [ -s "$root/port" ] && [ -s "$root/tls-port" ]; do
    i=$((i + 1))
    [ $i -lt 100 ] || { echo "FAIL: no local HTTP server" >&2; exit 1; }
    sleep 0.05
done
server=http://127.0.0.1:$(cat "$root/port")/
tls=https://127.0.0.1:$(cat "$root/tls-port")/
# The apps reach the test's servers as other apps' (the host's own are out of their reach).
. tests/framework/app-server.sh
app_server "$(cat "$root/port")"
app_server "$(cat "$root/tls-port")"

# descendants <pid>: every process below <pid>, as "pid ppid".
descendants() {
    ps -e -o pid= -o ppid= | awk -v root="$1" '
        { parent[$1] = $2 }
        END { for (p in parent) { q = p; while (q in parent && q != root && q > 1) q = parent[q]
              if (q == root && p != root) print p, parent[p] } }'
}
# sandboxed_zygote <pid>: true if <pid> runs Chromium's sandboxed zygote command line.
sandboxed_zygote() {
    tr '\0' ' ' < "/proc/$1/cmdline" 2> /dev/null | grep -- '--type=zygote' | grep -qv -- '--no-zygote-sandbox'
}
# watch_renderers <pid> <out>: until <pid> exits, records the sandbox state of the Chromium
# renderers below it: pid, NoNewPrivs, Seccomp, PID namespace depth, first uid_map line.
# Renderers are forked by the zygote (which forks itself once) and keep its command line, so
# they are the sandboxed zygote's grandchildren.
watch_renderers() {
    while kill -0 "$1" 2> /dev/null; do
        descendants "$1" | while read -r p parent; do
            sandboxed_zygote "$p" && sandboxed_zygote "$parent" || continue
            grandparent=$(ps -o ppid= -p "$parent" | tr -d ' ')
            sandboxed_zygote "$grandparent" || continue
            awk -v pid="$p" -v map="$(head -1 "/proc/$p/uid_map" 2> /dev/null | tr -s ' ')" '
                /^NoNewPrivs:/ { n = $2 } /^Seccomp:/ { s = $2 } /^NSpid:/ { d = NF - 1 }
                END { if (n != "") print pid, "nnp=" n, "seccomp=" s, "pidns=" d, "uidmap=" map }' \
                "/proc/$p/status" 2> /dev/null
        done
        sleep 0.2
    done | sort -u > "$2"
}

# The page (CSS px = px at density 1, the WebView fills the window): red box at (0,0)-(100,100),
# link text at y 120..160, input at y 200..240, select at y 260..290 (its popup opens below).
# The context menu opens at the right click, items 48 px apart: Cut, Copy, Paste, Select all.
log=$root/cef.log
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: js 42 contentHeight>0=true$" 60000
wait 300
expect-pixel 50 50 #ff0000 4
expect-pixel 200 50 #ffffff 4
screenshot target/framework-tests/webview/page.png
click 40 140
wait-log "^D/WebTest: override https://example.invalid/next main=true gesture=true$" 10000
click 100 220
wait 200
type "hi"
wait-log "^D/WebTest: title typed:hi$" 10000
clipboard-set " pasted"
wait 300
keydown Control_L
key v
keyup Control_L
wait-log "^D/WebTest: title typed:hi pasted$" 10000
keydown Control_L
key a
key c
keyup Control_L
expect-clipboard "hi pasted"
clipboard-set "!"
wait 300
click 30 220 right
wait 500
screenshot target/framework-tests/webview/menu.png
expect-pixel 128 330 #eeedf4 8
expect-pixel 300 330 #ffffff 8
click 66 340
wait-log "^D/WebTest: title typed:!$" 10000
click 100 275
wait 500
screenshot target/framework-tests/webview/popup.png
expect-pixel 150 300 #1967d2 24
expect-pixel 150 345 #efefef 8
click 50 337
wait-log "^D/WebTest: title picked:b$" 10000
wait-log "^D/WebTest: bridge server storage on true$" 15000
wait-log "^D/WebTest: finished http://127.0.0.1:[0-9]*/page progress=100$" 10000
key Escape
wait-exit 15000
EOF
# A dead helper's Chromium singleton files, as an earlier sandbox leaves them: the lock names
# another host and a pid that exists (1, in every PID namespace), the socket a /tmp that is
# gone. The page must load anyway, with no "profile in use" (or its zenity dialog).
profile=$prefix/data/data/com.example.webview/app_webview
mkdir -p "$profile"
ln -s elsewhere-1 "$profile/SingletonLock"
ln -s /tmp/org.chromium.Chromium.gone/SingletonSocket "$profile/SingletonSocket"
ln -s 1234 "$profile/SingletonCookie"
DROIDUIN_AUDIO=null target/debug/wl-inject --renderer "${WEBVIEW_TEST_RENDERER:-pixman}" \
    --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" "$apk" &
inject=$!
watch_renderers $inject "$root/renderers"
wait $inject || fail "wl-inject failed" "$log"
check "$log" "page finished" '^D/WebTest: finished data progress=100$'
# Typing loaded a hidden https iframe with a user gesture: not a navigation the app hears of.
if grep -q '^D/WebTest: override https://example.invalid/frame' "$log"; then
    fail "a subframe's https load reached shouldOverrideUrlLoading" "$log"
fi
check "$log" "stale singleton removed" '^webview: removed a stale SingletonLock from the profile$'
if grep -q -e 'profile appears to be in use' -e zenity "$log"; then
    fail "Chromium refused the profile over stale singleton files" "$log"
fi
check "$log" "print adapter" '^D/WebTest: print magic=true pages=1 box=0 0 59[0-9.]* 84[0-9.]*$'
check "$log" "console" '^D/WebTest: console script ran$'
check "$log" "sandbox" "^webview: renderers run in Chromium's namespace sandbox$"
# JavaScript bridge: values both ways, on the JavaBridge thread; only annotated methods.
check "$log" "bridge call" '^D/WebTest: bridge hello hi js7 on JavaBridge background$'
check "$log" "unannotated method" '^D/WebTest: bridge secret undefined$'
check "$log" "Java exception" '^D/WebTest: bridge threw Java exception was raised during method invocation$'
check "$log" "DOM storage off" '^D/WebTest: bridge storage off true$'
check "$log" "bridge latency" '^D/WebTest: bridge rtt [0-9.]* us$'
# Cookies set before any WebView: the expired one is gone.
check "$log" "cookies" '^D/WebTest: cookie exp=1 sync=true$'
# The server saw the extra header and the cookie.
check "$root/server.log" "server request" '^GET /page HTTP/1.1$'
check "$root/server.log" "extra header" '^X-Droiduin-Test: yes$'
check "$root/server.log" "cookie header" '^Cookie: exp=1$'
# Renderers were sandboxed: no_new_privs, a seccomp filter, nested PID and user namespaces.
[ -s "$root/renderers" ] || fail "no renderer process seen" "$log"
sed 's/^/  renderer /' "$root/renderers"
if grep -v 'nnp=1 seccomp=2 pidns=[2-9]' "$root/renderers" | grep -q . ||
    grep -q 'uidmap= *0 0 4294967295' "$root/renderers"; then
    fail "a renderer runs unsandboxed" "$log"
fi
# The helper (and its Chromium children) exit with the app: none runs on this test's profile.
i=0
while pgrep -f "$prefix/data/data/com.example.webview/app_webview" > /dev/null; do
    i=$((i + 1))
    [ $i -lt 100 ] || fail "droiduin-webview outlived the app" "$log"
    sleep 0.1
done
grep -e '^I/WebView: ' -e '^D/WebTest: bridge rtt' "$log" | sed 's/^/  /'

# Two WebViews (MainActivity.Checks): each page sees only its own injected object (the bridge
# refusing a renderer that forges another view's id is crates/webview/tests/bridge.rs: a
# real page cannot choose the id); the page's cursor over A's input, link and blank space;
# a WebSocket from B connects (sandboxed renderers may reach the network); then, once B is
# clicked, the features built on DevTools methods, some of them experimental, so that a CEF
# update that changes them fails here: live font size, clearCache, onPause/onResume,
# pauseTimers, clearHistory.
log=$root/checks.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: bridge A sees" 60000
wait-log "^D/WebTest: bridge B sees" 30000
wait 300
cursor on
move 100 20
wait-log "^I/droiduin: cursor text$" 10000
move 20 80
wait-log "^I/droiduin: cursor pointer$" 10000
move 600 200
wait 500
click 600 540
wait-log "^D/WebTest: checks done$" 30000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" -J-Dwebtest.mode=checks "$apk" ||
    fail "wl-inject failed (checks)" "$log"
check "$log" "bridge isolation (A)" '^D/WebTest: bridge A sees a=object b=undefined$'
check "$log" "bridge isolation (B)" '^D/WebTest: bridge B sees a=undefined b=object$'
# The cursor: I-beam over the input, then the hand over the link, then the arrow.
cursors=$(grep '^I/droiduin: cursor ' "$log" | sed 's/^I.droiduin: cursor //' | tr '\n' ' ')
case "$cursors" in
    *"text pointer default"*) ;;
    *) fail "cursor: shapes were '$cursors', want 'text pointer default' in order" "$log" ;;
esac
check "$root/server.log" "WebSocket with a sandbox" '^GET /ws HTTP/1.1$'
check "$log" "live font size" '^D/WebTest: devtools font "31px"$'
check "$log" "cache filled" '^D/WebTest: devtools cache before 1 1$'
check "$log" "clearCache" '^D/WebTest: devtools cache after 2$'
check "$log" "onPause/onResume" '^D/WebTest: devtools visibility hidden visible$'
check "$log" "pauseTimers" '^D/WebTest: devtools timers paused=0 resumed=true$'
check "$log" "clearHistory" '^D/WebTest: devtools history 2 -> 1$'
if grep -q '^webview: DevTools call' "$log"; then
    fail "a DevTools method failed" "$log"
fi
if grep -q '^webview: bridge request refused' "$log"; then
    fail "the bridge refused a page's own view" "$log"
fi
echo "ok: webview checks (bridge isolation, cursor, WebSocket, DevTools methods, onPause)"

# The sweep (MainActivity.Sweep): find in page, dialogs, WebStorage.deleteOrigin,
# postWebMessage, zoom, the hit test of a click on a tel: link, postVisualStateCallback,
# postUrl, the session history, HTTP authentication, a certificate error and the page's
# certificate.
log=$root/sweep.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: sweep click$" 60000
click 20 20
wait-log "^D/WebTest: sweep done$" 30000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" "-J-Dwebtest.tls=$tls" -J-Dwebtest.mode=sweep "$apk" ||
    fail "wl-inject failed (sweep)" "$log"
check "$log" "findAddress" '^D/WebTest: sweep address 1600 Amphitheatre Parkway, Mountain View, CA 94043$'
check "$log" "findAllAsync" '^D/WebTest: sweep find 0 3$'
check "$log" "findNext" '^D/WebTest: sweep find 1 3$'
check "$log" "JS dialogs" '^D/WebTest: sweep dialogs alert:hi confirm:sure? prompt:name?/x -> "false,typed"$'
check "$log" "log: dialog" '^I/WebView: view [0-9]*: confirm dialog from [a-z]*:.*: asking the app$'
check "$log" "log: dialog answer" '^I/WebView: view [0-9]*: prompt dialog answered: ok$'
if grep '^I/WebView: view ' "$log" | grep -q -e 'sure' -e 'typed' -e 'name?'; then
    fail "a diagnostic line shows a dialog's text" "$log"
fi
check "$log" "deleteOrigin" '^D/WebTest: sweep storage "v" -> null$'
check "$log" "postWebMessage" '^D/WebTest: sweep message hello$'
check "$log" "zoomIn" '^D/WebTest: sweep zoom true 1.25 out=true$'
check "$log" "page scale" '^D/WebTest: sweep page scale 1.25$'
check "$log" "hit test" '^D/WebTest: sweep hit 2 5551234$'
check "$log" "visual state" '^D/WebTest: sweep visual 7$'
check "$root/server.log" "postUrl" '^body a=1&b=two$'
check "$log" "history" '^D/WebTest: sweep history 2 1 /find /post posted back2=false$'
check "$log" "HTTP auth" '^D/WebTest: sweep auth 127.0.0.1 r first=true$'
check "$root/server.log" "credentials" '^Authorization: Basic dTpw$'
check "$log" "certificate error" '^D/WebTest: sweep ssl error 3 droiduin-test$'
check "$log" "certificate" '^D/WebTest: sweep certificate droiduin-test$'
if grep -q -e 'NotImplemented' -e '^webview: DevTools call' "$log"; then
    fail "sweep: NotImplemented or a failed DevTools method" "$log"
fi
echo "ok: webview sweep (find, dialogs, storage, messages, zoom, hit test, POST, history, auth, TLS)"

# What a page sees of the WebView (MainActivity.Identity), as on Android: the user agent with
# Android WebView's client hints (navigator.userAgentData, in a worker too, and Sec-CH-UA*) in
# the first document and on every request from the first navigation on (a worker's too), no
# window.chrome (in a subframe too) and no extension scripts, X-Requested-With where CORS never
# checks it (on a cross-origin fetch it would make a preflight the server may refuse),
# and no browser sign-in headers; then an HttpOnly Secure cookie set by a button's response,
# read back with getCookie in onPageFinished as apps that sign in through a WebView do, after
# the page's pushState and fragment change (doUpdateVisitedHistory, onPageFinished for the
# fragment only) and on the next page.
log=$root/identity.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: identity ready$" 60000
wait-log "^D/WebTest: identity finished /id " 10000
wait-log "^D/WebTest: identity frame chrome " 10000
wait 300
click 640 50
wait-log "^D/WebTest: identity done$" 15000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.tls=$tls" -J-Dwebtest.mode=identity "$apk" ||
    fail "wl-inject failed (identity)" "$log"
ua=$(sed -n 's/^D.WebTest: identity default ua //p' "$log")
case "$ua" in
    "Mozilla/5.0 (Linux; Android "*"; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/"*" Mobile Safari/537.36") ;;
    *) fail "default user agent '$ua' is not Android WebView's" "$log" ;;
esac
[ "$(sed -n 's/^D.WebTest: identity ua //p' "$log")" = "$ua" ] ||
    fail "the page's user agent is not the default one" "$log"
check "$log" "userAgentData" '^D/WebTest: identity uad {"brands":\[.*{"brand":"Android WebView","version":"[0-9]*"}.*\],"mobile":true,"platform":"Android"}$'
check "$log" "high-entropy hints" '"formFactors":\["Mobile"\],"fullVersionList":\[.*"Android WebView".*"model":"[^"][^"]*","platform":"Android","platformVersion":"[0-9]*\.[0-9]*\.[0-9]*"'
check "$log" "worker" '^D/WebTest: identity worker Mozilla/5.0 (Linux; Android .* platform=Android$'
check "$log" "no window.chrome" '^D/WebTest: identity chrome undefined$'
check "$log" "no window.chrome in a subframe" '^D/WebTest: identity frame chrome undefined$'
check "$log" "no extension nodes" '^D/WebTest: identity extension nodes 0$'
if grep -q '^D/WebTest: identity extension console' "$log"; then
    fail "an extension's script ran in the page" "$log"
fi
check "$log" "cross-origin fetch" '^D/WebTest: identity cors ok$'
check "$log" "same-origin XHR" '^D/WebTest: identity same-origin xhr 200$'
check "$log" "same-origin fetch" '^D/WebTest: identity same-origin fetch 200$'
check "$log" "same-origin image" '^D/WebTest: identity same-origin image 1$'
check "$log" "cross-origin image" '^D/WebTest: identity cross-origin image 1$'
check "$log" "sandboxed frame's fetch" '^D/WebTest: identity sandboxed fetch ok$'
check "$root/server.log" "Sec-CH-UA" '^sec-ch-ua: .*"Android WebView";v="[0-9]*"'
check "$root/server.log" "Sec-CH-UA-Mobile" '^sec-ch-ua-mobile: ?1$'
check "$root/server.log" "Sec-CH-UA-Platform" '^sec-ch-ua-platform: "Android"$'
# From the first request on: the view's first navigation went out only once the renderer had
# the overrides, and every request (that navigation, its XHR and fetches, the frame, the
# worker's fetch) carried Android WebView's user agent and platform hint, never Chromium's own.
awk '/^I\/WebView: view 1: ready: overrides applied in [0-9]* ms$/ { ready = 1 }
     /^I\/WebView: view 1: navigate / { exit !ready }' "$log" ||
    fail "the first navigation went out before the overrides were applied" "$log"
check "$root/server.log" "worker's fetch" '^GET /worker '
bad=$(awk -v ua="$ua" '/^(GET|POST|OPTIONS) /{r=$1" "$2}
    /^User-Agent: /{ if (substr($0, 13) != ua) print r }
    /^sec-ch-ua-platform: /{ if ($2 != "\"Android\"") print r }' "$root/server.log" | sort -u | tr '\n' ',')
[ -z "$bad" ] || fail "requests without Android WebView's identity: $bad" "$log"
# Which requests carried X-Requested-With: the navigations (a sandboxed frame's too) and the
# same-origin image, and Chromium's own favicon request, when it makes one; not the
# cross-origin image (CEF does not tell no-cors from a crossorigin one), the cross-origin
# fetch, the sandboxed frame's fetch (from an opaque origin), nor same-origin XHR and fetch
# (one that redirects to another origin would need a preflight for it: the sign-in run's).
sent=$(awk '/^(GET|POST|OPTIONS) /{r=$1" "$2} /^X-Requested-With: /{print r, $2}' "$root/server.log" |
    grep -v '^GET /favicon.ico ' | sort -u | tr '\n' ',')
want="GET /agreed com.example.webview,GET /frame com.example.webview,GET /id com.example.webview,\
GET /sbx com.example.webview,GET /so-img com.example.webview,"
[ "$sent" = "$want" ] ||
    fail "X-Requested-With went with: $sent" "$log"
if grep -q -e '^OPTIONS' -e '^X-Chrome-' "$root/server.log"; then
    fail "a preflight or a Chrome sign-in header reached the server" "$log"
fi
check "$log" "getCookie" '^D/WebTest: identity finished /agreed cookies oauth_token=tok-123$'
check "$log" "HttpOnly cookie" '^D/WebTest: identity found oauth_token=tok-123 of 1$'
check "$log" "hidden from the page" '^D/WebTest: identity document.cookie ""$'
# The page's pushState and fragment change, as Android's WebView reports them: no
# onPageStarted, doUpdateVisitedHistory for both, onPageFinished for the fragment only.
check "$log" "visited (new document)" '^D/WebTest: identity visited /id reload false getUrl same$'
check "$log" "visited (pushState)" '^D/WebTest: identity visited /pushed reload false getUrl same$'
check "$log" "visited (fragment)" '^D/WebTest: identity visited /pushed#consent reload false getUrl same$'
if grep -q -e '^D/WebTest: identity started /pushed' -e '^D/WebTest: identity finished /pushed cookies' "$log"; then
    fail "onPageStarted, or onPageFinished for pushState, within the document" "$log"
fi
check "$log" "fragment onPageFinished" '^D/WebTest: identity finished /pushed#consent cookies oauth_token=tok-123$'
check "$log" "fragment getUrl" '^D/WebTest: identity fragment getUrl same back true$'
check "$log" "log: pushState" '^I/WebView: view 1: same-document https://127.0.0.1:[0-9]*/pushed$'
check "$log" "log: fragment" '^I/WebView: view 1: same-document https://127.0.0.1:[0-9]*/pushed (fragment)$'
check "$log" "XHR status" '^D/WebTest: identity xhr 500$'
check "$log" "log: failed XHR" '^I/WebView: view 1: xhr GET https://127.0.0.1:[0-9]*/fail HTTP 500 (an HTTP error)$'
check "$log" "log: fetch sent" '^I/WebView: view 1: xhr POST https://127.0.0.1:[0-9]*/agree sent$'
check "$log" "log: fetch" '^I/WebView: view 1: xhr POST https://127.0.0.1:[0-9]*/agree HTTP 200$'
check "$log" "log: cookie names" '^I/WebView: view 1: xhr https://127.0.0.1:[0-9]*/agree sets cookies oauth_token$'
if grep '^I/WebView: view ' "$log" | grep -q -e 's3cr3t' -e 'tok-' -e '?'; then
    fail "a diagnostic line shows a query or a cookie value" "$log"
fi
if grep '^I/WebView: view ' "$log" | grep -q -e ' image ' -e ' script ' -e ' stylesheet '; then
    fail "a successful subresource was logged" "$log"
fi
echo "ok: webview identity (Android user agent and client hints, X-Requested-With, no window.chrome or extensions, HttpOnly cookie, same-document navigations, subresource log)"

# How a page without styles of its own looks (MainActivity.Look), as in Android's WebView at
# the same density (2: CSS px = dp): Android's WebSettings defaults; the generic families
# resolve to the bundled fonts as Android's do (sans-serif, the default, and its alias Arial
# to Roboto at Android's own text widths, regular and bold; monospace, <pre>'s 13 px, to
# Droid Sans Mono), devicePixelRatio is the density from the first script on, a
# viewport-less page is as wide as the view, scrollbars take no width, the background is
# white; a WebView with a dark theme gets prefers-color-scheme: dark and, with algorithmic
# darkening allowed, a darkened page (Blink's #121212 for white).
log=$root/look.log
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: look done$" 60000
wait 500
expect-pixel 1200 400 #ffffff 0
expect-pixel 1200 700 #121212 4
screenshot target/framework-tests/webview/look.png
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" DROIDUIN_DENSITY_FACTOR=2 \
    target/debug/droiduin run --framework target/framework -J-Dwebtest.mode=look "$apk" ||
    fail "wl-inject failed (look)" "$log"
check "$log" "WebSettings defaults" '^D/WebTest: look settings standard=sans-serif sans=sans-serif serif=serif fixed=monospace cursive=cursive fantasy=fantasy size=16 fixedSize=13 min=8 minLogical=8 textZoom=100 wideViewPort=false overview=false algorithmicDarkening=false$'
# width <id>: the page's width of the sample in family <id>; android <name>: Android's.
width() { sed -n "s/^D.WebTest: look font $1 .* width=//p" "$log"; }
android() { sed -n "s/^D.WebTest: look android $1 //p" "$log"; }
# same <what> <page width> <Android width>: within 0.1 px.
same() {
    awk -v a="$2" -v b="$3" 'BEGIN { d = a - b; exit !(a != "" && b != "" && d < 0.1 && d > -0.1) }' ||
        fail "$1: the page's text is $2 px wide, Android's $3 px" "$log"
}
for id in standard sans arial; do same "$id (Roboto)" "$(width $id)" "$(android sans)"; done
same "bold (Roboto)" "$(width bold)" "$(android bold)"
for id in mono pre; do same "$id (Droid Sans Mono)" "$(width $id)" "$(android mono)"; done
[ "$(width serif)" != "$(width sans)" ] || fail "serif text is set in the sans-serif font" "$log"
check "$log" "default size" '^D/WebTest: look font standard family=sans-serif size=16px weight=400 '
check "$log" "<pre>" '^D/WebTest: look font pre family=monospace size=13px weight=400 '
check "$log" "devicePixelRatio from the start" '^D/WebTest: look early dpr 2$'
check "$log" "viewport and scrollbars" '^D/WebTest: look dpr 2 inner 640x260 client 640 scrollbar 0 '
check "$log" "light theme" '^D/WebTest: look background rgba(0, 0, 0, 0) color rgb(0, 0, 0) dark false$'
check "$log" "dark theme" '^D/WebTest: look dark scheme true$'
echo "ok: webview look (WebSettings defaults, Android's fonts, devicePixelRatio, viewport, no scrollbar width, the theme's color scheme, algorithmic darkening)"

# A canvas game (MainActivity.Taps) set up as Cocos Creator 2 sets up its input: under
# Android's user agent it ignores mouse events and listens for touches only when the page has
# touch events (document.documentElement.ontouchstart). Android's WebView always has them (a
# phone's touchscreen), with navigator.maxTouchPoints, pointer: coarse and hover: none;
# desktop Chromium without a touchscreen has none of it, so a tap reached no such game. A
# click (a finger) is the engine's tap; a right click is still a mouse.
log=$root/taps.log
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: taps ready$" 60000
wait 300
click 640 360
wait-log "^D/WebTest: taps tap 640,360$" 10000
click 640 360 right
wait-log "^D/WebTest: taps pointer mouse$" 10000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    -J-Dwebtest.mode=taps "$apk" ||
    fail "wl-inject failed (taps)" "$log"
check "$log" "a touchscreen" '^D/WebTest: taps detect touch=true maxTouchPoints=5 coarse=true anyCoarse=true hoverNone=true anyHoverNone=true$'
check "$log" "the click as a touch" '^D/WebTest: taps pointer touch$'
echo "ok: webview taps (a touchscreen as on Android, a canvas game's touches, the mouse a mouse)"

# A sign-in flow (MainActivity.SignIn) set up as Aurora Store sets up Google's, across two
# sites (127.0.0.1 over TLS, localhost): no credential or permission API leaves a page waiting
# (no FedCM and no WebAuthn, as on Android: a WebAuthn request is declined at once); "I agree"
# calls window.open, which without multiple windows loads in the same WebView and returns its
# window; the next page's cross-site frame sees Android's
# user agent, client hints and no window.chrome, and gets the third-party cookie; a same-origin
# fetch that redirects cross-origin works (no preflight); a target=_blank form POSTs in place
# and its 302 to the other site sets an HttpOnly cookie that getCookie reads; an unknown scheme
# fails with onReceivedError; with multiple windows on, window.open reaches onCreateWindow and
# the app's new WebView loads it. The helper's I/WebView lines show each step without
# queries or fragments.
log=$root/signin.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: signin ready$" 60000
wait 300
click 640 50
wait-log "^D/WebTest: signin consent ready$" 20000
wait 300
click 640 50
wait-log "^D/WebTest: signin armed$" 20000
click 640 300
wait-log "^D/WebTest: signin done$" 20000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.tls=$tls" "-J-Dwebtest.consent=http://localhost:$(cat "$root/port")/" \
    -J-Dwebtest.mode=signin "$apk" ||
    fail "wl-inject failed (signin)" "$log"
check "$log" "no FedCM" '^D/WebTest: signin apis credentials=object .* identity=undefined '
check "$log" "FedCM request" '^D/WebTest: signin probe fedcm rejected NotSupportedError$'
# No WebAuthn, as Android's WebView without the app's opt-in: no PublicKeyCredential, and a
# request made anyway is declined at once (Chromium's own would never settle here: no dialog).
check "$log" "no WebAuthn" '^D/WebTest: signin apis credentials=object publickey=undefined '
check "$log" "no platform authenticator check" '^D/WebTest: signin probe uvpaa threw ReferenceError$'
check "$log" "WebAuthn get" '^D/WebTest: signin probe webauthn rejected NotAllowedError$'
check "$log" "WebAuthn create" '^D/WebTest: signin probe webauthn-create rejected NotAllowedError$'
check "$log" "WebAuthn get (valid RP ID)" '^D/WebTest: signin consent webauthn rejected NotAllowedError$'
check "$log" "other credential requests" '^D/WebTest: signin probe password resolved null$'
check "$log" "native credential methods" '^D/WebTest: signin credentials natives get true,create true$'
if grep -q '^D/WebTest: signin probe .* pending$' "$log"; then
    fail "a credential or permission API never settled" "$log"
fi
check "$log" "window.open in place" '^D/WebTest: signin open returned this window$'
check "$log" "redirected fetch" '^D/WebTest: signin redirected fetch ok$'
check "$log" "cross-site frame user agent" '^D/WebTest: signin frame ua Mozilla/5.0 (Linux; Android .*; wv) '
check "$log" "cross-site frame client hints" '^D/WebTest: signin frame uad Android mobile=true$'
check "$log" "cross-site frame window.chrome" '^D/WebTest: signin frame chrome undefined$'
check "$log" "third-party cookie" '^D/WebTest: signin frame cookie true$'
check "$root/server.log" "form POST in place" '^body consent=yes$'
check "$log" "cookie after the POST redirect" '^D/WebTest: signin cookie true$'
check "$log" "unknown scheme" '^D/WebTest: signin error -10 droiduintest main=true$'
check "$log" "onCreateWindow" '^D/WebTest: signin create window dialog=true gesture=true$'
check "$log" "new WebView loads the window" '^D/WebTest: signin popup finished /find$'
if grep -q '^OPTIONS' "$root/server.log"; then
    fail "a preflight reached the server" "$log"
fi
# The helper's diagnostics.
check "$log" "log: navigation" '^I/WebView: view 1: navigate GET http://localhost:[0-9]*/consent (user gesture)$'
check "$log" "log: POST" '^I/WebView: view 1: navigate POST http://localhost:[0-9]*/approve (user gesture)$'
check "$log" "log: redirect" '^I/WebView: view 1: redirect to GET https://127.0.0.1:[0-9]*/signed (user gesture)$'
check "$log" "log: commit" '^I/WebView: view 1: commit https://127.0.0.1:[0-9]*/signed$'
check "$log" "log: finish" '^I/WebView: view 1: finish https://127.0.0.1:[0-9]*/signed HTTP 200$'
check "$log" "log: navigation cookies" '^I/WebView: view 1: navigation https://127.0.0.1:[0-9]*/signed sets cookies oauth_token$'
check "$log" "log: load error" '^I/WebView: view 1: load error -302 ERR_UNKNOWN_URL_SCHEME droiduintest://callback/done (main frame)$'
check "$log" "log: new window" '^I/WebView: view 1: new window https://127.0.0.1:[0-9]*/find (disposition 5, user gesture): asking the app (onCreateWindow)$'
if grep '^I/WebView: view ' "$log" | grep -q -e 's3cr3t' -e 'consent=' -e 'tok-' -e '?'; then
    fail "a diagnostic line shows a query or a cookie value" "$log"
fi
echo "ok: webview sign-in flow (window.open in place, cross-site frame, POST redirect cookie, unknown scheme, onCreateWindow)"

# Native CEF popups (MainActivity.Popups): popup messaging its opener with addJavascriptInterface,
# domStorageEnabled=false, shouldInterceptRequest and window.close(); a declined popup closes and
# never reaches the server; a blank window.open('') popup is claimed; and an unrelated WebView
# created while a popup is pending does not steal it; and a popup claimed late keeps what it
# painted and asked before (its frames and dialogs wait for the claim).
log=$root/popups.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: popups ready$" 60000
wait 300
click 640 30
wait-log "^D/WebTest: popups closed stage=1$" 20000
click 640 90
wait-log "^D/WebTest: popups declined closed$" 10000
click 640 150
wait-log "^D/WebTest: popups closed stage=3$" 20000
click 640 210
wait-log "^D/WebTest: popups closed stage=4$" 20000
wait-log "^D/WebTest: popups bystander finished data$" 10000
click 640 270
wait-log "^D/WebTest: popups late alert returned$" 20000
expect-pixel 640 400 #00ff00 4 5000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" -J-Dwebtest.mode=popups "$apk" ||
    fail "wl-inject failed (popups)" "$log"
check "$log" "popup opener, bridge, storage, intercept" \
    '^D/WebTest: popups msg stage1 bridge=pong:ok storageOff=true ic=yes$'
check "$log" "popup shouldInterceptRequest" '^D/WebTest: popups intercepted /popup-sub.js$'
check "$log" "declined popup" '^D/WebTest: popups declined closed$'
check "$log" "blank popup" '^D/WebTest: popups msg blank bridge=pong:blank storageOff=true$'
check "$log" "interleaved popup" '^D/WebTest: popups msg stage4 ok$'
check "$log" "dialog before the claim" '^D/WebTest: popups alert stage=5 early$'
if grep -q '^GET /popup-declined ' "$root/server.log"; then
    fail "a declined popup reached the server" "$log"
fi
if grep -q '^GET /popup-sub.js ' "$root/server.log"; then
    fail "an intercepted popup subresource reached the server" "$log"
fi
if grep -q '^webview: bridge request refused' "$log"; then
    fail "the bridge refused a popup's own view" "$log"
fi
echo "ok: webview popups (opener messaging, bridge, DOM storage, intercept, decline, blank, interleaved, late claim)"

# Without user namespaces (pretended): no sandbox, so the server's page is refused with an
# error page and a load error; the app's own page and the bridge still work.
log=$root/nosandbox.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: error -1 http://127.0.0.1:[0-9]*/page$" 60000
wait-log "^D/WebTest: title Webpage not available$" 10000
wait-log "^D/WebTest: console ws closed" 10000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null DROIDUIN_WEBVIEW_ASSUME_NO_USERNS=1 target/debug/wl-inject --log "$log" \
    --script "$root/steps" -- env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" -J-Dwebtest.mode=blocked "$apk" ||
    fail "wl-inject failed (no sandbox)" "$log"
check "$log" "no sandbox" "^webview: Chromium's sandbox is unavailable (user namespaces assumed unavailable"
check "$log" "refused" '^webview: refusing remote content without a renderer sandbox: http://127.0.0.1:[0-9]*/page$'
check "$log" "bridge without sandbox" '^D/WebTest: bridge hello hi js7 on JavaBridge background$'
# WebSockets bypass the request handler: the host resolver refuses them.
check "$log" "WebSocket refused" '^D/WebTest: console ws closed 1006$'
if grep -q '^GET /page' "$root/server.log"; then
    fail "the server's page loaded without a sandbox" "$log"
fi
if grep -q '^GET /ws' "$root/server.log"; then
    fail "a WebSocket connected without a sandbox" "$log"
fi
echo "ok: webview with CEF $version"

# WRAP_CONTENT in a ScrollView (MainActivity.wrap): the view's height follows the page's,
# onPageFinished fires for a page reached through a redirect, and the helper survives the
# activity finishing.
log=$root/wrap.log
cat > "$root/steps" <<'EOF2'
wait-log "^D/WebTest: wrap done$" 60000
wait-exit 15000
EOF2
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" -J-Dwebtest.mode=wrap "$apk" ||
    fail "wl-inject failed (wrap)" "$log"
check "$log" "redirect finished" '^D/WebTest: wrap finished http://127.0.0.1:[0-9]*/tall$'
check "$log" "wrap height" '^D/WebTest: wrap height 1500 content 1500$'
check "$log" "wrap height after growing" '^D/WebTest: wrap height 2000 content 2000$'
if grep -q -e '^webview: bad message' -e '^webview: droiduin-webview exited: .*status(139)' "$log"; then
    fail "droiduin-webview crashed (wrap)" "$log"
fi
echo "ok: webview WRAP_CONTENT"

# Recovery (MainActivity -> Recover): see the header. The helper stopped and killed is this
# run's own (a descendant of the wl-inject process started here).
log=$root/recover.log
: > "$log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: recover ready$" 60000
wait 1500
expect-pixel 50 150 #ff0000 4
click 640 50
wait-log "^D/WebTest: recover clicked [0-9]*$" 1000
wait-log "^D/WebTest: recover cookie main [0-9]*$" 15000
wait-log "^D/WebTest: recover finished 2$" 60000
wait 1000
expect-pixel 50 150 #ff0000 4
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    -J-Dwebtest.mode=recover "$apk" &
inject=$!
pids="$pids $inject"
# await <regex>: until the run's log has a matching line (60 s, or the run ended).
await() {
    i=0
    until grep -q "$1" "$log"; do
        i=$((i + 1))
        [ $i -lt 1200 ] && kill -0 $inject 2> /dev/null || fail "recover: no line matches $1" "$log"
        sleep 0.05
    done
}
await '^D/WebTest: recover ready$'
# The browser process: below this run's wl-inject, started with --fd (its children have --type).
helper=$(descendants $inject | while read -r p _; do
    tr '\0' ' ' < "/proc/$p/cmdline" 2> /dev/null | grep -q '^[^ ]*droiduin-webview --fd ' && echo "$p"
done | head -1)
[ -n "$helper" ] || fail "recover: no droiduin-webview below this run" "$log"
kill -STOP "$helper"
pids="$pids $helper"
await '^D/WebTest: recover cookie main '
kill -KILL "$helper"
wait $inject || fail "wl-inject failed (recover)" "$log"
check "$log" "starter thread" '^D/WebTest: recover helper started off the main thread$'
check "$log" "onRenderProcessGone" '^D/WebTest: recover gone crash=true$'
check "$log" "restart" '^W/WebView: Chromium stopped: droiduin-webview exited; restarting it$'
[ "$(grep -c '^webview: started droiduin-webview' "$log")" = 2 ] ||
    fail "recover: want two helper starts (it outlives its starter thread, then one restart)" "$log"
clicked=$(sed -n 's/^D.WebTest: recover clicked //p' "$log")
background=$(sed -n 's/^D.WebTest: recover cookie background //p' "$log")
main=$(sed -n 's/^D.WebTest: recover cookie main //p' "$log")
[ "$main" -lt 500 ] || fail "recover: getCookie on the main thread took $main ms with a hung helper" "$log"
if grep -q -e 'not responding' -e 'main thread busy' "$log"; then
    fail "recover: the main thread blocked on the hung helper" "$log"
fi
echo "ok: webview recovery (hung helper: click $clicked ms, getCookie $background ms then $main ms; killed: page back)"

# Cookie order (MainActivity -> Cookies): see the header. The helper starts 4 s late, longer
# than a ready helper gets to answer: droiduin runs from a copy beside a script that waits,
# then runs the real helper.
late=$root/late
mkdir -p "$late"
ln -f target/debug/droiduin "$late/droiduin" 2> /dev/null || cp target/debug/droiduin "$late/"
ln -f target/debug/droiduin-webview "$late/droiduin-webview.real" 2> /dev/null ||
    cp target/debug/droiduin-webview "$late/droiduin-webview.real"
printf '#!/bin/sh\nsleep 4\nexec "${0%%/*}/droiduin-webview.real" "$@"\n' > "$late/droiduin-webview"
chmod +x "$late/droiduin-webview"
log=$root/cookies.log
DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" timeout 120 "$late/droiduin" run \
    --framework target/framework -J-Ddroiduin.headless=1 -J-Dwebtest.mode=cookies "$apk" \
    > "$log" 2>&1 || fail "droiduin run exited nonzero (cookies)" "$log"
check "$log" "set then get, while starting" '^D/WebTest: cookies pairs 20/20$'
check "$log" "removeAllCookies then hasCookies" '^D/WebTest: cookies removed has=false$'
check "$log" "setCookie then hasCookies" '^D/WebTest: cookies set has=true$'
check "$log" "setCookie without a scheme" '^D/WebTest: cookies bare get=again=1; bare=1$'
check "$log" "setCookie callback without a scheme" '^D/WebTest: cookies bare callback true$'
check "$log" "removeAllCookies callback after the removal" '^D/WebTest: cookies callback true has=false$'
if grep -q -e 'no answer to a cookie request' -e 'Exception' -e 'FATAL' "$log"; then
    fail "a cookie request timed out or an exception was logged" "$log"
fi
echo "ok: webview cookie order (helper started 4 s late)"

# A restarted main process (MainActivity -> Restart): the first main process shows a page and
# ends itself with Process.killProcess(myPid()), and :phoenix starts it again, as apps restart
# after an update or a first-run setup. Everything of the first process's WebView (its
# launcher, the helper and the helper's Chromium processes, noted by pid and start time
# below the test's own wl-inject) is gone by the time the second process's page has
# finished, and that page loads: the profile is not "in use by another process".
log=$root/restart.log
files=$prefix/data/data/com.example.webview/files
rm -f "$files/go" "$files/restarted"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: restart second finished$" 120000
wait-exit 60000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    -J-Dwebtest.mode=restart "$apk" &
inject=$!
pids="$pids $inject"
# await <regex>: until the run's log has a matching line (60 s, or the run ended).
await() {
    i=0
    until grep -q "$1" "$log"; do
        i=$((i + 1))
        [ $i -lt 600 ] && kill -0 $inject 2> /dev/null || fail "restart: no line matches $1" "$log"
        sleep 0.1
    done
}
# started <pid>: the process's start time (field 22 of its stat), empty once it is gone.
started() {
    sed 's/.*) //' "/proc/$1/stat" 2> /dev/null | cut -d' ' -f20
}
await '^D/WebTest: restart first finished$'
helper=$(descendants $inject | while read -r p parent; do
    if tr '\0' ' ' < "/proc/$p/cmdline" 2> /dev/null | grep -q 'droiduin-webview --fd '; then
        echo "$p"
    fi
done)
[ "$(echo "$helper" | wc -w)" = 1 ] || fail "restart: want one helper, found '$helper'" "$log"
first=
for p in $(ps -o ppid= -p "$helper") $helper $(descendants "$helper" | cut -d' ' -f1); do
    t=$(started "$p")
    [ -z "$t" ] || first="$first $p:$t"
done
: > "$files/go"
await '^D/WebTest: restart second finished$'
for pt in $first; do
    [ "$(started "${pt%:*}")" != "${pt#*:}" ] ||
        fail "restart: process ${pt%:*} of the first process's WebView outlived it" "$log"
done
: > "$files/go"
wait $inject || fail "wl-inject failed (restart)" "$log"
if grep -q -e 'in use by' -e 'Chromium stopped' -e 'FATAL' "$log"; then
    fail "restart: the second process's WebView did not start cleanly" "$log"
fi
echo "ok: webview after a main process restart ($(echo $first | wc -w) processes of the first one's WebView gone)"

# JavaScript turned on and off on a live WebView (MainActivity -> Scripts): evaluateJavascript
# first, while JavaScript is still off, then on and a load: the page's inline script runs;
# then off and a reload: it does not, the page's <noscript> box shows, and evaluateJavascript
# answers "null" as Android's does with JavaScript off.
log=$root/scripts.log
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: scripts done$" 60000
wait-log "^I/WebView: Frame " 30000
wait 300
expect-pixel 640 360 #ff0000 0
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    -J-Dwebtest.mode=scripts "$apk" || fail "wl-inject failed (scripts)" "$log"
check "$log" "evaluateJavascript with JavaScript off" '^D/WebTest: scripts early null$'
check "$log" "JavaScript turned on after the browser exists" '^D/WebTest: scripts first title=script$'
check "$log" "a render process client is accepted" '^D/WebTest: scripts render client=true$'
check "$log" "JavaScript turned off, then a reload" '^D/WebTest: scripts reload title=noscript$'
check "$log" "evaluateJavascript after turning it off" '^D/WebTest: scripts late null$'
echo "ok: webview JavaScript setting on a live WebView"

# shouldInterceptRequest (MainActivity -> Intercept): a page at appassets.androidplatform.net
# served wholly by the app as WebViewAssetLoader does (its script, an image, a fetch with the
# app's status and header, a response without data, a streamed 3 MiB body), on background
# threads, with the request's referrer; then a server page whose script the app serves
# through the deprecated overload while what it returns null for loads from the server; then
# a WebView whose client does not override it, which is never asked (no diagnostic line for
# its fetches, and its script comes from the server). Prints the fetch round trip with the
# app asked (and returning null) and without.
log=$root/intercept.log
: > "$root/server.log"
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: intercept done$" 90000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" -J-Dwebtest.mode=intercept "$apk" ||
    fail "wl-inject failed (intercept)" "$log"
assets='https://appassets.androidplatform.net/assets'
check "$log" "the page asked, off the main thread" \
    '^D/WebTest: intercept asked index.html main=true method=GET background=true referer=null$'
check "$log" "its script, with the referrer" \
    "^D/WebTest: intercept asked app.js main=false method=GET background=true referer=$assets/index.html$"
check "$log" "the app's script ran" '^D/WebTest: intercept page script ran$'
check "$log" "the app's image" '^D/WebTest: intercept page image 2x3$'
check "$log" "the app's status, reason and header" \
    '^D/WebTest: intercept page fetch 201 Created x-test=yes type=application/json.* body={"ok":true}$'
check "$log" "a response without data" '^D/WebTest: intercept page missing 404$'
check "$log" "a streamed body" '^D/WebTest: intercept page big 3145728$'
check "$log" "the deprecated overload, off the main thread" '^D/WebTest: intercept deprecated background=true$'
check "$log" "a subresource the app serves" '^D/WebTest: intercept page sub intercepted$'
check "$log" "null loads from the network" '^D/WebTest: intercept page plain plain$'
check "$log" "a client without the override" '^D/WebTest: intercept b page plain plain$'
asked=$(grep -c 'shouldInterceptRequest http://127.0.0.1:[0-9]*/plain: null$' "$log" || true)
[ "$asked" = 101 ] || fail "intercept: want 101 /plain requests offered (A's only), got $asked" "$log"
[ "$(grep -c '^GET /icept.js ' "$root/server.log")" = 1 ] ||
    fail "intercept: /icept.js must reach the server once (B's), not for A" "$log"
[ "$(grep -c '^GET /plain' "$root/server.log")" = 202 ] ||
    fail "intercept: every /plain fetch of both views reaches the server" "$log"
if grep -q -e 'Exception' -e 'FATAL' "$log"; then
    fail "intercept: an exception was logged" "$log"
fi
asked_ms=$(sed -n 's/^D.WebTest: intercept page bench //p' "$log")
plain_ms=$(sed -n 's/^D.WebTest: intercept b page bench //p' "$log")
echo "ok: webview shouldInterceptRequest (fetch round trip: $asked_ms ms asked and null, $plain_ms ms not asked)"

# Web message listeners (MainActivity -> Listeners): a page gets the objects of the listeners
# whose rules allow its origin, and the app hears each message with the origin of the frame
# that sent it: an iframe of another site never counts as the page around it, nor a sandboxed
# one. (That the browser process checks the origin a renderer names is web_message.rs's own
# test: a real page cannot choose it.) Messages posted by a page's first script all arrive;
# replies reach the document that asked, never the one loaded in its place.
log=$root/listeners.log
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: listeners page second heard re second$" 90000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    "-J-Dwebtest.server=$server" -J-Dwebtest.mode=listeners "$apk" ||
    fail "wl-inject failed (listeners)" "$log"
own=${server%/}
check "$log" "the feature" '^D/WebTest: listeners supported=true$'
check "$log" "the page's objects" '^D/WebTest: listeners page main sees app=object any=object other=undefined$'
check "$log" "another site's frame" '^D/WebTest: listeners page cross sees app=undefined any=object other=undefined$'
check "$log" "a sandboxed frame" '^D/WebTest: listeners page sandboxed sees app=undefined any=object other=undefined$'
check "$log" "a srcdoc frame" '^D/WebTest: listeners page srcdoc sees app=object any=object other=undefined$'
check "$log" "the page's message" "^D/WebTest: listeners got app main from $own main=true$"
check "$log" "a message after the load" "^D/WebTest: listeners got any loaded from $own main=true$"
check "$log" "the other site's message" \
    "^D/WebTest: listeners got any cross from http://localhost:[0-9]* main=false$"
check "$log" "the sandboxed message" '^D/WebTest: listeners got any sandboxed from null main=false$'
check "$log" "the srcdoc message" "^D/WebTest: listeners got app srcdoc from $own main=false$"
check "$log" "messages of first scripts" '^D/WebTest: listeners early 40$'
check "$log" "onmessage" '^D/WebTest: listeners page reply re main$'
check "$log" "addEventListener" '^D/WebTest: listeners page listener re main$'
check "$log" "only strings" '^D/WebTest: listeners page object TypeError$'
check "$log" "a removed listener" '^D/WebTest: listeners page second sees app=object any=undefined other=undefined$'
if grep -q -e 'listeners accepted' -e 'heard stale' -e 'Exception' -e 'FATAL' -e 'web message claiming' "$log"; then
    fail "listeners: a bad rule was accepted, a stale reply arrived or an origin was refused" "$log"
fi
echo "ok: webview web message listeners (origins of frames, rules, replies)"

# Touchpad scrolling (MainActivity.scroll): a two-finger swipe of 300 px scrolls the page, and
# Chromium's own touchpad fling carries it on after the fingers lift. The second run stalls the
# main thread for 150 ms on the swipe's first move, so the rest of it and the lift reach the app
# late and at once: the fling still comes, as input carries the compositor's event times.
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: scroll ready$" 60000
wait 1000
swipe 640 360 300 100
wait-log "^D/WebTest: scroll rest " 10000
key Escape
wait-exit 15000
EOF
for stall in 0 150; do
    log=$root/scroll$stall.log
    DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
        env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dwebtest.mode=scroll -J-Dwebtest.stall=$stall "$apk" ||
        fail "wl-inject failed (scroll, stall $stall ms)" "$log"
    if [ $stall -gt 0 ]; then
        check "$log" "main thread stalled mid-swipe" "^D/WebTest: scroll stalled $stall ms$"
    fi
    rest=$(sed -n 's/^D.WebTest: scroll rest \([0-9]*\)$/\1/p' "$log" | head -1)
    [ "${rest:-0}" -gt 600 ] ||
        fail "touchpad swipe (stall $stall ms): page rests at '$rest', want a fling past 600" "$log"
    echo "ok: webview touchpad swipe (300 px, main thread stalled $stall ms, fling to $rest)"
done

# Drag scrolling (MainActivity.scroll): a primary-button drag is a finger (tool type finger),
# which Android's WebView forwards as touches, so a 400 px drag up scrolls the page and flings
# on, where mouse events would only select.
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: scroll ready$" 60000
wait 1000
drag 640 600 640 200 200 60
wait-log "^D/WebTest: scroll rest " 10000
key Escape
wait-exit 15000
EOF
log=$root/drag.log
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
    -J-Dwebtest.mode=scroll "$apk" || fail "wl-inject failed (drag)" "$log"
rest=$(sed -n 's/^D.WebTest: scroll rest \([0-9]*\)$/\1/p' "$log" | head -1)
[ "${rest:-0}" -gt 400 ] || fail "drag scroll: page rests at '$rest', want past 400" "$log"
echo "ok: webview drag scroll (400 px finger drag, rests at $rest)"

# Repaints: three 100x100 boxes at (0,0), (400,300) and the bottom-right corner of the
# 1280x720 output end blue, yellow and cyan over white.
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: repaint burst done$" 60000
wait 300
expect-pixel 50 50 #0000ff 4
expect-pixel 450 350 #ffff00 4
expect-pixel 1230 670 #00ffff 4
expect-pixel 640 200 #ffffff 4
click 640 200
wait-log "^D/WebTest: perf " 60000
key Escape
wait-exit 15000
EOF
# repaint <cage renderer>
repaint() {
    log=$root/repaint-$1.log
    DROIDUIN_AUDIO=null target/debug/wl-inject --renderer "$1" --log "$log" \
        --script "$root/steps" -- env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dwebtest.mode=repaint "$apk"
}
repaint pixman || fail "repaints (pixman)" "$root/repaint-pixman.log"
grep -h -e '^I/droiduin: renderer' -e '^D/WebTest: perf' "$root/repaint-pixman.log" | sed 's/^/  /'
echo "ok: webview repaints (pixman)"
if ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    echo "skip: webview repaints on a GPU cage (no render node)"
elif repaint gles2; then
    grep -h -e '^I/droiduin: renderer' -e '^D/WebTest: perf' "$root/repaint-gles2.log" | sed 's/^/  /'
    echo "ok: webview repaints (GPU cage)"
elif ! grep -q 'WebTest' "$root/repaint-gles2.log"; then
    # The app never started: cage (or its GPU renderer) did not come up.
    echo "skip: webview repaints on a GPU cage (cage did not start; see $root/repaint-gles2.log)"
else
    fail "repaints (GPU cage)" "$root/repaint-gles2.log"
fi

# WebGL (MainActivity.Gpu): with a render node, pages get WebGL 1 and 2 on the GPU, and the
# canvas's frames reach the window: the last of 60 clear colors (#20c040) covers the page's
# #c04020 background, on a GPU cage. An app told to render without the GPU
# (DROIDUIN_RENDERER=raster) gives its pages neither WebGL nor WebGPU, as an Android device
# without a GPU: the background shows.
# webgl <cage renderer> <expected pixel> [env...]
webgl() {
    r=$1 px=$2
    shift 2
    log=$root/webgl-$r.log
    cat > "$root/steps" <<EOF
wait-log "^D/WebTest: gpu webgl=" 60000
wait 300
expect-pixel 640 360 $px 4
expect-pixel 20 20 $px 4
key Escape
wait-exit 15000
EOF
    DROIDUIN_AUDIO=null target/debug/wl-inject --renderer "$r" --log "$log" \
        --script "$root/steps" -- env "$@" DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dwebtest.mode=gpu "$apk"
}
if ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    echo "skip: webview WebGL on a GPU cage (no render node)"
elif webgl gles2 '#20c040' DROIDUIN_RENDERER=auto; then
    check "$log" "WebGL 1 and 2" '^D/WebTest: gpu webgl=2 '
    sed -n 's/^D.WebTest: gpu /  /p' "$log"
    echo "ok: webview WebGL (GPU cage)"
elif ! grep -q 'WebTest' "$log"; then
    echo "skip: webview WebGL on a GPU cage (cage did not start; see $log)"
else
    fail "WebGL (GPU cage)" "$log"
fi
webgl pixman '#c04020' DROIDUIN_RENDERER=raster || fail "WebGL without the GPU" "$log"
check "$log" "no WebGL or WebGPU without the GPU" '^D/WebTest: gpu webgl=0 webgpu=0 renderer=-$'
echo "ok: webview without the GPU: no WebGL or WebGPU"

# Camera and microphone (MainActivity.Media): getUserMedia reaches the app's
# onPermissionRequest on the main thread (resources, origin; a second answer throws); the top
# WebView grants: its <video> shows the app's camera, here the placeholder camera (no portal:
# the placeholder's dark background and lighter camera shape, never Chromium's own test
# pattern), the microphone request is granted too, the camera runs only while the page
# captures, and a request still open when the page navigates is withdrawn
# (onPermissionRequestCanceled). The bottom WebView's client does not override
# onPermissionRequest: camera and microphone requests fail with NotAllowedError. On cage's
# pixman renderer and on a GPU cage when there is a render node. Then the app lacks CAMERA
# (its camera answer is Don't allow): a granted request is still denied.
mkdir -p "$prefix/data/system"
answers() {
    printf '[app."com.example.webview"]\ncamera = "%s"\nmicrophone = "%s"\n' "$1" "$2" \
        > "$prefix/data/system/permissions.toml"
}
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: media video shows" 60000
wait 300
expect-pixel 320 180 #606060 10
expect-pixel 20 20 #303030 10
expect-pixel 900 100 #ffffff 0
wait-log "^D/WebTest: media canceled" 30000
wait 300
key Escape
wait-exit 15000
EOF
# media <cage renderer>
media() {
    log=$root/media-$1.log
    DROIDUIN_AUDIO=null target/debug/wl-inject --renderer "$1" --log "$log" \
        --script "$root/steps" -- env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dwebtest.mode=media "$apk"
}
# media_checks <log>
media_checks() {
    check "$1" "camera request" '^D/WebTest: media request https://media.test/ \[android.webkit.resource.VIDEO_CAPTURE\] on main=true$'
    check "$1" "one answer" '^D/WebTest: media second answer refused$'
    check "$1" "video track" '^D/WebTest: media video track live 1280x720$'
    check "$1" "microphone request" '^D/WebTest: media request https://media.test/ \[android.webkit.resource.AUDIO_CAPTURE\] on main=true$'
    check "$1" "microphone granted" '^D/WebTest: media audio track live enabled=true$'
    check "$1" "camera started" '^webview: page camera started'
    check "$1" "camera stopped" '^webview: page camera stopped$'
    check "$1" "withdrawn" '^D/WebTest: media canceled \[android.webkit.resource.VIDEO_CAPTURE\]$'
    check "$1" "denied camera" '^D/WebTest: media denied video NotAllowedError$'
    check "$1" "denied microphone" '^D/WebTest: media denied audio NotAllowedError$'
    if grep -q -e 'granted?!' -e 'answered twice' -e 'media held answered' "$1"; then
        fail "a media request went through that should not" "$1"
    fi
}
answers allow allow
media pixman || fail "media (pixman)" "$root/media-pixman.log"
media_checks "$root/media-pixman.log"
echo "ok: webview camera and microphone (pixman)"
if ! ls /dev/dri/renderD* > /dev/null 2>&1; then
    echo "skip: webview camera on a GPU cage (no render node)"
elif media gles2; then
    media_checks "$root/media-gles2.log"
    echo "ok: webview camera and microphone (GPU cage)"
elif ! grep -q 'WebTest' "$root/media-gles2.log"; then
    echo "skip: webview camera on a GPU cage (cage did not start; see $root/media-gles2.log)"
else
    fail "media (GPU cage)" "$root/media-gles2.log"
fi
answers deny allow
log=$root/media-denied.log
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: media video failed" 60000
key Escape
wait-exit 15000
EOF
DROIDUIN_AUDIO=null target/debug/wl-inject --log "$log" --script "$root/steps" -- \
    env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
    target/debug/droiduin run --framework target/framework -J-Dwebtest.mode=media "$apk" ||
    fail "wl-inject failed (media, no CAMERA)" "$log"
check "$log" "no CAMERA" '^W/WebView: The app granted https://media.test/ android.webkit.resource.VIDEO_CAPTURE without holding android.permission.CAMERA: denied$'
check "$log" "no CAMERA: page" '^D/WebTest: media video failed NotAllowedError'
if grep -q '^webview: page camera started' "$log"; then
    fail "the camera ran for an app without CAMERA" "$log"
fi
rm "$prefix/data/system/permissions.toml"
echo "ok: webview camera without the app's CAMERA permission"

# Sound (MainActivity.Sound): a page's sound plays and records through the app's audio, on a
# private PipeWire the test starts (its own socket and config, never the desktop's): a test
# tone as the only source, a null sink whose monitor a recorder takes, and a dummy driver.
# With nothing else to link streams, the test does a session manager's job: every app output
# stream (the page's, which the app's sandboxed connection may link only to sinks) goes to
# the sink, the tone into every app capture stream. The page's 440 Hz sine at gain 0.5 must
# reach the sink (the recorder's loudest second: RMS of a 0.5 sine, 440 Hz); its granted
# microphone must hear the tone with the app's microphone answer Allow (an AnalyserNode's
# RMS), silence with Allow privately (and no capture stream on the daemon), and nothing
# without RECORD_AUDIO (NotAllowedError, no microphone opened).
if ! command -v pipewire > /dev/null || ! command -v pw-record > /dev/null ||
    ! command -v pw-dump > /dev/null || ! command -v python3 > /dev/null; then
    echo "skip: webview sound (no pipewire, its tools or python3)"
    exit 0
fi
ulimit -c 0
pw=$(mktemp -d "${TMPDIR:-/tmp}/droiduin-pw.XXXXXX")
trap 'kill $pids 2> /dev/null || true; kill -CONT $pids 2> /dev/null || true; rm -rf "$pw"' EXIT
cat > "$pw/test.conf" <<'CONF'
context.properties = { support.dbus = false core.daemon = true core.name = pipewire-0 }
context.spa-libs = {
    audio.convert.* = audioconvert/libspa-audioconvert
    audiotestsrc = audiotestsrc/libspa-audiotestsrc
    support.* = support/libspa-support
}
context.modules = [
    { name = libpipewire-module-protocol-native }
    { name = libpipewire-module-access }
    { name = libpipewire-module-metadata }
    { name = libpipewire-module-client-node }
    { name = libpipewire-module-adapter }
    { name = libpipewire-module-spa-node-factory }
    { name = libpipewire-module-link-factory }
]
context.objects = [
    { factory = spa-node-factory args = {
        factory.name = support.node.driver node.name = test-driver priority.driver = 1 } }
    { factory = spa-node-factory args = {
        factory.name = audiotestsrc node.name = test-tone media.class = Audio/Source
        node.driver = true live = true } }
    { factory = adapter args = {
        factory.name = support.null-audio-sink node.name = test-sink media.class = Audio/Sink
        audio.position = [ MONO ]
        adapter.auto-port-config = { mode = dsp monitor = true position = preserve } } }
]
CONF
env -u DBUS_SESSION_BUS_ADDRESS XDG_RUNTIME_DIR="$pw" PIPEWIRE_RUNTIME_DIR="$pw" \
    pipewire -c "$pw/test.conf" > "$pw/daemon.log" 2>&1 &
pids="$pids $!"
pwenv="env PIPEWIRE_RUNTIME_DIR=$pw timeout 5"
# droiduin_nodes <media class>: the ids of the app's stream nodes of that class.
droiduin_nodes() {
    $pwenv pw-dump 2> /dev/null | python3 -I -c '
import json, sys
for o in json.load(sys.stdin):
    p = (o.get("info") or {}).get("props", {})
    if o["type"].endswith("Node") and p.get("node.name") == "droiduin" and p.get("media.class") == sys.argv[1]:
        print(o["id"])' "$1"
}
# droiduin_ports <media class>: "<id> <name>" of their ports.
droiduin_ports() {
    $pwenv pw-dump 2> /dev/null | python3 -I -c '
import json, sys
objs = json.load(sys.stdin)
props = lambda o: (o.get("info") or {}).get("props", {})
nodes = {o["id"] for o in objs if o["type"].endswith("Node") and props(o).get("node.name") == "droiduin" and props(o).get("media.class") == sys.argv[1]}
for o in objs:
    if o["type"].endswith("Port") and props(o).get("node.id") in nodes:
        print(o["id"], props(o).get("port.name"))' "$1"
}
# dsp <direction> <channels> <positions>: a PortConfig of planar float ports, as the sink's.
dsp() {
    echo "{ direction: $1, mode: dsp, format: { mediaType: audio, mediaSubtype: raw, format: F32P, rate: 48000, channels: $2, position: [ $3 ] } }"
}
cat > "$root/steps" <<'EOF'
wait-log "^D/WebTest: sound ready" 60000
wait-log "^I/WebView: Frame " 30000
wait 500
click 300 300
wait-log "^D/WebTest: sound mic (rms|failed)" 40000
wait 300
key Escape
wait-exit 15000
EOF
# sound <microphone answer>: runs the page (log $root/sound-<answer>.log, what the test
# linked .links, what reached the sink .wav).
sound() {
    log=$root/sound-$1.log links=$root/sound-$1.links wav=$root/sound-$1.wav
    answers allow "$1"
    env PIPEWIRE_RUNTIME_DIR="$pw" pw-record -P '{ node.name = test-rec }' --rate 48000 \
        --channels 1 --format s16 "$wav" &
    rec=$!
    pids="$pids $rec"
    i=0
    until $pwenv pw-link test-sink:monitor_MONO test-rec:input_MONO > /dev/null 2>&1; do
        i=$((i + 1))
        [ $i -le 100 ] || fail "no recorder on the private PipeWire" "$pw/daemon.log"
        sleep 0.05
        id=$($pwenv pw-cli ls Node | awk '/^\tid /{id=$2} /node.name = "test-rec"/{print id}' | tr -d ,)
        [ -z "$id" ] || $pwenv pw-cli s "$id" PortConfig "$(dsp Input 1 MONO)" > /dev/null 2>&1 || true
    done
    env -u DROIDUIN_AUDIO -u PIPEWIRE_REMOTE PIPEWIRE_RUNTIME_DIR="$pw" \
        target/debug/wl-inject --log "$log" --script "$root/steps" -- \
        env DROIDUIN_ROOT="$prefix" DBUS_SESSION_BUS_ADDRESS="$bus" \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.density=1 \
        -J-Dwebtest.mode=sound "$apk" &
    app=$!
    configured=" "
    : > "$links"
    while kill -0 "$app" 2> /dev/null; do
        for n in $(droiduin_nodes Stream/Output/Audio); do
            case $configured in *" $n "*) continue ;; esac
            $pwenv pw-cli s "$n" PortConfig "$(dsp Output 2 'FL, FR')" > /dev/null 2>&1 &&
                configured="$configured$n "
        done
        for n in $(droiduin_nodes Stream/Input/Audio); do
            case $configured in *" $n "*) continue ;; esac
            $pwenv pw-cli s "$n" PortConfig '{ direction: Input, mode: convert }' \
                > /dev/null 2>&1 && configured="$configured$n "
        done
        for p in $(droiduin_ports Stream/Output/Audio | awk '$2 == "output_FL" {print $1}'); do
            $pwenv pw-link "$p" test-sink:playback_MONO > /dev/null 2>&1 &&
                echo "output $p" >> "$links"
        done
        for p in $(droiduin_ports Stream/Input/Audio | awk '{print $1}'); do
            $pwenv pw-link test-tone:capture_1 "$p" > /dev/null 2>&1 && echo "input $p" >> "$links"
        done
        sleep 0.1
    done
    wait "$app" || fail "wl-inject failed (sound, $1)" "$log"
    kill -INT "$rec"
    wait "$rec" || true
}
# loudest <wav>: "<rms> <hz>" of its loudest second, in 1/4 s steps.
loudest() {
    python3 -I -c '
import math, struct, sys, wave
w = wave.open(sys.argv[1]); n = w.getnframes(); d = struct.unpack("<%dh" % n, w.readframes(n))
best = (0.0, 0.0)
for s in range(0, max(n - 48000, 1), 12000):
    c = d[s:s + 48000]
    rms = math.sqrt(sum(x * x for x in c) / max(len(c), 1)) / 32768
    if rms > best[0]:
        crossings = sum(1 for a, b in zip(c, c[1:]) if (a < 0) != (b < 0))
        best = (rms, crossings / 2 / (len(c) / 48000))
print("%.3f %.0f" % best)' "$1"
}
# mic_rms <log>: the RMS the page's microphone heard.
mic_rms() {
    sed -n 's/^D\/WebTest: sound mic rms //p' "$1"
}

sound allow
check "$log" "tone" '^D/WebTest: sound tone playing running 48000$'
check "$log" "microphone" '^webview: page microphone opened (microphone answer Allow)$'
set -- $(loudest "$wav")
python3 -I -c 'import sys; sys.exit(not (0.30 < float(sys.argv[1]) < 0.40 and 430 <= float(sys.argv[2]) <= 450))' "$1" "$2" ||
    fail "the sink got rms $1 at $2 Hz, not the page's 440 Hz sine at gain 0.5" "$log"
rms=$(mic_rms "$log")
python3 -I -c 'import sys; sys.exit(not float(sys.argv[1]) > 0.3)' "${rms:-0}" ||
    fail "the page's microphone heard rms ${rms:-nothing}, not the test tone" "$log"
grep -q '^input ' "$links" || fail "no capture stream for the page's microphone" "$log"
echo "ok: webview sound out (sink rms $1 at $2 Hz) and in (microphone rms $rms)"

sound private
check "$log" "private microphone" '^webview: page microphone opened (silence)$'
[ "$(mic_rms "$log")" = 0.000 ] || fail "Allow privately heard something" "$log"
if grep -q '^input ' "$links"; then
    fail "Allow privately opened a capture stream" "$log"
fi
echo "ok: webview microphone allowed privately records silence"

sound deny
check "$log" "no RECORD_AUDIO" '^D/WebTest: sound mic failed NotAllowedError$'
if grep -q '^webview: page microphone opened' "$log"; then
    fail "a microphone opened for an app without RECORD_AUDIO" "$log"
fi
rm "$prefix/data/system/permissions.toml"
echo "ok: webview microphone without the app's RECORD_AUDIO"
