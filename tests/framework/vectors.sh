#!/bin/sh
# End-to-end vector drawable test: builds framework.jar and framework-res.apk (if missing) and the
# vectors test APK, runs it headless with `droiduin run` at density 2, and checks the app's log:
# <vector> inflation and the drawable cache, path data (arcs, Q/T reflection, even-odd fill),
# a repeated tint invalidating once, group transforms, linear/radial/sweep <aapt:attr> gradients, trims (including a wrapped offset,
# a negative offset that does not wrap, and a curve),
# clip paths scoped to their group, a theme tint, a stateful color list under root
# alpha (one layer, per-instance state), auto-mirroring, an <animated-vector> started and stopped
# (drawn at its end), and four framework-res vectors through the theme (ic_menu_copy_material,
# btn_checkbox_checked_mtrl, btn_radio_on_mtrl and the
# btn_checkbox_unchecked_to_checked_mtrl_animation animated-vector). Pixels are probed in a PNG
# replayed in the app (Debug.renderPng) and decoded back. Prints the app's parse, inflate, draw
# and memory figures.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/vectors/build.sh > /dev/null
sh tests/build.sh

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/vectors
rm -rf "$root" && mkdir -p "$root"
apk=tests/apks/vectors/build/vectors.apk
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 -J-Ddroiduin.density=2 \
    -J-Dvectors.out="$PWD/$root/render.png" "$apk" 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^[DE]/Vectors: ' || true)
want='D/Vectors: icon VectorDrawable 48x48 alpha=255 stateful=false
D/Vectors: tint invalidations=1 shared=true
D/Vectors: cache shared state=true mutated distinct=true
D/Vectors: animated 48x48 running before=false after start=true
D/Vectors: stateful=true alpha=127 shared after press=false
D/Vectors: framework ic_menu_copy_material VectorDrawable 48x48 at 0
D/Vectors: framework btn_checkbox_checked_mtrl VectorDrawable 64x64 at 290
D/Vectors: framework btn_radio_on_mtrl VectorDrawable 64x64 at 360
D/Vectors: framework btn_checkbox_unchecked_to_checked_mtrl_animation AnimatedVectorDrawable 64x64 at 430
D/Vectors: png 500x200
D/Vectors: probe icon center = ff0000ff
D/Vectors: probe icon inside top = ff0000ff
D/Vectors: probe icon outside top = ffffffff
D/Vectors: probe icon corner = ffffffff
D/Vectors: probe wave below crest = ff00ff00
D/Vectors: probe wave above crest = ffffffff
D/Vectors: probe wave below trough = ff00ff00
D/Vectors: probe wave above trough = ffffffff
D/Vectors: probe ring = ff000000
D/Vectors: probe ring hole = ffffffff
D/Vectors: probe group bar center = ffff0000
D/Vectors: probe group bar rotated = ffff0000
D/Vectors: probe group bar unrotated top = ffffffff
D/Vectors: probe group scaled = ff0000ff
D/Vectors: probe group scaled outside = ffffffff
D/Vectors: probe gradient linear left red=true right blue=true
D/Vectors: probe gradient radial center green=true edge black=true
D/Vectors: probe gradient sweep below mixed=true
D/Vectors: probe trim half on = ff000000
D/Vectors: probe trim half off = ffffffff
D/Vectors: probe trim wrap start = ff000000
D/Vectors: probe trim wrap middle = ffffffff
D/Vectors: probe trim wrap end = ff000000
D/Vectors: probe trim negative offset start = ff000000
D/Vectors: probe trim negative offset middle = ffffffff
D/Vectors: probe trim negative offset end = ffffffff
D/Vectors: probe trim curve middle = ffff0000
D/Vectors: probe trim curve start = ffffffff
D/Vectors: probe clip inside = ffff0000
D/Vectors: probe clip outside = ffffffff
D/Vectors: probe clip after group = ff0000ff
D/Vectors: probe tinted outer matches=true
D/Vectors: probe tinted inner matches=true
D/Vectors: probe animated bar ended = ffff0000
D/Vectors: probe animated scaled = ff0000ff
D/Vectors: probe stateful normal outer = ff7f7fff
D/Vectors: probe stateful normal inner = ff7f7fff
D/Vectors: probe stateful pressed outer = ffff7f7f
D/Vectors: probe stateful pressed inner = ffff7f7f
D/Vectors: probe mirrored below crest = ff00ff00
D/Vectors: probe mirrored ring = ff000000
D/Vectors: probe big scaled = ff0000ff
D/Vectors: probe big bar rotated = ffff0000
D/Vectors: probe fw copy bar matches=true
D/Vectors: probe fw copy outside matches=true
D/Vectors: probe fw checkbox box matches=true
D/Vectors: probe fw checkbox outside matches=true
D/Vectors: probe fw radio dot matches=true
D/Vectors: probe fw radio gap matches=true
D/Vectors: probe fw radio ring matches=true
D/Vectors: probe fw avd box edge matches=true
D/Vectors: probe fw avd box inside matches=true'
if [ "$got" != "$want" ]; then
    echo "FAIL: app log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi

echo "$log" | grep '^I/Vectors: ' | sed 's/^/  /'
echo "ok: vectors ($(echo "$want" | wc -l) checks, render in $root/render.png)"
