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
# Supplementary raw EGL experiment only. Never substitutes for the full rendering smoke.
adb_cmd shell cmd package list packages android > "$out/package-readiness.txt"
grep -q '^package:android' "$out/package-readiness.txt"
adb_cmd install "$apk" 2>&1 | tee "$out/install.txt"
grep -q '^Success' "$out/install.txt"
adb_cmd install -t "$test_apk" 2>&1 | tee "$out/install-test.txt"
grep -q '^Success' "$out/install-test.txt"
adb_cmd logcat -b crash -d -v brief > "$out/crashes-before.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes-before.txt"
stage_failed=0
for spec in stagePbuffer:pbuffer stagePbufferHeld:pbuffer_held; do
  method="${spec%%:*}"
  mode="${spec#*:}"
  dest="$out/egl-stages/$mode"
  mkdir -p "$dest"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/egl-stages
  rc=0
  timeout -k 5s 90s adb -s "$serial" shell am instrument -w -r \
    -e class "com.androidmocks.app.EnginePipeDiscriminationTest#$method" \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner 2>&1 | tee "$dest/instrumentation.txt" || rc=$?
  if [[ "$rc" != 0 ]]; then adb_cmd shell am force-stop com.androidmocks.app; fi
  for name in samples.csv completed.txt; do
    if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/egl-stages/$name" > "$dest/$name"; then stage_failed=1; fi
  done
  if [[ "$rc" != 0 ]] || ! grep -Eq '^OK \(1 test\)' "$dest/instrumentation.txt" ||
    ! grep -q '^INSTRUMENTATION_CODE: -1' "$dest/instrumentation.txt"; then stage_failed=1; fi
  if ! python3 -m scripts.analyze_egl_stages "$dest" "$mode" | tee "$dest/analysis.txt"; then stage_failed=1; fi
  kill -0 "$emu_pid"
done
adb_cmd logcat -b crash -d -v brief > "$out/crashes.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes.txt"
python3 scripts/fixture_smoke.py crashes "$out/live-logcat.txt"
[[ "$stage_failed" == 0 ]]
echo "PASS: API $api two raw pbuffer diagnostic methods; no renderer certification"
