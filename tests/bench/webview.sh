#!/bin/sh
# WebView benchmark (not part of the gate): the memory of the Chromium helper tree behind an
# app's WebView, and a local page's load time and animation frame times.
#
# Serves a generated page and opens it in each target, live
# in a headless cage through tools/wl-inject (540x960, density 1, a private D-Bus bus, cage's
# pixman renderer; --gpu runs cage on the GPU, where droiduin picks Vulkan). The page reports
# to the server: its navigation timing (response end, DOMContentLoaded, first contentful
# paint, load; ms from navigation start), how many of WebGL 1 and 2 it gets (the probe's
# contexts are dropped at once) and whether WebGPU gives it an adapter; then, a second after
# load, the intervals of 300 animation frames (median, 95th percentile, max, frames over
# 25 ms). --page picks the page (target/bench/webview/site/<page>.html; 127.0.0.1 only):
# heavy (default; 300 styled cards with SVG images, a 400-row table, 1 MB of script; its
# frames scroll it 6 px each) or webgl (a window-filling WebGL canvas, which its frames draw
# 2000 moving triangles on over a changing clear color; without WebGL 2 it reports "-" for
# the frames). --settle
# seconds after that, every process of the helper tree is measured (smaps_rollup: PSS,
# private, RSS; CPU seconds so far), grouped by Chromium process type.
#
#   tests/bench/webview.sh [--runs N] [--settle S] [--gpu] [--page heavy|webgl] [--bin DIR]
#                          [test|<apk>]...
#
# Targets: test (tests/apks/webview in webtest.mode=bench, which also logs loadUrl to
# onPageFinished, the helper's start included) or an APK opened with --view <page URL> (a
# browser, e.g. FOSS Browser, de.baumann.browser from F-Droid, whose http prompt this
# answers; a package name runs target/apks/compat/<pkg>_*.apk or
# target/fidelity-input/compat/<pkg>_*.apk). Default: test. --bin runs droiduin and
# droiduin-webview from DIR (e.g. a copy of another build's target/release) instead of
# building them. One unmeasured launch per target warms the AOT cache and the profile. Needs
# the CEF component cached as tests/framework/webview.sh does
# (target/cef-cache/component/<version>/). Prints one TSV row per run, then the medians, and
# writes each run's per-process table to target/bench/webview/<target>/run-<n>.procs (and
# each process's smaps beside it).
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
runs=3 settle=10 bin= renderer=pixman page=heavy
while [ $# -gt 0 ]; do
    case $1 in
        --runs) runs=$2; shift 2 ;;
        --settle) settle=$2; shift 2 ;;
        --gpu) renderer=gles2; shift ;;
        --page) page=$2; shift 2 ;;
        --bin) bin=$(cd "$2" && pwd); shift 2 ;;
        *) break ;;
    esac
done
[ $# -gt 0 ] || set -- test
case $page in heavy | webgl) ;; *) echo "unknown page: $page" >&2; exit 2 ;; esac
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
[ -d target/framework/fonts ] || sh framework/fonts/build.sh > /dev/null
sh tests/apks/webview/build.sh > /dev/null
if [ -z "$bin" ]; then
    sh tests/build.sh --release -p droiduin -p wl-inject -p webview
    bin=$PWD/target/release
else
    sh tests/build.sh --release -p wl-inject
