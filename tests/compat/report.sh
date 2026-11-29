#!/bin/sh
# Prints the Markdown report for tests/compat/survey.sh from <out>/results.tsv and
# <out>/scan/*.tsv (lines: kind, member, call sites). Members rank by apps × call sites.
# usage: tests/compat/report.sh <out-dir>
set -eu
out=$1
n=$(($(wc -l < "$out/results.tsv") - 1))

echo "# Droiduin F-Droid compatibility survey"
echo
echo "$(date -u +%Y-%m-%d), $n apps, framework.jar $(stat -c %y target/framework/framework.jar 2>/dev/null | cut -d. -f1)."
echo
echo "## Outcomes"
echo
tail -n +2 "$out/results.tsv" | cut -f4 | sort | uniq -c | sort -nr | awk '{ printf "- %s: %d\n", $2, $1 }'
# Untranslated code (column 9, "<m> methods, <c> classes"; absent in older results).
tail -n +2 "$out/results.tsv" | awk -F'\t' '
    $9 ~ /^[0-9]/ { apps++; split($9, n, " "); m += n[1]; c += n[3] }
    END { printf "- with untranslated code (throws VerifyError when used): %d apps, %d methods, %d classes\n", apps, m, c }'
echo
echo "| app | version | category | outcome | untranslated | first failure |"
echo "|---|---|---|---|---|---|"
tail -n +2 "$out/results.tsv" | awk -F'\t' '{ gsub(/\|/, "\\|", $8); printf "| %s | %s | %s | %s | %s | %s |\n", $1, $2, $3, $4, ($9 == "" ? "-" : $9), $8 }'

# Per-member totals over all apps: kind, member, apps, sites, score.
totals=$(for f in "$out"/scan/*.tsv; do cat "$f"; done | awk -F'\t' '
    { k = $1 "\t" $2; apps[k]++; sites[k] += $3 }
    END { for (k in apps) printf "%s\t%d\t%d\t%d\n", k, apps[k], sites[k], apps[k] * sites[k] }
' | sort -t'	' -k5,5nr -k3,3nr)

# area <member>: the work package a framework member belongs to.
area='
function area(m) {
    if (m ~ /Parcel|SavedState|onSaveInstanceState|onRestoreInstanceState|Bundle/) return "Parcel / saved state"
    if (m ~ /accessibility|Accessibility/) return "Accessibility no-ops"
    if (m ~ /PopupWindow|Dialog|PopupMenu|ListPopupWindow|android\.view\.Menu|MenuItem|ActionMode|Toast/) return "Dialogs / PopupWindow / menus / Toast"
    if (m ~ /Intent|PendingIntent|ComponentName|PackageManager|android\.app\.Service|BroadcastReceiver|JobScheduler|AlarmManager|Context#(start|send|bind|register|unregister)/) return "Intents / services / package manager"
    if (m ~ /AdapterView|AbsListView|ListView|GridView|Spinner|AutoCompleteTextView|Adapter[#$]|android\.widget\.Filter/) return "AdapterView / ListView / Spinner"
    if (m ~ /android\.preference\./) return "android.preference (framework Preference)"
    if (m ~ /Notification/) return "Notifications"
    if (m ~ /Clipboard|ClipData/) return "Clipboard"
    if (m ~ /android\.media\.|MediaSession|AudioManager/) return "Media"
    if (m ~ /WebView|android\.webkit\./) return "WebView"
    if (m ~ /android\.net\.Uri|ContentResolver|ContentProvider|ContentValues|Cursor|sqlite/) return "Uri / ContentResolver / SQLite"
    if (m ~ /CompoundButton|Checkable|Switch|RadioButton|CheckBox|ToggleButton|SeekBar|ProgressBar|ImageButton|ScrollView|EditText|Chronometer|Scroller|OverScroller|EdgeEffect/) return "Widgets (compound, scroll, progress)"
    if (m ~ /WindowInsets|android\.view\.Window[#$]|WindowManager|DisplayCutout|Display[#$]/) return "Window / insets / display"
    if (m ~ /InputMethod|KeyListener|InputConnection|EditorInfo|InputFilter|Editable|Selection|Spannable|android\.text\./) return "Text input / IME / text"
    if (m ~ /android\.content\.res\.|android\.util\.Xml/) return "Resources / XML attrs"
    if (m ~ /android\.location\.|android\.hardware\./) return "Location / sensors"
    if (m ~ /org\.json\./) return "org.json"
    if (m ~ /android\.widget\.RemoteViews|android\.appwidget\.|android\.service\.quicksettings\./) return "Widgets-on-launcher / QS tiles"
    if (m ~ /android\.view\.RenderNode|DisplayListCanvas/) return "RenderNode (hidden API)"
    if (m ~ /android\.graphics\./) return "Graphics"
    if (m ~ /android\.animation\.|android\.view\.animation\.|Transition/) return "Animation / transitions"
    if (m ~ /android\.os\./) return "android.os (Handler, Build, Environment, ...)"
    if (m ~ /android\.view\.|android\.widget\./) return "View / ViewGroup / TextView leftovers"
    return "Other"
}'

echo
echo "## First runtime failures, grouped"
echo
tail -n +2 "$out/results.tsv" | awk -F'\t' '$4 != "renders" { f = $8; sub(/ @ .*/, "", f); sub(/^droiduin\.NotImplemented: not implemented: /, "NotImplemented ", f)
    sub(/: [^ ]*: method .void <init>\(\). not found/, ": synthetic <init>() missing (translator)", f); if ($4 == "translate-fail") f = "translate-fail"
    n[f]++; apps[f] = apps[f] (apps[f] ? ", " : "") $1 }
    END { for (f in n) printf "%d\t- %s (%d): %s\n", n[f], f, n[f], apps[f] }' | sort -t'	' -k1,1nr | cut -f2-

