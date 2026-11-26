#!/bin/sh
# End-to-end MediaStore test: builds the media test APK (tests/apks/media, targets API 35 with
# READ_MEDIA_IMAGES/VIDEO/AUDIO) and runs it headless, sandboxed, with a fake HOME under
# target/ whose XDG folders (Pictures, Videos, Music, Downloads) hold generated media: two
# images (one JPEG with EXIF orientation and date), a GIF in a subfolder, a hidden folder and
# a .nomedia folder, a one-second video and FLAC song (ffmpeg CLI), a PNG and a PDF download.
# Checks, with storage Allow:
# - each collection's rows and columns (size, EXIF orientation and date, duration, tags,
#   relative path, bucket), selection with IN/LIKE/AND/OR/numeric compares and arguments
#   and with REGEXP (whole-value matches, as SQLite's ICU extension does on Android),
#   sort, limit/offset (honored), the GROUP BY selection idiom, audio albums; hidden,
#   .nomedia and (for this API level) non-media files left out; DCIM, which maps to the same
#   Pictures folder, not indexed twice;
# - getType, reading a file, image and video thumbnails;
# - insert with IS_PENDING (a hidden .pending- file), write, publish (the file lands in the
#   host Pictures/Saved folder), observers, generation and version;
# - a file written outside MediaStore appears (inotify) and observers hear it; one still
#   being written is read again when closed (same size and time); scanFile;
# - deleting another's item throws RecoverableSecurityException and deletes nothing (also
#   by selection), its delete request comes back RESULT_CANCELED; the app's own items can be
#   renamed, favorited by request (RESULT_OK) and deleted; insertImage;
# - a relaunch keeps the ids (the index persists) and sees files removed meanwhile gone.
# With Allow privately the app sees only its own storage, with Don't allow nothing.
# `media.sh --bench` instead times the first images query over 2000 JPEGs (fresh and saved
# index). Skips without the ffmpeg CLI.
set -eu
cd "$(dirname "$0")/../.."
# Detailed logs: what this test checks or reports includes Droiduin's diagnostic lines.
export DROIDUIN_VERBOSE=1
if ! command -v ffmpeg > /dev/null; then
    echo "skip: media (no ffmpeg CLI to generate fixtures)"
    exit 0
fi
export DROIDUIN_HOST=none DROIDUIN_AUDIO=null
[ -f target/framework/framework.jar ] || sh framework/build.sh
[ -f target/framework/framework-res.apk ] || sh framework/res/build.sh > /dev/null
sh tests/apks/media/build.sh > /dev/null
sh tests/build.sh -p droiduin

t=$PWD/target/framework-tests/media
apk=$PWD/tests/apks/media/build/media.apk
pkg=com.example.media
rm -rf "$t"
h=$t/home
root=$t/prefix
mkdir -p "$h/.config" "$h/Pictures/Sub" "$h/Pictures/.hidden" "$h/Pictures/NoMedia" \
    "$h/Videos" "$h/Music" "$h/Downloads" "$root/data/system"
cat > "$h/.config/user-dirs.dirs" <<EOF
XDG_PICTURES_DIR="$h/Pictures"
XDG_VIDEOS_DIR="$h/Videos"
XDG_MUSIC_DIR="$h/Music"
XDG_DOWNLOAD_DIR="$h/Downloads"
EOF
ff() { ffmpeg -loglevel error -y "$@"; }

export HOME="$h" XDG_DATA_HOME="$t/xdg-data" DROIDUIN_ROOT="$root"
unset XDG_CONFIG_HOME
perms=$root/data/system/permissions.toml

# run_app <storage answer> <step> -- runs one step, prints its Media lines
run_app() {
    printf '[app."%s"]\nstorage = "%s"\n' "$pkg" "$1" > "$perms"
    log=$(target/debug/droiduin run --framework target/framework -J-Ddroiduin.headless=1 \
        "$apk" --component $pkg.MainActivity --extra "step=$2" 2>&1) || {
        echo "FAIL: droiduin run ($1 $2) exited nonzero:" >&2
        echo "$log" >&2
        exit 1
    }
    echo "$log" > "$t/run-$1-$2.log"
    echo "$log" | grep '^D/Media: ' | sed 's/^D\/Media: //' || true
}

if [ "${1:-}" = --bench ]; then
    ff -f lavfi -i color=gray:s=640x480 -frames:v 1 "$t/one.jpg"
    i=0
    while [ $i -lt 2000 ]; do
        cp "$t/one.jpg" "$h/Pictures/img$i.jpg"
        i=$((i + 1))
    done
    for run in fresh saved; do
        out=$(run_app allow bench)
        echo "$run: $out" | tr '\n' ' '
        grep -o 'Indexed shared storage.*' "$t/run-allow-bench.log" || true
    done
    exit 0
fi

