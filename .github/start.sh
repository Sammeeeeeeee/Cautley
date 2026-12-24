#!/bin/bash
# Puts the last release on a phone, updates it to the new one, and sees whether that stays open: with the clock in front, with it behind the wallpaper, as the home app, while it saves its battery, and behind a photo nobody has seen before.
# usage: start.sh <last.apk> <new.apk>
set -u
home=app.cautley/.MainActivity
prefs=/data/data/app.cautley/shared_prefs/home.xml
files=/data/data/app.cautley/files
alive() { adb shell pidof app.cautley | tr -d '\r'; }
open() { adb shell am start -W -n $home | grep -i "status\|error"; }
bad=0

# Changes what is saved while it is closed: name=true, name=false, or name= to forget it.
keep() {
  adb shell am force-stop app.cautley; sleep 1
  adb shell cat $prefs > prefs.xml
  python3 - "$@" <<'P'
import sys, xml.etree.ElementTree as x
try: root = x.parse('prefs.xml').getroot()
except x.ParseError: root = x.Element('map')
for name, value in (it.split('=') for it in sys.argv[1:]):
    for old in root.findall(f"*[@name='{name}']"): root.remove(old)
    if value: x.SubElement(root, 'boolean', name=name, value=value)
x.ElementTree(root).write('prefs.xml', encoding='utf-8', xml_declaration=True)
P
  adb shell "mkdir -p ${prefs%/*}; cat > $prefs; chown -R \$(stat -c %u:%g /data/data/app.cautley) ${prefs%/*}; restorecon -RF ${prefs%/*}" < prefs.xml
}

# Opens it, and sees whether it is the same one a while later.
stays() {
  adb logcat -b all -c
  open; sleep 9; one=$(alive); sleep 5; two=$(alive)
  adb exec-out screencap -p > "$1.png"
  adb logcat -b crash -d | grep -v "beginning of" > crash.txt
  if [ -n "$one" ] && [ "$one" = "$two" ] && ! grep -q app.cautley crash.txt; then echo "== $1: stays open"; else echo "== $1: CRASHES ($one, $two)"; head -60 crash.txt; bad=1; fi
}

adb root; sleep 3; adb wait-for-device
adb install -g "$1" || exit 1
open; sleep 6
keep others=true guided=true
open; sleep 5
adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper Sierra; sleep 6
echo "== the last one"; adb shell cat $prefs; adb shell ls "$files"
adb exec-out screencap -p > last.png

adb install -r -g "$2" || exit 1
keep behind=false; stays front
keep behind=true; stays behind
adb shell cmd package set-home-activity $home; stays home

# Saving its battery it draws in another way. Android only does so off the charger.
adb shell dumpsys battery unplug; adb shell cmd power set-mode 1; sleep 2
[ "$(adb shell settings get global low_power | tr -d '\r')" = 1 ] || { echo "== it saves nothing"; bad=1; }
stays saving
adb shell cmd power set-mode 0; adb shell dumpsys battery reset

# Without the name of the wallpaper it is anyone's photo.
adb shell cmd package set-home-activity com.google.android.apps.nexuslauncher/.NexusLauncherActivity
keep dayWall=
adb shell rm -f "$files/day.near" "$files/day.subject"
open; for i in $(seq 1 60); do adb shell ls "$files/day.near" > /dev/null 2>&1 && break; sleep 2; done; echo "found after $((2 * i)) seconds"
adb shell ls "$files/day.near" || bad=1
adb shell am force-stop app.cautley; stays photo
exit $bad
