#!/usr/bin/env bash
# Runs inside an already-booted, isolated API 26 or 36 KVM guest, not physical hardware.
set -euo pipefail
serial="$1"
root_evidence="$2"
out="$root_evidence/studio-push"
test_apk="$3"
mode="${4:-studio-push}"
[[ "$mode" == studio-push || "$mode" == studio-min-sdk || "$mode" == two-device-proof ]]
mkdir -p "$out"
adb_cmd() { timeout -k 5s 45s adb -s "$serial" "$@"; }
if [[ "$mode" == studio-min-sdk ]] || [[ "$mode" == two-device-proof && "$(adb_cmd shell getprop ro.build.version.sdk | tr -d '\r')" == 26 ]]; then
  bash scripts/install_api26_apk.sh "$serial" "$test_apk" instrumentation "$out/install-test.txt"
else
  adb_cmd install -t "$test_apk" 2>&1 | tee "$out/install-test.txt"
  grep -Fxq Success "$out/install-test.txt"
fi
adb_cmd shell dumpsys SurfaceFlinger > "$out/surfaceflinger.txt"

run_suite() {
  local suite="$1"
  shift
  local selector rc=0
  selector="$(python3 -m scripts.studio_push_instrumentation "$suite")" || return 1
  adb_cmd shell am force-stop com.androidmocks.app || return 1
  timeout -k 5s 360s adb -s "$serial" shell am instrument -w -r \
    -e class "$selector" "$@" com.androidmocks.app.test/androidx.test.runner.AndroidJUnitRunner \
    | tr -d '\r' | tee "$out/$suite.log" || rc=$?
  python3 -m scripts.studio_push_instrumentation "$suite" "$out/$suite.log" | tee "$out/$suite.json" || return 1
  [[ "$rc" == 0 ]]
}

if [[ "$mode" == two-device-proof ]]; then
  run_suite two-device-stage
  run_suite stage-cinema
  adb_cmd logcat -b crash -d -v brief > "$out/crashes.txt"
  python3 scripts/fixture_smoke.py crashes "$out/crashes.txt"
  exit 0
fi

run_persistence_with_gallery_retry_proof() {
  local name rc=0 package=com.androidmocks.app cache=cache/gallery-retry-proof
  local proof="$out/gallery-retry-proof"
  local names=(completed.txt first-expected.png first-after-cancel.png first-after-retry.png retry-expected.png retry-visible.png)
  mkdir -p "$proof"
  for name in "${names[@]}"; do
    adb_cmd shell run-as "$package" rm -f "$cache/$name" || rc=1
  done
  run_suite persistence || rc=1
  # Collect the exact test's evidence even on failure, but never certify a
  # partial suite or reuse a prior installation's cached fixture.
  for name in "${names[@]}"; do
    adb_cmd exec-out run-as "$package" cat "$cache/$name" | head -c 4097 > "$proof/$name" || rc=1
    adb_cmd shell run-as "$package" rm -f "$cache/$name" || rc=1
  done
  python3 -m scripts.studio_push_instrumentation persistence "$out/persistence.log" --gallery-retry-proof "$proof" \
    | tee "$out/gallery-retry-proof.json" || rc=1
  return "$rc"
}

run_split_screen_share() {
  local proof="$out/split-screen-share-receipt.raw.json"
  local rc=0 package=com.androidmocks.app path=cache/split-screen-share-receipt.json
  adb_cmd shell run-as "$package" rm -f "$path" || return 1
  run_suite split-screen-share || rc=1
  adb_cmd exec-out run-as "$package" cat "$path" | head -c 2049 > "$proof" || rc=1
  adb_cmd shell run-as "$package" rm -f "$path" || rc=1
  python3 -m scripts.studio_push_instrumentation split-screen-share "$out/split-screen-share.log" --split-share "$proof" \
    | tee "$out/split-screen-share-journey.json" || rc=1
  return "$rc"
}

