#!/usr/bin/env bash

set +e

dump_ui() {
    destination="$1"
    for attempt in $(seq 1 10); do
        adb shell uiautomator dump /sdcard/androidmocks-window.xml >/dev/null 2>&1
        if adb exec-out cat /sdcard/androidmocks-window.xml > "$destination" 2>/dev/null && [ -s "$destination" ]; then
            return 0
        fi
        sleep 1
    done
    return 1
}

ui_center_for_text() {
    xml="$1"
    label="$2"
    python3 - "$xml" "$label" <<'PY'
import re
import sys
import xml.etree.ElementTree as ET

try:
    root = ET.parse(sys.argv[1]).getroot()
except Exception:
    sys.exit(1)
for node in root.iter('node'):
    if node.attrib.get('text') == sys.argv[2]:
        match = re.fullmatch(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.attrib.get('bounds', ''))
        if match:
            x1, y1, x2, y2 = (int(value) for value in match.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            sys.exit(0)
sys.exit(1)
PY
}

wait_for_ui_text() {
    expected="$1"
    xml="$2"
    for attempt in $(seq 1 15); do
        if dump_ui "$xml" && grep -q "$expected" "$xml"; then
            return 0
        fi
        sleep 1
    done
    return 1
}

capture_screen() {
    output="$1"
    adb exec-out screencap -p > "$output"
    status=$?
    if [ "$status" -ne 0 ] || [ ! -s "$output" ]; then
        echo "Could not capture $output." >&2
        return 1
    fi
    python3 - "$output" <<'PY'
import os
import struct
import sys

path = sys.argv[1]
with open(path, "rb") as handle:
    header = handle.read(24)
assert len(header) == 24 and header[:8] == b"\x89PNG\r\n\x1a\n", f"Invalid PNG screenshot: {path}"
width, height = struct.unpack(">II", header[16:24])
assert width >= 320 and height >= 480, f"Unexpected screenshot dimensions: {width}x{height}"
print(f"Captured {path} {width}x{height} ({os.path.getsize(path)} bytes)")
PY
}

capture_panel_screenshot() {
    tab_label="$1"
    ready_text="$2"
    output="$3"
    xml="artifacts/androidmocks-window.xml"
    if ! dump_ui "$xml"; then
        echo "Could not inspect the UI hierarchy for $tab_label." >&2
        return 1
    fi
    coordinates="$(ui_center_for_text "$xml" "$tab_label")"
    if [ -z "$coordinates" ]; then
        echo "Could not find the $tab_label tab in the UI hierarchy." >&2
        return 1
    fi
    read -r tap_x tap_y <<< "$coordinates"
    adb shell input tap "$tap_x" "$tap_y" >/dev/null 2>&1
    if ! wait_for_ui_text "$ready_text" "$xml"; then
        echo "The $tab_label panel did not show '$ready_text' after tapping." >&2
        return 1
    fi
    capture_screen "$output"
}

gradle --no-daemon :app:connectedDebugAndroidTest
test_status=$?

mkdir -p artifacts
adb install -r app/build/outputs/apk/debug/app-debug.apk
install_status=$?
if [ "$install_status" -ne 0 ]; then
    echo "Could not install the debug APK for emulator screenshot capture." >&2
    exit "$install_status"
fi

adb shell am force-stop com.androidmocks.studio
adb shell am start -W -n com.androidmocks.studio/.MainActivity
launch_status=$?
if [ "$launch_status" -ne 0 ]; then
    echo "Could not launch AndroidMocks for emulator screenshot capture." >&2
    exit "$launch_status"
fi

fixture_visible=0
for attempt in $(seq 1 30); do
    if dump_ui artifacts/androidmocks-window.xml && grep -q "SYNTHETIC UV FIXTURE" artifacts/androidmocks-window.xml; then
        fixture_visible=1
        break
    fi
    sleep 1
done
if [ "$fixture_visible" -ne 1 ]; then
    echo "Synthetic UV fixture did not appear before screenshot capture." >&2
    exit 1
fi

if ! capture_screen artifacts/androidmocks-emulator.png; then
    exit 1
fi
if ! capture_panel_screenshot "Pose" "Hero" "artifacts/androidmocks-emulator-pose.png"; then
    echo "Could not capture the pose panel screenshot." >&2
    exit 1
fi
if [ "$test_status" -ne 0 ]; then
    exit "$test_status"
fi