fi
inject=$PWD/target/release/wl-inject
component=$(ls -d target/cef-cache/component/*/ 2> /dev/null | head -1)
if [ -z "$component" ] || [ ! -f "$component/libcef.so" ]; then
    echo "skip: no CEF component in target/cef-cache/component (see tests/framework/webview.sh)"
    exit 0
fi
command -v cage > /dev/null || { echo "skip: cage not installed"; exit 0; }
base=$PWD/target/bench/webview
rm -rf "$base" && mkdir -p "$base/site/img"

# The page.
python3 -I - "$base/site" <<'EOF'
import random, sys
site = sys.argv[1]
rnd = random.Random(7)
words = ("lorem ipsum dolor sit amet consectetur adipiscing elit sed do eiusmod tempor "
         "incididunt ut labore et dolore magna aliqua enim ad minim veniam quis nostrud").split()
text = lambda n: " ".join(rnd.choice(words) for _ in range(n)).capitalize() + "."
for i in range(60):
    stops = "".join('<stop offset="%d%%" stop-color="#%06x"/>' % (o, rnd.randrange(1 << 24)) for o in (0, 50, 100))
    shapes = "".join('<circle cx="%d" cy="%d" r="%d" fill="#%06x" opacity=".6"/>' % (
        rnd.randrange(320), rnd.randrange(180), rnd.randrange(10, 60), rnd.randrange(1 << 24)) for _ in range(12))
    open("%s/img/%d.svg" % (site, i), "w").write(
        '<svg xmlns="http://www.w3.org/2000/svg" width="320" height="180"><defs><linearGradient id="g">'
        + stops + '</linearGradient></defs><rect width="320" height="180" fill="url(#g)"/>' + shapes + "</svg>")
script = "".join("function f%d(a){var s=0;for(var i=0;i<a.length;i++)s+=a.charCodeAt(i)*%d;return s+'%s'}\n"
                 % (i, i, text(8)) for i in range(6000))
script += "var acc=0;for(var i=0;i<6000;i+=7)acc+=window['f'+i]('x').length;\n"
open(site + "/app.js", "w").write(script)
cards = "".join(
    '<article class=card><img src="img/%d.svg?%d" width=320 height=180 alt=""><h2>%s</h2><p>%s</p>'
    '<p class=meta>%s</p><button>Read more</button></article>' % (i % 60, i, text(5), text(60), text(10))
    for i in range(300))
rows = "".join("<tr><td>%d</td><td>%s</td><td>%.2f</td><td>%s</td></tr>" % (i, text(3), rnd.random() * 1000, text(6))
               for i in range(400))
open(site + "/heavy.html", "w").write("""<!doctype html><html><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>heavy</title><style>
body{margin:0;font:16px/1.5 sans-serif;background:#f3f3f7;color:#222}
header{position:sticky;top:0;background:linear-gradient(90deg,#3949ab,#00897b);color:#fff;padding:12px 16px;box-shadow:0 2px 8px rgba(0,0,0,.3);z-index:1}
main{display:grid;grid-template-columns:repeat(auto-fill,minmax(260px,1fr));gap:16px;padding:16px}
.card{background:#fff;border-radius:12px;box-shadow:0 4px 14px rgba(0,0,0,.15);overflow:hidden;transform:translateZ(0)}
.card img{width:100%;height:auto;display:block}.card h2{margin:8px 12px;font-size:20px}
.card p{margin:8px 12px}.meta{color:#777;font-size:13px}
.card button{margin:8px 12px 12px;border:0;border-radius:18px;padding:8px 16px;background:#3949ab;color:#fff}
table{border-collapse:collapse;margin:16px;background:#fff}td{border:1px solid #ddd;padding:4px 8px}
tr:nth-child(odd){background:#f7f7ff}
</style></head><body><header>Heavy page</header><main>""" + cards + "</main><table>" + rows + """</table>
<script src=app.js></script><script src=report.js></script><script>
frames(function() { scrollBy(0, 6) });
</script></body></html>""")
# The WebGL page: 2000 triangles moving over a changing clear color, the canvas filling the window.
open(site + "/webgl.html", "w").write("""<!doctype html><html><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1"><title>webgl</title><style>
html,body{margin:0;height:100%;overflow:hidden}canvas{display:block;width:100%;height:100%}
</style></head><body><canvas id=c></canvas><script src=report.js></script><script>
var c = document.getElementById('c');
c.width = innerWidth * devicePixelRatio; c.height = innerHeight * devicePixelRatio;
var gl = c.getContext('webgl2');
if (gl) {
  var src = { v: '#version 300 es\\nin vec2 p; uniform float t; out vec3 col;\\n'
      + 'void main() { float a = t + float(gl_VertexID / 3) * 0.37; vec2 o = 0.8 * vec2(cos(a * 1.3), sin(a * 0.7));\\n'
      + '  gl_Position = vec4(o + p, 0.0, 1.0); col = 0.5 + 0.5 * vec3(cos(a), sin(a * 2.0), cos(a * 3.0)); }',
    f: '#version 300 es\\nprecision mediump float; in vec3 col; out vec4 o; void main() { o = vec4(col, 1.0); }' };
  var prog = gl.createProgram();
  [[gl.VERTEX_SHADER, src.v], [gl.FRAGMENT_SHADER, src.f]].forEach(function(s) {
    var sh = gl.createShader(s[0]); gl.shaderSource(sh, s[1]); gl.compileShader(sh); gl.attachShader(prog, sh) });
  gl.linkProgram(prog); gl.useProgram(prog);
  var v = new Float32Array(2000 * 6);
  for (var i = 0; i < 2000; i++) v.set([0, 0.06, -0.05, -0.04, 0.05, -0.04], i * 6);
  gl.bindBuffer(gl.ARRAY_BUFFER, gl.createBuffer()); gl.bufferData(gl.ARRAY_BUFFER, v, gl.STATIC_DRAW);
  var loc = gl.getAttribLocation(prog, 'p'); gl.enableVertexAttribArray(loc);
  gl.vertexAttribPointer(loc, 2, gl.FLOAT, false, 0, 0);
  var ut = gl.getUniformLocation(prog, 't');
  frames(function(now) {
    var k = now / 1000; gl.clearColor(0.5 + 0.5 * Math.sin(k), 0.3, 0.5 + 0.5 * Math.cos(k), 1);
    gl.clear(gl.COLOR_BUFFER_BIT); gl.uniform1f(ut, k); gl.drawArrays(gl.TRIANGLES, 0, 6000);
  });
} else {
  frames(null);
}
</script></body></html>""")
open(site + "/report.js", "w").write("""var tag = location.search.slice(1);
function report(s) { fetch('/report?' + tag + ' ' + encodeURIComponent(s)) }
// frames(draw): the load report, then, a second after load, draw(now) on 300 animation frames
// and their intervals (none without draw).
function frames(draw) {
  addEventListener('load', function() {
    setTimeout(function() {
      var n = performance.getEntriesByType('navigation')[0];
      var fcp = performance.getEntriesByName('first-contentful-paint')[0];
      var gl = ['webgl', 'webgl2'].filter(function(c) {
        var ctx = document.createElement('canvas').getContext(c);
        var lose = ctx && ctx.getExtension('WEBGL_lose_context');
        if (lose) lose.loseContext();
        return ctx;
      });
      (navigator.gpu ? navigator.gpu.requestAdapter() : Promise.resolve(null)).catch(function() { return null })
        .then(function(adapter) {
          report('load response=' + Math.round(n.responseEnd) + ' dcl=' + Math.round(n.domContentLoadedEventEnd)
            + ' fcp=' + (fcp ? Math.round(fcp.startTime) : -1) + ' load=' + Math.round(n.loadEventEnd)
            + ' webgl=' + gl.length + ' webgpu=' + (adapter ? 1 : 0));
        });
    }, 0);
    setTimeout(function() {
      if (!draw) { report('frames median=- p95=- max=- long=-'); return; }
      var t = [];
      function step(now) {
        t.push(now); draw(now);
        if (t.length < 301) { requestAnimationFrame(step); return; }
        var d = [];
        for (var i = 1; i < t.length; i++) d.push(t[i] - t[i - 1]);
        var long = d.filter(function(x) { return x > 25 }).length;
        d.sort(function(a, b) { return a - b });
        var q = function(p) { return d[Math.min(d.length - 1, Math.floor(p * d.length))].toFixed(1) };
        report('frames median=' + q(0.5) + ' p95=' + q(0.95) + ' max=' + d[d.length - 1].toFixed(1) + ' long=' + long);
      }
      requestAnimationFrame(step);
    }, 1000);
  });
}
""")
EOF

cat > "$base/server.py" <<'EOF'
import http.server, sys, urllib.parse
site, report = sys.argv[1], open(sys.argv[2], "a", buffering=1)
class Handler(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **k):
        super().__init__(*a, directory=site, **k)
    def do_GET(self):
        if self.path.startswith("/report?"):
            report.write(urllib.parse.unquote(self.path[8:]) + "\n")
            self.send_response(204)
            self.end_headers()
        else:
            super().do_GET()
    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()
    def log_message(self, *a):
        pass
server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), Handler)
print(server.server_address[1], flush=True)
server.serve_forever()
EOF

pids=
trap 'kill $pids 2> /dev/null || true' EXIT
dbus-daemon --config-file=tests/hub/bus.conf --nofork --print-address=3 3> "$base/bus" &
pids="$pids $!"
python3 -I "$base/server.py" "$base/site" "$base/report.log" > "$base/port" &
pids="$pids $!"
i=0
until grep -q unix: "$base/bus" 2> /dev/null && [ -s "$base/port" ]; do
    i=$((i + 1))
    [ $i -lt 100 ] || { echo "FAIL: no private D-Bus bus or server" >&2; exit 1; }
    sleep 0.05
done
bus=$(head -1 "$base/bus")
# The apps reach the server as another app's (the host's own are out of their reach).
. tests/framework/app-server.sh
app_server "$(cat "$base/port")"
url="http://127.0.0.1:$(cat "$base/port")/$page.html"

# tree <root pid> <out>: one line per process under <root> (its smaps in <out>.<pid>.smaps):
# pid, type, PSS, private, RSS (MB), CPU s; a helper's type is its Chromium process type (a
# zygote child's: renderer, gpu or utility).
tree() {
    hz=$(getconf CLK_TCK)
    for p in $(ps -e -o pid=,ppid= | awk -v root="$1" '
        { parent[$1] = $2 } END {
            for (p in parent) { q = p; while (q in parent && q != root) q = parent[q]; if (q == root) print p }
        }'); do
        cmd=$(tr '\0' ' ' < "/proc/$p/cmdline" 2> /dev/null) || continue
        case $cmd in
            *droiduin-webview*--type=*)
                type=$(echo "$cmd" | sed -n 's/.*--type=\([^ ]*\).*/\1/p')
                sub=$(echo "$cmd" | sed -n 's/.*--utility-sub-type=\([^ ]*\).*/\1/p' | cut -d. -f1)
                # Zygote children keep the zygote's command line: their threads tell.
                if [ "$type" = zygote ]; then
                    threads=$(cat /proc/"$p"/task/*/comm 2> /dev/null)
                    case $threads in
                        *VizCompositorTh*) type=gpu ;;
                        *Compositor*) type=renderer ;;
                        *Chrome_ChildIOT*) type=utility ;;
                    esac
                fi
                type=helper:$type${sub:+:$sub} ;;
            *droiduin-webview*) type=helper:browser ;;
            *) grep -q libjvm "/proc/$p/maps" 2> /dev/null && type=jvm || continue ;;
        esac
        cat "/proc/$p/smaps" > "$2.$p.smaps" 2> /dev/null || true
        awk -v pid="$p" -v type="$type" -v hz="$hz" -v stat="$(cut -d')' -f2 "/proc/$p/stat")" '
            /^Pss:/ { pss = $2 } /^Rss:/ { rss = $2 } /^Private_(Clean|Dirty):/ { priv += $2 }
            END { split(stat, s, " "); printf "%s\t%s\t%.1f\t%.1f\t%.1f\t%.2f\n", pid, type, pss / 1024,
                  priv / 1024, rss / 1024, (s[12] + s[13]) / hz }' "/proc/$p/smaps_rollup" 2> /dev/null ||
            printf '%s\t%s\t?\t?\t?\t?\n' "$p" "$type"
    done
}

printf 'target\trun\tapp_load_ms\tresponse\tdcl\tfcp\tload\twebgl\twebgpu\tframe_median\tframe_p95\tframe_max\tframe_long\thelper_procs\thelper_pss\thelper_private\thelper_cpu_s\tjvm_pss\tby_type_pss\n'
for target in "$@"; do
    case $target in
        test) apk=tests/apks/webview/build/webview.apk ;;
        *.apk) apk=$target ;;
        *) apk=$(ls target/apks/compat/"$target"_*.apk target/fidelity-input/compat/"$target"_*.apk 2> /dev/null | tail -n 1) ;;
    esac
    [ -f "$apk" ] || { echo "skip: $target (no APK)" >&2; continue; }
    name=$(basename "$apk" .apk)
    dir=$base/$name
    mkdir -p "$dir/prefix/components/cef"
    ln -s "$PWD/$component" "$dir/prefix/components/cef/$(basename "$component")"
    basename "$component" > "$dir/prefix/components/cef/current"
    DROIDUIN_ROOT=$dir/prefix XDG_DATA_HOME=$dir/xdg "$bin/droiduin" install --framework target/framework "$apk" \
        > "$dir/install.log" 2>&1 || { echo "FAIL: $name install" >&2; tail -n 5 "$dir/install.log" >&2; continue; }
    pkg=$(sed -n 's/^Installed \([^ ]*\) .*/\1/p' "$dir/install.log")
    {
        echo 'wait-log "^I/Window: First frame on screen" 60000'
        # FOSS Browser offers https first: keep http.
        [ "$pkg" = de.baumann.browser ] && printf 'wait 3000\nclick 160 739\n'
        echo 'wait 600000'
    } > "$dir/steps"
    n=0
    while [ $n -le "$runs" ]; do
        tag=$name-$n
        if [ "$target" = test ]; then
            set -- -J-Dwebtest.mode=bench "-J-Dwebtest.url=$url?$tag" "$apk"
        else
            set -- "$apk" --view "$url?$tag"
        fi
        log=$dir/run-$n.log
        timeout -k 5 300 "$inject" --renderer "$renderer" --size 540x960 --log "$log" --script "$dir/steps" \
            2> "$dir/steps-$n.log" -- env DROIDUIN_ROOT="$dir/prefix" XDG_DATA_HOME="$dir/xdg" \
            DBUS_SESSION_BUS_ADDRESS="$bus" "$bin/droiduin" run --framework target/framework \
            -J-Ddroiduin.density=1 "$@" &
        launched=$!
        i=0
        until grep -q "^$tag frames" "$base/report.log" 2> /dev/null; do
            i=$((i + 1))
            [ $i -lt 1200 ] && kill -0 "$launched" 2> /dev/null || break
            sleep 0.1
        done
        if grep -q "^$tag frames" "$base/report.log"; then
            sleep "$settle"
            tree "$launched" "$dir/run-$n" > "$dir/run-$n.procs"
        else
            echo "FAIL: $name run $n: no frames report; log $log" >&2
            : > "$dir/run-$n.procs"
        fi
        DROIDUIN_ROOT=$dir/prefix "$bin/droiduin" stop "$pkg" > /dev/null 2>&1 || true
        wait "$launched" 2> /dev/null || true
        # Run 0 warms the AOT cache and the profile.
        if [ $n -gt 0 ] && [ -s "$dir/run-$n.procs" ]; then
            app=$(sed -n 's/^D.WebTest: bench loaded \([0-9]*\)$/\1/p' "$log" | head -1)
            page=$(grep "^$tag " "$base/report.log" | tr ' ' '\n' | sed -n 's/^\(response\|dcl\|fcp\|load\|webgl\|webgpu\|median\|p95\|max\|long\)=//p' | tr '\n' '\t')
            sums=$(awk -F'\t' '
                $2 ~ /^helper/ { n++; pss += $3; priv += $4; cpu += $6; t[$2] += $3 }
                $2 == "jvm" { jvm += $3 }
                END { for (k in t) { sub(/^helper:/, "", k); by = by (by ? "," : "") k "=" sprintf("%.0f", t["helper:" k]) }
                      printf "%d\t%.0f\t%.0f\t%.1f\t%.0f\t%s", n, pss, priv, cpu, jvm, by }' "$dir/run-$n.procs")
            printf '%s\t%s\t%s\t%s%s\n' "$name" "$n" "${app:--}" "$page" "$sums"
        fi
        n=$((n + 1))
    done
done | awk -F'\t' -v OFS='\t' '
    { print; fflush() }
    $2 ~ /^[0-9]+$/ { key = $1; if (!(key in cnt)) order[++k] = key
        cnt[key]++; for (i = 3; i < NF; i++) v[key, i, cnt[key]] = $i; nf[key] = NF }
    END {
        for (j = 1; j <= k; j++) { key = order[j]; c = cnt[key]; if (c < 2) continue
            line = key OFS "median"
            for (i = 3; i < nf[key]; i++) {
                for (a = 1; a <= c; a++) s[a] = v[key, i, a]
                for (a = 1; a <= c; a++) for (b = a + 1; b <= c; b++) if (s[b] + 0 < s[a] + 0) { t = s[a]; s[a] = s[b]; s[b] = t }
                line = line OFS s[int((c + 1) / 2)]
            }
            print line
        }
    }'
