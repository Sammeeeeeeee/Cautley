#!/bin/bash
# Says what the launcher costs, one version beside another: processor time and frames for each thing it does, and which functions they go to. On an emulator these only compare with each other.
# usage: cost.sh <apk>...
set -u
home=app.cautley/.MainActivity
prefs=/data/data/app.cautley/shared_prefs/home.xml
other=com.google.android.apps.nexuslauncher/.NexusLauncherActivity
pid() { adb shell pidof app.cautley | tr -d '\r'; }
spent() { adb shell cat "/proc/$(pid)/stat" | awk '{ print ($14 + $15) * 10 }'; }
drawn() { adb shell dumpsys gfxinfo app.cautley | awk '/Total frames rendered/ { print $4; exit }'; }
away() { adb shell am start -W -a android.settings.SETTINGS > /dev/null; sleep "${1:-1}"; }
threads() { adb shell "cat /proc/$(pid)/task/*/stat" | sed -E 's/^[0-9]+ \((.*)\) (.*)$/\2 \1/' | awk '{ name = $51; for (i = 52; i <= NF; i++) name = name " " $i; all[name] += ($12 + $13) * 10 } END { for (name in all) print all[name] "\t" name }'; }

# What it does.
returns() { for _ in $(seq 10); do away; adb shell input keyevent HOME; sleep 2; done; }
rests() { sleep 62; }
lists() { for _ in $(seq 6); do adb shell input swipe 540 1500 540 500 180; sleep 1.2; adb shell input swipe 540 1100 540 500 120; sleep .8; adb shell input keyevent HOME; sleep 1.2; done; }
hears() { for i in $(seq 40); do adb shell cmd notification post -t "Part $i" same "$i of 40" > /dev/null; done; sleep 1; }

# How much of each, then which threads and functions.
costs() {
  threads > before.txt; a=$(spent); f=$(drawn); "$2"; b=$(spent); echo "== $version, $1: $((b - a)) ms of processor time, $(($(drawn) - f)) frames"
  threads | awk -F '\t' 'NR == FNR { was[$2] = $1; next } $1 > was[$2] { print "   " $1 - was[$2] " ms\t" $2 }' before.txt - | sort -rn | head -6
  adb shell "simpleperf record -p $(pid) -e cpu-clock -f 2000 -g --duration ${3:-30} -o /data/local/tmp/cost.data" > record.txt 2>&1 & "$2"; wait $! || tail -3 record.txt
  for by in "--sort dso" "--sort comm,symbol" "--children --sort comm,symbol" "-g caller --sort comm --percent-limit 1"; do echo "-- $by"; adb shell "simpleperf report -i /data/local/tmp/cost.data --percent-limit .3 $by" 2>&1 | cut -c1-260 | head -2500; done > "cost-$version-$2.txt"
}

adb root; sleep 3; adb wait-for-device
adb shell settings put global hide_error_dialogs 1; adb shell svc power stayon true
for apk in "$@"; do
  adb shell cmd package set-home-activity $other
  adb install -r -d -g "$apk" > /dev/null || exit 1
  version=$(basename "$apk" .apk)
  adb shell appops set app.cautley GET_USAGE_STATS allow
  adb shell cmd notification allow_listener app.cautley/app.cautley.Notices
  adb shell am start -W -n $home > /dev/null; sleep 8
  adb shell am force-stop app.cautley; sleep 1
  cat > prefs.xml <<'P'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><boolean name="guided" value="true" /><boolean name="asked" value="true" /><boolean name="others" value="true" /><boolean name="suggests" value="true" /><boolean name="behind" value="true" /></map>
P
  adb shell "cat > $prefs; chown \$(stat -c %u:%g /data/data/app.cautley) $prefs; restorecon $prefs" < prefs.xml
  # As it is on a phone that has had a night to itself.
  adb shell cmd package set-home-activity $home; adb shell input keyevent HOME; sleep 8
  adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper Sierra > /dev/null; sleep 6
  lists; returns
  adb shell cmd package compile -m speed-profile -f app.cautley
  adb shell am force-stop app.cautley; sleep 15; adb shell input keyevent HOME; sleep 5
  echo "== $version, start: $(spent) ms of processor time"; adb exec-out screencap -p > "$version.png"
  costs "a minute of the home screen" rests 60
  costs "ten returns to it" returns 40
  costs "the list, opened and scrolled six times" lists 28
  away 4; costs "forty notifications, out of sight" hears 12
  adb shell input keyevent HOME; sleep 3
  echo "== $version, memory"; adb shell dumpsys meminfo app.cautley | grep -E "Java Heap:|Native Heap:|Graphics:|TOTAL PSS:|Activities:"
  adb shell dumpsys gfxinfo app.cautley | grep -E "Janky frames:|50th|90th|99th" | head -4
done