ff -f lavfi -i color=red:s=40x30 -frames:v 1 "$h/Pictures/a.png"
ff -f lavfi -i color=blue:s=64x48 -frames:v 1 "$t/plain.jpg"
# EXIF: orientation 6 (90 degrees), DateTimeOriginal and OffsetTimeOriginal (UTC).
python3 -I - "$t/plain.jpg" "$h/Pictures/b.jpg" <<'EOF'
import struct, sys
src, dst = sys.argv[1], sys.argv[2]
date = b"2024:01:02 03:04:05\0"
off = b"+00:00\0"
# TIFF (little endian): IFD0 at 8 with Orientation and the Exif IFD pointer.
ifd0 = 8
exif_ifd = ifd0 + 2 + 2 * 12 + 4
data = exif_ifd + 2 + 2 * 12 + 4
t = b"II*\0" + struct.pack("<I", ifd0)
t += struct.pack("<H", 2)
t += struct.pack("<HHII", 0x0112, 3, 1, 6)
t += struct.pack("<HHII", 0x8769, 4, 1, exif_ifd)
t += struct.pack("<I", 0)
t += struct.pack("<H", 2)
t += struct.pack("<HHII", 0x9003, 2, len(date), data)
t += struct.pack("<HHII", 0x9011, 2, len(off), data + len(date))
t += struct.pack("<I", 0)
t += date + off
app1 = b"Exif\0\0" + t
jpeg = open(src, "rb").read()
open(dst, "wb").write(jpeg[:2] + b"\xff\xe1" + struct.pack(">H", len(app1) + 2) + app1 + jpeg[2:])
EOF
ff -f lavfi -i color=green:s=32x32 -frames:v 1 "$h/Pictures/Sub/c.gif"
cp "$h/Pictures/a.png" "$h/Pictures/.hidden/h.png"
cp "$h/Pictures/a.png" "$h/Pictures/NoMedia/n.png"
: > "$h/Pictures/NoMedia/.nomedia"
ff -f lavfi -i testsrc=d=1:s=64x48:r=25 -c:v mpeg4 "$h/Videos/clip.mp4"
ff -f lavfi -i sine=d=1 -metadata title=Song -metadata artist=Tester -metadata album=Tests \
    "$h/Music/song.flac"
cp "$h/Pictures/a.png" "$h/Downloads/dl.png"
printf '%%PDF-1.4\n' > "$h/Downloads/doc.pdf"

fail=0
check() { # check <name> <want> <got>
    if [ "$2" != "$3" ]; then
        echo "FAIL: $1" >&2
        printf '%s\n' "$2" > "$t/want.txt"
        printf '%s\n' "$3" > "$t/got.txt"
        diff -u "$t/want.txt" "$t/got.txt" >&2 || true
        fail=1
    fi
}

data=/storage/emulated/0
check "storage Allow" "images n=3
image a.png image/png 40x30 o=0 rel=Pictures/ bucket=Pictures data=$data/Pictures/a.png size=ok \
volume=external_primary pending=0
image b.jpg image/jpeg 64x48 o=90 rel=Pictures/ bucket=Pictures data=$data/Pictures/b.jpg size=ok \
volume=external_primary pending=0 taken=1704164645000
image dl.png image/png 40x30 o=0 rel=Download/ bucket=Download data=$data/Download/dl.png size=ok \
volume=external_primary pending=0
select c.gif,b.jpg
regexp b.jpg
limit b.jpg honored=4
albums by group Download,Pictures,Sub
video clip.mp4 video/mp4 64x48 duration=1000
audio song.flac title=Song artist=Tester album=Tests duration=1000 music=1
album Tests artist=Tester songs=1
downloads dl.png
files a.png,b.jpg,c.gif,clip.mp4,dl.png,song.flac
type image/png dir=vnd.android.cursor.dir/image
open read=all
thumbnail image 20x15
thumbnail video true
insert true
pending hidden=false
pending item saved.png pending=1 file=.pending-N-saved.png
publish 1
published saved.png pending=0 data=$data/Pictures/Saved/saved.png 20x10 rel=Pictures/Saved/ \
owner=$pkg
observer true
generation true version=true
outside heard=true listed=true
slow open 0x0 size=ok
slow closed 20x10 size=ok
scan true downloads=dl.png,scanned.png
delete other=RecoverableSecurityException action=true
delete other by selection=0
rename own=1 a.png,b.jpg,c.gif,dl.png,outside.png,renamed.png,scanned.png
insertImage legacy.jpg rel=Pictures/ description=made here image/jpeg
delete request result=0 kept=true
favorite request result=-1 favorite=1
delete own=1 a.png,b.jpg,c.gif,dl.png,legacy.jpg,outside.png,scanned.png" "$(run_app allow all)"
check "Allow: host files" "a.png b.jpg legacy.jpg NoMedia outside.png Saved Sub
" "$(ls "$h/Pictures" | tr '\n' ' ' | sed 's/ $//')
$(ls -A "$h/Pictures/Saved")"
grep -q 'sandboxed in' "$t/run-allow-all.log" || { echo "FAIL: not sandboxed" >&2; fail=1; }
grep -q 'Indexed shared storage in' "$t/run-allow-all.log" ||
    { echo "FAIL: no index timing line" >&2; fail=1; }

# A relaunch: the saved index keeps the ids; a file removed meanwhile is gone.
first=$(run_app allow list)
rm "$h/Pictures/outside.png"
second=$(run_app allow list)
ids() { echo "$1" | sed -n 's/^ids //p' | tr ',' '\n' | sort; }
ids "$first" > "$t/ids-first"
ids "$second" > "$t/ids-second"
check "relaunch: same ids, one fewer" "1 0" \
    "$(comm -23 "$t/ids-first" "$t/ids-second" | wc -l) $(comm -13 "$t/ids-first" \
        "$t/ids-second" | wc -l)"
check "relaunch: removed file gone" "images a.png,b.jpg,c.gif,dl.png,legacy.jpg,scanned.png" \
    "$(echo "$second" | grep '^images ')"

# Allow privately: the app's own storage only; Don't allow: nothing.
private=$root/data/media/private/$pkg
mkdir -p "$private/Pictures"
cp "$h/Pictures/a.png" "$private/Pictures/private.png"
check "storage Allow privately" "images private.png
video -
audio -
downloads -
files private.png" "$(run_app private list | grep -v '^ids ')"
check "storage Don't allow" "images -
video -
audio -
downloads -
files -" "$(run_app deny list | grep -v '^ids ')"

[ $fail = 0 ] && echo "media: all checks passed"
exit $fail