run_gallery_process_death() {
  local package=com.androidmocks.app path=cache/gallery-process-stop-ready.txt
  local writer="$out/gallery-process-writer.log" stopped="$out/gallery-process-stopped.txt"
  local resumed="$out/gallery-process-restarted.txt" pid="" current="" job cutoff name rc=0
  local images="$out/recovered-gallery"
  local journey="$out/gallery-process-death-journey.json" verified
  local names=(recovered-gallery-full.png recovered-gallery-retry.png recovered-gallery-layout.png)
  rm -f "$journey" || return 1
  adb_cmd shell am force-stop "$package" || return 1
  adb_cmd shell run-as "$package" rm -f "$path" cache/gallery-process-restarted.txt \
    "${names[@]/#/cache/}" || return 1
  mkdir -p "$images"
  timeout -k 5s 95s adb -s "$serial" shell am instrument -w -r \
    -e gallery_process_death writer -e class com.androidmocks.app.GalleryStillProcessWriter#prepareVisibleButUnacknowledged \
    "$package.test/androidx.test.runner.AndroidJUnitRunner" > "$writer" 2>&1 &
  job=$!
  cutoff=$((SECONDS+52))
  while (( SECONDS < cutoff )) && kill -0 "$job" 2>/dev/null; do
    pid="$(adb_cmd exec-out run-as "$package" cat "$path" 2>/dev/null)" || pid=""
    [[ "$pid" =~ ^[1-9][0-9]{0,8}$ ]] && break
    sleep .25
  done
  current="$(adb_cmd shell pidof "$package" | tr -d '\r')" || current=""
  if [[ ! "$pid" =~ ^[1-9][0-9]{0,8}$ || "$pid" != "$current" ]] || ! kill -0 "$job" 2>/dev/null; then
    echo 'FAIL gallery-process-death: no live fixture PID at visible-before-reply boundary' >&2
    adb_cmd shell am force-stop "$package" || true
    wait "$job" || true
    return 1
  fi
  if ! adb_cmd shell am force-stop "$package"; then
    wait "$job" || true
    return 1
  fi
  wait "$job" || true
  if ! adb_cmd shell 'pidof com.androidmocks.app >/dev/null; test "$?" = 1' ||
     grep -Fq 'OK (1 test)' "$writer"; then
    echo 'FAIL gallery-process-death: writer survived or acknowledged the fixture' >&2
    return 1
  fi
  printf '%s\n' "$pid" > "$stopped"
  run_suite gallery-process-death -e gallery_process_death relaunch || rc=1
  if (( rc == 0 )); then
    adb_cmd exec-out run-as "$package" cat cache/gallery-process-restarted.txt > "$resumed" || rc=1
    for name in "${names[@]}"; do
      adb_cmd exec-out run-as "$package" cat "cache/$name" | head -c 6291457 > "$images/$name" || rc=1
    done
  fi
  adb_cmd shell run-as "$package" rm -f "${names[@]/#/cache/}" || rc=1
  (( rc == 0 )) || return "$rc"
  verified="$(python3 -m scripts.studio_push_instrumentation gallery-process-death \
    --gallery-process "$stopped" "$resumed" "$images")" || return 1
  printf '%s\n' "$verified" | tee "$journey"
}

verify_crashes() {
  adb_cmd logcat -b crash -d -v brief > "$out/crashes.txt" || failed=1
  python3 scripts/fixture_smoke.py crashes "$out/crashes.txt" || failed=1
  python3 scripts/fixture_smoke.py crashes "$root_evidence/live-logcat.txt" || failed=1
}

# Keep independent test groups running after one failure. Never certify a partial run.
failed=0
source scripts/studio_guest_keyboard.sh
with_studio_guest_keyboard "$serial" "$out/studio-guest-keyboard-setting.txt" run_suite studio || failed=1
adb_cmd logcat -d -v threadtime 'AndroidMocksPickerProbe:I' '*:S' > "$out/studio-guest-touch.txt" || failed=1
# The live reader can detach during boot, and later codec tests can fill the
# guest's log buffers. Preserve the Studio renderer's own bounded receipt now.
adb_cmd logcat -d -t 4000 -v threadtime \
  'AndroidMocksFixture:V' 'Filament:V' 'EGL_emulation:I' 'OpenGLRenderer:W' \
  'SurfaceFlinger:W' 'BufferQueueProducer:W' 'AndroidRuntime:W' '*:S' \
  > "$out/studio-guest-renderer.txt" 2>&1 || true
