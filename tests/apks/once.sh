# Sourced by every tests/apks/*/build.sh right after it changes into its own directory.
# Inside a gate run (tests/gate.sh sets DROIDUIN_GATE_RUN and runs test scripts concurrently),
# each APK is built once per run and set of build arguments: a second caller waits for the
# first build under a lock and reuses its output instead of deleting build/ under a test that
# is running the APK. Outside the gate every call rebuilds, as before.
if [ -n "${DROIDUIN_GATE_RUN:-}" ]; then
    once=../../../target/gate/apks/${PWD##*/}
    mkdir -p "${once%/*}"
    exec 9> "$once.lock"
    flock 9
    if [ "$(cat "$once" 2> /dev/null)" = "$DROIDUIN_GATE_RUN $*" ]; then
        echo "built $PWD/build (earlier in this gate run)"
        exit 0
    fi
    rm -f "$once"
    trap '[ $? -ne 0 ] || echo "$DROIDUIN_GATE_RUN $*" > "$once"' EXIT
fi

# test_key <name>: prints the path of the test signing key target/test-keys/<name>.p12
# (PKCS12, password "droiduin"), generated on first use; under a lock, as APKs that must share a
# signer build concurrently in a gate run.
test_key() {
    keys=$(cd ../../.. && pwd)/target/test-keys
    mkdir -p "$keys"
    (
        flock 8
        [ -f "$keys/$1.p12" ] || {
            keytool -genkeypair -keystore "$keys/$1.p12.tmp" -storetype PKCS12 \
                -storepass droiduin -alias "$1" -keyalg RSA -keysize 2048 -validity 10000 \
                -dname "CN=Droiduin Test $1" > /dev/null 2>&1
            mv "$keys/$1.p12.tmp" "$keys/$1.p12"
        }
    ) 8> "$keys/$1.lock"
    echo "$keys/$1.p12"
}