echo
echo "## Top 30 missing framework members (NotImplemented or absent), by apps × call sites"
echo
echo "Static: every call site in the translated jar, including library code the app may never run."
echo "partial: the body throws NotImplemented only on some path. missing: framework.jar lacks it (hidden or newer API)."
echo
echo "| # | member | kind | apps | sites | work package |"
echo "|---|---|---|---|---|---|"
echo "$totals" | awk -F'\t' "$area"'
    $1 !~ /java/ { n++; if (n <= 30) printf "| %d | `%s` | %s | %d | %d | %s |\n", n, $2, $1, $3, $4, area($2) }'

echo
echo "## Work packages (framework members summed)"
echo
echo "| work package | members | call sites | apps referencing | top members |"
echo "|---|---|---|---|---|"
for f in "$out"/scan/*.tsv; do awk -F'\t' -v app="$(basename "$f" .tsv)" '$1 !~ /java/ { print app "\t" $0 }' "$f"; done |
    awk -F'\t' "$area"'
    { a = area($3); members[a]++; sites[a] += $4; if (!seen[a, $1]++) apps[a]++ }
    END { for (a in members) printf "%s\t%d\t%d\t%d\n", a, members[a], sites[a], apps[a] }' |
    sort -t'	' -k4,4nr -k3,3nr | while IFS='	' read -r a m s p; do
        tops=$(echo "$totals" | awk -F'\t' "$area"' $1 !~ /java/ && area($2) == a { if (n++ < 3) printf "%s`%s`", (n > 1 ? ", " : ""), $2 }' a="$a")
        echo "| $a | $m | $s | $p | $tops |"
    done

echo
echo "## Classes with the most NotImplemented call sites"
echo
echo "| class | members | apps | sites |"
echo "|---|---|---|---|"
for f in "$out"/scan/*.tsv; do awk -F'\t' -v app="$(basename "$f" .tsv)" '$1 ~ /notimpl|missing-fw/ { c = $2; sub(/#.*/, "", c); print app "\t" c "\t" $2 "\t" $3 }' "$f"; done |
    awk -F'\t' '{ s[$2] += $4; if (!m[$2, $3]++) mem[$2]++; if (!a[$2, $1]++) apps[$2]++ }
        END { for (c in s) printf "| `%s` | %d | %d | %d |\n", c, mem[c], apps[c], s[c] }' |
    sort -t'|' -k5,5nr | head -40

echo
echo "## Android-only java.* (and other platform) members missing from the host JDK"
echo
echo "| member | apps | sites |"
echo "|---|---|---|"
echo "$totals" | awk -F'\t' '$1 == "missing-java" { printf "| `%s` | %d | %d |\n", $2, $3, $4 }' | sort -t'|' -k3,3nr -k4,4nr

echo
echo "## Native libraries"
echo
tail -n +2 "$out/results.tsv" | awk -F'\t' '
    { total++ } $6 != "-" { nat++; x86 += ($6 ~ /x86_64/); printf "- %s: %s (load: %s)\n", $1, $6, $7 }
    END { printf "\n%d of %d apps ship native libraries; %d include x86_64.\n", nat, total, x86 }'
