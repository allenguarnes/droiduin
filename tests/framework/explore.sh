#!/bin/sh
# UI explorer check: explores the sub-window test app (tests/apks/popup) with a crash planted
# in its PopupMenu (-Dpopup.crash=1: the Gamma item throws) through tests/compat/explore.sh,
# then checks that the explorer reached the AlertDialog, the long-press edit dialog with its
# Spinner dropdown and the PopupMenu, typed into the EditText, recorded the planted crash with
# the steps to it (Menu, then Gamma), finished with nothing left to try, and that --replay
# reproduces the crash.
set -eu
cd "$(dirname "$0")/../.."
sh tests/apks/popup/build.sh > /dev/null
cargo build -q -p droiduin
out=target/framework-tests/explore
rm -rf "$out" && mkdir -p "$out"
export DROIDUIN_BIN="$PWD/target/debug/droiduin"
sh tests/compat/explore.sh --apk tests/apks/popup/build/popup.apk com.example.popup \
    --out "$out" --arg -Dpopup.crash=1 > "$out/result"
events=$out/com.example.popup.tsv

fail() {
    echo "FAIL: $1; events:" >&2
    grep -v '^C' "$events" | cut -c1-240 >&2
    exit 1
}

# check <what> <regex>: some event line matches.
check() {
    grep -q "$2" "$events" || fail "$1: no event matches $2"
}

check "the AlertDialog" '^C	com\.example\.popup\.MainActivity/dialog:.*Button#button1 "OK"'
check "the edit dialog" '^T	com\.example\.popup\.MainActivity/dialog:[0-9a-f]*	edit|.*EditText'
check "the Spinner dropdown" '^C	com\.example\.popup\.MainActivity/popup:.*TextView#text1 "Green"'
check "the PopupMenu" '^C	com\.example\.popup\.MainActivity/popup:.*ListMenuItemView "Beta"'
check "the planted crash" '^X	java\.lang\.IllegalStateException	planted crash	android\.widget\.PopupMenu.*Button#menu "Menu" > tap.*ListMenuItemView "Gamma"	'
[ "$(grep -c '^X' "$events")" = 1 ] || fail "one crash expected"
[ "$(cut -f8 "$out/result")" = done ] || fail "the exploration did not finish: $(cat "$out/result")"
EXPLORE_OUT=$out sh tests/compat/explore.sh --replay com.example.popup 1 > "$out/replay"
grep -q '^com\.example\.popup #1: reproduced in' "$out/replay" ||
    fail "replay: $(cat "$out/replay")"
echo "explore: ok ($(cut -f1-4 "$out/result" | awk '{ print $1 " s, " $2 " launches, " $3 " screens, " $4 " taps" }'); $(cat "$out/replay"))"
