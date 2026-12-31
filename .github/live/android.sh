#!/bin/bash
# Live test on an Android emulator: install, log in through the UI with the test subscription, then connect every kind of
# config and prove from two apps what the tunnel does with them. Any connection that fails, an app that gets out beside the
# VPN (LEAK), a game that has no internet or another app that has it in gaming, or nothing to test at all: exit 1.
#
#   shell   (com.android.shell, uid 2000)  the «game» of the gaming runs: the app never lets Chrome or Play Store through its gate
#   chrome  (GameApps.NEVER)               an ordinary app: closed in gaming, through the VPN in anti-filter
#
# The logs of this repository are public: no address, server name, port or subscription is ever printed, only the verdicts.
set -euo pipefail
P=cafe.kankipro.vpn
GAME=com.android.shell
out=live-out; mkdir -p "$out"
work=$(mktemp -d); trap 'rm -rf "$work"' EXIT
code=${LIVE_SUB:-}; code=${code##*/}
[[ $code =~ ^[A-Za-z0-9_-]+$ ]] || { echo "secret LIVE_SUB is not set, or does not end in a subscription code"; exit 1; }
[ -z "${GITHUB_ACTIONS:-}" ] || echo "::add-mask::$code"

fails=()
fail() { echo "   FAIL: $1"; fails+=("$1"); }
# what may be printed of a log line: no addresses, no subscription
clean() { sed -E -e "s/$code/***/g" -e 's/[0-9]{1,3}(\.[0-9]{1,3}){3}(:[0-9]+)?/<ip>/g' -e 's#(https?|vless|vmess|trojan|ss|hysteria2|hy2)://[^ ]*#<url>#g'; }

# the screen as XML; empty when it could not be read (never the file of an earlier screen)
dump() { adb shell 'rm -f /sdcard/ui.xml; uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; if [ -f /sdcard/ui.xml ]; then cat /sdcard/ui.xml; fi'; }
# a screenshot becomes a public file too: none of a screen that may show the subscription (a text field), or that could not be read
shot() {
  local seen; seen=$(dump)
  if [ -z "$seen" ] || [[ $seen == *EditText* || $seen == *"$code"* ]]; then echo "no screenshot $1: the screen may show the subscription"; return; fi
  adb exec-out screencap -p > "$out/$1.png" || echo "no screenshot $1"
}
texts() { dump | python3 -c 'import re,sys; print(" ".join(t for t in re.findall(r"text=\"([^\"]*)\"", sys.stdin.read()) if t)[:400])' | clean; }
# the middle of the node with this text ($1), or of the text field («edit»); empty when it is not on the screen
where() {
  dump | python3 -c '
import re, sys
want = sys.argv[1]
for n in re.findall(r"<node [^>]*>", sys.stdin.read()):
    b = re.search(r"bounds=\"\[(\d+),(\d+)\]\[(\d+),(\d+)\]\"", n)
    if b and ("EditText" in n if want == "edit" else "text=\"%s\"" % want in n):
        x1, y1, x2, y2 = map(int, b.groups()); print((x1 + x2) // 2, (y1 + y2) // 2); break' "$1"
}
tap() { # 1 when it is not there
  local at x y; at=$(where "$1"); [ -n "$at" ] || return 1
  read -r x y <<< "$at"
  adb shell input tap "$x" "$y"
}
# up to $1 seconds until the rest of the line succeeds
wait_for() {
  local end=$((SECONDS + $1)); shift
  until "$@"; do [ "$SECONDS" -lt "$end" ] || return 1; sleep 2; done
}

# ---- the exit address each app gets; empty: no internet
shell_ip() { # HTTP by hand: the emulator has no curl. The input stays open until the answer is there
  local r
  if ! r=$(adb shell '{ printf "GET / HTTP/1.1\r\nHost: api.ipify.org\r\nConnection: close\r\n\r\n"; sleep 8; } | toybox nc -w 6 api.ipify.org 80'); then r=""; fi
  tr -d '\r' <<< "$r" | awk '/^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$/ { ip = $0 } END { print ip }'
}
page_ip() { dump | python3 -c 'import re,sys; m = re.search(r"text=\"(\d{1,3}(?:\.\d{1,3}){3})\"", sys.stdin.read()); print(m.group(1) if m else "")'; }
chrome_seen=""
chrome_sees() { chrome_seen=$(page_ip); [ -n "$chrome_seen" ]; }
chrome_ip() { # into chrome_seen; a new address each time: nothing of an earlier page can be shown for it
  chrome_seen=""
  adb shell am force-stop com.android.chrome
  adb shell am start -a android.intent.action.VIEW -d "'https://api.ipify.org/?n=$RANDOM$RANDOM'" com.android.chrome >/dev/null
  if ! wait_for 25 chrome_sees; then chrome_seen=""; fi
  adb shell am force-stop com.android.chrome
}
verdict() { # address -> none, LEAK, vpn
  if [ -z "$1" ]; then echo none; elif [ "$1" = "$real_shell" ] || [ "$1" = "$real_chrome" ]; then echo LEAK; else echo vpn; fi
}
expect() { # run app wanted got
  echo "   $2: $4 (expected: $3)"
  [ "$3" = "$4" ] || fail "$1: $2 is «$4», expected «$3»"
}

# ---- install, and the addresses without the VPN
adb install -r app.apk
adb shell appops set $P ACTIVATE_VPN allow
real_shell=$(shell_ip)
[ -n "$real_shell" ] || { echo "the emulator itself has no internet"; exit 1; }
chrome_ip
if [ -z "$chrome_seen" ]; then # the first run screens of Chrome
  adb shell am start -a android.intent.action.VIEW -d "'https://api.ipify.org/?n=first'" com.android.chrome >/dev/null
  for b in "Accept &amp; continue" "No thanks" "No, thanks"; do if wait_for 8 tap "$b"; then echo "chrome: tapped $b"; fi; done
  chrome_ip
fi
real_chrome=$chrome_seen
[ -n "$real_chrome" ] || { echo "Chrome opens no page without the VPN: $(texts)"; shot 00-chrome; exit 1; }
echo "without the VPN: the shell and Chrome have internet"

# ---- log in
adb shell am start -W -n $P/.MainActivity >/dev/null
wait_for 40 tap edit || { echo "no login screen: $(texts)"; exit 1; }
adb shell input text "$code"
adb shell input keyevent 4
wait_for 10 tap "ورود" || { echo "no login button: $(texts)"; exit 1; }

# ---- the test hook of the debug build (LiveTest in MainActivity.kt)
log() { adb logcat -d -s KankiLive:I | sed -n 's/.*KankiLive: //p'; }
kk() { # pick mode games nogate
  adb logcat -c
  # single-top: the running activity gets the intent (onNewIntent); an empty value would vanish in adb's shell line
  adb shell am start --activity-single-top --activity-clear-top -n $P/.MainActivity --es kk_pick "'$1'" --es kk_mode "$2" --es kk_games "${3:--}" --es kk_nogate "${4:-0}" >/dev/null
}
state() { log | awk '/^state / { s = $0 } END { print s }'; }
is_on() { [[ "$(state)" == "state ON mode=$1 "* ]]; }
configs() { log | sed -n 's/^cfg //p' | sort -u > "$work/cfgs"; [ -s "$work/cfgs" ]; }
kk "none|none" game
if ! wait_for 60 configs; then echo "login failed, or the subscription has no config: $(texts)"; exit 1; fi
shot 02-login
echo "configs: $(sed -E 's/^[^|]*\|([^ ]*) side=([^ ]*).*/\1 \2/' "$work/cfgs" | sort | uniq -c | tr -s ' ' | tr '\n' ',')"
pickof() { # protocol side -> its first config, «node|protocol»
  awk -F ' side=' -v end="|$1" -v side="$2" '{ split($2, r, " ") } r[1] == side && substr($1, length($1) - length(end) + 1) == end { print $1; exit }' "$work/cfgs"
}

# the socket over which an anti-filter core has its own connections kept out of the VPN (ProtectSocket.kt): its rights and kind, or
# «none». An app that could not open it connects all the same and only says so in its log, so both are looked at.
guard() { adb shell "run-as $P sh -c 'if [ -e files/protect.sock ]; then stat -c %a:%F files/protect.sock; else echo none; fi'" | tr -d '\r'; }
guard_faults() { adb logcat -d -s KankiVPN:W | awk '/protect (socket|question)/ { n++ } END { print n + 0 }'; }

ran=0
run() { # label pick(empty: not in this subscription) mode games nogate wanted_shell wanted_chrome
  local label=$1 pick=$2 got
  if [ -z "$pick" ]; then echo "== $label: not in this subscription"; return; fi
  # the test account allows one device: the panel counts the last config ~30 s after its last data (plus a sync
  # round), so a switch right away is refused as a second device; wait that out (a real user switching does too)
  if [ "$ran" -gt 0 ]; then
    kk "none|none" game; sleep 75
    got=$(guard)
    [ "$got" = none ] || fail "$label: the protect socket of the connection before is still there ($got)"
  fi
  ran=$((ran + 1))
  echo "== $label"
  kk "$pick" "$3" "$4" "$5"
  if ! wait_for 60 is_on "$3"; then
    fail "$label: not connected ($(state | clean))"
    adb logcat -d | grep -i -E "AmneziaWG|GoBackend|BackendException|KankiAwg|KankiVPN|KankiKp|wireguard" | grep -v "KankiLive" | clean | tail -10 | sed 's/^/   log: /' || echo "   log: nothing"
    return
  fi
  got=$(shell_ip)
  if [ -z "$got" ] && [ "$6" = vpn ]; then got=$(shell_ip); fi # one lost connection is not the tunnel's
  expect "$label" shell "$6" "$(verdict "$got")"
  chrome_ip
  if [ -z "$chrome_seen" ] && [ "$7" = vpn ]; then chrome_ip; fi
  expect "$label" chrome "$7" "$(verdict "$chrome_seen")"
  is_on "$3" || fail "$label: did not stay connected ($(state | clean))"
  if [ "$3" = filter ]; then
    got="$(guard), $(guard_faults) faults"
    echo "   protect socket: $got"
    [ "$got" = "600:socket, 0 faults" ] || fail "$label: the core's own sockets are not kept out of the VPN ($got)"
  fi
}
# the tunnel copies first: the test account allows one device, and the server counts the same WireGuard key from two
# addresses (straight and through Iran) as two devices for a while
wg=$(pickof wireguard direct); [ -n "$wg" ] || wg=$(pickof wireguard tunnel)
run "WireGuard tunnel, gaming" "$(pickof wireguard tunnel)" game $GAME 0 vpn none
run "WireGuard direct, gaming" "$(pickof wireguard direct)" game $GAME 0 vpn none
run "WireGuard, without the games gate" "$wg" game $GAME 1 vpn vpn
run "AmneziaWG direct, gaming" "$(pickof amneziawg-direct direct)" game $GAME 0 vpn none
run "AmneziaWG tunnel, gaming" "$(pickof amneziawg tunnel)" game $GAME 0 vpn none
[ "$ran" -gt 0 ] || fail "no gaming config in this subscription: the games gate was not tested"
run "WireGuard, gaming, neither app is a game" "$wg" game com.example.notagame 0 none none
# anti-filter (every app through the VPN): Xray and Hysteria2, straight and through Iran
gaming=$ran
run "Xray direct, anti-filter" "$(pickof xray direct)" filter - 0 vpn vpn
run "Xray tunnel, anti-filter" "$(pickof xray tunnel)" filter - 0 vpn vpn
run "Hysteria2 direct, anti-filter" "$(pickof hysteria2 direct)" filter - 0 vpn vpn
run "Hysteria2 tunnel, anti-filter" "$(pickof hysteria2 tunnel)" filter - 0 vpn vpn
[ "$ran" -gt "$gaming" ] || fail "no anti-filter config in this subscription"
shot 03-connect

# ---- the app's own «ping all» and the gaming measurement, beside the live connection
pinged() { [ -n "$(log | awk '/^pingall done/ { d = $0 } END { print d }')" ]; }
kk "PINGALL|" game
if wait_for 120 pinged; then
  echo "== ping: $(log | awk '/^ping / { n++; if ($0 ~ / ping=[0-9]/) ok++ } END { printf "%d of %d configs answered", ok, n }')" # a silent one is the server's word, not a failure of the app
else fail "«ping all» did not end"; fi
crashes() { adb logcat -d | awk '/FATAL EXCEPTION/ { n++ } END { print n + 0 }'; }
crash=$(crashes)
[ "$crash" = 0 ] || fail "$crash crashes in the log"

# ---- the release as users get it (R8: no name of the app's own code is left), put over the debug build like an update: it still
# opens the kept account, finds what it looks up by name (its fonts, the tun2socks bridge) and connects with the config chosen last
release() {
  local got lost
  echo "== the minified release, over the same account"
  adb shell am force-stop $P
  sleep 75 # one device, as above
  adb logcat -c
  if ! adb install -r release.apk; then fail "release: not installed over the debug build"; return; fi
  adb shell am start -W -n $P/.MainActivity >/dev/null
  if wait_for 20 tap "بعداً"; then echo "   the guide is put off"; fi
  if ! wait_for 40 tap "اتصال"; then fail "release: no Connect button: $(texts)"; adb logcat -d -s AndroidRuntime:E | clean | tail -12; return; fi
  if ! wait_for 60 where_on; then fail "release: not connected: $(texts)"
  else
    got=$(shell_ip)
    if [ -z "$got" ]; then got=$(shell_ip); fi
    expect "release" shell vpn "$(verdict "$got")"
    # an anti-filter config: its core is reached only through tun2socks, so the bridge of the minified build works too
    [[ $(adb shell ps -A) == *libxray.so* ]] || fail "release: the core behind tun2socks is not running"
  fi
  shot 04-release
  lost=$(adb logcat -d -s KankiFonts:W KankiVPN:W AndroidRuntime:E | awk '/no font|tun2socks library|FATAL EXCEPTION/ { n++ } END { print n + 0 }')
  [ "$lost" = 0 ] || { fail "release: $lost names are gone, or it crashed"; adb logcat -d -s KankiFonts:W KankiVPN:W AndroidRuntime:E | clean | tail -20; }
}
where_on() { [ -n "$(where "لمس برای قطع")" ]; }
if [ "$ran" -gt "$gaming" ]; then release; fi

echo
if [ "${#fails[@]}" -gt 0 ]; then echo "FAILED (${#fails[@]} of $ran connections and checks):"; printf ' - %s\n' "${fails[@]}"; exit 1; fi
echo "all $ran connections passed"
