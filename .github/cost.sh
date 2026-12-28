#!/bin/bash
# Says what the launcher costs, one version beside another: processor time and frames for each thing it does, and which functions they go to. An emulator draws with the processor what a phone draws with its graphics chip, so that is counted apart, and what Android does for it as well.
# usage: cost.sh <apk>...
set -u
home=app.cautley/.MainActivity
data=/data/data/app.cautley
other=com.google.android.apps.nexuslauncher/.NexusLauncherActivity
pid() { adb shell pidof app.cautley | tr -d '\r'; }
theirs() { adb shell 'cat /proc/$(pidof system_server)/stat /proc/$(pidof com.android.providers.calendar)/stat 2> /dev/null' | sed 's/^.*) //' | awk '{ all += ($12 + $13) * 10 } END { print all + 0 }'; }
drawn() { adb shell dumpsys gfxinfo app.cautley | awk '/Total frames rendered/ { print $4; exit }'; }
away() { adb shell am start -W -a android.settings.SETTINGS > /dev/null; sleep "${1:-1}"; }
threads() { adb shell "cat /proc/$(pid)/task/*/stat; sed 's/(.*)/(everything)/' /proc/$(pid)/stat" | sed -E 's/^[0-9]+ \((.*)\) (.*)$/\2 \1/' | awk '{ name = $51; for (i = 52; i <= NF; i++) name = name " " $i; all[name] += ($12 + $13) * 10 } END { for (name in all) print all[name] "\t" name }'; }

# Puts a file where the launcher keeps its own.
gives() { adb shell "cd $data; mkdir -p ${1%/*}; cat > $1; chown -R \$(stat -c %u:%g .) ${1%/*}; restorecon -RF $data/${1%/*}"; }

# What it does.
returns() { for _ in $(seq 20); do away; adb shell input keyevent HOME; sleep 2; done; }
rests() { sleep 62; }
lists() { for _ in $(seq 6); do adb shell input swipe 540 1500 540 500 180; sleep 1.2; adb shell input swipe 540 1100 540 500 120; sleep .8; adb shell input keyevent HOME; sleep 1.2; done; }
hears() { for i in $(seq 40); do adb shell cmd notification post -t "Part $i" same "$i of 40" > /dev/null; done; sleep 1; }

# How much of it is its own, drawing and Android's, then which threads and functions. The picture shows where it was.
tells() {
  awk -F '\t' -v what="$version, $1" -v rest="$2" 'NR == FNR { was[$2] = $1; next } { did[$2] = $1 - was[$2] } END { print "== " what ": " did["everything"] - did["RenderThread"] " ms of its own, " did["RenderThread"] + 0 " ms drawing, " rest }' before.txt after.txt
  awk -F '\t' 'NR == FNR { was[$2] = $1; next } $1 > was[$2] && $2 != "everything" { print "   " $1 - was[$2] " ms\t" $2 }' before.txt after.txt | sort -rn | head -7
}
costs() {
  threads > before.txt; a=$(theirs); f=$(drawn)
  adb shell "simpleperf record -p $(pid) -e cpu-clock -f 1000 -g --duration $3 -o /data/local/tmp/cost.data" > record.txt 2>&1 & "$2"
  threads > after.txt; tells "$1" "$(($(theirs) - a)) ms in Android, $(($(drawn) - f)) frames"
  adb exec-out screencap -p > "cost-$version-$2.png"; wait $! || tail -3 record.txt
  for by in "--sort comm,dso" "--sort comm,symbol" "--children --sort comm,symbol" "-g caller --sort comm --percent-limit 1"; do echo "-- $by"; adb shell "simpleperf report -i /data/local/tmp/cost.data --percent-limit .1 $by" 2>&1 | cut -c1-260 | head -2500; done > "cost-$version-$2.txt"
}

adb root; sleep 3; adb wait-for-device
adb shell settings put global hide_error_dialogs 1; adb shell svc power stayon true
for apk in "$@"; do
  adb shell cmd package set-home-activity $other
  adb uninstall app.cautley > /dev/null 2>&1; adb install -g "$apk" > /dev/null || exit 1
  version=$(basename "$apk" .apk)
  adb shell appops set app.cautley GET_USAGE_STATS allow
  adb shell am start -W -n $home > /dev/null; sleep 8
  adb shell am force-stop app.cautley; sleep 1
  cat > prefs.xml <<'P'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><boolean name="guided" value="true" /><boolean name="asked" value="true" /><boolean name="others" value="true" /><boolean name="suggests" value="true" /><boolean name="behind" value="true" /></map>
P
  gives shared_prefs/home.xml < prefs.xml
  # What somebody has opened in the last five weeks.
  awk -v now="$(date +%s)" 'BEGIN { for (i = 2000; i > 0; i--) printf "%d000\t%d000\t1\t0\tapp%d/.Main0\n", now - i * 1500, now - i * 1500 + 60, i * i % 37 }' | gives files/habits
  # Android starts it for this at once, and what it reads then it writes back later.
  adb shell cmd notification allow_listener app.cautley/app.cautley.Notices
  # As it is on a phone that has had a night to itself.
  away; adb shell cmd package set-home-activity $home; adb shell input keyevent HOME; sleep 8
  adb shell am broadcast -p app.cautley -a app.cautley.CHANGE --es wallpaper Sierra > /dev/null; sleep 6
  lists; returns
  adb shell cmd package compile -m speed-profile -f app.cautley
  # Android starts its home app again by itself. Asked for home while it is there, it opens the list.
  adb shell am force-stop app.cautley; sleep 20
  printf '0\t-\n' > before.txt; threads > after.txt; tells "start" "$(drawn) frames"; adb exec-out screencap -p > "$version.png"
  costs "a minute of the home screen" rests 61
  costs "twenty returns to it" returns 90
  costs "the list, opened and scrolled six times" lists 28
  away 4; costs "forty notifications, out of sight" hears 12
  adb shell input keyevent HOME; sleep 3
  echo "== $version, memory"; adb shell dumpsys meminfo app.cautley | grep -E "Java Heap:|Native Heap:|Graphics:|TOTAL PSS:|Activities:"
  adb shell dumpsys gfxinfo app.cautley | grep -E "Janky frames:|50th|90th|99th" | head -4
done
