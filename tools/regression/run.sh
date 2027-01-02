#!/bin/bash
# Kite regression set: the same test drives on the iPhone simulator and the Android emulator, on every update.
# See README.md next to this file. Silent: Kite's -demo launches never play sound; nothing touches the Mac's volume or network.
#
# Usage: tools/regression/run.sh [--build] [--ios-only|--android-only] [--only name,name] [outdir]
set -u
ROOT=$(cd "$(dirname "$0")/../.." && pwd)
BUILD=0; IOS=1; ANDROID=1; ONLY=""; OUT=""
while [ $# -gt 0 ]; do case $1 in
  --build) BUILD=1;; --ios-only) ANDROID=0;; --android-only) IOS=0;; --only) ONLY=",$2,"; shift;;
  -h|--help) sed -n 2,6p "$0"; exit 0;; *) OUT=$1;; esac; shift; done
SHA=$(git -C "$ROOT" rev-parse --short HEAD)
OUT=${OUT:-$ROOT/build/regression/$SHA-$(date +%Y%m%d-%H%M)}
mkdir -p "$OUT/ios" "$OUT/android"
OUT=$(cd "$OUT" && pwd) # a full path: the simulator can't open its log file from a short one, and Kite then never starts
export ANDROID_HOME=${ANDROID_HOME:-$HOME/Library/Android/sdk}
# A Java 17 for Gradle: $JAVA_HOME, else the Mac's own, else Android Studio's, else the GitHub runner's.
if [ -z "${JAVA_HOME:-}" ]; then
  for j in "$(/usr/libexec/java_home -v 17 2>/dev/null)" "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
           $(ls -d "$HOME"/actions-runner/_work/_tool/Java_Temurin-Hotspot_jdk/17*/arm64/Contents/Home 2>/dev/null | sort -r); do
    [ -n "$j" ] && [ -x "$j/bin/java" ] && { export JAVA_HOME=$j; break; }
  done
fi
ADB=$ANDROID_HOME/platform-tools/adb; EMU=$ANDROID_HOME/emulator/emulator
SIM_NAME=${KITE_SIM:-KiteTest}; AVD=${KITE_AVD:-kite}
IOS_APP_ID=app.kitemaps.ios; PKG=app.kite
DD=$ROOT/build/regression-derived; APK=$ROOT/android/app/build/outputs/apk/debug/app-debug.apk
log() { echo "$(date -u +%H:%M:%S) $*" | tee -a "$OUT/progress.txt"; }
flag() { echo "$*" >> "$OUT/FLAGS.txt"; log "FLAG $*"; }

# name | demo step | language | locale (iOS) | cap seconds | expect: arrive (finishes) or card (route sheet only) or route (leaves it, reroutes)
SET="town|long:town|en|en_GB|900|arrive
m27|long:m27|en|en_GB|2100|arrive
offroute|long:town:off|en|en_GB|900|route
paris|long:paris:km|fr|fr_FR|1500|arrive
berlin|long:berlin:km|de|de_DE|1500|arrive
madrida6|long:madrida6:km|es|es_ES|1500|arrive
a9|long:a9:km|de|de_DE|600|cap
versailles-card|card:versailles:km|fr|fr_FR|170|card"
want() { [ -z "$ONLY" ] || [[ "$ONLY" == *",$1,"* ]]; }

# English words that should never show up in a non-English run's spoken lines or trace of what's on screen.
ENGLISH='Turn left|Turn right|Keep left|Keep right|Continue|Head|toward|Then|In [0-9]+ (meters|metres|yards)|Speed camera ahead|You have arrived|Reopens'

check() { # dir name lang expect
  local d=$1 n=$2 l=$3 e=$4 t="$OUT/$1/$2.trace"
  [ -s "$t" ] || { flag "$d $n: no trace at all"; return; }
  grep -q "no route" "$t" && flag "$d $n: no route ($(grep -m1 'no route' "$t" | cut -c1-160))"
  grep -q "no test drive called" "$t" && flag "$d $n: demo drive missing in this build"
  if [ "$e" = arrive ] && ! grep -q "test drive .* took" "$t"; then flag "$d $n: did not arrive within the cap"; fi
  if [ "$l" != en ]; then
    # Android logs each line twice: the English text, then "English | xx: translation".
    # Check the translations, and any English line that never got one.
    local bad; bad=$(awk '/^say: /{ s=substr($0,6); i=index(s," | "); if (i && substr(s,i+5,2)==": ") { tr[substr(s,1,i-1)]=1; print substr(s,i+7) } else plain[s]=1 } END { for (p in plain) if (!(p in tr)) print p }' "$t" | grep -wE "$ENGLISH" | sort -u | head -5)
    [ -n "$bad" ] && flag "$d $n: English left in $l lines: $(echo "$bad" | tr '\n' '/' | cut -c1-300)"
  fi
  grep -E "road data along route|zones on route|test drive" "$t" | sed "s/^/  $d $n: /" >> "$OUT/summary.txt"
}

