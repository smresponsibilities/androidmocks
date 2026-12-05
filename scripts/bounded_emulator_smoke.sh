#!/usr/bin/env bash
# Bounded independent emulator smoke probe. No physical device claims.
set -euo pipefail
apk="${1:?APK required}"
api="${2:?API required}"
out="${3:?Evidence directory required}"
mkdir -p "$out"
test -s "$apk"
avd="${4:?AVD name required}"
test_apk="${5:?Instrumentation APK required}"
test -s "$test_apk"
serial=emulator-5554
: "${ANDROID_AVD_HOME:?explicit shared AVD directory required}"
test -s "$ANDROID_AVD_HOME/$avd.ini"
emulator -list-avds | grep -Fx "$avd"
export ANDROID_SERIAL="$serial"
adb_cmd() { timeout -k 5s 45s adb -s "$serial" "$@"; }
gpu_mode="${MOCKS_EMULATOR_GPU:-swangle}"
echo "Emulator graphics mode: $gpu_mode" | tee "$out/gpu-mode.txt"
emulator -version > "$out/emulator-version.txt" 2>&1
emulator -avd "$avd" -port 5554 -no-window -no-audio -no-boot-anim -gpu "$gpu_mode" -no-snapshot > "$out/emulator.log" 2>&1 &
emu_pid=$!
log_pid=''
cleanup() {
  rc=$?
  trap - EXIT
  set +e
  if [[ -n "$log_pid" ]]; then kill "$log_pid" 2>/dev/null; fi
  timeout -k 2s 10s adb -s "$serial" logcat -d -t 1500 > "$out/logcat.txt" 2>&1
  timeout -k 2s 10s adb -s "$serial" emu kill > "$out/shutdown.txt" 2>&1
  kill "$emu_pid" 2>/dev/null
  # Never wait indefinitely for an unresponsive process.
  for i in {1..5}; do
    kill -0 "$emu_pid" 2>/dev/null || break
    sleep 1
  done
  kill -KILL "$emu_pid" 2>/dev/null
  echo "Smoke exit status: $rc"
  exit "$rc"
}
trap cleanup EXIT
echo "Waiting for emulator boot"
deadline=$((SECONDS + 300))
while (( SECONDS < deadline )); do
  if ! kill -0 "$emu_pid" 2>/dev/null; then
    tail -100 "$out/emulator.log"
    exit 1
  fi
  if [[ "$(timeout -k 2s 8s adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then break; fi
  sleep 3
done
[[ "$(adb_cmd shell getprop sys.boot_completed | tr -d '\r')" == 1 ]]
[[ "$(adb_cmd shell getprop ro.build.version.sdk | tr -d '\r')" == "$api" ]]
adb_cmd shell getprop ro.build.fingerprint > "$out/fingerprint.txt"
# Capture guest diagnostics continuously in case host dies before cleanup.
adb -s "$serial" logcat -v threadtime > "$out/live-logcat.txt" 2>&1 &
log_pid=$!
adb_cmd shell input keyevent 82
adb_cmd install "$apk" | tee "$out/install.txt"
grep -q '^Success' "$out/install.txt"
# Fresh, isolated AVD: read the crash buffer rather than requiring a
# clear operation on the main log buffer (fails on API 26).
adb_cmd logcat -b crash -d -v brief > "$out/crashes-before.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes-before.txt"
for attempt in 1 2; do
  echo "Launch $attempt"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$out/launch-$attempt.txt"
  grep -q 'Status: ok' "$out/launch-$attempt.txt"
  found=0
  for poll in 1 2 3; do
    adb_cmd shell pidof com.androidmocks.app
    adb_cmd shell rm -f /sdcard/mocks-window.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-window.xml &&
       adb_cmd shell cat /sdcard/mocks-window.xml > "$out/window-$attempt.xml" &&
       grep -Fq 'Development foundation' "$out/window-$attempt.xml"; then
      found=1
      break
    fi
    sleep 2
  done
  [[ "$found" == 1 ]]
  adb_cmd shell pidof com.androidmocks.app
done
# Preserve the original two observed control attempts. Four supplementary cold-launch
# wait experiments follow, with separate evidence and strict first-capture verdicts.
wait_failed=0
for attempt in 1 2 3 4 5 6; do
  if (( attempt > 2 )); then
    adb_cmd shell am force-stop com.androidmocks.app
    adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$out/wait-launch-$attempt.txt"
    grep -q 'Status: ok' "$out/wait-launch-$attempt.txt"
    found=0
    for poll in 1 2 3 4 5; do
      adb_cmd shell rm -f /sdcard/mocks-window.xml
      if adb_cmd shell uiautomator dump /sdcard/mocks-window.xml &&
         adb_cmd shell cat /sdcard/mocks-window.xml > "$out/wait-main-$attempt.xml" &&
         python3 scripts/fixture_smoke.py tap "$out/wait-main-$attempt.xml" >/dev/null; then
        found=1
        break
      fi
      sleep 2
    done
    [[ "$found" == 1 ]]
    python3 -m scripts.capture_presentation "$serial" "$out/wait-baseline-$attempt.json" --pre-entry
  fi
  adb_cmd shell rm -f /sdcard/mocks-window.xml
  adb_cmd shell uiautomator dump /sdcard/mocks-window.xml
  adb_cmd shell cat /sdcard/mocks-window.xml > "$out/fixture-entry-$attempt.xml"
  read -r x y < <(python3 scripts/fixture_smoke.py tap "$out/fixture-entry-$attempt.xml")
  echo "Opening fixture $attempt at $x,$y"
  adb_cmd shell input tap "$x" "$y"
  ready=0
  for poll in {1..10}; do
    kill -0 "$emu_pid" || { echo "::error::Emulator exited before rendering proof"; exit 1; }
    adb_cmd shell pidof com.androidmocks.app
    adb_cmd shell rm -f /sdcard/mocks-window.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-window.xml &&
       adb_cmd shell cat /sdcard/mocks-window.xml > "$out/fixture-window-$attempt.xml" &&
       python3 scripts/fixture_smoke.py ready "$out/fixture-window-$attempt.xml"; then
      ready=1
      break
    fi
    sleep 2
  done
  [[ "$ready" == 1 ]]
  echo "Fixture $attempt reached first-frame status; capturing real pixels"
  capture_ok=0
  for capture in 1 2 3; do
    kill -0 "$emu_pid" || { echo "::error::Emulator exited during fixture rendering"; exit 1; }
    adb_cmd shell rm -f /sdcard/mocks-fixture.png
    capture_args=()
    if (( attempt > 2 && capture == 1 )); then
      capture_args=(--wait-baseline "$out/wait-baseline-$attempt.json")
    fi
    if python3 -m scripts.capture_presentation "$serial" "$out/fixture-$attempt-capture-$capture-presentation.json" "${capture_args[@]}" &&
       adb_cmd pull /sdcard/mocks-fixture.png "$out/fixture-$attempt-capture-$capture.png" &&
       /usr/bin/python3 scripts/fixture_smoke.py pixels "$out/fixture-$attempt-capture-$capture.png" "$out/fixture-window-$attempt.xml"; then
      echo "Verified fixture $attempt on capture $capture"
      capture_ok=1
      break
    fi
    sleep 2
  done
  [[ "$capture_ok" == 1 ]]
  if (( attempt > 2 )); then
    if (( capture != 1 )) || ! python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); sys.exit(0 if d.get("wait_experiment",{}).get("status")=="observed" else 1)' "$out/fixture-$attempt-capture-1-presentation.json"; then
      wait_failed=1
      echo "::warning::Wait experiment $attempt did not prove valid timestamp and first-capture pixels"
    fi
  fi
  kill -0 "$emu_pid"
  adb_cmd shell pidof com.androidmocks.app
  adb_cmd shell input keyevent 4
  returned=0
  for poll in {1..5}; do
    kill -0 "$emu_pid"
    adb_cmd shell pidof com.androidmocks.app
    adb_cmd shell rm -f /sdcard/mocks-window.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-window.xml &&
       adb_cmd shell cat /sdcard/mocks-window.xml > "$out/return-$attempt.xml" &&
       python3 scripts/fixture_smoke.py tap "$out/return-$attempt.xml" > /dev/null; then
      returned=1
      break
    fi
    sleep 2
  done
  [[ "$returned" == 1 ]]
  adb_cmd logcat -b crash -d -v brief > "$out/crashes-after-$attempt.txt"
  python3 scripts/fixture_smoke.py crashes "$out/crashes-after-$attempt.txt"
done
# Independent surface-buffer observation, after the unchanged display smoke.
adb_cmd install -t "$test_apk" | tee "$out/install-test.txt"
grep -q '^Success' "$out/install-test.txt"
# Clear only the pilot cache before this fresh instrumentation run.
adb_cmd shell run-as com.androidmocks.app rm -rf cache/fixture-telemetry
instrument_rc=0
timeout -k 5s 180s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.FirstFramePixelCopyTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/pixelcopy-instrumentation.txt" || instrument_rc=$?
# Preserve partial samples even when instrumentation or a later collection gate fails.
mkdir -p "$out/telemetry"
export_rc=0
for cycle in {1..6}; do
  for kind in meta meminfo fd device-fd unknown-fd control-fd control-device-fd control-unknown-fd control-meminfo activity-fd activity-device-fd activity-unknown-fd activity-meminfo surface-fd surface-device-fd surface-unknown-fd surface-meminfo; do
    if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/fixture-telemetry/$kind-$cycle.txt" > "$out/telemetry/$kind-$cycle.txt"; then
      export_rc=1
    fi
  done
done
for seconds in 5 15 30; do
  for kind in fd device-fd unknown-fd meminfo time; do
    if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/fixture-telemetry/tail-$kind-$seconds.txt" > "$out/telemetry/tail-$kind-$seconds.txt"; then
      export_rc=1
    fi
  done
done
[[ "$instrument_rc" == 0 ]]
grep -Eq '^OK \(6 tests\)' "$out/pixelcopy-instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$out/pixelcopy-instrumentation.txt"
[[ "$export_rc" == 0 ]]
python3 -m scripts.collect_fixture_telemetry "$out/telemetry" | tee "$out/telemetry/analysis.txt"
adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$out/after-instrumentation.txt"
grep -q 'Status: ok' "$out/after-instrumentation.txt"
adb_cmd logcat -b crash -d -v brief > "$out/crashes.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes.txt"
# Retain conservative detection on the fresh isolated guest, including native
# fatal messages that may not have reached the crash buffer yet.
python3 scripts/fixture_smoke.py crashes "$out/live-logcat.txt"
kill -0 "$emu_pid"
adb_cmd shell pidof com.androidmocks.app
echo "PASS: API $api APK installed and launched twice with expected UI"
[[ "$wait_failed" == 0 ]] || { echo "::error::Supplementary first-capture experiment failed"; exit 1; }
