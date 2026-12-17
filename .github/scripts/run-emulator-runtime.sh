#!/usr/bin/env bash
set -euo pipefail

# Only retry transient Maven Central HTTP 429s. A failed instrumentation assertion
# is a real test failure and must be reported immediately, not rerun four times.
run_gradle_with_retry() {
  local attempt=1
  local log_file
  log_file="$(mktemp)"
  while [[ "$attempt" -le 4 ]]; do
    if gradle "$@" --no-daemon 2>&1 | tee "$log_file"; then
      rm -f "$log_file"
      return 0
    fi
    if ! grep -Eqi 'HTTP 429|status code 429|Too Many Requests' "$log_file"; then
      rm -f "$log_file"
      return 1
    fi
    if [[ "$attempt" -lt 4 ]]; then
      sleep "$((attempt * 20))"
    fi
    attempt=$((attempt + 1))
  done
  rm -f "$log_file"
  return 1
}

# Install both APKs first; appops cannot target a package before Android
# has registered its UID on the emulator.
run_gradle_with_retry installStandardDebug installStandardDebugAndroidTest installAutoCashoutDebug
adb shell pm path com.blvckson.flyawayindicator
adb shell pm path com.blvckson.flyawayindicator.autocashout
adb shell pm path com.blvckson.flyawayindicator.test
adb shell pm path com.blvckson.flyawayindicator | grep -q 'package:'
adb shell pm path com.blvckson.flyawayindicator.autocashout | grep -q 'package:'
# Verify the second edition is independently launchable, not merely packageable.
adb shell monkey -p com.blvckson.flyawayindicator.autocashout -c android.intent.category.LAUNCHER 1
sleep 2
adb shell dumpsys activity activities | grep -Fq 'com.blvckson.flyawayindicator.autocashout'
adb shell am force-stop com.blvckson.flyawayindicator.autocashout
adb shell appops set com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW allow
adb shell appops get com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW

# The APKs are already installed, so avoid another install that could disturb
# the overlay permission while the instrumentation runner starts.
mkdir -p app/build/reports/androidTests/connected app/build/reports/aviator-timing
adb logcat -c || true
set +e
run_gradle_with_retry connectedStandardDebugAndroidTest -x installStandardDebug -x installStandardDebugAndroidTest
test_result=$?
set -e

adb pull /sdcard/aviator-replay-failure.png app/build/reports/androidTests/connected/aviator-replay-failure.png || true

# Capture the instrumentation process' per-round measurements before the
# emulator is shut down. The Gradle connected-test task may uninstall the
# target package after completion, so run-as against app-private files is only
# a best-effort fallback; logcat remains available after the app is removed.
adb logcat -d -v threadtime > app/build/reports/aviator-timing/android-logcat.txt || true
grep -F "AVIATOR_REPLAY_RESULT" app/build/reports/aviator-timing/android-logcat.txt \
  > app/build/reports/aviator-timing/warning-timing-results.txt || true

# Keep a raw copy of the app-private CSV if the package is still installed.
adb exec-out run-as com.blvckson.flyawayindicator cat files/test-reports/warning-timing.csv \
  > app/build/reports/aviator-timing/warning-timing.csv 2>/dev/null || true
adb exec-out run-as com.blvckson.flyawayindicator cat files/test-reports/warning-timing-summary.txt \
  > app/build/reports/aviator-timing/warning-timing-summary.txt 2>/dev/null || true

if [[ ! -s app/build/reports/aviator-timing/warning-timing-results.txt ]]; then
  printf '%s\\n' "No AVIATOR_REPLAY_RESULT lines found in emulator logcat." \
    > app/build/reports/aviator-timing/warning-timing-results.txt
fi
exit "$test_result"
