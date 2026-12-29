#!/bin/sh
# Installs (or removes) what is behind the Hub's "Use for the whole computer" switch.
# Usage: sudo sh packaging/vpn-system/install.sh [uninstall]
set -eu
here=$(cd "$(dirname "$0")" && pwd)
[ "$(id -u)" = 0 ] || { echo "Run with sudo." >&2; exit 1; }
out=/usr/local/libexec/droiduin-vpn-system
unit=/etc/systemd/system/droiduin-vpn-system@.service
policy=/usr/share/polkit-1/actions/org.droiduin.vpn-system.policy
if [ "${1:-}" = uninstall ]; then
    for link in /etc/systemd/system/multi-user.target.wants/droiduin-vpn-system@*.service; do
        [ -e "$link" ] && systemctl disable --now "$(basename "$link")"
    done
    rm -f "$out" "$unit" "$policy"
    systemctl daemon-reload
    echo "Removed."
    exit 0
fi
droiduin=
for p in /usr/local/lib/droiduin/bin/droiduin /usr/lib/droiduin/bin/droiduin; do
    [ -x "$p" ] && droiduin=$p && break
done
[ -n "$droiduin" ] || { echo "Droiduin is not installed in /usr or /usr/local." >&2; exit 1; }
mkdir -p /usr/local/libexec
sed "s|^DROIDUIN=.*|DROIDUIN=$droiduin   # set by install.sh|" "$here/droiduin-vpn-system" > "$out"
chown root:root "$out"
chmod 755 "$out"
install -m 644 "$here/droiduin-vpn-system@.service" "$unit"
install -D -m 644 "$here/org.droiduin.vpn-system.policy" "$policy"
systemctl daemon-reload
# An upgrade: running services pick up the new helper.
systemctl try-restart 'droiduin-vpn-system@*.service'
echo "Installed. Trusting $droiduin."