adb_cmd shell wm size > "$out/studio-display-size.txt" 2>&1 || true
adb_cmd shell wm density > "$out/studio-display-density.txt" 2>&1 || true
mkdir -p "$out/visual"
for name in phone-editor.png tablet-editor.png phone-hero.png; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-visual/$name" > "$out/visual/$name" || failed=1
  /usr/bin/python3 -c 'import sys; from PIL import Image; im=Image.open(sys.argv[1]); assert im.format == "PNG"; im.verify()' "$out/visual/$name" || failed=1
done
if [[ "$mode" == studio-min-sdk ]]; then
  # Direct recording decode and native scoped Files are supported at minSdk.
  # MediaStore Downloads/Gallery, the API 36 recording picker entry, and
  # gated MP4 are different contracts; do not count their tests as skipped.
  run_suite persistence-min-sdk || failed=1
  run_suite system-files-destination || failed=1
  verify_crashes
  [[ "$failed" == 0 ]]
  echo 'PASS: API 26 Studio, project recovery, exact recording decode, and native scoped Files'
  exit 0
fi
run_persistence_with_gallery_retry_proof || failed=1
run_split_screen_share || failed=1
run_gallery_process_death || failed=1
run_suite codec-probe || failed=1
for kind in encoder-probe encoder-markers; do
  mkdir -p "$out/$kind"
  for name in codec-config.txt samples.csv route-a.mp4; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/$kind/$name" > "$out/$kind/$name" || failed=1
    test -s "$out/$kind/$name" || failed=1
  done
done
python3 -m scripts.video_surface_markers "$out/encoder-markers/route-a.mp4" \
  | tee "$out/encoder-markers/decoded-report.json" || failed=1
# The higher resolution test is a separate exact suite and evidence set. It
# cannot stand in for the Studio journeys or certify the product exporter.
run_suite codec-720-diagnostic || failed=1
for kind in encoder-720-cancel encoder-720-markers; do
  mkdir -p "$out/$kind"
  for name in codec-config.txt samples.csv; do
    adb_cmd exec-out run-as com.androidmocks.app cat "cache/$kind/$name" > "$out/$kind/$name" || failed=1
    test -s "$out/$kind/$name" || failed=1
  done
done
adb_cmd exec-out run-as com.androidmocks.app cat cache/encoder-720-cancel/cancellation.txt > "$out/encoder-720-cancel/cancellation.txt" || failed=1
grep -Fxq partialOutputAbsent=true "$out/encoder-720-cancel/cancellation.txt" || failed=1
grep -Fxq retryFrames=30 "$out/encoder-720-cancel/cancellation.txt" || failed=1
adb_cmd exec-out run-as com.androidmocks.app cat cache/encoder-720-markers/route-a.mp4 > "$out/encoder-720-markers/route-a.mp4" || failed=1
python3 -m scripts.video_surface_markers "$out/encoder-720-markers/route-a.mp4" --width 1280 --height 720 \
  | tee "$out/encoder-720-markers/decoded-report.json" || failed=1
# App-level test-only gate: author the real Studio scene, cancel after
# muxing, and independently verify private and actual Gallery video readback.
run_suite studio-motion-native || failed=1
mkdir -p "$out/studio-motion-native"
for name in studio-motion.mp4 studio-motion-gallery.mp4 receipt.txt; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-motion-native/$name" > "$out/studio-motion-native/$name" || failed=1
  test -s "$out/studio-motion-native/$name" || failed=1
done
grep -Fxq cancelledOutputAbsent=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq privateScratchClean=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq studioDocumentUnchanged=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq retryFrames=30 "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq deferredDrainTimeoutWasFailure=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq retryBlockedDuringNativeDrain=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq deferredNativeReleaseCompleted=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq realProjectSwitchRolledBackPendingBytes=true "$out/studio-motion-native/receipt.txt" || {
  echo 'FAIL studio-motion-native: missing exact pending rollback receipt after project switch' >&2
  failed=1
}
for marker in appGalleryVisibleFrames=30 appGalleryExactReadback=true appGallerySyntheticRowRemoved=true appGalleryStaleProjectRolledBack=true; do
  grep -Fxq "$marker" "$out/studio-motion-native/receipt.txt" || {
    echo "FAIL studio-motion-native: missing Gallery transaction marker $marker" >&2
    failed=1
  }
