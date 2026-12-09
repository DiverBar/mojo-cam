#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Mojo Cam home computer kit: WireGuard firewall rules, phone codes and peer list handling.
# Functions only - source this file; it does nothing by itself.
# A phone in the tunnel may reach ONLY the camera's address and port, and on this computer ONLY the desk
# port (8766). Nothing else at home. Replies to this computer's own traffic still get back.
# Rules are inserted at the top (-I ... 1), and the last one inserted ends up on top, so each DROP is
# inserted before the ACCEPTs that must sit above it.
# Anything for the tunnel subnet that does NOT arrive through wg0 (a home device routing itself to 10.8.0.0/24 via
# this computer) is dropped; it can't match the -i wg0 rules, so the desk ACCEPT is unaffected.

WG_PORT=51820
WG_BOX_ADDR=10.8.0.1
DESK_PORT=8766
APP_ID=io.github.diverbar.mojocam

postup_rules() {   # CAMERA CAMERA_PORT IFACE -> one ';'-joined line for wg0.conf PostUp
    local cam=$1 port=$2 iface=$3
    local r=(
        "iptables -I FORWARD 1 -i wg0 -j DROP"
        "iptables -I FORWARD 1 -o wg0 -m state --state RELATED,ESTABLISHED -j ACCEPT"
        "iptables -I FORWARD 1 -i wg0 -d $cam -p tcp --dport $port -j ACCEPT"
        "iptables -I INPUT 1 -i wg0 -j DROP"
        "iptables -I INPUT 1 -i wg0 -m state --state RELATED,ESTABLISHED -j ACCEPT"
        "iptables -I INPUT 1 -i wg0 -d $WG_BOX_ADDR -p tcp --dport $DESK_PORT -j ACCEPT"
        "iptables -I INPUT 1 ! -i wg0 -d 10.8.0.0/24 -j DROP"
        "iptables -t nat -A POSTROUTING -s 10.8.0.0/24 -d $cam -o $iface -j MASQUERADE"
    )
    local IFS=';'; echo "${r[*]}" | sed 's/;/; /g'
}

postdown_rules() {   # CAMERA CAMERA_PORT IFACE -> the same rules, deleted
    postup_rules "$@" | sed -e 's/-I FORWARD 1/-D FORWARD/g' -e 's/-I INPUT 1/-D INPUT/g' -e 's/-A POSTROUTING/-D POSTROUTING/'
}

valid_name() { [[ $1 =~ ^[A-Za-z0-9][A-Za-z0-9_-]{0,31}$ ]]; }

phone_conf() {   # PRIVKEY ADDR BOX_PUB ENDPOINT CAMERA HOME_IP -> the text a phone scans
    cat <<C
[Interface]
Address = $2/32
PrivateKey = $1
IncludedApplications = $APP_ID

[Peer]
PublicKey = $3
Endpoint = $4:$WG_PORT
AllowedIPs = $5/32
PersistentKeepalive = 25

[MojoCam]
Home = $6:$WG_PORT
Desk = $WG_BOX_ADDR:$DESK_PORT
C
}

list_peers() {   # CONF -> "name address publickey" per phone
    awk '
        /^\[/ { if (name != "") print name, ip, pub; name = ""; ip = ""; pub = ""; peer = ($0 ~ /^\[Peer\]/); next }
        peer && /^# / && name == "" { name = substr($0, 3) }
        peer && /^PublicKey[ \t]*=/ { sub(/^PublicKey[ \t]*=[ \t]*/, ""); pub = $0 }
        peer && /^AllowedIPs[ \t]*=/ { sub(/^AllowedIPs[ \t]*=[ \t]*/, ""); sub(/\/32.*/, ""); ip = $0 }
        END { if (name != "") print name, ip, pub }' "$1"
}

has_peer() { list_peers "$1" | awk -v n="$2" '$1 == n { found = 1 } END { exit !found }'; }

peer_name_for_ip() {   # CONF IP -> the phone whose tunnel address is IP, empty if none
    list_peers "$1" | awk -v ip="$2" '$2 == ip { print $1; exit }'
}

next_free_ip() {   # CONF -> lowest free 10.8.0.N, N >= 2 (.1 is this computer)
    local used n
    used=$(grep -oE '10\.8\.0\.[0-9]+/32' "$1" | sed 's#.*\.##; s#/32##' || true)
    for n in $(seq 2 254); do
        grep -qx "$n" <<<"$used" || { echo "10.8.0.$n"; return 0; }
    done
    echo "No free tunnel address left." >&2; return 1
}

remove_peer() {   # CONF NAME -> deletes that phone's [Peer] block (and the blank line before it); fails if absent
    has_peer "$1" "$2" || { echo "No phone called '$2'." >&2; return 1; }
    local tmp; tmp=$(mktemp "$1.XXXXXX")   # next to the file (same folder, root-only): replaced in one step below
    awk -v n="# $2" '
        function flush() { if (!drop) printf "%s", buf; buf = ""; drop = 0 }
        /^\[/ { flush(); buf = pending $0 "\n"; pending = ""; inpeer = ($0 ~ /^\[Peer\]/); next }
        /^[ \t]*$/ { pending = pending $0 "\n"; next }   # blank lines go with the NEXT section
        { buf = buf pending $0 "\n"; pending = ""; if (inpeer && $0 == n) drop = 1 }
        END { flush(); printf "%s", pending }' "$1" > "$tmp" || { rm -f "$tmp"; return 1; }
    # mv, never "cat tmp > file": a full disk then leaves the old file whole (wg0.conf holds the private key).
    chmod --reference="$1" "$tmp" && mv -f "$tmp" "$1" || { rm -f "$tmp"; return 1; }
}
