#!/bin/sh
# The network activity log end to end (crates/settings/src/netlog.rs, written by the broker:
# crates/droiduin/src/sandbox/net/activity.rs), with the netrules probe (tests/apks/netrules,
# which looks up srv.test, connects to it over TCP and sends a datagram from an unconnected
# UDP socket over and over) and Droiduin's resolver asking a test DNS server
# (tests/framework/dns-server.py: srv.test is 127.0.0.1, where a TCP test server listens,
# recorded as an app's). Settings are written to permissions.toml as the hub writes them (one
# rename) while the app runs:
#  1. log off: nothing is recorded;
#  2. on for the app: its allowed connection to srv.test (named from its own lookup), its
#     UDP send and the DNS query with its answer are recorded, in a 0600 file in a 0700
#     directory;
#  3. a block rule for every app: the blocked connection is recorded with the rule;
#  4. srv.test a blocked domain: the blocked lookup is recorded;
#  5. the hub's quick action "Block address" (the app's own rule for the address, as
#     networking/activity.rs's block_address writes it): connections then fail and are
#     recorded as blocked by it;
#  6. log off: the broker deletes the app's log, and nothing is recorded any more.
# Nothing leaves the machine but datagrams to a documentation address (192.0.2.1). Runs
# headless with no display, a private bus with no service directories and a runtime dir of
# its own.
set -eu
cd "$(dirname "$0")/../.."
if [ -z "${NETLOG_SESSION:-}" ] && command -v dbus-run-session > /dev/null; then
    NETLOG_SESSION=1 exec dbus-run-session --config-file=tests/hub/bus.conf -- sh "$0"
fi
export DROIDUIN_VERBOSE=1
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/netrules/build.sh > /dev/null
sh tests/build.sh -p droiduin -p system

work=$PWD/target/framework-tests/netlog
rm -rf "$work" && mkdir -p "$work"
DROIDUIN_ROOT=$work/prefix
XDG_DATA_HOME=$work/xdg
export DROIDUIN_ROOT XDG_DATA_HOME
# droiduin-system's socket and the sandbox's run dirs: never the desktop's. A short path, as
# the gate's: socket paths under it must fit in sun_path.
rt=
if [ -z "${DROIDUIN_GATE_RT:-}" ]; then
    rt=$(mktemp -d "/run/user/$(id -u)/droiduin-nl.XXXXXX")
    export XDG_RUNTIME_DIR="$rt"
fi
unset WAYLAND_DISPLAY DISPLAY
[ -n "${NETLOG_SESSION:-}" ] || export DBUS_SESSION_BUS_ADDRESS=unix:path=$work/no-bus
d=$PWD/target/debug/droiduin
permissions=$DROIDUIN_ROOT/data/system/permissions.toml
pkg=com.example.netrules
logdir=$DROIDUIN_ROOT/data/system/netlog
log=$logdir/$pkg.log

dns=
server=
app=
cleanup() {
    for p in $app $server $dns; do
        kill "$p" 2> /dev/null || true
    done
    for p in $app $server $dns; do
        wait "$p" 2> /dev/null || true
    done
    [ -z "$rt" ] || rm -rf "$rt"
}
trap cleanup EXIT INT TERM
fail() {
    echo "FAIL: $*" >&2
    for f in "$work"/*.log "$log"; do
        [ -f "$f" ] && sed "s|^|  ${f##*/}: |" "$f" >&2
    done
    exit 1
}

python3 -I -u -c '
import socket
s = socket.socket()
s.bind(("127.0.0.1", 0))
s.listen(16)
print("port", s.getsockname()[1], flush=True)
while True:
    c, _ = s.accept()
    c.close()
' > "$work/server.log" 2>&1 &
server=$!
i=0
until grep -q '^port ' "$work/server.log"; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no server"
    sleep 0.1
done
# After the TCP server: the DNS server takes a free UDP port and the same TCP port.
python3 -I -u tests/framework/dns-server.py "$work/ports" srv.test=127.0.0.1 \
    > "$work/dns.log" 2>&1 &
dns=$!
i=0
until [ -f "$work/ports" ]; do
    i=$((i + 1))
    [ $i -le 100 ] || fail "no DNS server"
    sleep 0.1
done
port=$(sed -n 's/^port \([0-9]*\)$/\1/p' "$work/server.log")
plain=$(sed -n 's/^plain //p' "$work/ports")
. tests/framework/app-server.sh
app_server "$port"

