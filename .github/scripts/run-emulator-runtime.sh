#!/usr/bin/env bash
set -euo pipefail

gradle installDebug installDebugAndroidTest --no-daemon
adb shell pm path com.blvckson.flyawayindicator
adb shell pm path com.blvckson.flyawayindicator.test
adb shell appops set com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW allow
adb shell appops get com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW

mkdir -p app/build/reports/real-aviator
adb logcat -c || true
set +e
gradle connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.blvckson.flyawayindicator.RealAviatorVideoReplayTest \
  --no-daemon
test_result=$?
set -e

adb logcat -d -v threadtime > app/build/reports/real-aviator/android-logcat.txt || true
adb logcat -d -v raw -s REAL_AVIATOR_VIDEO_RESULT:I \
  > app/build/reports/real-aviator/result-lines.txt || true
adb logcat -d -v raw -s REAL_AVIATOR_SUMMARY:I \
  > app/build/reports/real-aviator/summary.csv || true
if [[ ! -s app/build/reports/real-aviator/result-lines.txt ]]; then
  printf '%s\n' "No REAL_AVIATOR_VIDEO_RESULT lines found; inspect android-logcat.txt." \
    > app/build/reports/real-aviator/result-lines.txt
fi
exit "$test_result"
