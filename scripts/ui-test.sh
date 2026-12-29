#!/usr/bin/env bash
# Runs on the CI emulator. Signing in is not possible here, so it covers what opens without an account.
mkdir -p shots
APP=com.alfred.app
adb install -r android/app/build/outputs/apk/debug/app-debug.apk || exit 1
adb logcat -c
shot() {
  sleep 8
  adb exec-out screencap -p > "shots/$1.png"
  pid=$(adb shell pidof $APP | tr -d '\r')
  echo "$1: $([ -n "$pid" ] && echo running || echo NOT RUNNING)" >> shots/report.txt
}
for screen in welcome chat drawer settings; do
  adb shell am force-stop $APP
  adb shell am start -W -n $APP/.PreviewActivity --es screen $screen; shot "00-$screen"
done
adb shell am force-stop $APP
adb shell am start -W -n $APP/.MainActivity; shot 01-main
adb shell cmd uimode night yes; shot 02-main-dark
adb shell am start -W -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT "'Meeting moved to Wednesday'" -n $APP/.ShareActivity; shot 03-share
adb shell am force-stop $APP
adb shell am start -W -n $APP/.CameraActivity; shot 04-camera
adb shell am force-stop $APP
adb shell monkey -p $APP --throttle 150 --pct-syskeys 0 -v 600 > shots/monkey.txt 2>&1
shot 05-after-random-taps
adb logcat -d AndroidRuntime:E '*:S' > shots/crashes.txt
if grep -q "FATAL EXCEPTION" shots/crashes.txt; then echo "CRASH FOUND" >> shots/report.txt; else echo "no crashes" >> shots/report.txt; fi
