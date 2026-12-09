#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Mojo Cam home computer kit: installer. Turns this Debian-family computer (Raspberry Pi OS, Debian, Ubuntu)
# into the "home computer" that lets the owners' phones reach the camera from away - and nothing else.
# Run it once, from the unpacked kit folder:   sudo bash install.sh
# It installs a few packages, copies the kit to /opt/mojocam-box, adds the command  mojocam-box,
# a service user (mojocam-desk) and the background services, then starts the setup questions.
set -euo pipefail

KIT_SRC=$(cd "$(dirname "$0")" && pwd)
DEST=/opt/mojocam-box
PACKAGES=(wireguard qrencode python3 whiptail avahi-utils iputils-tracepath unattended-upgrades iptables)
UNITS=(mojocam-desk.service mojocam-address.service mojocam-address.timer mojocam-forget.path mojocam-forget.service)
SERVICE_USER=mojocam-desk

say() { printf '\n\033[1m== %s\033[0m\n' "$*"; }
die() { echo "$*" >&2; exit 1; }

[ "$(id -u)" -eq 0 ] || die "Please run it with sudo, like this:  sudo bash install.sh"
[ -e /etc/wireguard/wg0.conf ] && die "/etc/wireguard/wg0.conf already exists - stopping so nothing gets overwritten.
(This computer already has a WireGuard tunnel. The kit needs a computer without one.)"
command -v apt-get >/dev/null && command -v systemctl >/dev/null ||
    die "This kit is for Raspberry Pi OS, Debian or Ubuntu (it needs apt-get and systemd)."
for f in mojocam-box lib/wg.sh lib/checks.sh lib/address.py lib/desk.py systemd/mojocam-box.tmpfiles; do
    [ -f "$KIT_SRC/$f" ] || die "The kit is incomplete ($f is missing). Please unpack it again."
done
for u in "${UNITS[@]}"; do [ -f "$KIT_SRC/systemd/$u" ] || die "The kit is incomplete (systemd/$u is missing)."; done

say "1/4 Installing packages (this can take a few minutes)"
apt-get update -qq
DEBIAN_FRONTEND=noninteractive apt-get install -y "${PACKAGES[@]}"

say "2/4 Copying the kit to $DEST"
install -d -m 755 -o root -g root "$DEST" "$DEST/lib" "$DEST/systemd"
install -m 755 -o root -g root "$KIT_SRC/mojocam-box" "$DEST/mojocam-box"
for f in wg.sh checks.sh address.py desk.py; do install -m 644 -o root -g root "$KIT_SRC/lib/$f" "$DEST/lib/$f"; done
for f in "${UNITS[@]}" mojocam-box.tmpfiles; do install -m 644 -o root -g root "$KIT_SRC/systemd/$f" "$DEST/systemd/$f"; done
ln -sfn "$DEST/mojocam-box" /usr/local/bin/mojocam-box

say "3/4 Adding the service user and the background services"
if ! id "$SERVICE_USER" >/dev/null 2>&1; then
    # A system user with no password, no home and no login: the desk and the address watcher run as it.
    useradd --system --user-group --no-create-home --home-dir /nonexistent --shell /usr/sbin/nologin "$SERVICE_USER"
fi
install -d -m 700 -o root -g root /etc/mojocam-box
install -m 644 -o root -g root "$KIT_SRC/systemd/mojocam-box.tmpfiles" /etc/tmpfiles.d/mojocam-box.conf
systemd-tmpfiles --create /etc/tmpfiles.d/mojocam-box.conf
for u in "${UNITS[@]}"; do install -m 644 -o root -g root "$KIT_SRC/systemd/$u" "/etc/systemd/system/$u"; done
systemctl daemon-reload

say "4/4 Setup questions"
exec "$DEST/mojocam-box" setup
