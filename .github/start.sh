#!/bin/bash
# Puts the last release on a phone, updates it to the new one, and sees whether that stays open, also as the home app, with what Android has to allow, and with a dock that suggests.
# With the tester it goes on: with the clock behind the wallpaper, while it saves its battery, behind a photo nobody has seen before, in the weather, by day and by night, tilted, with the smart search, with what goes on in other apps, with a photo from a gallery, with a work profile, and with a wallpaper that is only tried.
# usage: start.sh <last.apk> <new.apk> [<tester.apk>]
set -u
home=app.cautley/.MainActivity
prefs=/data/data/app.cautley/shared_prefs/home.xml
files=/data/data/app.cautley/files
alive() { adb shell pidof app.cautley | tr -d '\r'; }
open() { adb shell am start -W -n $home | grep -i "status\|error"; }
bad=0

# Changes what is saved while it is closed: name=true, name=false, name=text, or name= to forget it.
keep() {
  adb shell am force-stop app.cautley; sleep 1
  adb shell cat $prefs > prefs.xml
  python3 - "$@" <<'P'
import sys, xml.etree.ElementTree as x
try: root = x.parse('prefs.xml').getroot()
except x.ParseError: root = x.Element('map')
for name, value in (it.split('=', 1) for it in sys.argv[1:]):
    for old in root.findall(f"*[@name='{name}']"): root.remove(old)
    if value in ('true', 'false'): x.SubElement(root, 'boolean', name=name, value=value)
    elif value: x.SubElement(root, 'string', name=name).text = value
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

# Taps whatever says this until it no longer does, or only "once", and swipes up until it is on the screen. It has to stand still first: a slow keyboard moves it.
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
      [ "${2-}" = once ] && { echo "== $1: pressed at $tapped"; return; }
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
adb shell cmd package set-home-activity $home; stays home
# What Android does not allow yet is asked once.
keep asked=; stays setup
press "Done"

# It learns from what Android has seen, and says so in the dock.
adb shell appops set app.cautley GET_USAGE_STATS allow
adb shell cmd package set-home-activity $home; open; sleep 5
for i in 1 2 3 4 5 6; do for app in com.android.settings com.google.android.deskclock com.google.android.contacts com.android.chrome; do
  adb shell monkey -p $app -c android.intent.category.LAUNCHER 1 > /dev/null 2>&1; sleep 1.5; adb shell input keyevent HOME; sleep 1
done; done
# The home app starts again at once when it is closed, and would write back what it knows.
adb shell cmd package set-home-activity com.google.android.apps.nexuslauncher/.NexusLauncherActivity
keep suggests=true errands=true smart=true; adb shell cmd notification allow_listener app.cautley/app.cautley.Notices; adb shell cmd package set-home-activity $home; stays dock
# What it learns at night goes on without falling over.
adb shell cmd jobscheduler run -f app.cautley 1; sleep 15; adb logcat -d -b crash | grep -q 'app.cautley' && { echo "== night: FELL OVER"; bad=1; }
adb shell input keyevent SLEEP; sleep 2; adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard; sleep 3; adb exec-out screencap -p > dock-again.png
echo "== habits: $(adb shell cat "$files/habits" | wc -l)"
[ "$(adb shell cat "$files/habits" | wc -l)" -ge 20 ] || { echo "== dock: LEARNS NOTHING"; bad=1; }
adb shell cut -f3,5 "$files/habits" | sort | uniq -c
[ -n "${3-}" ] || exit $bad

# The list has what is likely to be done next.
adb shell input swipe 540 1500 540 300 200; sleep 12; adb exec-out screencap -p > pills.png
# The search works out sums, and knows who there is. Whether the web answers is not up to it.
adb shell pm grant app.cautley android.permission.READ_CONTACTS
adb shell content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:
who=$(adb shell content query --uri content://com.android.contacts/raw_contacts --projection _id | tail -1 | grep -o '[0-9]*' | tail -1)
adb shell content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$who --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:Zelda
finds() {
  press "Search apps" once; adb shell "input keycombination 113 29; input keyevent DEL; input text '$1'"; sleep 8; adb exec-out screencap -p > "search-$2.png"
  adb shell "uiautomator dump /sdcard/screen.xml > /dev/null; cat /sdcard/screen.xml" | grep -q "text=\"$3\"" && echo "== search: finds $2" || { echo "== search: NO $2"; return 1; }
}
finds "12*7" sum 84 || bad=1
finds zel contact Zelda || bad=1
finds "why%sis%sthe%ssky" web "why is the sky blue"
adb shell input keyevent BACK; sleep 3; adb shell input keyevent BACK; sleep 3
# A code stands above the dock. From Android 15 only the home app may read one, so with another home app it should not.
adb install -g "$3" > /dev/null
code() {
  adb shell cmd notification disallow_listener app.cautley/app.cautley.Notices; adb shell cmd notification allow_listener app.cautley/app.cautley.Notices; sleep 3
  adb shell am start -W -n app.cautley.tester/.Main --es send Code > /dev/null; sleep 4; open; sleep 12; adb exec-out screencap -p > "code-$1.png"
  adb shell "uiautomator dump /sdcard/screen.xml > /dev/null; cat /sdcard/screen.xml" | grep -q "Copy 482913"; local got=$?
  adb shell am force-stop app.cautley.tester; return $got
}
code home || { echo "== code: NOT SHOWN"; bad=1; }
adb shell cmd package set-home-activity com.google.android.apps.nexuslauncher/.NexusLauncherActivity
if code other; then echo "== code: shown with another home app too"; else echo "== code: Android hides it with another home app"; fi
# Whoever listens is started again at once as well.
adb shell cmd notification disallow_listener app.cautley/app.cautley.Notices; keep suggests= errands= smart=

keep behind=true; stays behind
# Only a real phone can draw the first three.
adb shell cmd uimode night yes
for wall in Sun Dunes Bands Sierra; do adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper $wall; sleep 6; stays $wall; done
adb shell cmd uimode night no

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

# Somewhere on the equator where the sun says it is this hour.
where() { python3 -c "import time; now = time.gmtime(); east = round(($1 - now.tm_hour - now.tm_min / 60) * 15); print(f'$1 h\\t0.0\\t{(east + 180.0) % 360 - 180}')"; }
# Has it believe in this weather there: a code, millimetres of rain, centimetres of snow, degrees.
sky() {
  python3 - "$@" > weather.json <<'P'
import json, sys, time
place, code, rain, snow, warm = sys.argv[1], *map(float, sys.argv[2:])
now = int(time.time())
hours = dict(time=[now - now % 3600 + 3600 * i for i in range(-12, 24)], weather_code=[code] * 36, rain=[rain] * 36, snowfall=[snow] * 36, temperature_2m=[warm] * 36,
             relative_humidity_2m=[95] * 36, cloud_cover=[100] * 36, visibility=[3000] * 36, wind_speed_10m=[6] * 36, wind_gusts_10m=[12] * 36, wind_direction_10m=[250] * 36)
print(json.dumps(dict(place=place, at=now * 1000, said=json.dumps(dict(hourly=hours)))))
P
  adb shell "mkdir -p $cache; cat > $cache/weather.json; chown -R \$(stat -c %u:%g /data/data/app.cautley) $cache; restorecon -RF $cache" < weather.json
}
cache=/data/data/app.cautley/cache
spent() { adb shell cat "/proc/$(alive)/stat" | awk '{ print ($14 + $15) * 10 }'; }

keep sun=true "place=$(where 17.8)"; stays sunset
keep "place=$(where 24)"; stays night
keep tilt=true; stays straight; adb exec-out screencap > straight.raw
for i in 1 2 3; do adb emu sensor set gyroscope 0:0.7:0 > /dev/null; sleep .4; done
# How far the grass in the middle went to one side. The sky and the ridge hardly do, and without a graphics chip the first such picture takes its time.
far() { python3 - <<'P'
a, b = (open(it + '.raw', 'rb').read() for it in ('straight', 'tilted'))
wide = int.from_bytes(a[:4], 'little')
def row(it, y): return it[16 + y * wide * 4 + 1:16 + (y + 1) * wide * 4:4]
def off(by): return sum(abs(row(a, y)[x] - row(b, y)[x + by]) for y in range(2320, 2350, 3) for x in range(360, 660))
print(abs(min(range(-110, 111), key=lambda by: (off(by), abs(by)))))
P
}
for i in $(seq 1 10); do sleep 3; adb exec-out screencap > tilted.raw; [ "$(far)" -ge 10 ] && break; done
adb exec-out screencap -p > tilted.png
echo "== tilted: moves $(far)"; [ "$(far)" -ge 10 ] || { echo "== tilted: NOTHING MOVES"; bad=1; }
adb emu sensor set gyroscope 0:0:0 > /dev/null
[ "$(alive)" = "$two" ] || { echo "== tilted: CRASHES"; adb logcat -b crash -d | head -60; bad=1; }
at=$(where 24); keep weather=true "place=$at"; sky "$at" 99 20 0 14; stays storm
a=$(spent); sleep 10; b=$(spent); adb shell am start -W -a android.settings.SETTINGS > /dev/null; sleep 4; c=$(spent); sleep 10; d=$(spent)
echo "== ten seconds of a storm: $((b - a)) ms of processor time, and out of sight $((d - c)) ms"
[ $((d - c)) -lt 1500 ] || { echo "== storm: GOES ON out of sight"; bad=1; }
at=$(where 12); keep "place=$at"; sky "$at" 75 0 3 -6; stays snow
# The service turns away addresses that many share, so no answer is no fault.
adb shell am force-stop app.cautley; adb shell rm -f $cache/weather.json; keep "place=$(printf 'London\t51.51\t-0.13')"
open; sleep 12; echo "== forecast: $(adb shell cat $cache/weather.json 2>&1 | head -c 200)"
keep sun= tilt= weather= place=

# What goes on in another app stands with the clock: one that asks the way Android wants, and a timer, which counts. What only Samsung's own apps may say does not.
adb shell cmd notification allow_listener app.cautley/app.cautley.Notices
for kind in Delivery Timer Samsung; do
  adb shell am start -W -n app.cautley.tester/.Main --es send $kind > /dev/null; sleep 4; adb exec-out screencap -p > "sends-$kind.png"
  open; sleep 6; adb exec-out screencap -p > "shows-$kind.png"
  sleep 3; adb exec-out screencap -p > later.png
  adb shell dumpsys notification --noredact | grep -A12 "NotificationRecord.*app.cautley.tester" | grep -o "flags=[A-Z_|]*" | sort -u
  [ $kind != Delivery ] || adb shell "uiautomator dump /sdcard/screen.xml > /dev/null; cat /sdcard/screen.xml" | grep -q "5 min" || { echo "== $kind: NOT SHOWN"; bad=1; }
  [ $kind != Timer ] || ! cmp -s "shows-$kind.png" later.png || { echo "== $kind: DOES NOT COUNT"; bad=1; }
  [ $kind != Samsung ] || ! adb shell "uiautomator dump /sdcard/screen.xml > /dev/null; cat /sdcard/screen.xml" | grep -q "Timer" || { echo "== $kind: SHOWN, from an app that is not Samsung's"; bad=1; }
  adb shell am force-stop app.cautley.tester; sleep 2
done
rm later.png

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

# Only the tick keeps a wallpaper. The home gesture starts the home app anew if it was opened in another way, so that comes first.
tries() { adb shell input swipe 540 900 540 900 900; sleep 3; press "Wallpaper"; press "$1" once; sleep 5; adb exec-out screencap -p > "$2.png"; }
hung() { sleep 5; now=$(adb shell cat $prefs | sed -n 's/.*name="dayWall">\([^<]*\).*/\1/p' | tr -d '\r'); [ "$now" = "$1" ] && echo "== $1 hangs" || { echo "== $now HANGS, not $1"; bad=1; }; }
adb shell cmd package set-home-activity $home; adb shell input keyevent HOME; sleep 10
adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper Sierra; sleep 8
tries "Dune" tried; adb shell input keyevent HOME; hung Sierra
tries "Dune" chosen; press "Done"; hung Dune
adb shell ls "$files/earlier" | grep Sierra || { echo "== nothing from EARLIER"; bad=1; }
exit $bad
