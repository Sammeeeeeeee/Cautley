#!/bin/bash
# Puts the last release on a phone, updates it to the new one, and sees whether that stays open: with the clock in front, with it behind the wallpaper, as the home app, with what Android has to allow, while it saves its battery, behind a photo nobody has seen before, with one from a gallery, and with a work profile.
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
  adb logcat -b system -d | grep "ANR in app.cautley" >> crash.txt
  if [ -n "$one" ] && [ "$one" = "$two" ] && ! grep -q app.cautley crash.txt; then echo "== $1: stays open"; else echo "== $1: CRASHES ($one, $two)"; head -60 crash.txt; bad=1; fi
}

# Taps whatever says this until it no longer does, and swipes up until it is on the screen. It has to stand still first: a slow keyboard moves it.
press() {
  was=; tapped=
  for i in $(seq 1 14); do
    adb shell "rm -f /sdcard/screen.xml; uiautomator dump /sdcard/screen.xml > /dev/null 2>&1; cat /sdcard/screen.xml 2> /dev/null" > screen.xml
    [ -s screen.xml ] || { sleep 1; continue; }
    at=$(python3 - "$1" <<'P'
import re, sys
for it in re.findall(r'<node [^>]*>', open('screen.xml', encoding='utf-8').read()):
    if f'text="{sys.argv[1]}"' in it or f'content-desc="{sys.argv[1]}"' in it:
        a, b, c, d = map(int, re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', it).groups())
        print((a + c) // 2, (b + d) // 2)
        break
P
)
    if [ -z "$at" ]; then
      [ -n "$tapped" ] && { echo "== $1: pressed at $tapped"; return; }
      adb shell input swipe 540 1200 540 400 500
    elif [ "$at" = "$was" ]; then
      adb shell input tap $at; tapped=$at; sleep 2
    fi
    was=$at; sleep 1
  done
  [ -n "$tapped" ] && echo "== $1: DOES NOTHING at $tapped" || echo "== $1: NOWHERE"; bad=1
}

adb root; sleep 3; adb wait-for-device
# A slow phone says that it is not responding, over every picture. From here on what hangs is closed instead, and that shows below. Starting again takes away what it has already said.
adb shell settings put global hide_error_dialogs 1; sleep 5
timeout 300 adb shell 'setprop sys.boot_completed 0; stop; sleep 2; start; while [ "$(getprop sys.boot_completed)" != 1 ]; do sleep 2; done' || exit 1
sleep 15
echo "== boxes: $(adb shell settings get global hide_error_dialogs) $(adb shell dumpsys window windows | grep -o 'Application Not Responding: [a-z.]*' | sort -u | tr '\n' ' ')"
adb install -g "$1" || exit 1
open; sleep 6
keep others=true guided=true asked=true
open; sleep 5
adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper Sierra; sleep 6
echo "== the last one"; adb shell cat $prefs; adb shell ls "$files"
adb exec-out screencap -p > last.png

adb install -r -g "$2" || exit 1
keep behind=false; stays front
keep behind=true; stays behind
# Only a real phone can draw the first three.
adb shell cmd uimode night yes
for wall in Sun Dunes Bands Sierra; do adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper $wall; sleep 6; stays $wall; done
adb shell cmd uimode night no
adb shell cmd package set-home-activity $home; stays home
# What Android does not allow yet is asked once.
keep asked=; stays setup
press "Done"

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

# "Set as" in a gallery only lets it read that one photo.
adb push app/src/main/res/raw/horse.webp /sdcard/Pictures/given.webp > /dev/null
adb shell content call --uri content://media --method scan_file --arg /storage/emulated/0/Pictures/given.webp > /dev/null; sleep 2
id=$(adb shell "content query --uri content://media/external/images/media --projection _id --where \"_display_name='given.webp'\"" | grep -o '_id=[0-9]*' | tr -dc 0-9)
given="-a android.intent.action.ATTACH_DATA -d content://media/external/images/media/$id -t image/webp"
adb shell cmd package query-activities --brief $given | grep -q "app.cautley/" || { echo "== given: NOT OFFERED for photo $id"; bad=1; }
was=$(adb shell md5sum "$files/day.jpg")
# Android never lets root pass one on.
adb unroot; sleep 3; adb wait-for-device
adb shell am start -W $given --grant-read-uri-permission -n app.cautley/.Given | grep -i "status\|error"; sleep 12
adb root; sleep 3; adb wait-for-device
now=$(adb shell md5sum "$files/day.jpg")
[ -n "$now" ] && [ "$now" != "$was" ] && echo "== given: hangs" || { echo "== given: NOTHING CHANGED"; bad=1; }
stays given

# Its work apps have a list of their own, which only the home app may pause.
adb shell cmd package set-home-activity $home
work=$(adb shell pm create-user --profileOf 0 --managed Work | grep -o 'id [0-9]*' | tr -dc 0-9)
if [ -n "$work" ] && adb shell am start-user -w "$work" | grep -q Success; then
  stays profile
  press "Show work apps"; adb exec-out screencap -p > work.png
  press "Pause work"; sleep 5; adb exec-out screencap -p > paused.png
  press "Resume work"; sleep 5
  [ "$(alive)" = "$two" ] || { echo "== work: CRASHES"; adb logcat -b crash -d | head -60; bad=1; }
  adb shell pm remove-user "$work"; stays alone
else
  echo "== profile: this phone cannot make one, so work is not tried"
fi
exit $bad
