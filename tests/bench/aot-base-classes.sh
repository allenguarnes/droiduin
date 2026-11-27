#!/bin/sh
# Regenerates framework/aot-base.classlist, the classes of the shared base archive that an
# app's first launch maps (crates/droiduin/src/cds/base.rs): the union of the JDK and
# framework.jar classes in the AOT caches of the given apps, which tests/bench/startup.sh
# launches until they have one (warm, one run each). Classes of the shared library jars are
# left out: the archive's class path is framework.jar alone.
#
#   tests/bench/aot-base-classes.sh <apk|pkg|calc>...
#
# The list in the tree comes from: calc com.darkempire78.opencalculator net.gsantner.markor
# de.danoeh.antennapod com.nononsenseapps.feeder org.schabi.newpipe
set -eu
cd "$(dirname "$0")/../.."
[ $# -gt 0 ] || { echo "usage: $0 <apk|pkg|calc>..." >&2; exit 2; }
sh tests/bench/startup.sh --runs 1 "$@" > /dev/null
java=${JAVA_HOME:+$JAVA_HOME/bin/}java
fw=$PWD/target/framework
# The VM flags the caches were made with: HotSpot refuses a cache under others.
flags=$(sed -n '/^pub(crate) const VM_FLAGS/,/^];/s/^ *"\(.*\)",$/\1/p' crates/droiduin/src/run.rs)
libs=$(ls "$fw"/*.jar | grep -v '/framework\.jar$')
out=$PWD/target/bench/aot-base.classlist
for cache in target/bench/startup/current/*/prefix/data/app/*/aot-*.aot; do
    # The app's class path: framework.jar, then the library jars it uses.
    for cp in "$fw/framework.jar" $(for l in $libs; do echo "$fw/framework.jar:$l"; done) \
        "$fw/framework.jar:$(echo $libs | tr ' ' ':')"; do
        # shellcheck disable=SC2086
        classes=$("$java" -XX:AOTCache="$cache" -XX:+PrintSharedArchiveAndExit \
            -Djava.class.path="$cp" $flags 2> /dev/null |
            awk '/Shared Unregistered Dictionary/ { exit } /^ *[0-9]+: / { print $2 }') || true
        [ -z "$classes" ] || break
    done
    [ -n "$classes" ] || { echo "skip: $cache (no classes listed)" >&2; continue; }
    echo "$classes"
done | tr . / | sort -u > "$out.all"
for l in $libs; do unzip -Z1 "$l" '*.class'; done | sed 's/\.class$//' | sort -u > "$out.libs"
comm -23 "$out.all" "$out.libs" > framework/aot-base.classlist
rm -f "$out.all" "$out.libs"
echo "framework/aot-base.classlist: $(wc -l < framework/aot-base.classlist) classes"