"$d" install --framework target/framework tests/apks/netrules/build/netrules.apk \
    > "$work/install.log" 2>&1 || fail "install"

# settings <log on|off> <global rules> <app rules> <blocked domains>: the networking
# settings, the test server as the custom DNS server, as the hub writes them; replaced in
# one rename.
settings() {
    {
        cat "$permissions"
        printf '\n[network]\nprivate_dns = "off"\ndns_servers = "127.0.0.1:%s"\n' "$plain"
        printf 'block = "%s"\nblock_domains = "%s"\n' "$2" "$4"
        printf '\n[app."%s"]\nblock = "%s"\nactivity_log = "%s"\n' "$pkg" "$3" \
            "$([ "$1" = on ] && echo true || echo false)"
    } > "$permissions.new"
    mv "$permissions.new" "$permissions"
}

# expect <pattern>: up to 60 s for the probe's latest line to match.
expect() {
    i=0
    until sed -n 's/^D\/Net: //p' "$work/app.log" 2> /dev/null | tail -n 1 | grep -qx -- "$1"; do
        i=$((i + 1))
        [ $i -le 600 ] || fail "timed out waiting for '$1'"
        kill -0 "$app" 2> /dev/null || fail "the app exited waiting for '$1'"
        sleep 0.1
    done
}

# recorded <awk condition on the tab-separated fields>: up to 30 s for the log to hold such
# a line.
recorded() {
    i=0
    until [ -f "$log" ] && awk -F '\t' "$1 { found = 1 } END { exit !found }" "$log"; do
        i=$((i + 1))
        [ $i -le 300 ] || fail "nothing recorded matching $1"
        sleep 0.1
    done
}

# 1.
settings off "" "" ""
"$d" run --framework target/framework -J-Ddroiduin.headless=1 \
    -J-Dsun.net.inetaddr.ttl=0 -J-Dsun.net.inetaddr.negative.ttl=0 "$pkg" \
    --component "$pkg.MainActivity" --extra "port=$port" --extra host=srv.test \
    --extra udp=192.0.2.1 > "$work/app.log" 2>&1 &
app=$!
expect 'tcp=ok udp=.*'
sleep 3
[ ! -e "$log" ] || fail "recorded while off"
# 2.
settings on "" "" ""
recorded "\$1 == \"c\" && \$5 == \"tcp\" && \$6 == \"127.0.0.1\" && \$7 == \"$port\" && \$8 == \"allowed\" && \$9 == \"direct\" && \$10 == \"srv.test\""
recorded '$1 == "c" && $5 == "udp" && $6 == "192.0.2.1" && $7 == "9"'
recorded '$1 == "q" && $5 == "1" && $6 == "srv.test" && $7 == "answered" && $8 == "127.0.0.1"'
[ "$(stat -c %a "$log")" = 600 ] || fail "the log is $(stat -c %a "$log")"
[ "$(stat -c %a "$logdir")" = 700 ] || fail "its directory is $(stat -c %a "$logdir")"
# 3.
settings on "127.0.0.1 tcp $port" "" ""
expect 'tcp=NoRouteToHostException udp=.*'
recorded "\$1 == \"c\" && \$6 == \"127.0.0.1\" && \$8 == \"rule:127.0.0.1 tcp $port\" && \$10 == \"srv.test\""
# 4.
# (The JDK connects to 0.0.0.0, the blocked answer, as to the loopback, where the test
# server listens: the probe's connection still goes through.)
settings on "" "" "srv.test"
recorded '$1 == "q" && $6 == "srv.test" && $7 == "blocked"'
# 5.
settings on "" "127.0.0.1" ""
expect 'tcp=NoRouteToHostException udp=.*'
recorded '$1 == "c" && $6 == "127.0.0.1" && $8 == "rule:127.0.0.1"'
# 6.
settings off "" "" ""
expect 'tcp=ok udp=.*'
i=0
while [ -e "$log" ]; do
    i=$((i + 1))
    [ $i -le 300 ] || fail "the log outlived its switch"
    sleep 0.1
done
sleep 3
[ ! -e "$log" ] || fail "recorded after turned off"

grep -q 'AndroidRuntime' "$work"/*.log && fail "the app crashed"
echo "ok: netlog (off records nothing; on records connections named from lookups, UDP sends, DNS queries, rule-blocked connections and blocked lookups; a quick-action rule blocks; off deletes)"
