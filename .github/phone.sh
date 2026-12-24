#!/bin/bash
# Installs each APK on the running emulator, walks through the first start, plays live radio and then presses around at random.
# A crash fails the build. Playback needs outside services, so a problem there is only reported as a warning.
set -uo pipefail
PKG=com.laisadevstudio.beatdrop
OUT=phone; mkdir -p $OUT; BAD=0
shot() { adb exec-out screencap -p > "$OUT/$N-$1.png"; }
# tap TEXT: finds a control by its visible text or description and presses its middle.
tap() {
  for _ in 1 2 3 4 5 6; do
    adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb pull -q /sdcard/ui.xml "$OUT/ui.xml" > /dev/null 2>&1 || adb pull /sdcard/ui.xml "$OUT/ui.xml" > /dev/null 2>&1
    P=$(python3 - "$1" "$OUT/ui.xml" <<'PY'
import re, sys, xml.etree.ElementTree as E
try: nodes = list(E.parse(sys.argv[2]).iter('node'))
except Exception: sys.exit()
hit = [n for n in nodes if sys.argv[1] in (n.get('text'), n.get('content-desc'))]
if hit:
    a, b, c, d = map(int, re.findall(r'\d+', hit[0].get('bounds'))); print((a + c) // 2, (b + d) // 2)
PY
)
    [ -n "$P" ] && { adb shell input tap $P; echo "tapped $1 at $P"; sleep 2; return 0; }
    sleep 2
  done
  echo "::warning::$N: could not find '$1'"; return 1
}
crashed() {
  adb logcat -d -b crash > "$OUT/$N-crash.txt" 2>&1
  if grep -q "Process: $PKG" "$OUT/$N-crash.txt"; then echo "::error::$N crashed: $1"; cat "$OUT/$N-crash.txt"; BAD=1; return 0; fi
  return 1
}
# The media session reports state 3 while playing, and a position that moves.
session() { adb shell dumpsys media_session | grep -A 25 "package=$PKG" | grep -m1 -E "state=PlaybackState"; }

adb shell settings put global window_animation_scale 0; adb shell settings put global transition_animation_scale 0
for APK in apk/*.apk; do
  N=$(basename "$APK" .apk); echo "::group::$N"
  adb uninstall $PKG > /dev/null 2>&1
  adb install "$APK" || { BAD=1; continue; }
  adb logcat -c; adb logcat -b crash -c
  adb shell am start -W -n $PKG/.MainActivity; sleep 10; shot 1-start
  crashed "on start" && continue
  tap "Get started"; tap "Continue"; tap "Electronic"; shot 2-genres; tap "Continue"; tap "Not now"; sleep 15; shot 3-home
  tap "Search"; sleep 3; shot 4-search; tap "Library"; shot 5-library; tap "Settings"; shot 6-settings; tap "Home"; sleep 2
  tap "Live radio" && sleep 6 && tap "Groove Salad"; sleep 12; A=$(session); sleep 5; B=$(session); shot 7-playing
  echo "before: $A"; echo "after:  $B"
  if echo "$B" | grep -qE "state=(PLAYING\(3\)|3)"; then echo "::notice::$N: live radio is playing"; else echo "::warning::$N: live radio is not playing: $B"; fi
  adb shell cmd statusbar expand-notifications; sleep 3; shot 8-notification; adb shell cmd statusbar collapse
  crashed "during the walk-through" && continue
  adb shell monkey -p $PKG -s 7 --throttle 150 --pct-syskeys 0 --ignore-timeouts --ignore-security-exceptions 500 > "$OUT/$N-monkey.txt" 2>&1; tail -3 "$OUT/$N-monkey.txt"; shot 9-after-monkey
  crashed "during random presses"
  echo "::endgroup::"
done
exit $BAD
