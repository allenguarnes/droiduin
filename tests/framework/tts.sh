#!/bin/sh
# Text-to-speech through the speech helper (crates/speech) and its speech-dispatcher engine,
# pointed at a fake SSIP server (crates/speech/examples/fake_speechd.rs) by
# DROIDUIN_SPEECHD_SOCKET, never the desktop's speech-dispatcher. The test APK
# (tests/apks/tts) uses TextToSpeech as an e-book reader does: init SUCCESS on the main
# thread, the engine and its voices, three sentences queued with utterance ids whose start,
# word ranges and done come in order, a QUEUE_FLUSH mid-sentence (the interrupted sentence
# and a queued one report onStop), silence, synthesizeToFile failing on an engine that plays
# itself, and ACTION_CHECK_TTS_DATA. The fake server's log shows the rate, voice and volume
# the engine set. Runs sandboxed (the host process starts the helper) and unsandboxed.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/tts/build.sh > /dev/null
cargo build -q -p droiduin -p speech
cargo build -q -p speech --example fake_speechd

root=$PWD/target/framework-tests/tts
apk=$PWD/tests/apks/tts/build/tts.apk
rm -rf "$root"
mkdir -p "$root"
checks=0

fake_pid=
cleanup() {
    [ -z "$fake_pid" ] || kill "$fake_pid" 2> /dev/null || true
    # The speech helpers these runs started (one per test prefix), found by their prefix.
    for p in $(pgrep -f "droiduin-speech --listen-fd [0-9]* --prefix $root/" || true); do
        kill "$p" 2> /dev/null || true
    done
}
trap cleanup EXIT INT TERM

speechd=$root/speechd.sock
# Appending, so each mode can empty the log.
target/debug/examples/fake_speechd "$speechd" >> "$root/speechd.log" 2>&1 &
fake_pid=$!
for _ in $(seq 50); do grep -q ready "$root/speechd.log" 2> /dev/null && break; sleep 0.1; done

# run <name> [VAR=value]...: one run; prints its D/Tts lines.
run() {
    name=$1
    shift
    prefix=$root/$name
    mkdir -p "$prefix"
    env "$@" DROIDUIN_SPEECHD_SOCKET="$speechd" DROIDUIN_ROOT="$prefix" \
        XDG_DATA_HOME="$prefix/xdg-data" timeout 120 \
        target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        "$apk" > "$root/$name.log" 2>&1 || {
        echo "FAIL: droiduin run ($name) exited nonzero:" >&2
        cat "$root/$name.log" >&2
        exit 1
    }
}

# expect <name> <want>: the run's D/Tts lines are exactly <want>.
expect() {
    got=$(grep '^D/Tts: ' "$root/$1.log" | sed 's/^D\/Tts: //' || true)
    if [ "$got" != "$2" ]; then
        echo "FAIL: tts $1 differs" >&2
        printf '%s\n' "$2" > "$root/$1.want"
        printf '%s\n' "$got" > "$root/$1.got"
        diff -u "$root/$1.want" "$root/$1.got" >&2 || true
        echo "full log: $root/$1.log" >&2
        exit 1
    fi
    checks=$((checks + $(printf '%s\n' "$2" | wc -l)))
}

want="init=0 main=true
engines=droiduin.speech.speechd:Droiduin System voices default=droiduin.speech.speechd
voices=[fake-de/de, fake-en/en-US] languages=2
available us=1 uk=0 fr=-2 set uk=0 voice=fake-en rate=0
speak 0 0 0 speaking=true
start u1
range u1 0-4
done u1
start u2
range u2 0-3
range u2 4-10
done u2
start u3
range u3 0-6
done u3
start long
stops [long interrupted=true, queued interrupted=false]
start after
range after 0-6
done after
silence 0
start pause
done pause
file -1 speaking=false
check resolves=true
check result=1 available=[eng-USA, deu] unavailable=[]
after shutdown speak=-1
done"

for mode in sandboxed unsandboxed; do
    : > "$root/speechd.log"
    case $mode in
        sandboxed) run "$mode" ;;
        unsandboxed) run "$mode" DROIDUIN_NO_USERNS=1 ;;
    esac
    expect "$mode" "$want"
    # What the engine told speech-dispatcher: SSML marks, rate 2.0 as +50, the voice
    # setLanguage chose, the second sentence at half volume, a cancel for the flush.
    got=$(grep -v '^ready$' "$root/speechd.log" | grep -E '^(set (SSML_MODE|RATE|SYNTHESIS_VOICE)|speak|cancel)' | LC_ALL=C sort -u | tr '\n' '|')
    want_ssip="cancel|set RATE 50|set SSML_MODE on|set SYNTHESIS_VOICE fake-en|speak A long one.|speak After.|speak One.|speak Three.|speak Two words.|"
    if [ "$got" != "$want_ssip" ]; then
        echo "FAIL: $mode: speech-dispatcher was told: $got" >&2
        echo "want: $want_ssip" >&2
        exit 1
    fi
    grep -q '^set VOLUME 0$' "$root/speechd.log" || {
        echo "FAIL: $mode: no half volume for the second sentence" >&2
        exit 1
    }
    checks=$((checks + 2))
done
echo "ok: tts ($checks checks)"
