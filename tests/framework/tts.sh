#!/bin/sh
# Text-to-speech through the speech helper (crates/speech) and its speech-dispatcher engine,
# pointed at a fake SSIP server (crates/speech/examples/fake_speechd.rs) by
# DROIDUIN_SPEECHD_SOCKET, never the desktop's speech-dispatcher. The test APK
# (tests/apks/tts) uses TextToSpeech as an e-book reader does: init SUCCESS on the main
# thread, the engine and its voices (and its service, as PackageManager.queryIntentServices
# lists TTS engines), three sentences queued with utterance ids whose start, word ranges and
# done come in order, a QUEUE_FLUSH mid-sentence (the interrupted sentence and a queued one
# report onStop), silence, synthesizeToFile failing on an engine that plays itself, and
# ACTION_CHECK_TTS_DATA, then ACTION_INSTALL_TTS_DATA opening the hub's Components page at
# Natural voices and the TTS settings its Speech page (headless: logged, not run). The fake server's log shows the rate, voice and volume the engine
# set. Runs sandboxed (the host process starts the helper) and unsandboxed, each with stored
# defaults the app reads back (Settings.Secure.TTS_DEFAULT_*, getDefaultEngine/Voice).
#
# Then audio returned to the app, with the helper's test engine (DROIDUIN_SPEECH_FAKE_ENGINE=1:
# a 0.25 s tone per word): onBeginSynthesis, word ranges at their frames, playback through the
# app's AudioTrack on the null sink (which plays in real time, so three words take their
# 0.75 s), a QUEUE_FLUSH silencing a 5 s utterance at once, synthesizeToFile writing a WAV of
# exactly one second for four words, and setPitch(1.5) raising the tone from 440 to 660 Hz
# at the same length (the helper's pitch stage). The prefix's settings (the hub's Speech page)
# hold a default rate of 1.5, which reaches the engine for every utterance (the app sets
# none), while the app's own setPitch(1.5) overrides the default pitch only where it set it.
#
# Opt-in (DROIDUIN_TEST_KOKORO=1): Natural voices (Kokoro) for real, when its component is
# installed in target/kokoro-prefix (cargo run --release -p speech --example kokoro_say); three
# sentences with start, ranges and done in order, and an audible synthesizeToFile.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/tts/build.sh > /dev/null
sh tests/build.sh -p droiduin -p speech
sh tests/build.sh -p speech --example fake_speechd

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
        -J-Ddroiduin.hub=/nonexistent/droiduin-hub \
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

# The user's defaults (the hub's Speech page) as the app reads them back, per mode: a stored
# engine this machine lacks (TTS_DEFAULT_SYNTH names it, getDefaultEngine falls back) and a
# voice getDefaultVoice reports; then the engine it has and a voice of another language,
# which getDefaultVoice passes over for the best one for the app's language.
defaults_sandboxed="defaults rate=50 pitch=80 synth=droiduin.speech.kokoro voice=fake-en2"
defaults_unsandboxed="defaults rate=100 pitch=100 synth=droiduin.speech.speechd voice=fake-en"
want="init=0 main=true
engines=droiduin.speech.speechd:Droiduin System voices default=droiduin.speech.speechd
@DEFAULTS@
services=[droiduin.speech.speechd/droiduin.speech.speechd.TextToSpeechService:Droiduin System voices]
voices=[fake-de/de, fake-en/en-US, fake-en2/en-US] languages=2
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
    mkdir -p "$root/$mode/data/system"
    case $mode in
        sandboxed)
            printf '[droiduin]\ntts_engine = "kokoro"\ntts_rate = "0.5"\ntts_pitch = "0.8"\ntts_voice_speechd = "fake-en2"\n' \
                > "$root/$mode/data/system/settings.toml"
            run "$mode"
            defaults=$defaults_sandboxed
            ;;
        unsandboxed)
            printf '[droiduin]\ntts_engine = "speechd"\ntts_voice_speechd = "fake-de"\n' \
                > "$root/$mode/data/system/settings.toml"
            run "$mode" DROIDUIN_NO_USERNS=1
            defaults=$defaults_unsandboxed
            ;;
    esac
    expect "$mode" "$(printf '%s\n' "$want" | sed "s/^@DEFAULTS@\$/$defaults/")"
    # What the engine told speech-dispatcher: SSML marks, rate 2.0 as +50, the voice
    # setLanguage chose, the second sentence at half volume, a cancel for the flush.
    got=$(grep -v '^ready$' "$root/speechd.log" | grep -E '^(set (SSML_MODE|RATE|SYNTHESIS_VOICE)|speak|cancel)' | LC_ALL=C sort -u | tr '\n' '|')
    want_ssip="cancel|set RATE 50|set SSML_MODE on|set SYNTHESIS_VOICE fake-en|speak A long one.|speak After.|speak One.|speak Three.|speak Two words.|"
    if [ "$got" != "$want_ssip" ]; then
        echo "FAIL: $mode: speech-dispatcher was told: $got" >&2
        echo "want: $want_ssip" >&2
        exit 1
    fi
    opened=$(sed -n 's|^I/HostIntents: Headless: not running /nonexistent/droiduin-hub --page ||p' "$root/$mode.log" | tr '\n' ' ')
    [ "$opened" = "components:natural speech " ] || {
        echo "FAIL: $mode: the TTS install and settings intents opened hub pages: $opened" >&2
        grep '^I/HostIntents' "$root/$mode.log" >&2
        exit 1
    }
    grep -q '^set VOLUME 0$' "$root/speechd.log" || {
        echo "FAIL: $mode: no half volume for the second sentence" >&2
        exit 1
    }
    checks=$((checks + 3))
