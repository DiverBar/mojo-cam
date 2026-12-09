#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Laptop test for the systemd files in homebox/systemd (no sudo). Run: bash homebox/tests/test-units.sh
set -u
here=$(cd "$(dirname "$0")" && pwd)
sd=$(cd "$here/../systemd" 2>/dev/null && pwd || echo "$here/../systemd")
fails=0
check() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; fails=$((fails+1)); fi; }
has() { grep -qx -- "$2" "$sd/$1" 2>/dev/null; }   # FILE LINE: the file has exactly that line

check "desk runs as mojocam-desk"         'has mojocam-desk.service User=mojocam-desk'
check "desk starts after the tunnel"      'has mojocam-desk.service After=wg-quick@wg0.service'
check "desk stops with the tunnel"        'has mojocam-desk.service BindsTo=wg-quick@wg0.service'
check "desk restarts on failure"          'has mojocam-desk.service Restart=on-failure'
check "desk cannot gain privileges"       'has mojocam-desk.service NoNewPrivileges=yes'
check "desk sees a read-only system"      'has mojocam-desk.service ProtectSystem=strict'
check "desk runs the desk"                'has mojocam-desk.service "ExecStart=/usr/bin/python3 /opt/mojocam-box/lib/desk.py"'
check "watcher runs as mojocam-desk"      'has mojocam-address.service User=mojocam-desk'
check "watcher runs the watcher"          'has mojocam-address.service "ExecStart=/usr/bin/python3 /opt/mojocam-box/lib/address.py"'
check "watcher cannot gain privileges"    'has mojocam-address.service NoNewPrivileges=yes'
check "watcher every 15 minutes"          'has mojocam-address.timer OnUnitActiveSec=15min'
check "watcher timer persistent"          'has mojocam-address.timer Persistent=true'
check "forget path watches the queue"     'has mojocam-forget.path DirectoryNotEmpty=/run/mojocam-box/forget'
check "forget service processes forgets"  'has mojocam-forget.service "ExecStart=/opt/mojocam-box/mojocam-box process-forgets"'
check "tmpfiles: forget queue mojocam-desk 0700" \
    'grep -Eq "^d[[:space:]]+/run/mojocam-box/forget[[:space:]]+0700[[:space:]]+mojocam-desk[[:space:]]" "$sd/mojocam-box.tmpfiles"'
check "tmpfiles: state dir mojocam-desk 0750" \
    'grep -Eq "^d[[:space:]]+/var/lib/mojocam-box[[:space:]]+0750[[:space:]]+mojocam-desk[[:space:]]" "$sd/mojocam-box.tmpfiles"'
check "tmpfiles: fetched dir mojocam-desk 0750" \
    'grep -Eq "^d[[:space:]]+/var/lib/mojocam-box/fetched[[:space:]]+0750[[:space:]]+mojocam-desk[[:space:]]" "$sd/mojocam-box.tmpfiles"'

check "forget service may switch to the desk user" \
    'grep -Eq "^CapabilityBoundingSet=.*CAP_SETUID" "$sd/mojocam-forget.service" && grep -Eq "^CapabilityBoundingSet=.*CAP_SETGID" "$sd/mojocam-forget.service"'

echo; echo "$fails failed"; [ $fails -eq 0 ]
