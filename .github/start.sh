#!/bin/bash
# Puts the last release on a phone, chooses a wallpaper with something in front of the clock, updates to the new one, and sees whether that stays open.
# usage: start.sh <last.apk> <new.apk>
set -u
home=app.cautley/.MainActivity
prefs=/data/data/app.cautley/shared_prefs/home.xml
alive() { adb shell pidof app.cautley | tr -d '\r'; }
change() { adb shell am broadcast -p app.cautley -a app.cautley.CHANGE "$@" > /dev/null; }

adb root > /dev/null; adb wait-for-device; sleep 3
adb install -g "$1" || exit 1
adb shell cmd package set-home-activity $home
adb shell am start -W -n $home; sleep 8
adb shell am force-stop app.cautley
adb shell "grep -q others $prefs 2>/dev/null || { [ -f $prefs ] && sed -i 's#</map>#<boolean name=\"others\" value=\"true\" /></map>#' $prefs; }"
adb shell am start -W -n $home; sleep 5
change --es wallpaper Sierra --es behind on; sleep 6
adb shell am start -W -n $home; sleep 6
echo "== before"; adb shell cat $prefs; echo "alive: $(alive)"
adb exec-out screencap -p > before.png

adb logcat -b all -c
adb install -r -g "$2" || exit 1
adb shell am start -W -n $home; sleep 15
one=$(alive); sleep 8; two=$(alive)
adb exec-out screencap -p > after.png
echo "== after: $one, then $two"
adb logcat -b crash -d | head -150 | tee crash.txt
[ -n "$one" ] && [ "$one" = "$two" ] && [ ! -s crash.txt ]