done
# Audio returned to the app, from the test engine, with a default rate in the settings.
mkdir -p "$root/audio/data/system"
printf '[droiduin]\ntts_rate = "1.5"\n' > "$root/audio/data/system/settings.toml"
run audio DROIDUIN_SPEECH_FAKE_ENGINE=1 DROIDUIN_VERBOSE=1
# What the engine got (the helper's log in the prefix): the stored rate for all five
# utterances, the app's pitch only for "high".
got=$(grep '^I/droiduin-speech: fake: ' "$root/audio/speech.log" | sed 's/^I\/droiduin-speech: fake: //' |
    sort | uniq -c | sed 's/^ *//' | tr '\n' '|')
want_fake="4 rate 1.5 pitch 1|1 rate 1.5 pitch 1.5|"
if [ "$got" != "$want_fake" ]; then
    echo "FAIL: the test engine got: $got (want $want_fake)" >&2
    exit 1
fi
checks=$((checks + 1))
expect audio "init=0 main=true
engines=droiduin.speech.speechd:Droiduin System voices droiduin.speech.fake:Droiduin test voices default=droiduin.speech.speechd
defaults rate=150 pitch=100 synth=null voice=fake-en
services=[droiduin.speech.speechd/droiduin.speech.speechd.TextToSpeechService:Droiduin System voices, droiduin.speech.fake/droiduin.speech.fake.TextToSpeechService:Droiduin test voices]
audio init=0 voices=[fake-tone/en-US]
start a1
begin a1 16000 2 1
range a1 0-3 at 0
range a1 4-7 at 4000
range a1 8-14 at 8000
done a1
a1 bytes=24000 played=true
start long
stop long interrupted=true
start after
begin after 16000 2 1
range after 0-6 at 0
done after
flush quick=true
start file
begin file 16000 2 1
range file 0-3 at 0
range file 4-7 at 4000
range file 8-13 at 8000
range file 14-19 at 12000
done file
file queued=0
file wav=true rate=16000 channels=1 bits=16 seconds=1.000
start high
begin high 16000 2 1
range high 0-4 at 0
done high
high wav=true rate=16000 channels=1 bits=16 seconds=0.250
tone file=true high=true
done"

# Natural voices for real: opt-in, and only with the component installed.
kokoro=$PWD/target/kokoro-prefix/components/speech/kokoro
if [ "${DROIDUIN_TEST_KOKORO:-}" = 1 ]; then
    if [ -f "$kokoro/current" ]; then
        mkdir -p "$root/natural/components/speech"
        ln -s "$kokoro" "$root/natural/components/speech/kokoro"
        run natural
        expect natural "init=0 main=true
engines=droiduin.speech.speechd:Droiduin System voices droiduin.speech.kokoro:Droiduin Natural voices default=droiduin.speech.speechd
defaults rate=100 pitch=100 synth=null voice=fake-en
services=[droiduin.speech.speechd/droiduin.speech.speechd.TextToSpeechService:Droiduin System voices, droiduin.speech.kokoro/droiduin.speech.kokoro.TextToSpeechService:Droiduin Natural voices]
natural init=0 voices=28
natural start n1
natural done n1 ranges=ok
natural start n2
natural done n2 ranges=ok
natural start n3
natural done n3 ranges=ok
natural start file
natural done file ranges=ok
natural file rate=24000 channels=1 long=true loud=true
done"
    else
        echo "skip: Natural voices not installed in target/kokoro-prefix" >&2
    fi
fi
echo "ok: tts ($checks checks)"