build() {
  log "building $SHA"
  sed '/pkill/d' "$ROOT/.github/ios/shared-app.sh" > "$ROOT/.github/ios/.shared-app-regression.sh"
  (cd "$ROOT" && bash .github/ios/.shared-app-regression.sh sim > "$OUT/build-shared.log" 2>&1) || flag "build: shared app failed (build-shared.log)"
  rm -f "$ROOT/.github/ios/.shared-app-regression.sh"
  (cd "$ROOT" && xcodegen generate > "$OUT/build-xcodegen.log" 2>&1) || flag "build: xcodegen failed"
  (cd "$ROOT" && xcodebuild -project Kite.xcodeproj -scheme Kite -configuration Debug -sdk iphonesimulator \
    -destination 'generic/platform=iOS Simulator' -derivedDataPath "$DD" CODE_SIGNING_ALLOWED=NO EXCLUDED_ARCHS=x86_64 build \
    > "$OUT/build-xcode.log" 2>&1) || flag "build: xcodebuild failed"
  (cd "$ROOT/android" && ./gradlew -PcoreOnly :core:jvmTest --console=plain > "$OUT/core-tests.log" 2>&1) || flag "core tests failed"
  (cd "$ROOT/android" && ./gradlew :app:assembleDebug --console=plain > "$OUT/build-apk.log" 2>&1) || flag "build: APK failed"
  log "build done"
}

# ---------- iPhone simulator ----------
ios_run() {
  local DEV; DEV=$(xcrun simctl list devices | grep -E "^ +$SIM_NAME \(" | head -1 | sed -E 's/.*\(([0-9A-F-]{36})\).*/\1/')
  [ -n "$DEV" ] || { flag "ios: no simulator called $SIM_NAME"; return; }
  xcrun simctl boot "$DEV" 2>/dev/null; xcrun simctl bootstatus "$DEV" -b > /dev/null 2>&1
  local APP; APP=$(ls -d "$DD"/Build/Products/Debug-iphonesimulator/Kite.app 2>/dev/null | head -1)
  [ -n "$APP" ] || { flag "ios: no built app, run with --build"; return; }
  local crash0; crash0=$(ls ~/Library/Logs/DiagnosticReports/Kite*.ips 2>/dev/null | wc -l | tr -d ' ')
  xcrun simctl terminate "$DEV" $IOS_APP_ID 2>/dev/null; xcrun simctl uninstall "$DEV" $IOS_APP_ID 2>/dev/null
  xcrun simctl install "$DEV" "$APP" || { flag "ios: install failed"; return; }
  xcrun simctl privacy "$DEV" grant location $IOS_APP_ID 2>/dev/null; xcrun simctl ui "$DEV" appearance light
  log "ios: $SIM_NAME $DEV, Kite $SHA installed"
  local D=$OUT/ios
  while IFS='|' read -r n step l loc cap expect <&3; do
    want "$n" || continue
    xcrun simctl location "$DEV" set 38.5449,-121.7405
    xcrun simctl launch --terminate-running-process --stderr="$D/$n.err.txt" "$DEV" $IOS_APP_ID \
      -AppleLanguages "($l)" -AppleLocale "$loc" -demo "$step" > /dev/null 2>>"$D/launch-errors.txt"
    log "ios $n started"
    local t=0 end="cap reached"
    while [ $t -lt "$cap" ]; do
      sleep 10; t=$((t+10))
      [ $((t % 120)) -eq 0 ] && xcrun simctl io "$DEV" screenshot "$D/$n-$(printf %02d $((t/60)))min.png" > /dev/null 2>&1
      [ "$expect" = card ] && [ $((t % 60)) -eq 40 ] && xcrun simctl io "$DEV" screenshot "$D/$n-${t}s.png" > /dev/null 2>&1
      if grep -q "test drive .* took\|no route\|no test drive" "$D/$n.err.txt" 2>/dev/null; then end="finished"; break; fi
      pgrep -f "$DEV/.*Kite.app/Kite" > /dev/null || { end="app gone"; flag "ios $n: Kite quit after $t s"; break; }
    done
    xcrun simctl io "$DEV" screenshot "$D/$n-end.png" > /dev/null 2>&1
    xcrun simctl terminate "$DEV" $IOS_APP_ID 2>/dev/null
    grep -h "KiteTrace\|KiteVoice" "$D/$n.err.txt" 2>/dev/null | sed -E 's/.*Kite(Trace|Voice): //' > "$D/$n.trace"
    log "ios $n: $end after $t s"; check ios "$n" "$l" "$expect"
  done 3<<< "$SET"
  local crash1; crash1=$(ls ~/Library/Logs/DiagnosticReports/Kite*.ips 2>/dev/null | wc -l | tr -d ' ')
  [ "$crash1" -gt "$crash0" ] && flag "ios: $((crash1 - crash0)) new crash report(s) in ~/Library/Logs/DiagnosticReports"
}

