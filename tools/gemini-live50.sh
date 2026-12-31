#!/usr/bin/env bash
set -euo pipefail

first=${1:?First case number is required}
count=${2:?Case count is required}
[[ $first =~ ^[0-9]+$ && $count =~ ^[0-9]+$ && $first -ge 7 && $count -gt 0 && $((first + count)) -le 51 ]]
[[ $(adb get-serialno) == emulator-* && $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 ]]
: "${PHONEAI_LIVE50_GEMINI_KEY:?A test credential is required}"

package=hafiz.secretary.phone.preview
input=/data/local/tmp/phoneai-live50
out=app/build/reports/live50
mkdir -p "$out"
fixtures=$(mktemp -d "${RUNNER_TEMP:-/tmp}/phoneai-live50.XXXXXX")
unzip -q tools/test-fixtures/gemini-live50.zip -d "$fixtures"

collector=''
cleanup() {
  adb shell rm -f "$input/credential" || true
  if [[ -n $collector ]]; then
    kill "$collector" 2>/dev/null || true
    wait "$collector" 2>/dev/null || true
  fi
}
trap cleanup EXIT

adb install -g -r app/build/outputs/apk/debug/app-debug.apk
adb install -g -t -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell mkdir -p "$input"
adb push "$fixtures/"* "$input/" >"$out/fixtures.txt"
printf '%s' "$PHONEAI_LIVE50_GEMINI_KEY" | adb shell -T "umask 077; cat > $input/credential"
unset PHONEAI_LIVE50_GEMINI_KEY
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell svc power stayon true
adb logcat -c
adb logcat -v threadtime -s SecretaryLive50:I SecretaryFlow:I AndroidRuntime:E >"$out/device.log" &
collector=$!

adb shell am instrument -w -r -e liveGemini4 true -e firstCase "$first" -e caseCount "$count" \
  -e liveTunnelPort 0 -e class hafiz.secretary.phone.LiveNoticeTest \
  "$package.test/androidx.test.runner.AndroidJUnitRunner" | tee "$out/instrumentation.txt"

grep -F "OK ($count tests)" "$out/instrumentation.txt"
