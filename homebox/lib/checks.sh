#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Mojo Cam home computer kit: small checks that read text and answer yes/no.
# Functions only - source this file; it does nothing by itself. Nothing here needs root or the network.

valid_ipv4() {   # ADDR -> true for a plain dotted IPv4 address (four parts 0-255, no leading zeros)
    local part
    [[ $1 =~ ^([0-9]{1,3})\.([0-9]{1,3})\.([0-9]{1,3})\.([0-9]{1,3})$ ]] || return 1
    for part in "${BASH_REMATCH[@]:1}"; do
        [[ $part =~ ^(0|[1-9][0-9]*)$ ]] && [ "$part" -le 255 ] || return 1
    done
}

valid_forget_ip() {   # IP -> true only for a phone's tunnel address, 10.8.0.2 to 10.8.0.254
    [[ $1 =~ ^10\.8\.0\.([1-9][0-9]{0,2})$ ]] || return 1
    [ "${BASH_REMATCH[1]}" -ge 2 ] && [ "${BASH_REMATCH[1]}" -le 254 ]
}

cameras_from_avahi() {   # stdin: `avahi-browse -rtp _camremote._tcp` -> "IPV4 PORT" per camera, each once
    # Resolved records look like: =;IFACE;IPv4;NAME;_camremote._tcp;local;HOST;ADDRESS;PORT;TXT
    local kind _iface _proto _name _type _domain _host addr port _rest
    while IFS=';' read -r kind _iface _proto _name _type _domain _host addr port _rest; do
        [ "$kind" = "=" ] || continue
        valid_ipv4 "$addr" || continue
        [[ $port =~ ^[1-9][0-9]{0,4}$ ]] && [ "$port" -le 65535 ] || continue
        echo "$addr $port"
    done | awk '!seen[$0]++'
}

looks_shared_address() {   # stdin: `tracepath -n` -> true if any of the first 5 hops is in 100.64.0.0/10
    # (100.64.0.0/10 is the range internet providers use when many homes share one public address.)
    awk '
        match($0, /^ *[0-9]+\??: +[0-9.]+/) {
            hop = $1; sub(/\??:$/, "", hop)
            if (hop + 0 > 5) next
            n = split($2, o, ".")
            if (n == 4 && o[1] == 100 && o[2] >= 64 && o[2] <= 127) found = 1
        }
        END { exit !found }'
}

plain_dir() {   # DIR -> true only for a real folder, never a symbolic link (not even one to a folder)
    [ -d "$1" ] && [ ! -L "$1" ]
}
