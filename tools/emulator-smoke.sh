#!/usr/bin/env bash
# Use a freshly booted, disposable AOSP emulator.
set -euo pipefail
[[ $(adb get-serialno) == emulator-* && $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]] || {
  echo 'This suite requires an Android emulator.' >&2
  exit 1
}
package=hafiz.secretary.phone
out=app/build/reports/device
mkdir -p "$out"
adb install -r -t app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
runner="$package.test/androidx.test.runner.AndroidJUnitRunner"
verify_run() {
  local report="$1" count="$2"
  grep -F "OK ($count tests)" "$report"
  if grep -Eq 'STATUS_CODE: -(1|2|3|4)|FAILURES!!!|INSTRUMENTATION_FAILED' "$report"; then
    echo "A required test failed or was skipped" >&2
    exit 1
  fi
}
# Exercise navigation and editing before permissions or the dialer role are granted.
adb shell am instrument -w -r -e class "$package.DeviceTest" "$runner" | tee "$out/fresh.txt"
verify_run "$out/fresh.txt" 7
if [[ $(adb shell getprop ro.build.version.sdk | tr -d '\r') -lt 29 ]]; then
  exit 0
fi
adb install -r -t -g app/build/outputs/apk/debug/app-debug.apk
adb shell cmd role add-role-holder --user 0 android.app.role.DIALER "$package"
adb shell telecom get-default-dialer | grep -F "$package"
token="call-$RANDOM-$RANDOM"
(
  for _ in {1..150}; do
    if adb logcat -d -s PhoneCheck:I | grep -F "ready-$token"; then
      adb emu gsm call 5550127
      exit
    fi
    sleep 1
  done
  exit 1
) &
inject=$!
trap 'kill "$inject" 2>/dev/null || true' EXIT
adb shell am instrument -w -r -e class "$package.EmulatorTest" -e emulatorChecks true -e incomingToken "$token" \
  "$runner" | tee "$out/instrumentation.txt"
verify_run "$out/instrumentation.txt" 3
wait "$inject"
trap - EXIT

adb shell am instrument -w -r -e class "$package.NoticeConversationTest" "$runner" | tee "$out/notice-conversations.txt"
verify_run "$out/notice-conversations.txt" 100
