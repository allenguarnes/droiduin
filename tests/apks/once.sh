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
