# Sourced by tests whose apps reach a test server on the host's loopback. A sandboxed app
# reaches no service of the host's own (its loopback or addresses) but servers that
# sandboxed apps opened, which the sandbox records in /run/user/<uid>/droiduin-listening
# (crates/droiduin/src/sandbox/net/host_local.rs; sandbox/mod.rs's listening_dir).
# app_server <port> records the TCP sockets listening on <port> there, as an app's, so the
# app under test reaches the test's server. Call it after the server listens and before the
# app runs. Needs ss (iproute2).
app_server() {
    dir=/run/user/$(id -u)
    if [ -d "$dir" ]; then
        dir=$dir/droiduin-listening
    else
        dir=${XDG_RUNTIME_DIR:+$XDG_RUNTIME_DIR/droiduin}
        dir=${dir:-/tmp/droiduin-$(id -u)}/listening
    fi
    mkdir -p "$dir"
    cookies=$(ss -Htlne "sport = :$1" | grep -o 'sk:[0-9a-f]*' | cut -d: -f2)
    if [ -z "$cookies" ]; then
        echo "app_server: nothing listens on port $1" >&2
        return 1
    fi
    for cookie in $cookies; do
        : > "$dir/$(printf '%016x' "0x$cookie")"
    done
}
