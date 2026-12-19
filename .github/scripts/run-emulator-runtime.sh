#!/usr/bin/env bash
set -euo pipefail

# Retry only transient Maven Central HTTP 429s. Real emulator assertions should
# fail immediately and remain visible in the GitHub Actions logs.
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

# Install the real app and its instrumentation APK. The instrumentation test
# plays the supplied footage visibly on the Android 8.1 emulator while the
# production MediaProjection/ImageReader monitor observes the rendered frames.
run_gradle_with_retry installDebug installDebugAndroidTest
adb shell pm path com.blvckson.flyawayindicator
adb shell pm path com.blvckson.flyawayindicator.test
adb shell appops set com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW allow
adb shell appops get com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW

mkdir -p app/build/reports/androidTests/connected app/build/reports/real-aviator
adb logcat -c || true
# Keep both instrumentation classes in ONE AndroidJUnitRunner invocation.
# A second connectedDebugAndroidTest task can uninstall/reinstall the target app,
# which resets SYSTEM_ALERT_WINDOW to MODE_DEFAULT (the previous failure).
# Both smoke and real-footage replay run after the single app-op grant above.
set +e
run_gradle_with_retry connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.blvckson.flyawayindicator.AppRuntimeSmokeTest,com.blvckson.flyawayindicator.RealAviatorVideoReplayTest
test_result=$?
set -e

# Export the per-recording telemetry and aggregate table before the emulator is
# shut down. The real MP4 test assets are required and bundled with the instrumentation APK.
adb logcat -d -v threadtime > app/build/reports/real-aviator/android-logcat.txt || true
grep -F "REAL_AVIATOR_VIDEO_RESULT" app/build/reports/real-aviator/android-logcat.txt \
  > app/build/reports/real-aviator/result-lines.txt || true
# The app is stopped by AndroidJUnitRunner after the test completes, so
# run-as cannot reliably read targetContext.filesDir here. The instrumentation
# test logs its completed report lines before teardown; extract those instead.
adb logcat -d -v raw -s REAL_AVIATOR_TELEMETRY:I \
  > app/build/reports/real-aviator/frame-telemetry.csv || true
adb logcat -d -v raw -s REAL_AVIATOR_SUMMARY:I \
  > app/build/reports/real-aviator/summary.csv || true
adb logcat -d -v raw -s REAL_AVIATOR_VIDEO_RESULT:I \
  > app/build/reports/real-aviator/result-lines.txt || true

if [[ ! -s app/build/reports/real-aviator/frame-telemetry.csv ]]; then
  printf '%s\\n' "No REAL_AVIATOR_TELEMETRY lines were exported; inspect instrumentation logs." \
    > app/build/reports/real-aviator/frame-telemetry.csv
fi

if [[ ! -s app/build/reports/real-aviator/result-lines.txt ]]; then
  printf '%s\\n' "No REAL_AVIATOR_VIDEO_RESULT lines found. Check the real-video instrumentation failure above." \
    > app/build/reports/real-aviator/result-lines.txt
fi
exit "$test_result"
