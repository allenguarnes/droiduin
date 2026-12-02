#!/bin/sh
# Adds the system files around a staged /usr/lib/droiduin (packaging/build.sh): the commands
# in /usr/bin, Droiduin Hub's desktop entry, icon and MIME types, and the licenses.
#   packaging/stage.sh <stage-dir>
set -eu
cd "$(dirname "$0")/.."
stage=$1
usr=$stage/usr
[ -x "$usr/lib/droiduin/bin/droiduin" ] || { echo "stage.sh: no $usr/lib/droiduin/bin/droiduin" >&2; exit 1; }

mkdir -p "$usr/bin" "$usr/share/applications" "$usr/share/icons/hicolor/scalable/apps" \
    "$usr/share/mime/packages" "$usr/share/doc/droiduin"
# Relative, so the tarball's tree works wherever it is unpacked.
ln -sf ../lib/droiduin/bin/droiduin "$usr/bin/droiduin"
ln -sf ../lib/droiduin/bin/droiduin-hub "$usr/bin/droiduin-hub"
# The entry runs the command by name: /usr/bin (packages) and /usr/local/bin (the tarball's
# suggested place) are on every desktop session's PATH.
cp crates/hub/droiduin-hub.desktop "$usr/share/applications/droiduin-hub.desktop"
cp assets/icon.svg "$usr/share/icons/hicolor/scalable/apps/droiduin-hub.svg"
cp crates/hub/droiduin-mime.xml "$usr/share/mime/packages/droiduin.xml"
cp LICENSE NOTICE README.md "$usr/share/doc/droiduin/"
cp -R docs "$usr/share/doc/droiduin/docs"
# The licenses and notices of everything shipped that isn't Droiduin's own code.
sh packaging/third-party.sh "$usr/share/doc/droiduin/THIRD-PARTY-NOTICES"
chmod -R u=rwX,go=rX "$usr"
