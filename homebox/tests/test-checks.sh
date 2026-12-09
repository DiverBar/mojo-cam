#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Laptop test for homebox/lib/checks.sh (no sudo, no network). Run: bash homebox/tests/test-checks.sh
set -u
here=$(cd "$(dirname "$0")" && pwd)
root=$(cd "$here/.." && pwd)
# shellcheck source=../lib/checks.sh
source "$root/lib/checks.sh"
fails=0
check() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; fails=$((fails+1)); fi; }

# --- cameras_from_avahi: `avahi-browse -rtp _camremote._tcp` output -> "IPV4 PORT" lines
avahi() { cat <<'A'
+;eth0;IPv6;CamRemote;_camremote._tcp;local
+;eth0;IPv4;CamRemote;_camremote._tcp;local
=;eth0;IPv6;CamRemote;_camremote._tcp;local;Android-2.local;fe80::3aaa:3cff:fe05:7bfe;8765;
=;eth0;IPv4;CamRemote;_camremote._tcp;local;Android-2.local;192.168.50.20;8765;
A
}
check "one IPv4 camera found" '[ "$(avahi | cameras_from_avahi)" = "192.168.50.20 8765" ]'
both() { avahi; echo '=;wlan0;IPv4;CamRemote;_camremote._tcp;local;Android-2.local;192.168.50.20;8765;'; }
check "same camera on two networks listed once" '[ "$(both | cameras_from_avahi)" = "192.168.50.20 8765" ]'
check "nothing found -> no lines" '[ -z "$(printf "" | cameras_from_avahi)" ]'
bad() { echo '=;eth0;IPv4;CamRemote;_camremote._tcp;local;x.local;192.168.50.20;87x65;'; echo '=;eth0;IPv4;X;_camremote._tcp;local;x.local;1.2.3;8765;'; }
check "garbage records ignored" '[ -z "$(bad | cameras_from_avahi)" ]'

# --- looks_shared_address: `tracepath -n` output; shared if any of the first 5 hops is in 100.64.0.0/10
shared() { cat <<'T'
 1?: [LOCALHOST]                      pmtu 1500
 1:  192.168.50.1                                          3.062ms
 2:  100.72.0.1                                           11.188ms
 3:  203.0.113.7                                          12.585ms
T
}
plain() { cat <<'T'
 1?: [LOCALHOST]                      pmtu 1500
 1:  192.168.50.1                                          3.062ms
 1:  192.168.50.1                                          1.899ms
 2:  198.51.100.17                                        11.188ms
 3:  203.0.113.11                                         12.585ms
 4:  no reply
T
}
late() { plain; echo ' 6:  100.64.0.9    20.1ms'; }
check "100.72.0.1 hop -> shared" 'shared | looks_shared_address'
check "home + public hops -> not shared" '! plain | looks_shared_address'
check "100.64.x.x only after hop 5 -> not shared" '! late | looks_shared_address'
check "100.128.0.1 is outside 100.64.0.0/10" '! echo " 2:  100.128.0.1  3ms" | looks_shared_address'
check "100.127.255.1 is inside 100.64.0.0/10" 'echo " 2:  100.127.255.1  3ms" | looks_shared_address'

# --- valid_forget_ip: only a phone's tunnel address 10.8.0.2-254
check "10.8.0.4 yes"       'valid_forget_ip 10.8.0.4'
check "10.8.0.2 yes"       'valid_forget_ip 10.8.0.2'
check "10.8.0.254 yes"     'valid_forget_ip 10.8.0.254'
check "10.8.0.1 no (box)"  '! valid_forget_ip 10.8.0.1'
check "10.8.0.255 no"      '! valid_forget_ip 10.8.0.255'
check "10.8.0.0 no"        '! valid_forget_ip 10.8.0.0'
check "10.8.1.4 no"        '! valid_forget_ip 10.8.1.4'
check "10.8.0.4/32 no"     '! valid_forget_ip 10.8.0.4/32'
check "../x no"            '! valid_forget_ip ../x'
check "10.8.0.04 no"       '! valid_forget_ip 10.8.0.04'
check "empty no"           '! valid_forget_ip ""'

# --- valid_ipv4: plain dotted IPv4 only (camera and home addresses)
check "192.168.50.20 yes"  'valid_ipv4 192.168.50.20'
check "empty no"           '! valid_ipv4 ""'
check "256 part no"        '! valid_ipv4 192.168.50.256'
check "three parts no"     '! valid_ipv4 192.168.50'
check "hostname no"        '! valid_ipv4 camera.local'
check "spaces no"          '! valid_ipv4 "192.168.50.20 x"'
check "leading zero no"    '! valid_ipv4 192.168.050.20'

# --- plain_dir: a real folder, never a symbolic link (root must not be steered elsewhere through one)
pd=$(mktemp -d); mkdir "$pd/real"; ln -s /etc "$pd/link"; ln -s "$pd/real" "$pd/link2"; touch "$pd/file"
check "real folder yes"          'plain_dir "$pd/real"'
check "link to /etc no"          '! plain_dir "$pd/link"'
check "link to a real folder no" '! plain_dir "$pd/link2"'
check "a file no"                '! plain_dir "$pd/file"'
check "missing no"               '! plain_dir "$pd/missing"'
rm -rf "$pd"

echo; echo "$fails failed"; [ $fails -eq 0 ]