# ---------- Android emulator ----------
android_run() {
  if ! $ADB devices | grep -q "emulator-"; then
    nohup "$EMU" -avd "$AVD" -no-window -no-audio -no-boot-anim -no-snapshot-save > "$OUT/android/emulator.log" 2>&1 &
    $ADB wait-for-device
    until [ "$($ADB shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ]; do sleep 3; done
  fi
  # More than one emulator open: use the one ANDROID_SERIAL names, else the first.
  [ -n "${ANDROID_SERIAL:-}" ] || export ANDROID_SERIAL=$($ADB devices | awk '/^emulator-/{print $1; exit}')
  [ -f "$APK" ] || { flag "android: no APK, run with --build"; return; }
  $ADB shell settings put global hide_error_dialogs 1 > /dev/null 2>&1
  $ADB shell pm clear $PKG > /dev/null 2>&1
  $ADB install -r "$APK" > "$OUT/android/install.txt" 2>&1 || { flag "android: install failed"; return; }
  $ADB shell pm grant $PKG android.permission.ACCESS_FINE_LOCATION
  $ADB shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null
  $ADB shell cmd uimode night no > /dev/null
  log "android: $AVD, Kite $SHA installed"
  local D=$OUT/android
  while IFS='|' read -r n step l loc cap expect <&3; do
    want "$n" || continue
    $ADB shell cmd locale set-app-locales $PKG --locales "$l" > /dev/null 2>&1
    $ADB shell am force-stop $PKG; $ADB logcat -c
    $ADB shell am start -n $PKG/.MainActivity --es demo "$step" > /dev/null
    log "android $n started"
    local t=0 end="cap reached"
    while [ $t -lt "$cap" ]; do
      sleep 10; t=$((t+10))
      [ $((t % 120)) -eq 0 ] && $ADB exec-out screencap -p > "$D/$n-$(printf %02d $((t/60)))min.png"
      [ "$expect" = card ] && [ $((t % 60)) -eq 40 ] && $ADB exec-out screencap -p > "$D/$n-${t}s.png"
      if $ADB logcat -d -s KiteTrace:* | grep -q "test drive .* took\|no route\|no test drive"; then end="finished"; break; fi
      $ADB shell pidof $PKG > /dev/null || { end="app gone"; flag "android $n: Kite quit after $t s"; break; }
    done
    $ADB exec-out screencap -p > "$D/$n-end.png"
    $ADB logcat -d -s KiteTrace:* KiteVoice:* | sed -E 's/.*Kite(Trace|Voice): //' > "$D/$n.trace"
    $ADB logcat -d -s AndroidRuntime:E > "$D/$n-crash.txt"; [ -s "$D/$n-crash.txt" ] && flag "android $n: crash, see $n-crash.txt" || rm -f "$D/$n-crash.txt"
    $ADB shell am force-stop $PKG
    log "android $n: $end after $t s"; check android "$n" "$l" "$expect"
  done 3<<< "$SET"
  $ADB shell cmd locale set-app-locales $PKG --locales en > /dev/null 2>&1
}

: > "$OUT/FLAGS.txt"; : > "$OUT/summary.txt"
log "regression set on $SHA into $OUT"
if [ $BUILD = 1 ]; then
  build
  grep -q "^build:" "$OUT/FLAGS.txt" && { log "the build failed: no drives run (logs in $OUT)"; cat "$OUT/FLAGS.txt"; exit 1; }
fi
# The two phones run side by side: they share nothing but the network.
[ $IOS = 1 ] && { ios_run & }
[ $ANDROID = 1 ] && { android_run & }
wait
n=$(wc -l < "$OUT/FLAGS.txt" | tr -d ' ')
log "done: $n flag(s). Screenshots and traces in $OUT"
[ "$n" = 0 ] && exit 0 || { cat "$OUT/FLAGS.txt"; exit 1; }
