#!/bin/bash
# Says what the launcher costs on the phone start.sh leaves behind: processor time, frames and memory. On an emulator these only compare with each other.
set -u
home=app.cautley/.MainActivity
near=/data/data/app.cautley/files/day.near
pid() { adb shell pidof app.cautley | tr -d '\r'; }
spent() { adb shell cat "/proc/$(pid)/stat" | awk '{ print ($14 + $15) * 10 }'; }
drawn() { adb shell dumpsys gfxinfo app.cautley | awk '/Total frames rendered/ { print $4; exit }'; }
memory() { echo "== memory, $1"; adb shell dumpsys meminfo app.cautley | grep -E "Java Heap:|Native Heap:|Graphics:|TOTAL PSS:"; }
during() { a=$(spent); f=$(drawn); "${@:2}"; echo "== $1: $(($(spent) - a)) ms of processor time, $(($(drawn) - f)) frames"; }
threads() { adb shell "cat /proc/$(pid)/task/*/stat" | sed -E 's/^[0-9]+ \((.*)\) (.*)$/\2 \1/' | awk '{ name = $51; for (i = 52; i <= NF; i++) name = name " " $i; all[name] += ($12 + $13) * 10 } END { for (name in all) print all[name] "\t" name }'; }
# Which threads it goes to, and which functions.
where() {
  threads > before.txt; "$@"; threads | awk -F '\t' 'NR == FNR { was[$2] = $1; next } $1 > was[$2] { print $1 - was[$2] " ms\t" $2 }' before.txt - | sort -rn | head -12
  adb shell "simpleperf record -p $(pid) -e cpu-clock -f 1000 -g --duration 45 -o /data/local/tmp/cost.data" > /dev/null 2>&1 & "$@"; wait $!
  for by in "--sort dso" "--sort comm,symbol" "--children --sort comm,symbol"; do echo "-- $by"; adb shell "simpleperf report -i /data/local/tmp/cost.data $by --percent-limit .5" 2>&1 | grep % | head -70 | cut -c1-200; done
}
returns() { for _ in $(seq 10); do adb shell am start -W -a android.settings.SETTINGS > /dev/null; sleep 1; adb shell input keyevent HOME; sleep 2; done; }

adb shell svc power stayon true
adb shell cmd package set-home-activity $home
echo "== heap: $(adb shell getprop dalvik.vm.heapgrowthlimit) at most, $(adb shell nproc) cores"

adb shell am force-stop app.cautley; adb shell am start -W -n $home > /dev/null; sleep 15
echo "== start with a photo it knows: $(spent) ms of processor time"
memory "at rest"
during "a minute of the home screen" sleep 60
during "ten returns to it" returns
where returns
adb shell svc power stayon false; adb shell input keyevent SLEEP; sleep 5
during "a minute with the screen off" sleep 60
adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard; adb shell svc power stayon true

adb shell am force-stop app.cautley; adb shell rm -f $near
adb shell am start -W -n $home > /dev/null
timeout 180 adb shell "while [ ! -e $near ]; do grep RssAnon /proc/\$(pidof app.cautley)/status; sleep .3; done" | awk '{ if ($2 > most) most = $2 } END { print "== most memory while it looks at a photo: " most / 1024 " MB of its own" }'
sleep 5
echo "== start with a photo it does not know: $(spent) ms of processor time"
adb shell grep RssAnon "/proc/$(pid)/status"
memory "after that"