done
grep -Fxq mediaStoreLostReplyRecovered=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq mediaStoreRoundTripExact=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq mediaStoreSyntheticRowRemoved=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq mediaStorePartialWriteRolledBack=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq mediaStorePendingCancellationRolledBack=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq mediaStoreUnconfirmedDidNotDelete=true "$out/studio-motion-native/receipt.txt" || failed=1
grep -Fxq mediaStoreRollbackPreservedNowVisibleBytes=true "$out/studio-motion-native/receipt.txt" || failed=1
python3 -m scripts.video_studio_motion "$out/studio-motion-native/studio-motion.mp4" \
  | tee "$out/studio-motion-native/decoded-report.json" || failed=1
python3 -m scripts.video_studio_motion "$out/studio-motion-native/studio-motion-gallery.mp4" \
  | tee "$out/studio-motion-native/gallery-decoded-report.json" || failed=1
if ! run_suite system-recording-picker; then
  failed=1
  # Optional diagnosis, never a replacement for the exact native receipts.
  compact_failure="$out/compact-still-failure.png"
  if ! adb_cmd exec-out run-as com.androidmocks.app cat cache/compact-still-failure.png > "$compact_failure" 2>/dev/null ||
     ! /usr/bin/python3 -c 'import sys; from PIL import Image; Image.open(sys.argv[1]).verify()' "$compact_failure" 2>/dev/null; then
    rm -f "$compact_failure"
  fi
fi
# Archive the test-owned receipt before switching to the Files suite. A bounded
# logcat tail can lose an already-proven picker marker during unrelated activity.
picker_receipt="$out/system-recording-picker-milestones.txt"
if ! adb_cmd exec-out run-as com.androidmocks.app cat cache/recording-picker-receipt.txt > "$picker_receipt" ||
   ! python3 -m scripts.studio_push_instrumentation system-recording-picker --journey "$picker_receipt" \
        | tee "$out/system-recording-picker-journey.json"; then
  echo 'FAIL system-recording-picker: missing or invalid test-owned 80 ms receipt' >&2
  failed=1
fi
still_receipt="$out/compact-still-export-milestones.txt"
if ! adb_cmd exec-out run-as com.androidmocks.app cat cache/compact-still-export-receipt.txt > "$still_receipt" ||
   ! python3 -m scripts.studio_push_instrumentation system-recording-picker --still-journey "$still_receipt" \
        | tee "$out/compact-still-export-journey.json"; then
  echo 'FAIL system-recording-picker: missing or invalid compact playhead-to-Gallery receipt' >&2
  failed=1
fi
still_png="$out/compact-still-gallery.png"
adb_cmd exec-out run-as com.androidmocks.app cat cache/compact-still-gallery.png > "$still_png" || failed=1
/usr/bin/python3 -c 'import sys; from PIL import Image; im=Image.open(sys.argv[1]); assert im.format == "PNG" and im.mode == "RGBA" and max(im.size) == 1440; im.verify()' "$still_png" || failed=1
run_suite system-files-destination || failed=1
# Independent exact 1080x1920 app transaction. The preceding 720p probes
# cannot satisfy this profile, its real pending cancellation, or visible readback.
mkdir -p "$out/studio-motion-full-hd-portrait"
for name in gallery.mp4 receipt.txt; do
  adb_cmd exec-out run-as com.androidmocks.app cat "cache/studio-motion-full-hd-portrait/$name" > "$out/studio-motion-full-hd-portrait/$name" || failed=1
  test -s "$out/studio-motion-full-hd-portrait/$name" || failed=1
done
python3 -m scripts.video_studio_motion "$out/studio-motion-full-hd-portrait/gallery.mp4" \
  --profile full-hd-portrait --gallery-receipt "$out/studio-motion-full-hd-portrait/receipt.txt" \
  | tee "$out/studio-motion-full-hd-portrait/gallery-decoded-report.json" || failed=1
adb_cmd logcat -d -t 4000 -v brief 'StudioMotionNative:I' '*:S' \
  > "$out/studio-motion-full-hd-portrait/codec-log.txt" 2>&1 || true
verify_crashes
[[ "$failed" == 0 ]]
echo 'PASS: API 36 Studio/persistence, VFR decode, isolated encoder probes, and private Studio motion export gate (public MP4 disabled)'
