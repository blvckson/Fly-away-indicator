#!/usr/bin/env bash
set -euo pipefail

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

run_gradle_with_retry installDebug installDebugAndroidTest
adb shell pm path com.blvckson.flyawayindicator
adb shell pm path com.blvckson.flyawayindicator.test
# Enable OCR diagnostics for this emulator session only.
adb shell setprop log.tag.AviatorTextVerifier DEBUG
# Prevent Android's immersive-mode confirmation toast from covering OCR/video frames.
adb shell settings put secure immersive_mode_confirmations confirmed || true
adb shell appops set com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW allow
adb shell appops get com.blvckson.flyawayindicator SYSTEM_ALERT_WINDOW

mkdir -p app/build/reports/real-aviator
adb logcat -c || true
fixture_archive="app/src/androidTest/assets/real_aviator/pr32-55-round-fixtures.zip"
shopt -s nullglob
fixture_parts=(app/src/androidTest/assets/real_aviator/parts/PR32_55_fixtures_part*_of4.zip)
require_full55=false
run_scope="bundled real-gameplay diagnostic clips (not 55-round acceptance)"
if [[ -s "$fixture_archive" || ${#fixture_parts[@]} -gt 0 ]]; then
  # Presence of any full-pack input opts into strict validation. Missing parts,
  # incorrect annotations, or a non-55 manifest must fail instead of falling back.
  python3 .github/scripts/validate-real-aviator-fixtures.py
  require_full55=true
  run_scope="all 55 real-gameplay rounds"
fi

set +e
run_gradle_with_retry connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.blvckson.flyawayindicator.RealAviatorVideoReplayTest \
  -Pandroid.testInstrumentationRunnerArguments.realAviator.requireFull55=$require_full55
test_result=$?
set -e

adb logcat -d -v threadtime > app/build/reports/real-aviator/android-logcat.txt || true
adb logcat -d -v raw -s REAL_AVIATOR_VIDEO_RESULT:I REAL_AVIATOR_SMOKE_ONLY:W \
  > app/build/reports/real-aviator/result-lines.txt || true
adb logcat -d -v raw -s REAL_AVIATOR_SUMMARY:I \
  > app/build/reports/real-aviator/summary.csv || true
if [[ ! -s app/build/reports/real-aviator/result-lines.txt ]]; then
  printf '%s\n' "No real-video result lines found; inspect android-logcat.txt." \
    > app/build/reports/real-aviator/result-lines.txt
fi

# Put the bundled diagnostic results directly in the Actions run summary.
# This is intentionally not a 55-round acceptance report.
{
  echo "### Android 8.1 bundled real-video smoke"
  echo
  echo "**Scope:** ${run_scope}."
  echo
  echo "#### Detector result"
  sed 's/^/    /' app/build/reports/real-aviator/result-lines.txt
  echo
  echo "#### CSV summary"
  sed 's/^/    /' app/build/reports/real-aviator/summary.csv
} >> "$GITHUB_STEP_SUMMARY"

exit "$test_result"
