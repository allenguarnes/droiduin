#!/bin/sh
# End-to-end SQLite test: builds framework.jar (if missing) and the sqlite test
# APK, runs it with `droiduin run`, and checks the app's log lines:
# SQLiteOpenHelper create/upgrade (rollback journal, then WAL), ContentValues CRUD, rawQuery cursors,
# transactions with rollback, compiled statements, FTS4/FTS5/JSON/R-Tree,
# DatabaseUtils, error mapping, cursor classes, the calls Room makes, and a
# multi-window scan. Timings (D/SqlitePerf) are printed, not compared.
set -eu
cd "$(dirname "$0")/../.."
# Installs never reach the user's ~/.local/share; keep the gate's own target/ dir.
case ${XDG_DATA_HOME:-} in "$PWD"/target/*) ;; *) export XDG_DATA_HOME="$PWD/target/framework-tests/xdg" ;; esac
# Settings from the store only, never from the desktop running the test.
export DROIDUIN_HOST=none
[ -f target/framework/framework.jar ] || sh framework/build.sh
sh tests/apks/sqlite/build.sh > /dev/null
sh tests/build.sh

# A fresh prefix, so the translation is never a stale cached one.
root=target/framework-tests/sqlite
rm -rf "$root"
log=$(DROIDUIN_ROOT=$root target/debug/droiduin run --framework target/framework \
    -J-Ddroiduin.headless=1 \
    tests/apks/sqlite/build/sqlite.apk 2>&1) || {
    echo "FAIL: droiduin run exited nonzero:" >&2
    echo "$log" >&2
    exit 1
}

got=$(echo "$log" | grep '^D/Sqlite: ' || true)
want=$(cat <<'WANT'
D/Sqlite: path databases/notes.db
D/Sqlite: onCreate v1 inTransaction=true
D/Sqlite: onOpen v1
D/Sqlite: v1 version=1 journal=truncate fk=1 exists=true
D/Sqlite: insert ids 1,2,3
D/Sqlite: onUpgrade 1->2 inTransaction=true
D/Sqlite: onOpen v2
D/Sqlite: v2 version=2 rows=3 journal=wal
D/Sqlite: crud updated=2 deleted=1 replacedId=5 rows=3
D/Sqlite: query count=3 cols=[_id, title, body, score, data, tag] | 5 alpha replaced 9.0 0 null | 2 beta null 2.25 0 greek | 3 gamma third 0.1 4:0 null
D/Sqlite: query() first=gamma closed=false
D/Sqlite: transactions before=3 afterRollback=3 afterCommit=5 inTransaction=false
D/Sqlite: statement firstRowId=1 count=3 names=tag0+tag1+tag2 updated=3 names=TAG0+TAG1+TAG2
D/Sqlite: fts4 alpha gamma fts5=sqlite on droiduin json=x rtree=0
D/Sqlite: utils escape='it''s' type=1,2 long=6 entries=3 row=beta/2.25 floats=3.14159265 getString=3.14159,1e+20,0.0001,100000,1.23457e+06 getLong=31,42
D/Sqlite: errors insertDup=-1 SQLiteConstraintException SQLiteConstraintException SQLiteException:true canceled
D/Sqlite: cursors count=3 7:matrix 8:built 2:beta pos1=built
D/Sqlite: room factory=gamma sqliteCursor=true insertId>0=true yield=false wal=true udf=moor raw=6,room attached=main integrity=true
D/Sqlite: perf rows=10000 checksum=78068890
D/Sqlite: databaseList true
D/Sqlite: deleteDatabase true exists=false
D/Sqlite: done
WANT
)
if [ "$got" != "$want" ]; then
    echo "FAIL: sqlite log differs" >&2
    printf '%s\n' "$want" > "$root/want.txt"
    printf '%s\n' "$got" > "$root/got.txt"
    diff -u "$root/want.txt" "$root/got.txt" >&2 || true
    echo "full log:" >&2
    echo "$log" >&2
    exit 1
fi
echo "$log" | grep '^D/SqlitePerf: ' | tail -1
echo "ok: sqlite ($(echo "$got" | wc -l) checks)"
