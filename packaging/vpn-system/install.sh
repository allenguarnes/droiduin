#!/bin/sh
# Installs the root helper behind the Hub's "Use for the whole computer" switch.
# Usage: sudo sh packaging/vpn-system/install.sh
set -eu
here=$(cd "$(dirname "$0")" && pwd)
[ "$(id -u)" = 0 ] || { echo "Run with sudo." >&2; exit 1; }
droiduin=
for p in /usr/local/lib/droiduin/bin/droiduin /usr/lib/droiduin/bin/droiduin; do
    [ -x "$p" ] && droiduin=$p && break
done
[ -n "$droiduin" ] || { echo "Droiduin is not installed in /usr or /usr/local." >&2; exit 1; }
out=/usr/local/libexec/droiduin-vpn-system
mkdir -p /usr/local/libexec
sed "s|^DROIDUIN=.*|DROIDUIN=$droiduin   # set by install.sh|" "$here/droiduin-vpn-system" > "$out"
chown root:root "$out"
chmod 755 "$out"
echo "Installed $out (trusting $droiduin)."
