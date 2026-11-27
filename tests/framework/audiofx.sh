#!/bin/sh
# End-to-end android.media.audiofx test with the audiofx test APK on the null sink
# (DROIDUIN_AUDIO=null), whose streams still run their effects as they render: queryEffects
# (AOSP's UUIDs; no capture-side or dynamics effects), the Equalizer's bands, presets and
# properties, then a tone on an AudioTrack measured by a Visualizer on its session: a boosted
# and a cut band move the tone's RMS by +-12 dB, BassBoost lifts a 47 Hz tone and leaves 3 kHz,
# LoudnessEnhancer adds 6 dB and limits a loud tone, a PresetReverb leaves a tail after the
# tone stops, and the FFT peaks in the tone's bin. Also two handles on one equalizer (control
# hand-over, enable and parameter events), Virtualizer queries, EnvironmentalReverb
# properties, periodic capture and a global (session 0) effect. RECORD_AUDIO decides the
# Visualizer: allowed it captures, Allow privately gives silence, denied it cannot be made.
set -eu
cd "$(dirname "$0")/../.."
export DROIDUIN_VERBOSE=1
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/audiofx/build.sh > /dev/null
sh tests/build.sh -p droiduin

root=target/framework-tests/audiofx

# Runs the app in a fresh prefix $root-$1 with the microphone answer $1.
run() {
    prefix=$root-$1
    rm -rf "$prefix"
    mkdir -p "$prefix/data/system"
    printf '[app."com.example.audiofx"]\nmicrophone = "%s"\n' "$1" \
        > "$prefix/data/system/permissions.toml"
    DROIDUIN_ROOT="$prefix" timeout 120 target/debug/droiduin run --framework target/framework \
        -J-Ddroiduin.headless=1 -J-Daudiofx.mic="$1" tests/apks/audiofx/build/audiofx.apk 2>&1
}

checks=0
# expect <answer> <want>
expect() {
    log=$(run "$1") || {
        echo "FAIL: droiduin run ($1) exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    got=$(echo "$log" | grep '^D/AudioFx: ' || true)
    if [ "$got" != "$2" ]; then
        echo "FAIL: audiofx log ($1) differs" >&2
        printf '%s\n' "$2" > "$root-$1/want.txt"
        printf '%s\n' "$got" > "$root-$1/got.txt"
        diff -u "$root-$1/want.txt" "$root-$1/got.txt" >&2 || true
        echo "full log:" >&2
        echo "$log" >&2
        exit 1
    fi
    checks=$((checks + $(echo "$2" | wc -l)))
}

expect allow "$(cat <<'WANT'
D/AudioFx: query 9 Equalizer/I,Dynamic Bass Boost/I,Virtualizer/I,Loudness Enhancer/I,Auxiliary Environmental Reverb/A,Insert Environmental Reverb/I,Auxiliary Preset Reverb/A,Insert Preset Reverb/I,Visualizer/I eq=ce772f20-847d-11df-bb17-0002a5d5c51b
D/AudioFx: capture-side aec=false,null agc=false ns=false dp=IAE
D/AudioFx: eq bands=5 range=-1500,1500 centers=60000,230000,910000,3600000,14000000 band(1kHz)=2 freqs2=460001-1800000 presets=Normal,Classical,Dance,Flat,Folk,Heavy Metal,Hip Hop,Jazz,Pop,Rock
D/AudioFx: eq start Equalizer;curPreset=-1;numBands=5;band1Level=300;band2Level=0;band3Level=0;band4Level=0;band5Level=300 enabled=false control=true
D/AudioFx: eq rock Equalizer;curPreset=9;numBands=5;band1Level=500;band2Level=300;band3Level=-100;band4Level=300;band5Level=500
D/AudioFx: eq sine rms=true level=0 disabledSame=true boost+1200=true cut-1200=true fftBin=20
D/AudioFx: eq released flat=true
D/AudioFx: control first=true lost=true denied=UOE,-5 param=true:500 enabled=true shared=true regained=true,true
D/AudioFx: control released=ISE
D/AudioFx: bass supported=true strength=1000 props=BassBoost;strength=1000 lowUp>800=true highSame=true
D/AudioFx: virtualizer strength=750 supported=true binaural=true transaural=false mode=2 angles=true:4,-90,8,90
D/AudioFx: loudness gain=600.0 up600=true limited=true
D/AudioFx: preset reverb preset=5 props=PresetReverb;preset=5 dry=-9600 tail=true
D/AudioFx: env reverb EnvironmentalReverb;roomLevel=-1000;roomHFLevel=-200;decayTime=3000;decayHFRatio=800;reflectionsLevel=-900;reflectionsDelay=20;reverbLevel=-300;reverbDelay=40;diffusion=900;density=800 level=-1000
D/AudioFx: visualizer range=128-1024 maxRate=20000 badSize=-4 size=512 waves>=10=true ffts>=10=true rate=48000000 bin=10 stopped=true normalizedSwing=127
D/AudioFx: global id>0=true control=true
D/AudioFx: done
WANT
)"
expect private "$(cat <<'WANT'
D/AudioFx: private silent=true peak=-9600 rms=-9600
D/AudioFx: done
WANT
)"
expect deny "$(cat <<'WANT'
D/AudioFx: deny visualizer=RuntimeException
D/AudioFx: done
WANT
)"
echo "audiofx: $checks checks passed"
