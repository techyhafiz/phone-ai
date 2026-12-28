#!/usr/bin/env bash
set -euo pipefail
[[ $(adb get-serialno) == emulator-* && $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
p=hafiz.secretary.phone
check_start() {
  adb shell dumpsys package "$p" | grep -F "versionName=$1"
  adb shell am start -S -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$p/.MainActivity" | tee launch.txt
  grep -F 'Status: ok' launch.txt
  sleep 2
  adb shell pidof "$p"
}
adb install distribution/Phone-1.0.5.apk
check_start 1.0.5
adb shell cmd role add-role-holder --user 0 android.app.role.DIALER "$p"
adb shell telecom get-default-dialer | grep -F "$p"
adb install -r distribution/Phone-1.0.6.apk
check_start 1.0.6
adb shell telecom get-default-dialer | grep -F "$p"
adb shell am start -W -a android.intent.action.DIAL -d tel:5550102 -n "$p/.MainActivity"
sleep 2
adb shell uiautomator dump /sdcard/screen.xml
adb shell cat /sdcard/screen.xml | grep -F 'content-desc="5550102"' >/dev/null
echo "Signed update retained the dialer role and opened the requested number."
