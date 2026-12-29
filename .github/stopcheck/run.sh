#!/bin/bash
# Temporary (GitHub #110 check, removed before merge): the stop order on the Android emulator,
# by the demo steps and by real drags on the grips (found by their screen reader names).
mkdir -p shots
log() { echo "$*" >> shots/log.txt; }
fix() { adb emu geo fix -0.9731 51.4543 > /dev/null; }
wait_s() { i=0; while [ $i -lt $1 ]; do fix; sleep 3; i=$((i+3)); done; }
start() { adb logcat -c; adb shell am force-stop app.kite; fix; adb shell am start -n app.kite/.MainActivity --es demo $1 > /dev/null; }
dumplog() { echo "=== $1" >> shots/log.txt; adb logcat -d -s KiteTrace:* AndroidRuntime:E >> shots/log.txt || true; }
# Centre of every view whose content-desc is $1, one "x y" a line, top to bottom.
find_desc() {
  adb shell uiautomator dump /sdcard/ui.xml > /dev/null 2>&1; adb shell cat /sdcard/ui.xml > shots/ui.xml
  python3 - "$1" <<'P'
import re,sys
s=open('shots/ui.xml').read()
out=[]
for m in re.finditer(r'<node [^>]*>', s):
    n=m.group(0)
    d=re.search(r'content-desc="([^"]*)"',n); b=re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n)
    if d and b and d.group(1)==sys.argv[1]:
        x1,y1,x2,y2=map(int,b.groups()); out.append(((x1+x2)//2,(y1+y2)//2))
for x,y in sorted(out,key=lambda p:p[1]): print(x,y)
P
}
for step in stoporder stoporderbest stopordermove; do
  start $step; wait_s 60; adb exec-out screencap -p > shots/$step.png; dumplog $step
done

# A real drag: on the route screen, Heathrow (the end, the last grip) up to the top.
start stoporder; wait_s 55
adb exec-out screencap -p > shots/drag-before.png
find_desc "Drag to change the order" > shots/grips.txt; log "grips: $(tr '\n' ';' < shots/grips.txt)"
n=$(wc -l < shots/grips.txt)
if [ "$n" -ge 2 ]; then
  read x1 y1 <<< "$(tail -1 shots/grips.txt)"; read x0 y0 <<< "$(head -1 shots/grips.txt)"
  adb shell input swipe $x1 $y1 $x0 $((y0 - 20)) 1800
  wait_s 30; adb exec-out screencap -p > shots/drag-after.png
  # And the first stop down one place.
  find_desc "Drag to change the order" > shots/grips2.txt
  read a1 b1 <<< "$(head -1 shots/grips2.txt)"; read a2 b2 <<< "$(sed -n 2p shots/grips2.txt)"
  adb shell input swipe $a1 $b1 $a2 $((b2 + 20)) 1800
  wait_s 30; adb exec-out screencap -p > shots/drag-after2.png
  # A short flick on a grip is no move at all.
  adb shell input swipe $a1 $b1 $a1 $((b1 + 8)) 200
  wait_s 9; adb exec-out screencap -p > shots/drag-flick.png
fi
dumplog drag

# On the way: the trip sheet's stops, the up arrow tapped, then the quickest order (demo step does it).
start stoporderdrive; wait_s 15; adb exec-out screencap -p > shots/drive-sheet.png
find_desc "Move up" > shots/up.txt; log "up arrows: $(tr '\n' ';' < shots/up.txt)"
wait_s 40; adb exec-out screencap -p > shots/drive-after.png
wait_s 40; dumplog stoporderdrive
start stoporderdrive; wait_s 12
read ux uy <<< "$(find_desc "Move up" | tail -1)"; [ -n "$ux" ] && adb shell input tap $ux $uy
wait_s 6; adb exec-out screencap -p > shots/drive-uptap.png; wait_s 20; adb exec-out screencap -p > shots/drive-uptap-after.png
wait_s 60; dumplog drive-uptap
start stoporderoffline; wait_s 60; adb exec-out screencap -p > shots/drive-offline.png; wait_s 40; dumplog stoporderoffline
