#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Laptop test for homebox/lib/wg.sh (no sudo, no WireGuard needed). Run: bash homebox/tests/test-wg.sh
set -u
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
# shellcheck source=../lib/wg.sh
source "$root/lib/wg.sh"
fails=0
check() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; fails=$((fails+1)); fi; }
pos() { local s=${1%%"$2"*}; [ "$s" = "$1" ] && echo -1 || echo ${#s}; }   # position of $2 in $1, -1 if absent
tmp=$(mktemp -d); trap 'rm -rf "$tmp"' EXIT
CAM=192.168.50.20

# --- firewall rules: the tunnel may reach only the camera (and the box's desk port)
up=$(postup_rules $CAM 8765 eth0)
down=$(postdown_rules $CAM 8765 eth0)
drop='iptables -I FORWARD 1 -i wg0 -j DROP'
cam="iptables -I FORWARD 1 -i wg0 -d $CAM -p tcp --dport 8765 -j ACCEPT"
back='iptables -I FORWARD 1 -o wg0 -m state --state RELATED,ESTABLISHED -j ACCEPT'
indrop='iptables -I INPUT 1 -i wg0 -j DROP'
inback='iptables -I INPUT 1 -i wg0 -m state --state RELATED,ESTABLISHED -j ACCEPT'
desk='iptables -I INPUT 1 -i wg0 -d 10.8.0.1 -p tcp --dport 8766 -j ACCEPT'
outside='iptables -I INPUT 1 ! -i wg0 -d 10.8.0.0/24 -j DROP'
nat="iptables -t nat -A POSTROUTING -s 10.8.0.0/24 -d $CAM -o eth0 -j MASQUERADE"

for r in "$drop" "$cam" "$back" "$indrop" "$inback" "$desk" "$outside" "$nat"; do check "has: $r" '[ "$(pos "$up" "$r")" -ge 0 ]'; done
check "camera allowed above the forward DROP" '[ "$(pos "$up" "$drop")" -lt "$(pos "$up" "$cam")" ]'
check "replies allowed above the forward DROP" '[ "$(pos "$up" "$drop")" -lt "$(pos "$up" "$back")" ]'
check "box replies allowed above the input DROP" '[ "$(pos "$up" "$indrop")" -lt "$(pos "$up" "$inback")" ]'
check "desk port allowed above the input DROP" '[ "$(pos "$up" "$indrop")" -lt "$(pos "$up" "$desk")" ]'
check "tunnel subnet from outside wg0 dropped, inserted after the desk ACCEPT (sits on top)" '[ "$(pos "$up" "$desk")" -lt "$(pos "$up" "$outside")" ]'
check "the outside DROP never matches wg0 traffic" '[ "$(printf "%s" "$up" | grep -o -- "! -i wg0" | wc -l)" -eq 1 ]'
check "no blanket accept from wg0" '! printf "%s" "$up" | grep -Eq -- "-i wg0 -j ACCEPT"'
check "NAT only to the camera" '! printf "%s" "$up" | grep -q "MASQUERADE" || printf "%s" "$up" | grep -q -- "-d $CAM -o eth0 -j MASQUERADE"'
for r in "$drop" "$cam" "$back" "$indrop" "$inback"; do
    d=${r/-I FORWARD 1/-D FORWARD}; d=${d/-I INPUT 1/-D INPUT}
    check "down removes: $d" '[ "$(pos "$down" "$d")" -ge 0 ]'
done
check "down removes the desk rule" '[ "$(pos "$down" "-D INPUT -i wg0 -d 10.8.0.1 -p tcp --dport 8766 -j ACCEPT")" -ge 0 ]'
check "down removes the outside DROP" '[ "$(pos "$down" "iptables -D INPUT ! -i wg0 -d 10.8.0.0/24 -j DROP")" -ge 0 ]'
check "down removes NAT" '[ "$(pos "$down" "${nat/-A POSTROUTING/-D POSTROUTING}")" -ge 0 ]'
check "down has no inserts" '! printf "%s" "$down" | grep -q -- " -I "'

# --- phone_conf: the code a phone scans (camera only, Mojo Cam only)
c=$(phone_conf PRIVKEYxxxx= 10.8.0.4 BOXPUByyyy= 203.0.113.9 $CAM 192.168.50.5)
check "camera-only AllowedIPs"   'printf "%s" "$c" | grep -qx "AllowedIPs = $CAM/32"'
check "no whole-LAN AllowedIPs"  '! printf "%s" "$c" | grep -q "192.168.50.0/24"'
check "no tunnel-net AllowedIPs" '! printf "%s" "$c" | grep -q "10.8.0.0/24"'
check "own address"              'printf "%s" "$c" | grep -qx "Address = 10.8.0.4/32"'
check "Mojo Cam only"            'printf "%s" "$c" | grep -qx "IncludedApplications = io.github.diverbar.mojocam"'
check "endpoint"                 'printf "%s" "$c" | grep -qx "Endpoint = 203.0.113.9:51820"'
check "keepalive"                'printf "%s" "$c" | grep -qx "PersistentKeepalive = 25"'
check "starts with [Interface]"  '[ "$(printf "%s" "$c" | head -1)" = "[Interface]" ]'
check "[MojoCam] section"        'printf "%s" "$c" | grep -qx "\[MojoCam\]"'
check "Home line"                'printf "%s" "$c" | grep -qx "Home = 192.168.50.5:51820"'
check "Desk line"                'printf "%s" "$c" | grep -qx "Desk = 10.8.0.1:8766"'
check "[MojoCam] after [Peer]"   '[ "$(pos "$c" "[Peer]")" -ge 0 ] && [ "$(pos "$c" "[Peer]")" -lt "$(pos "$c" "[MojoCam]")" ]'

# --- a server config like the installer writes
conf() { cat <<'C'
[Interface]
Address = 10.8.0.1/24
ListenPort = 51820
PrivateKey = SERVERKEY=
PostUp   = true
PostDown = true

[Peer]
# phone-a
PublicKey = APUB=
AllowedIPs = 10.8.0.2/32

[Peer]
# phone-b
PublicKey = BPUB=
AllowedIPs = 10.8.0.3/32
C
}
conf > "$tmp/a.conf"
check "next free after .2 .3 is .4" '[ "$(next_free_ip "$tmp/a.conf")" = 10.8.0.4 ]'
sed 's#10.8.0.3/32#10.8.0.4/32#' "$tmp/a.conf" > "$tmp/gap.conf"
check "next free fills the gap .3"  '[ "$(next_free_ip "$tmp/gap.conf")" = 10.8.0.3 ]'
printf '[Interface]\nAddress = 10.8.0.1/24\n' > "$tmp/empty.conf"
check "first phone gets .2"         '[ "$(next_free_ip "$tmp/empty.conf")" = 10.8.0.2 ]'

check "list_peers names both" '[ "$(list_peers "$tmp/a.conf" | awk "{print \$1}" | paste -sd,)" = "phone-a,phone-b" ]'
check "has_peer finds phone-b" 'has_peer "$tmp/a.conf" phone-b'
check "has_peer: no such phone" '! has_peer "$tmp/a.conf" nobody'

check "peer_name_for_ip finds phone-b" '[ "$(peer_name_for_ip "$tmp/a.conf" 10.8.0.3)" = phone-b ]'
check "peer_name_for_ip unknown is empty" '[ -z "$(peer_name_for_ip "$tmp/a.conf" 10.8.0.9)" ]'
check "peer_name_for_ip box address is empty" '[ -z "$(peer_name_for_ip "$tmp/a.conf" 10.8.0.1)" ]'

cp "$tmp/a.conf" "$tmp/b.conf"; chmod 600 "$tmp/b.conf"
remove_peer "$tmp/b.conf" phone-b
check "remove keeps the file root-only (600)" '[ "$(stat -c %a "$tmp/b.conf")" = 600 ]'
check "remove leaves no temp file behind"   '[ "$(find "$tmp" -name "b.conf.*" | wc -l)" -eq 0 ]'
check "remove replaces the file in one step (temp next to it, then mv)" 'grep -A30 "^remove_peer()" "$root/lib/wg.sh" | grep -q "mv -f" && ! grep -A30 "^remove_peer()" "$root/lib/wg.sh" | grep -q "cat \"\$tmp\" >"' 
check "phone-b gone"              '! grep -q "phone-b\|BPUB" "$tmp/b.conf"'
check "phone-a block unchanged"   '[ "$(sed -n "/# phone-a/,/AllowedIPs/p" "$tmp/b.conf")" = "$(sed -n "/# phone-a/,/AllowedIPs/p" "$tmp/a.conf")" ]'
check "interface unchanged"       '[ "$(sed -n "1,6p" "$tmp/b.conf")" = "$(sed -n "1,6p" "$tmp/a.conf")" ]'
cp "$tmp/a.conf" "$tmp/c.conf"
remove_peer "$tmp/c.conf" phone-a
check "removing the first peer keeps the second" 'grep -q "# phone-b" "$tmp/c.conf" && ! grep -q "phone-a\|APUB" "$tmp/c.conf"'
cp "$tmp/a.conf" "$tmp/d.conf"
check "unknown name fails"        '! remove_peer "$tmp/d.conf" nobody 2>/dev/null'
check "unknown name changes nothing" 'cmp -s "$tmp/a.conf" "$tmp/d.conf"'
check "names must be simple"      '! valid_name "my phone" && ! valid_name "a;rm" && valid_name phone-a'

# --- nothing of any one household in the kit (no home network address outside this tests folder)
check "no home addresses in homebox" '! grep -rE --exclude-dir=tests --exclude-dir=__pycache__ "192\.168\.1\." "$root"'

echo; echo "$fails failed"; [ $fails -eq 0 ]
