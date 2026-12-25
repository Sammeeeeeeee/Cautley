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
adb install -g "$2" || exit 1
open; sleep 6; keep guided=true asked=true; open; sleep 5
adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper Sierra; sleep 6
adb shell ls -l "$files"
adb push app/src/main/res/raw/horse.webp /sdcard/Pictures/given.webp
echo "== scan"; adb shell content call --uri content://media --method scan_file --arg /storage/emulated/0/Pictures/given.webp; sleep 3
echo "== rows"; adb shell "content query --uri content://media/external/images/media --projection _id:_display_name:mime_type:is_pending:owner_package_name"
id=$(adb shell "content query --uri content://media/external/images/media --projection _id --where \"_display_name='given.webp'\"" | grep -o '_id=[0-9]*' | tr -dc 0-9); echo "== id: [$id]"
photo=content://media/external/images/media/$id
try() {
  echo "== try $1"; shift; adb logcat -b all -c; adb shell md5sum "$files/day.jpg"
  "$@"; sleep 2; adb exec-out screencap -p > "try$((n=${n:-0}+1)).png"; sleep 8
  adb shell md5sum "$files/day.jpg"; adb shell ls -l "$files"
  adb shell dumpsys activity permissions | grep -B1 -A4 "app.cautley" | head -20
  adb logcat -d | grep -iE "cautley|MediaProvider|UriGrants|SecurityException|ImageDecoder|FileNotFound" | grep -v "chatty\|ViewRoot\|InputDisp" | tail -40
}
try root adb shell am start -W -a android.intent.action.ATTACH_DATA -d $photo -t image/webp --grant-read-uri-permission -n app.cautley/.Given
adb shell am force-stop app.cautley; sleep 1
try "root, closed before" adb shell am start -W -a android.intent.action.ATTACH_DATA -d $photo -t image/webp --grant-read-uri-permission -n app.cautley/.Given
adb unroot; sleep 4; adb wait-for-device
echo "== rows as shell"; adb shell "content query --uri content://media/external/images/media --projection _id:_display_name:owner_package_name"
adb shell am start -W -a android.intent.action.ATTACH_DATA -d $photo -t image/webp --grant-read-uri-permission -n app.cautley/.Given; sleep 2; adb exec-out screencap -p > try3.png; sleep 8
adb root; sleep 4; adb wait-for-device; adb shell md5sum "$files/day.jpg"; adb shell ls -l "$files"
adb logcat -b crash -d | head -40
exit 1
