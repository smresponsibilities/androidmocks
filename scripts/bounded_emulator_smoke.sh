#!/usr/bin/env bash
# Bounded independent emulator smoke probe. No physical device claims.
set -Eeuo pipefail
trap 'printf "Smoke command failed: line=%s status=%s command=%s\\n" "$LINENO" "$?" "$BASH_COMMAND" >&2' ERR
apk="${1:?APK required}"
api="${2:?API required}"
out="${3:?Evidence directory required}"
mkdir -p "$out"
test -s "$apk"
avd="${4:?AVD name required}"
test_apk="${5:?Instrumentation APK required}"
test -s "$test_apk"
release_apk="${6:?Unsigned release APK required}"
test -s "$release_apk"
serial=emulator-5554
: "${ANDROID_AVD_HOME:?explicit shared AVD directory required}"
test -s "$ANDROID_AVD_HOME/$avd.ini"
emulator -list-avds | grep -Fx "$avd"
export ANDROID_SERIAL="$serial"
adb_cmd() {
  local rc=0
  timeout -k 5s 45s adb -s "$serial" "$@" || rc=$?
  if (( rc != 0 )); then
    printf 'ADB failed: status=%s args=' "$rc" >&2
    printf '%q ' "$@" >&2
    printf '\n' >&2
  fi
  return "$rc"
}
gpu_mode="${MOCKS_EMULATOR_GPU:-swangle}"
echo "Emulator graphics mode: $gpu_mode" | tee "$out/gpu-mode.txt"
emulator -version > "$out/emulator-version.txt" 2>&1
emulator -avd "$avd" -port 5554 -no-window -no-audio -no-boot-anim -gpu "$gpu_mode" -no-snapshot > "$out/emulator.log" 2>&1 &
emu_pid=$!
log_pid=''
release_tmp=''
cleanup() {
  rc=$?
  # Preserve the primary status; best-effort teardown is not a smoke assertion.
  trap - EXIT ERR
  set +e
  if [[ -n "$release_tmp" ]]; then rm -rf -- "$release_tmp"; fi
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
# Boot-completed can precede stable ADB and PackageManager availability.
deadline=$((SECONDS + 90))
ready=0
while (( SECONDS < deadline )); do
  if adb_cmd shell cmd package list packages android > "$out/package-readiness.txt" 2>> "$out/package-readiness-errors.txt" &&
     grep -q '^package:android' "$out/package-readiness.txt" &&
     adb_cmd shell input keyevent 82 >> "$out/package-readiness-errors.txt" 2>&1; then
    ready=1
    break
  fi
  sleep 3
done
[[ "$ready" == 1 ]]
adb_cmd install "$apk" 2>&1 | tee "$out/install.txt"
grep -q '^Success' "$out/install.txt"
# Fresh, isolated AVD: read the crash buffer rather than requiring a
# clear operation on the main log buffer (fails on API 26).
adb_cmd logcat -b crash -d -v brief > "$out/crashes-before.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes-before.txt"
for attempt in 1 2; do
  echo "Launch $attempt"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity --ez fixture_diagnostics true | tee "$out/launch-$attempt.txt"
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
# Test actual native rendering on the same installed APK, including teardown/re-entry.
for attempt in 1 2; do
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
    if adb_cmd shell screencap -p /sdcard/mocks-fixture.png &&
       adb_cmd pull /sdcard/mocks-fixture.png "$out/fixture-$attempt-capture-$capture.png" &&
       /usr/bin/python3 scripts/fixture_smoke.py pixels "$out/fixture-$attempt-capture-$capture.png" "$out/fixture-window-$attempt.xml"; then
      echo "Verified fixture $attempt on capture $capture"
      capture_ok=1
      break
    fi
    sleep 2
  done
  [[ "$capture_ok" == 1 ]]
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
adb_cmd install -t "$test_apk" 2>&1 | tee "$out/install-test.txt"
grep -q '^Success' "$out/install-test.txt"
# Product journeys run before legacy telemetry so their evidence is retained even if a later gate fails.
# Do not turn any failed product journey into a successful overall gate.
studio_failed=0
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$out/studio-launch.txt"
grep -q 'Status: ok' "$out/studio-launch.txt" || studio_failed=1
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/studio-visual
studio_rc=0
timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.StudioIntegrationTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/studio-instrumentation.txt" || studio_rc=$?
if [[ "$studio_rc" != 0 ]] || ! grep -Eq '^OK \(13 tests\)$' "$out/studio-instrumentation.txt" ||
   ! grep -q '^INSTRUMENTATION_CODE: -1' "$out/studio-instrumentation.txt"; then
  studio_failed=1
fi
mkdir -p "$out/studio-visual"
for name in adaptive-configuration-cycles.txt preview-upload-metrics.txt default-framing-before.png default-framing-after.png default-framing-metrics.txt phone-editor.png phone-pose-rulers.png phone-light-aim.png phone-export-menu.png tablet-editor.png phone-front.png phone-hero.png phone-rear.png crop-square.png tablet-landscape.png landscape-first.png landscape-presentation.txt phone-opaque-focus.jpg phone-rear-studio.png phone-rear-oblique.png phone-rear-opaque.png tablet-rear-opaque.png slab-rear-opaque.png phone-glare-subtle.png phone-glare-crisp.png; do
  if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-visual/$name" > "$out/studio-visual/$name" ||
     ! test -s "$out/studio-visual/$name"; then
    studio_failed=1
  fi
done
if [[ "$api" -ge 29 ]]; then
  if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-visual/phone-video-mode.png" > "$out/studio-visual/phone-video-mode.png" ||
     ! test -s "$out/studio-visual/phone-video-mode.png"; then
    studio_failed=1
  fi
fi
# Failure-only evidence is optional when the journey passes. Preserve both invocations.
for name in dismiss-square.txt dismiss-square.png dismiss-match.txt dismiss-match.png landscape-first-invalid.png; do
  # API 26 run-as cannot reliably execute a shell test builtin; read the file
  # directly and reject adb error strings even when its remote exit code is zero.
  target="$out/studio-visual/$name"
  if adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-visual/$name" > "$target" 2>/dev/null; then
    if [[ "$name" == *.txt ]]; then
      grep -q '^elapsed=' "$target" || rm -f "$target"
    else
      /usr/bin/python3 -c 'import sys; from PIL import Image; im=Image.open(sys.argv[1]); assert im.format=="PNG"; im.verify()' "$target" || rm -f "$target"
    fi
  else
    rm -f "$target"
  fi
done
# Reuse the same bounded consumer journey at 200% font scale, preserving normal captures.
original_font_scale=$(adb_cmd shell settings get system font_scale | tr -d '\r')
font_rc=0
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/studio-visual
adb_cmd shell settings put system font_scale 2.0 || studio_failed=1
timeout -k 5s 180s adb -s "$serial" shell am instrument -w -r \
  -e studio_font200 true -e class 'com.androidmocks.app.StudioIntegrationTest#launchSwitchZoomUndoWithoutRecreatingEngine' \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/studio-font200.txt" || font_rc=$?
if [[ "$original_font_scale" == "null" || -z "$original_font_scale" ]]; then
  adb_cmd shell settings delete system font_scale || studio_failed=1
else
  adb_cmd shell settings put system font_scale "$original_font_scale" || studio_failed=1
fi
if [[ "$font_rc" != 0 ]] || ! grep -Eq '^OK \(1 test\)$' "$out/studio-font200.txt" ||
   ! grep -q '^INSTRUMENTATION_CODE: -1' "$out/studio-font200.txt"; then
  studio_failed=1
fi
for name in phone-editor.png tablet-landscape.png landscape-first.png landscape-presentation.txt; do
  if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-visual/$name" > "$out/studio-visual/font200-$name" ||
     ! test -s "$out/studio-visual/font200-$name"; then
    studio_failed=1
  fi
done
# Failure-only evidence is optional when the journey passes. Preserve both invocations.
for name in dismiss-square.txt dismiss-square.png dismiss-match.txt dismiss-match.png landscape-first-invalid.png; do
  # API 26 run-as cannot reliably execute a shell test builtin; read the file
  # directly and reject adb error strings even when its remote exit code is zero.
  target="$out/studio-visual/font200-$name"
  if adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-visual/$name" > "$target" 2>/dev/null; then
    if [[ "$name" == *.txt ]]; then
      grep -q '^elapsed=' "$target" || rm -f "$target"
    else
      /usr/bin/python3 -c 'import sys; from PIL import Image; im=Image.open(sys.argv[1]); assert im.format=="PNG"; im.verify()' "$target" || rm -f "$target"
    fi
  else
    rm -f "$target"
  fi
done
adb_cmd logcat -b crash -d -v brief > "$out/studio-crashes.txt"
python3 scripts/fixture_smoke.py crashes "$out/studio-crashes.txt" || studio_failed=1
adb_cmd shell am force-stop com.androidmocks.app
# Real adjacent-task split-screen is available programmatically on API32+.
# Preserve the dedicated evidence; no orientation/size simulation or skipped pass.
if [[ "$api" -ge 32 ]]; then
  split_dir="$out/split-screen"
  mkdir -p "$split_dir"
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/split-screen-evidence
  split_rc=0
  timeout -k 5s 180s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.SplitScreenStudioTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$split_dir/instrumentation.txt" || split_rc=$?
  for name in split-screen.json split-screen.png; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/split-screen-evidence/$name" > "$split_dir/$name" || true
  done
  adb_cmd shell am force-stop com.androidmocks.app
  if [[ "$split_rc" != 0 ]] || ! grep -Eq '^OK \(1 test\)$' "$split_dir/instrumentation.txt" ||
     ! grep -q '^INSTRUMENTATION_CODE: -1' "$split_dir/instrumentation.txt"; then
    studio_failed=1
  fi
  python3 scripts/verify_split_screen.py "$split_dir/split-screen.json" || studio_failed=1
  /usr/bin/python3 -c 'import sys; from PIL import Image; im=Image.open(sys.argv[1]); assert im.format=="PNG"; im.verify()' "$split_dir/split-screen.png" || studio_failed=1
fi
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
grep -Eq '^OK \(7 tests\)' "$out/pixelcopy-instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$out/pixelcopy-instrumentation.txt"
[[ "$export_rc" == 0 ]]
python3 -m scripts.collect_fixture_telemetry "$out/telemetry" | tee "$out/telemetry/analysis.txt"
# Fresh instrumentation process per native stage; original six-test pilot is already complete.
for stage in engine swapchain; do
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/native-stage
  stage_rc=0
  timeout -k 5s 120s adb -s "$serial" shell am instrument -w -r \
    -e class "com.androidmocks.app.NativeStageProbeTest#${stage}Only" \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/$stage-instrumentation.txt" || stage_rc=$?
  mkdir -p "$out/native-stage/$stage"
  stage_export_rc=0
  for cycle in {1..6}; do
    for prefix in control stage; do
      for kind in fd device-fd unknown-fd meminfo; do
        name="$prefix-$kind-$cycle.txt"
        if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/native-stage/$name" > "$out/native-stage/$stage/$name"; then
          stage_export_rc=1
        fi
      done
    done
  done
  if ! adb_cmd exec-out run-as com.androidmocks.app cat cache/native-stage/completed.txt > "$out/native-stage/$stage/completed.txt"; then
    stage_export_rc=1
  fi
  [[ "$stage_rc" == 0 && "$stage_export_rc" == 0 ]]
  grep -Eq '^OK \(1 test\)' "$out/$stage-instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$out/$stage-instrumentation.txt"
  python3 -m scripts.analyze_native_stage "$out/native-stage/$stage" "$stage" | tee "$out/native-stage/$stage/report.txt"
done
# Preserve every completed or partial probe independently; do not turn failures into passes.
probe_failed=0
for spec in engine:engine eglReused:egl_reused eglJoined:egl_joined eglRelease:egl_release enginePlateau:engine_plateau; do
  method="${spec%%:*}"
  mode="${spec#*:}"
  dest="$out/pipe-discrimination/$mode"
  mkdir -p "$dest"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/pipe-discrimination
  rc=0
  timeout -k 5s 90s adb -s "$serial" shell am instrument -w -r \
    -e class "com.androidmocks.app.EnginePipeDiscriminationTest#$method" \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$dest/instrumentation.txt" || rc=$?
  if [[ "$rc" != 0 ]]; then
    adb_cmd shell am force-stop com.androidmocks.app
  fi
  for name in samples.csv completed.txt; do
    if ! adb_cmd exec-out run-as com.androidmocks.app cat "cache/pipe-discrimination/$name" > "$dest/$name"; then
      probe_failed=1
    fi
  done
  if [[ "$rc" != 0 ]] || ! grep -Eq '^OK \(1 test\)' "$dest/instrumentation.txt" ||
     ! grep -q '^INSTRUMENTATION_CODE: -1' "$dest/instrumentation.txt"; then
    probe_failed=1
  fi
  if ! python3 -m scripts.analyze_pipe_discrimination "$dest" "$mode" | tee "$dest/analysis.txt"; then
    probe_failed=1
  fi
  kill -0 "$emu_pid"
done
[[ "$probe_failed" == 0 ]]
# Additional isolated 100-surface workload; original 14 methods remain unchanged.
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/retained-surface-stress
stress_dir="$out/retained-surface-stress"
mkdir -p "$stress_dir"
stress_rc=0
timeout -k 5s 420s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.RetainedSurfaceStressTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$stress_dir/instrumentation.txt" || stress_rc=$?
if [[ "$stress_rc" != 0 ]]; then adb_cmd shell am force-stop com.androidmocks.app; fi
# Preserve available evidence before checking completion.
adb_cmd exec-out run-as com.androidmocks.app cat cache/retained-surface-stress/samples.csv > "$stress_dir/samples.csv" || true
adb_cmd exec-out run-as com.androidmocks.app cat cache/retained-surface-stress/completed.txt > "$stress_dir/completed.txt" || true
for spec in before--1 baseline-0 cycle-{10..100..10} tail-101; do
  name="meminfo-$spec.txt"
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/retained-surface-stress/$name" > "$stress_dir/$name" || true
done
[[ "$stress_rc" == 0 ]]
grep -Eq '^OK \(1 test\)' "$stress_dir/instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$stress_dir/instrumentation.txt"
python3 -m scripts.analyze_retained_surface_stress "$stress_dir" | tee "$stress_dir/report.txt"
# Additional isolated asset stress; all prior surface and native probes remain mandatory.
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/retained-asset-stress
asset_dir="$out/retained-asset-stress"
mkdir -p "$asset_dir"
asset_rc=0
timeout -k 5s 240s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.RetainedAssetStressTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$asset_dir/instrumentation.txt" || asset_rc=$?
if [[ "$asset_rc" != 0 ]]; then adb_cmd shell am force-stop com.androidmocks.app; fi
for name in samples.csv completed.txt meminfo-before--1.txt meminfo-baseline-0.txt meminfo-tail-51.txt meminfo-cycle-{10..50..10}.txt; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/retained-asset-stress/$name" > "$asset_dir/$name" || true
done
[[ "$asset_rc" == 0 ]]
grep -Eq '^OK \(1 test\)' "$asset_dir/instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$asset_dir/instrumentation.txt"
python3 -m scripts.analyze_retained_asset_stress "$asset_dir" | tee "$asset_dir/report.txt"
# Experimental encoder route is isolated from all previous tests. Preserve raw evidence.
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/encoder-probe cache/encoder-markers
encoder_dir="$out/encoder-probe"
mkdir -p "$encoder_dir"
encoder_rc=0
timeout -k 5s 180s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.EncoderSurfaceProbeTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$encoder_dir/instrumentation.txt" || encoder_rc=$?
for name in codec-config.txt samples.csv route-a.mp4; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/encoder-probe/$name" > "$encoder_dir/$name" || true
done
marker_dir="$out/encoder-markers"
mkdir -p "$marker_dir"
for name in codec-config.txt samples.csv route-a.mp4; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/encoder-markers/$name" > "$marker_dir/$name" || true
done
adb_cmd logcat -d -v threadtime > "$encoder_dir/codec-logcat.txt" || true
[[ "$encoder_rc" == 0 ]]
grep -Eq '^OK \(2 tests\)$' "$encoder_dir/instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$encoder_dir/instrumentation.txt"
test -s "$encoder_dir/route-a.mp4"
test -s "$marker_dir/route-a.mp4"
python3 -m scripts.video_surface_markers "$marker_dir/route-a.mp4" | tee "$marker_dir/decoded-report.json"
# Separate Batch A still-color experiment before the unchanged S5 gates.
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/screen-color-probe
color_dir="$out/screen-color-probe"
mkdir -p "$color_dir"
color_rc=0
timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.ScreenColorProbeTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$color_dir/instrumentation.txt" || color_rc=$?
for name in patches.csv device.txt; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/screen-color-probe/$name" > "$color_dir/$name" || true
done
for patch in red green blue yellow gray white teal; do
  for mode in source default agx linear pbr_neutral; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/screen-color-probe/$mode-$patch.png" > "$color_dir/$mode-$patch.png" || true
  done
done
adb_cmd logcat -b crash -d -v brief > "$color_dir/crashes.txt"
[[ "$color_rc" == 0 ]]
grep -Eq '^OK \(1 test\)$' "$color_dir/instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$color_dir/instrumentation.txt"
python3 scripts/fixture_smoke.py crashes "$color_dir/crashes.txt"
test "$(wc -l < "$color_dir/patches.csv")" -eq 29
for patch in red green blue yellow gray white teal; do
  for mode in source default agx linear pbr_neutral; do
    test -s "$color_dir/$mode-$patch.png"
  done
done

# V0 bounded diagnostic: one device, same source/pose, only fitted texture height changes.
# API36 first; not a substitute for physical GPU or visual review.
if [[ "$api" -eq 36 ]]; then
  sharp_dir="$out/screen-sharpness-probe"
  mkdir -p "$sharp_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/screen-sharpness-probe
  sharp_rc=0
  timeout -k 5s 180s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.ScreenSharpnessProbeTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$sharp_dir/instrumentation.txt" || sharp_rc=$?
  for name in source.png fit-1536.png fit-2048.png report.txt; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/screen-sharpness-probe/$name" > "$sharp_dir/$name" || true
  done
  [[ "$sharp_rc" == 0 ]]
  grep -Eq '^OK \(1 test\)
if [[ "$api" -lt 29 ]]; then
  legacy_dir="$out/legacy-video-scope"
  mkdir -p "$legacy_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  legacy_rc=0
  timeout -k 5s 120s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.LegacyVideoScopeTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$legacy_dir/instrumentation.txt" || legacy_rc=$?
  [[ "$legacy_rc" == 0 ]]
  grep -Eq '^OK \(1 test\)$' "$legacy_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$legacy_dir/instrumentation.txt"
  adb_cmd logcat -b crash -d -v brief > "$legacy_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$legacy_dir/crashes.txt"
else
  gallery_dir="$out/gallery-pending"
  mkdir -p "$gallery_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  gallery_rc=0
  timeout -k 5s 120s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.PendingGalleryRowsTest,com.androidmocks.app.GalleryPublicationJournalTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$gallery_dir/instrumentation.txt" || gallery_rc=$?
  [[ "$gallery_rc" == 0 ]]
  grep -Eq '^OK \(3 tests\)$' "$gallery_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$gallery_dir/instrumentation.txt"
  adb_cmd logcat -b crash -d -v brief > "$gallery_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$gallery_dir/crashes.txt"
  batch_dir="$out/batch-still"
  mkdir -p "$batch_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  batch_rc=0
  timeout -k 5s 360s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.BatchStillExportTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$batch_dir/instrumentation.txt" || batch_rc=$?
  [[ "$batch_rc" == 0 ]]
  grep -Eq '^OK \(3 tests\)$' "$batch_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$batch_dir/instrumentation.txt"
  adb_cmd logcat -b crash -d -v brief > "$batch_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$batch_dir/crashes.txt"
# S5 production-path gate: actual full-resolution encode, in-flight cancellation,
# and Gallery round trip on API29+. Preserve independent decoder evidence.
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/production-video-evidence
production_dir="$out/production-video"
mkdir -p "$production_dir"
production_rc=0
timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.RouteAVideoEncoderTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$production_dir/instrumentation.txt" || production_rc=$?
expected_production=7
for name in hd-portrait.mp4 fhd-landscape.mp4; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/production-video-evidence/$name" > "$production_dir/$name" || true
done
adb_cmd logcat -b crash -d -v brief > "$production_dir/crashes.txt"
[[ "$production_rc" == 0 ]]
grep -Eq "^OK \\($expected_production tests\\)$" "$production_dir/instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$production_dir/instrumentation.txt"
python3 scripts/fixture_smoke.py crashes "$production_dir/crashes.txt"
for name in hd-portrait.mp4 fhd-landscape.mp4; do
  test -s "$production_dir/$name"
  ffprobe -v error -show_streams -show_format -of json "$production_dir/$name" > "$production_dir/$name.json"
  ffmpeg -v error -xerror -i "$production_dir/$name" -f null -
done
fi
# S6 additional evidence, only on the existing recording-export product API.
# All API29+ production assertions remain mandatory; legacy scope checked separately.
if [[ "$api" -ge 29 ]]; then
  vfr_dir="$out/recording-vfr"
  mkdir -p "$vfr_dir"
  python3 -m scripts.recording_vfr_fixture generate "$vfr_dir/source.mp4" | tee "$vfr_dir/source-report.json"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/recording-vfr-evidence
  adb_cmd shell run-as com.androidmocks.app mkdir -p cache/recording-vfr-evidence
  adb_cmd shell -T "run-as com.androidmocks.app sh -c 'cat > cache/recording-vfr-evidence/source.mp4'" < "$vfr_dir/source.mp4"
  adb_cmd exec-out run-as com.androidmocks.app cat cache/recording-vfr-evidence/source.mp4 > "$vfr_dir/installed-source.mp4"
  cmp "$vfr_dir/source.mp4" "$vfr_dir/installed-source.mp4"
  python3 -m scripts.recording_pattern_fixture generate "$vfr_dir/pattern.mp4" | tee "$vfr_dir/pattern-report.json"
  python3 -m scripts.recording_pattern_fixture generate "$vfr_dir/pattern-hevc.mp4" --codec hevc | tee "$vfr_dir/hevc-report.json"
  python3 -m scripts.recording_pattern_fixture generate "$vfr_dir/pattern-hdr.mp4" --codec hevc --hdr | tee "$vfr_dir/hdr-report.json"
  python3 -m scripts.recording_rejection_fixture generate "$vfr_dir" | tee "$vfr_dir/rejection-report.json"
  for name in pattern.mp4 pattern-hevc.mp4 pattern-hdr.mp4 main10-sdr.mp4 hlg-main.mp4 multiple-video.mp4; do
    adb_cmd shell -T "run-as com.androidmocks.app sh -c 'cat > cache/recording-vfr-evidence/$name'" < "$vfr_dir/$name"
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/recording-vfr-evidence/$name" > "$vfr_dir/installed-$name"
    cmp "$vfr_dir/$name" "$vfr_dir/installed-$name"
  done
  vfr_rc=0
  timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.RecordingExportTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$vfr_dir/instrumentation.txt" || vfr_rc=$?
  adb_cmd exec-out run-as com.androidmocks.app cat cache/recording-vfr-evidence/render.mp4 > "$vfr_dir/render.mp4" || true
  adb_cmd logcat -b crash -d -v brief > "$vfr_dir/crashes.txt"
  [[ "$vfr_rc" == 0 ]]
  grep -Eq '^OK \(4 tests\)$' "$vfr_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$vfr_dir/instrumentation.txt"
  python3 scripts/fixture_smoke.py crashes "$vfr_dir/crashes.txt"
  test -s "$vfr_dir/render.mp4"
  python3 -m scripts.recording_vfr_fixture verify-export "$vfr_dir/render.mp4" | tee "$vfr_dir/render-report.json"

  hero_dir="$out/hero-video"
  mkdir -p "$hero_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/hero-video-evidence
  hero_rc=0
  timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.MockupHeroVideoTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$hero_dir/instrumentation.txt" || hero_rc=$?
  for name in shared-screen.png tablet-screen.png hero-fhd-portrait.mp4 front.png middle.png hero.png capture.txt \
      shadow-on.png shadow-off.png shadow-on-low.png shadow-off-low.png phone-hero-glare-subtle.png phone-hero-glare-crisp.png {phone,slab,tablet}-{front,middle,hero,rear,side,rear-straight,rear-edge,rear-silver}-still.png; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/hero-video-evidence/$name" > "$hero_dir/$name" || true
  done
  adb_cmd logcat -b crash -d -v brief > "$hero_dir/crashes.txt"
  [[ "$hero_rc" == 0 ]]
  grep -Eq '^OK \(2 tests\)$' "$hero_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$hero_dir/instrumentation.txt"
  python3 scripts/fixture_smoke.py crashes "$hero_dir/crashes.txt"
  python3 -m scripts.hero_video_oracle "$hero_dir" | tee "$hero_dir/decoded-report.json"
  /usr/bin/python3 - "$hero_dir" <<'PY'
from pathlib import Path
from PIL import Image
import hashlib
import sys
root=Path(sys.argv[1])
with Image.open(root/"tablet-screen.png") as im:
    assert im.format=="PNG" and im.size==(1090,1536)
    im.verify()
for name in ("shadow-on.png","shadow-off.png","shadow-on-low.png","shadow-off-low.png",
             "phone-hero-glare-subtle.png","phone-hero-glare-crisp.png"):
    with Image.open(root/name) as im:
        assert im.format=="PNG" and im.size==(720,1280),name
        im.verify()
for device in ("phone","slab","tablet"):
    hashes=set()
    for pose in ("front","middle","hero","rear"):
        path=root/f"{device}-{pose}-still.png"
        with Image.open(path) as im:
            assert im.format=="PNG" and im.size==(720,1280),path
            im.verify()
        hashes.add(hashlib.sha256(path.read_bytes()).hexdigest())
    assert len(hashes)==4,device
PY
  /usr/bin/python3 -m scripts.turntable_evidence "$hero_dir" | tee "$hero_dir/turntable-report.json"
fi
adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity --ez fixture_diagnostics true | tee "$out/after-instrumentation.txt"
grep -q 'Status: ok' "$out/after-instrumentation.txt"
adb_cmd logcat -b crash -d -v brief > "$out/crashes.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes.txt"
# Retain conservative detection on the fresh isolated guest, including native
# fatal messages that may not have reached the crash buffer yet.
python3 scripts/fixture_smoke.py crashes "$out/live-logcat.txt"
kill -0 "$emu_pid"
adb_cmd shell pidof com.androidmocks.app
# Test-sign the exact unsigned R8 output, on this isolated emulator only.
# Never reuse, publish or upload this disposable signing key or signed APK.
release_tmp=$(mktemp -d)
sdk_tools="$ANDROID_HOME/build-tools/36.0.0"
release_dir="$out/release-smoke"
mkdir -p "$release_dir"
sha256sum "$release_apk" > "$release_dir/unsigned-sha256.txt"
keytool -genkeypair -keystore "$release_tmp/test.p12" -storetype PKCS12 \
  -storepass disposable-ci-only -keypass disposable-ci-only -alias ci-test \
  -keyalg RSA -keysize 2048 -validity 2 -dname "CN=AndroidMocks CI TEST ONLY"
"$sdk_tools/apksigner" sign --ks "$release_tmp/test.p12" --ks-key-alias ci-test \
  --ks-pass pass:disposable-ci-only --key-pass pass:disposable-ci-only \
  --out "$release_tmp/test-signed.apk" "$release_apk"
"$sdk_tools/apksigner" verify --verbose --print-certs "$release_tmp/test-signed.apk" | tee "$release_dir/signature.txt"
"$sdk_tools/zipalign" -c -P 16 -v 4 "$release_tmp/test-signed.apk" > "$release_dir/alignment.txt"
sha256sum "$release_tmp/test-signed.apk" > "$release_dir/test-signed-sha256.txt"
# The debug APK has a different certificate. Do not use -r or run-as.
adb_cmd uninstall com.androidmocks.app.test
adb_cmd uninstall com.androidmocks.app
adb_cmd install "$release_tmp/test-signed.apk" | tee "$release_dir/install.txt"
grep -q '^Success' "$release_dir/install.txt"
for attempt in 1 2; do
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$release_dir/launch-$attempt.txt"
  grep -q 'Status: ok' "$release_dir/launch-$attempt.txt"
  found=0
  for poll in {1..10}; do
    kill -0 "$emu_pid"
    adb_cmd shell pidof com.androidmocks.app
    adb_cmd shell rm -f /sdcard/mocks-release-window.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-release-window.xml &&
       adb_cmd shell cat /sdcard/mocks-release-window.xml > "$release_dir/window-$attempt.xml" &&
       grep -Fq 'Export' "$release_dir/window-$attempt.xml" &&
       adb_cmd exec-out screencap -p > "$release_dir/screen-$attempt-$poll.png" &&
       /usr/bin/python3 scripts/fixture_smoke.py demo_pixels "$release_dir/screen-$attempt-$poll.png" "$release_dir/window-$attempt.xml"; then
      found=1
      break
    fi
    sleep 2
  done
  [[ "$found" == 1 ]]
  adb_cmd logcat -b crash -d -v brief > "$release_dir/crashes-$attempt.txt"
  python3 scripts/fixture_smoke.py crashes "$release_dir/crashes-$attempt.txt"
done
# Exercise a real consumer export on the minified binary, without debug hooks,
# instrumentation against R8 names, or accessing its private data.
if [[ "$api" -ge 29 ]]; then
  release_gallery="$release_dir/gallery"
  mkdir -p "$release_gallery"
  release_dump() {
    for retry in {1..4}; do
      adb_cmd shell rm -f /sdcard/mocks-release-action.xml
      if adb_cmd shell uiautomator dump /sdcard/mocks-release-action.xml >/dev/null &&
         adb_cmd shell cat /sdcard/mocks-release-action.xml > "$release_gallery/window.xml" &&
         grep -q '<hierarchy' "$release_gallery/window.xml"; then
        return 0
      fi
      sleep 1
    done
    return 1
  }
  release_tap() {
    local label="$1" xy
    xy=$(/usr/bin/python3 scripts/fixture_smoke.py tap_control "$release_gallery/window.xml" "$label") || return 1
    local x y
    read -r x y <<< "$xy"
    adb_cmd shell input tap "$x" "$y"
  }
  release_files() {
    adb_cmd shell 'if [ -d /sdcard/Pictures/AndroidMocks ]; then ls -1 /sdcard/Pictures/AndroidMocks; fi' | tr -d '\r' > "$release_gallery/raw-files.txt"
    /usr/bin/python3 scripts/fixture_smoke.py release_names "$release_gallery/raw-files.txt"
  }
  release_files > "$release_gallery/before.txt"
  release_dump
  release_tap Export
  found=0
  for poll in {1..8}; do
    release_dump
    if release_tap '1:1'; then found=1; break; fi
    sleep 1
  done
  [[ "$found" == 1 ]]
  found=0
  for poll in {1..8}; do
    release_dump
    if release_tap '1× · 640 × 640'; then found=1; break; fi
    sleep 1
  done
  [[ "$found" == 1 ]]
  # P0 footer must be visible immediately; no scrolling to rescue a failure.
  read -r screen_w screen_h <<< "$(adb_cmd shell wm size | tr -d '\r' | tail -1 | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1 \2/')"
  density=$(adb_cmd shell wm density | tr -d '\r' | tail -1 | sed -E 's/.*: ([0-9]+)/\1/')
  [[ "$screen_w" =~ ^[0-9]+$ && "$screen_h" =~ ^[0-9]+$ && "$density" =~ ^[0-9]+$ ]]
  release_dump
  cp "$release_gallery/window.xml" "$release_gallery/before-save-window.xml"
  /usr/bin/python3 scripts/fixture_smoke.py export_footer_layout "$release_gallery/window.xml" "$density" "$screen_w" "$screen_h"
  adb_cmd exec-out screencap -p > "$release_gallery/footer.png"
  release_tap Gallery
  found=0
  for poll in {1..30}; do
    release_dump
    cp "$release_gallery/window.xml" "$release_gallery/save-poll-$poll.xml"
    release_files > "$release_gallery/after.txt"
    cp "$release_gallery/raw-files.txt" "$release_gallery/files-poll-$poll.txt"
    comm -13 "$release_gallery/before.txt" "$release_gallery/after.txt" > "$release_gallery/new.txt"
    if grep -Fq 'Image saved' "$release_gallery/window.xml" && [[ "$(wc -l < "$release_gallery/new.txt")" == 1 ]]; then
      found=1; break
    fi
    sleep 2
  done
  [[ "$found" == 1 ]]
  name=$(cat "$release_gallery/new.txt")
  [[ "$(/usr/bin/python3 scripts/fixture_smoke.py release_names "$release_gallery/new.txt")" == "$name" ]]
  adb_cmd pull "/sdcard/Pictures/AndroidMocks/$name" "$release_gallery/export.png"
  /usr/bin/python3 scripts/fixture_smoke.py release_png "$release_gallery/export.png"
  sha256sum "$release_gallery/export.png" > "$release_gallery/sha256.txt"
  adb_cmd logcat -b crash -d -v brief > "$release_gallery/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$release_gallery/crashes.txt"
fi
# Real accessibility layout gate in the isolated guest, after release export.
# The guest is disposable; restore the original font scale before teardown.
if [[ "$api" -ge 29 ]]; then
  large_dir="$release_dir/large-text"
  mkdir -p "$large_dir"
  original_scale=$(adb_cmd shell settings get system font_scale | tr -d '\r')
  adb_cmd shell settings put system font_scale 2.0
  [[ "$(adb_cmd shell settings get system font_scale | tr -d '\r')" == 2.0 ]]
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$large_dir/launch.txt"
  grep -q 'Status: ok' "$large_dir/launch.txt"
  density=$(adb_cmd shell wm density | tr -d '\r' | tail -1 | awk '{print $NF}')
  read -r width height <<< "$(adb_cmd shell wm size | tr -d '\r' | tail -1 | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1 \2/')"
  found=0
  for poll in {1..10}; do
    adb_cmd shell rm -f /sdcard/mocks-large-text.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-large-text.xml >/dev/null &&
       adb_cmd shell cat /sdcard/mocks-large-text.xml > "$large_dir/window.xml" &&
       /usr/bin/python3 scripts/fixture_smoke.py large_text_layout "$large_dir/window.xml" "$density" "$width" "$height"; then
      found=1
      break
    fi
    sleep 2
  done
  adb_cmd exec-out screencap -p > "$large_dir/screen.png"
  if [[ "$original_scale" == null ]]; then
    adb_cmd shell settings delete system font_scale
  else
    adb_cmd shell settings put system font_scale "$original_scale"
  fi
  [[ "$found" == 1 ]]
  adb_cmd logcat -b crash -d -v brief > "$large_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$large_dir/crashes.txt"
fi
adb_cmd uninstall com.androidmocks.app
rm -rf -- "$release_tmp"
release_tmp=''
python3 scripts/fixture_smoke.py crashes "$out/live-logcat.txt"
python3 scripts/filament_driver_evidence.py "$out/live-logcat.txt" | tee "$out/filament-driver-evidence.json"
[[ "$studio_failed" == 0 ]]
echo "PASS: API $api debug journeys and test-signed R8 release launched twice with verified viewport pixels"
 "$sharp_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$sharp_dir/instrumentation.txt"
  for name in source.png fit-1536.png fit-2048.png report.txt; do
    test -s "$sharp_dir/$name"
  done
  /usr/bin/python3 - "$sharp_dir" <<'PY'
from pathlib import Path
from PIL import Image
import sys
root=Path(sys.argv[1])
for name in ("fit-1536.png","fit-2048.png"):
    with Image.open(root/name) as im:
        assert im.format=="PNG" and im.size==(1536,2048),name
        im.verify()
    # Unscaled central comparison crop; actual screen landmark crops still require review.
    with Image.open(root/name) as im:
        im.crop((512,512,1024,1536)).save(root/(Path(name).stem+"-center-crop.png"))
PY
fi

# ADR-0002: product video is API29+. Keep the prior 320x320 diagnostic on both APIs.
if [[ "$api" -lt 29 ]]; then
  legacy_dir="$out/legacy-video-scope"
  mkdir -p "$legacy_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  legacy_rc=0
  timeout -k 5s 120s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.LegacyVideoScopeTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$legacy_dir/instrumentation.txt" || legacy_rc=$?
  [[ "$legacy_rc" == 0 ]]
  grep -Eq '^OK \(1 test\)$' "$legacy_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$legacy_dir/instrumentation.txt"
  adb_cmd logcat -b crash -d -v brief > "$legacy_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$legacy_dir/crashes.txt"
else
  gallery_dir="$out/gallery-pending"
  mkdir -p "$gallery_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  gallery_rc=0
  timeout -k 5s 120s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.PendingGalleryRowsTest,com.androidmocks.app.GalleryPublicationJournalTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$gallery_dir/instrumentation.txt" || gallery_rc=$?
  [[ "$gallery_rc" == 0 ]]
  grep -Eq '^OK \(3 tests\)$' "$gallery_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$gallery_dir/instrumentation.txt"
  adb_cmd logcat -b crash -d -v brief > "$gallery_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$gallery_dir/crashes.txt"
  batch_dir="$out/batch-still"
  mkdir -p "$batch_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  batch_rc=0
  timeout -k 5s 360s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.BatchStillExportTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$batch_dir/instrumentation.txt" || batch_rc=$?
  [[ "$batch_rc" == 0 ]]
  grep -Eq '^OK \(3 tests\)$' "$batch_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$batch_dir/instrumentation.txt"
  adb_cmd logcat -b crash -d -v brief > "$batch_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$batch_dir/crashes.txt"
# S5 production-path gate: actual full-resolution encode, in-flight cancellation,
# and Gallery round trip on API29+. Preserve independent decoder evidence.
adb_cmd shell am force-stop com.androidmocks.app
adb_cmd shell run-as com.androidmocks.app rm -rf cache/production-video-evidence
production_dir="$out/production-video"
mkdir -p "$production_dir"
production_rc=0
timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
  -e class com.androidmocks.app.RouteAVideoEncoderTest \
  com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$production_dir/instrumentation.txt" || production_rc=$?
expected_production=7
for name in hd-portrait.mp4 fhd-landscape.mp4; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/production-video-evidence/$name" > "$production_dir/$name" || true
done
adb_cmd logcat -b crash -d -v brief > "$production_dir/crashes.txt"
[[ "$production_rc" == 0 ]]
grep -Eq "^OK \\($expected_production tests\\)$" "$production_dir/instrumentation.txt"
grep -q '^INSTRUMENTATION_CODE: -1' "$production_dir/instrumentation.txt"
python3 scripts/fixture_smoke.py crashes "$production_dir/crashes.txt"
for name in hd-portrait.mp4 fhd-landscape.mp4; do
  test -s "$production_dir/$name"
  ffprobe -v error -show_streams -show_format -of json "$production_dir/$name" > "$production_dir/$name.json"
  ffmpeg -v error -xerror -i "$production_dir/$name" -f null -
done
fi
# S6 additional evidence, only on the existing recording-export product API.
# All API29+ production assertions remain mandatory; legacy scope checked separately.
if [[ "$api" -ge 29 ]]; then
  vfr_dir="$out/recording-vfr"
  mkdir -p "$vfr_dir"
  python3 -m scripts.recording_vfr_fixture generate "$vfr_dir/source.mp4" | tee "$vfr_dir/source-report.json"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/recording-vfr-evidence
  adb_cmd shell run-as com.androidmocks.app mkdir -p cache/recording-vfr-evidence
  adb_cmd shell -T "run-as com.androidmocks.app sh -c 'cat > cache/recording-vfr-evidence/source.mp4'" < "$vfr_dir/source.mp4"
  adb_cmd exec-out run-as com.androidmocks.app cat cache/recording-vfr-evidence/source.mp4 > "$vfr_dir/installed-source.mp4"
  cmp "$vfr_dir/source.mp4" "$vfr_dir/installed-source.mp4"
  python3 -m scripts.recording_pattern_fixture generate "$vfr_dir/pattern.mp4" | tee "$vfr_dir/pattern-report.json"
  python3 -m scripts.recording_pattern_fixture generate "$vfr_dir/pattern-hevc.mp4" --codec hevc | tee "$vfr_dir/hevc-report.json"
  python3 -m scripts.recording_pattern_fixture generate "$vfr_dir/pattern-hdr.mp4" --codec hevc --hdr | tee "$vfr_dir/hdr-report.json"
  python3 -m scripts.recording_rejection_fixture generate "$vfr_dir" | tee "$vfr_dir/rejection-report.json"
  for name in pattern.mp4 pattern-hevc.mp4 pattern-hdr.mp4 main10-sdr.mp4 hlg-main.mp4 multiple-video.mp4; do
    adb_cmd shell -T "run-as com.androidmocks.app sh -c 'cat > cache/recording-vfr-evidence/$name'" < "$vfr_dir/$name"
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/recording-vfr-evidence/$name" > "$vfr_dir/installed-$name"
    cmp "$vfr_dir/$name" "$vfr_dir/installed-$name"
  done
  vfr_rc=0
  timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.RecordingExportTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$vfr_dir/instrumentation.txt" || vfr_rc=$?
  adb_cmd exec-out run-as com.androidmocks.app cat cache/recording-vfr-evidence/render.mp4 > "$vfr_dir/render.mp4" || true
  adb_cmd logcat -b crash -d -v brief > "$vfr_dir/crashes.txt"
  [[ "$vfr_rc" == 0 ]]
  grep -Eq '^OK \(4 tests\)$' "$vfr_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$vfr_dir/instrumentation.txt"
  python3 scripts/fixture_smoke.py crashes "$vfr_dir/crashes.txt"
  test -s "$vfr_dir/render.mp4"
  python3 -m scripts.recording_vfr_fixture verify-export "$vfr_dir/render.mp4" | tee "$vfr_dir/render-report.json"

  hero_dir="$out/hero-video"
  mkdir -p "$hero_dir"
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell run-as com.androidmocks.app rm -rf cache/hero-video-evidence
  hero_rc=0
  timeout -k 5s 300s adb -s "$serial" shell am instrument -w -r \
    -e class com.androidmocks.app.MockupHeroVideoTest \
    com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner | tee "$hero_dir/instrumentation.txt" || hero_rc=$?
  for name in shared-screen.png tablet-screen.png hero-fhd-portrait.mp4 front.png middle.png hero.png capture.txt \
      shadow-on.png shadow-off.png shadow-on-low.png shadow-off-low.png phone-hero-glare-subtle.png phone-hero-glare-crisp.png {phone,slab,tablet}-{front,middle,hero,rear,side,rear-straight,rear-edge,rear-silver}-still.png; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/hero-video-evidence/$name" > "$hero_dir/$name" || true
  done
  adb_cmd logcat -b crash -d -v brief > "$hero_dir/crashes.txt"
  [[ "$hero_rc" == 0 ]]
  grep -Eq '^OK \(2 tests\)$' "$hero_dir/instrumentation.txt"
  grep -q '^INSTRUMENTATION_CODE: -1' "$hero_dir/instrumentation.txt"
  python3 scripts/fixture_smoke.py crashes "$hero_dir/crashes.txt"
  python3 -m scripts.hero_video_oracle "$hero_dir" | tee "$hero_dir/decoded-report.json"
  /usr/bin/python3 - "$hero_dir" <<'PY'
from pathlib import Path
from PIL import Image
import hashlib
import sys
root=Path(sys.argv[1])
with Image.open(root/"tablet-screen.png") as im:
    assert im.format=="PNG" and im.size==(1090,1536)
    im.verify()
for name in ("shadow-on.png","shadow-off.png","shadow-on-low.png","shadow-off-low.png",
             "phone-hero-glare-subtle.png","phone-hero-glare-crisp.png"):
    with Image.open(root/name) as im:
        assert im.format=="PNG" and im.size==(720,1280),name
        im.verify()
for device in ("phone","slab","tablet"):
    hashes=set()
    for pose in ("front","middle","hero","rear"):
        path=root/f"{device}-{pose}-still.png"
        with Image.open(path) as im:
            assert im.format=="PNG" and im.size==(720,1280),path
            im.verify()
        hashes.add(hashlib.sha256(path.read_bytes()).hexdigest())
    assert len(hashes)==4,device
PY
  /usr/bin/python3 -m scripts.turntable_evidence "$hero_dir" | tee "$hero_dir/turntable-report.json"
fi
adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity --ez fixture_diagnostics true | tee "$out/after-instrumentation.txt"
grep -q 'Status: ok' "$out/after-instrumentation.txt"
adb_cmd logcat -b crash -d -v brief > "$out/crashes.txt"
python3 scripts/fixture_smoke.py crashes "$out/crashes.txt"
# Retain conservative detection on the fresh isolated guest, including native
# fatal messages that may not have reached the crash buffer yet.
python3 scripts/fixture_smoke.py crashes "$out/live-logcat.txt"
kill -0 "$emu_pid"
adb_cmd shell pidof com.androidmocks.app
# Test-sign the exact unsigned R8 output, on this isolated emulator only.
# Never reuse, publish or upload this disposable signing key or signed APK.
release_tmp=$(mktemp -d)
sdk_tools="$ANDROID_HOME/build-tools/36.0.0"
release_dir="$out/release-smoke"
mkdir -p "$release_dir"
sha256sum "$release_apk" > "$release_dir/unsigned-sha256.txt"
keytool -genkeypair -keystore "$release_tmp/test.p12" -storetype PKCS12 \
  -storepass disposable-ci-only -keypass disposable-ci-only -alias ci-test \
  -keyalg RSA -keysize 2048 -validity 2 -dname "CN=AndroidMocks CI TEST ONLY"
"$sdk_tools/apksigner" sign --ks "$release_tmp/test.p12" --ks-key-alias ci-test \
  --ks-pass pass:disposable-ci-only --key-pass pass:disposable-ci-only \
  --out "$release_tmp/test-signed.apk" "$release_apk"
"$sdk_tools/apksigner" verify --verbose --print-certs "$release_tmp/test-signed.apk" | tee "$release_dir/signature.txt"
"$sdk_tools/zipalign" -c -P 16 -v 4 "$release_tmp/test-signed.apk" > "$release_dir/alignment.txt"
sha256sum "$release_tmp/test-signed.apk" > "$release_dir/test-signed-sha256.txt"
# The debug APK has a different certificate. Do not use -r or run-as.
adb_cmd uninstall com.androidmocks.app.test
adb_cmd uninstall com.androidmocks.app
adb_cmd install "$release_tmp/test-signed.apk" | tee "$release_dir/install.txt"
grep -q '^Success' "$release_dir/install.txt"
for attempt in 1 2; do
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$release_dir/launch-$attempt.txt"
  grep -q 'Status: ok' "$release_dir/launch-$attempt.txt"
  found=0
  for poll in {1..10}; do
    kill -0 "$emu_pid"
    adb_cmd shell pidof com.androidmocks.app
    adb_cmd shell rm -f /sdcard/mocks-release-window.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-release-window.xml &&
       adb_cmd shell cat /sdcard/mocks-release-window.xml > "$release_dir/window-$attempt.xml" &&
       grep -Fq 'Export' "$release_dir/window-$attempt.xml" &&
       adb_cmd exec-out screencap -p > "$release_dir/screen-$attempt-$poll.png" &&
       /usr/bin/python3 scripts/fixture_smoke.py demo_pixels "$release_dir/screen-$attempt-$poll.png" "$release_dir/window-$attempt.xml"; then
      found=1
      break
    fi
    sleep 2
  done
  [[ "$found" == 1 ]]
  adb_cmd logcat -b crash -d -v brief > "$release_dir/crashes-$attempt.txt"
  python3 scripts/fixture_smoke.py crashes "$release_dir/crashes-$attempt.txt"
done
# Exercise a real consumer export on the minified binary, without debug hooks,
# instrumentation against R8 names, or accessing its private data.
if [[ "$api" -ge 29 ]]; then
  release_gallery="$release_dir/gallery"
  mkdir -p "$release_gallery"
  release_dump() {
    for retry in {1..4}; do
      adb_cmd shell rm -f /sdcard/mocks-release-action.xml
      if adb_cmd shell uiautomator dump /sdcard/mocks-release-action.xml >/dev/null &&
         adb_cmd shell cat /sdcard/mocks-release-action.xml > "$release_gallery/window.xml" &&
         grep -q '<hierarchy' "$release_gallery/window.xml"; then
        return 0
      fi
      sleep 1
    done
    return 1
  }
  release_tap() {
    local label="$1" xy
    xy=$(/usr/bin/python3 scripts/fixture_smoke.py tap_control "$release_gallery/window.xml" "$label") || return 1
    local x y
    read -r x y <<< "$xy"
    adb_cmd shell input tap "$x" "$y"
  }
  release_files() {
    adb_cmd shell 'if [ -d /sdcard/Pictures/AndroidMocks ]; then ls -1 /sdcard/Pictures/AndroidMocks; fi' | tr -d '\r' > "$release_gallery/raw-files.txt"
    /usr/bin/python3 scripts/fixture_smoke.py release_names "$release_gallery/raw-files.txt"
  }
  release_files > "$release_gallery/before.txt"
  release_dump
  release_tap Export
  found=0
  for poll in {1..8}; do
    release_dump
    if release_tap '1:1'; then found=1; break; fi
    sleep 1
  done
  [[ "$found" == 1 ]]
  found=0
  for poll in {1..8}; do
    release_dump
    if release_tap '1× · 640 × 640'; then found=1; break; fi
    sleep 1
  done
  [[ "$found" == 1 ]]
  # P0 footer must be visible immediately; no scrolling to rescue a failure.
  read -r screen_w screen_h <<< "$(adb_cmd shell wm size | tr -d '\r' | tail -1 | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1 \2/')"
  density=$(adb_cmd shell wm density | tr -d '\r' | tail -1 | sed -E 's/.*: ([0-9]+)/\1/')
  [[ "$screen_w" =~ ^[0-9]+$ && "$screen_h" =~ ^[0-9]+$ && "$density" =~ ^[0-9]+$ ]]
  release_dump
  cp "$release_gallery/window.xml" "$release_gallery/before-save-window.xml"
  /usr/bin/python3 scripts/fixture_smoke.py export_footer_layout "$release_gallery/window.xml" "$density" "$screen_w" "$screen_h"
  adb_cmd exec-out screencap -p > "$release_gallery/footer.png"
  release_tap Gallery
  found=0
  for poll in {1..30}; do
    release_dump
    cp "$release_gallery/window.xml" "$release_gallery/save-poll-$poll.xml"
    release_files > "$release_gallery/after.txt"
    cp "$release_gallery/raw-files.txt" "$release_gallery/files-poll-$poll.txt"
    comm -13 "$release_gallery/before.txt" "$release_gallery/after.txt" > "$release_gallery/new.txt"
    if grep -Fq 'Image saved' "$release_gallery/window.xml" && [[ "$(wc -l < "$release_gallery/new.txt")" == 1 ]]; then
      found=1; break
    fi
    sleep 2
  done
  [[ "$found" == 1 ]]
  name=$(cat "$release_gallery/new.txt")
  [[ "$(/usr/bin/python3 scripts/fixture_smoke.py release_names "$release_gallery/new.txt")" == "$name" ]]
  adb_cmd pull "/sdcard/Pictures/AndroidMocks/$name" "$release_gallery/export.png"
  /usr/bin/python3 scripts/fixture_smoke.py release_png "$release_gallery/export.png"
  sha256sum "$release_gallery/export.png" > "$release_gallery/sha256.txt"
  adb_cmd logcat -b crash -d -v brief > "$release_gallery/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$release_gallery/crashes.txt"
fi
# Real accessibility layout gate in the isolated guest, after release export.
# The guest is disposable; restore the original font scale before teardown.
if [[ "$api" -ge 29 ]]; then
  large_dir="$release_dir/large-text"
  mkdir -p "$large_dir"
  original_scale=$(adb_cmd shell settings get system font_scale | tr -d '\r')
  adb_cmd shell settings put system font_scale 2.0
  [[ "$(adb_cmd shell settings get system font_scale | tr -d '\r')" == 2.0 ]]
  adb_cmd shell am force-stop com.androidmocks.app
  adb_cmd shell am start -W -n com.androidmocks.app/.MainActivity | tee "$large_dir/launch.txt"
  grep -q 'Status: ok' "$large_dir/launch.txt"
  density=$(adb_cmd shell wm density | tr -d '\r' | tail -1 | awk '{print $NF}')
  read -r width height <<< "$(adb_cmd shell wm size | tr -d '\r' | tail -1 | sed -E 's/.*: ([0-9]+)x([0-9]+)/\1 \2/')"
  found=0
  for poll in {1..10}; do
    adb_cmd shell rm -f /sdcard/mocks-large-text.xml
    if adb_cmd shell uiautomator dump /sdcard/mocks-large-text.xml >/dev/null &&
       adb_cmd shell cat /sdcard/mocks-large-text.xml > "$large_dir/window.xml" &&
       /usr/bin/python3 scripts/fixture_smoke.py large_text_layout "$large_dir/window.xml" "$density" "$width" "$height"; then
      found=1
      break
    fi
    sleep 2
  done
  adb_cmd exec-out screencap -p > "$large_dir/screen.png"
  if [[ "$original_scale" == null ]]; then
    adb_cmd shell settings delete system font_scale
  else
    adb_cmd shell settings put system font_scale "$original_scale"
  fi
  [[ "$found" == 1 ]]
  adb_cmd logcat -b crash -d -v brief > "$large_dir/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$large_dir/crashes.txt"
fi
adb_cmd uninstall com.androidmocks.app
rm -rf -- "$release_tmp"
release_tmp=''
python3 scripts/fixture_smoke.py crashes "$out/live-logcat.txt"
python3 scripts/filament_driver_evidence.py "$out/live-logcat.txt" | tee "$out/filament-driver-evidence.json"
[[ "$studio_failed" == 0 ]]
echo "PASS: API $api debug journeys and test-signed R8 release launched twice with verified viewport pixels"
