#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Laptop test for homebox/mojocam-box: rules that must hold in the script text (no sudo; nothing is run).
# Run: bash homebox/tests/test-box.sh
set -u
here=$(cd "$(dirname "$0")" && pwd)
box="$here/../mojocam-box"
fails=0
check() { if eval "$2"; then echo "ok   $1"; else echo "FAIL $1"; fails=$((fails+1)); fi; }
code=$(grep -v '^[[:space:]]*#' "$box")   # the script without its comment lines

# (1) Menu actions run as their own process, so `set -e` still stops them on the first error.
#     ( cmd_x ) || true would switch errexit off inside cmd_x.
check "no subshell-wrapped actions"   '! grep -Eq "\( *cmd_[a-z_]+" <<<"$code"'
check "no cmd_ call left of || or &&" '! grep -Eq "cmd_[a-z_]+[^|&;]*(\|\||&&)" <<<"$code"'
for a in 'add "$name"' 'remove "$name"' list check change-camera; do
    check "menu runs: $a as its own process" 'grep -Fq "\"\$SELF\" $a" <<<"$code"'
done
check "SELF is this script" 'grep -Eq "^SELF=\\\$\(readlink -f \"\\\$0\"\)" <<<"$code"'

# (2) A phone's code (it holds the phone's private key) is never written to a file.
check "no /dev/shm"                   '! grep -q "/dev/shm" <<<"$code"'
check "QR picture goes through a pipe" 'grep -Eq "qrencode .*-o - *\|" <<<"$code"'
check "no qrencode into a file"       '! grep -Eq "qrencode .*-o [^-]" <<<"$code"'

# (3) Root never deletes inside the desk user's folders itself; it switches to the desk user first.
check "every rm in FETCHED/FORGET goes through as_desk" \
    '! grep -E "rm [^|;]*\\\$\{?(FETCHED|FORGET)" <<<"$code" | grep -vq "as_desk"'
check "as_desk switches to the desk user" 'grep -Eq "^as_desk\(\).*setpriv .*DESK_USER" <<<"$code"'
check "the desk user is mojocam-desk"   'grep -qx "DESK_USER=mojocam-desk" <<<"$code"'
check "change-camera refuses a linked fetched folder" 'grep -Fq "plain_dir \"\$FETCHED\"" <<<"$code"'
check "change-camera starts the tunnel again on any exit" 'grep -Eq "trap .*start_again.* EXIT" <<<"$code"'

# (4) add: an old queued "forget me" for the address about to be handed out is removed first (under the lock).
check "add clears a stale forget for the new address" 'grep -A25 "^cmd_add()" <<<"$code" | grep -Fq "as_desk rm -f -- \"\$FORGET/\$ip\""'
check "  ...before the new peer is written" '[ "$(grep -A25 "^cmd_add()" <<<"$code" | grep -n "FORGET/\$ip" | cut -d: -f1)" -lt "$(grep -A25 "^cmd_add()" <<<"$code" | grep -n "\[Peer\]" | cut -d: -f1)" ]'
check "  ...after the lock is taken" '[ "$(grep -A25 "^cmd_add()" <<<"$code" | grep -n "take_lock" | cut -d: -f1)" -lt "$(grep -A25 "^cmd_add()" <<<"$code" | grep -n "FORGET/\$ip" | cut -d: -f1)" ]'

# (5) wg0.conf (it holds this computer's private key) is replaced in one step, never rewritten in place.
check "no in-place rewrite of wg0.conf" '! grep -Eq "cat +\"?\\\$tmp\"? *> *\"?\\\$CONF" <<<"$code"'
check "rules written to a temp file, then mv" 'grep -A12 "^write_rules_into_conf()" <<<"$code" | grep -Fq "mv -f \"\$tmp\" \"\$CONF\""'
check "  ...with umask 077" 'grep -A12 "^write_rules_into_conf()" <<<"$code" | grep -q "umask 077"'

# (6) after showing a code, the terminal's scrollback is cleared too.
check "scrollback cleared after the code" 'grep -A3 "close_picture$" <<<"$code" | grep -Fq "printf '"'"'\\033[3J'"'"'"'

# (7) check: forwarding on, and the camera + desk firewall rules really in place.
check "check reads ip_forward"         'grep -A40 "^cmd_check()" <<<"$code" | grep -q "net.ipv4.ip_forward"'
check "check tests the camera rule"    'grep -A40 "^cmd_check()" <<<"$code" | grep -Fq "iptables -C FORWARD -i wg0 -d \"\$CAMERA\" -p tcp --dport \"\$CAMERA_PORT\" -j ACCEPT"'
check "check tests the desk rule"      'grep -A40 "^cmd_check()" <<<"$code" | grep -Fq "iptables -C INPUT -i wg0 -d \"\$WG_BOX_ADDR\" -p tcp --dport \"\$DESK_PORT\" -j ACCEPT"'

# (8) check: a stale address (sites not agreeing for over 2 hours) is called out in plain words.
check "check warns when the address hasn't been confirmed" 'grep -A40 "^cmd_check()" <<<"$code" | grep -q "hasn.t been able to confirm the home.s internet address"'
check "  ...after 2 hours" 'grep -A40 "^cmd_check()" <<<"$code" | grep -q "7200"'

echo; echo "$fails failed"; [ $fails -eq 0 ]
