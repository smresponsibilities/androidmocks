#!/usr/bin/env bash

set +e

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
    adb shell uiautomator dump /sdcard/androidmocks-window.xml >/dev/null 2>&1
    if adb exec-out cat /sdcard/androidmocks-window.xml 2>/dev/null | grep -q "SYNTHETIC UV FIXTURE"; then
        fixture_visible=1
        break
    fi
    sleep 1
done
if [ "$fixture_visible" -ne 1 ]; then
    echo "Synthetic UV fixture did not appear before screenshot capture." >&2
    exit 1
fi

adb exec-out screencap -p > artifacts/androidmocks-emulator.png
capture_status=$?
if [ "$capture_status" -ne 0 ] || [ ! -s artifacts/androidmocks-emulator.png ]; then
    echo "Could not capture the Android emulator display." >&2
    exit 1
fi

python3 -c 'import os, struct; path="artifacts/androidmocks-emulator.png"; header=open(path,"rb").read(24); assert len(header)==24 and header[:8]==b"\x89PNG\r\n\x1a\n", "Invalid PNG screenshot"; width,height=struct.unpack(">II",header[16:24]); assert width>=320 and height>=480, f"Unexpected screenshot dimensions: {width}x{height}"; print(f"Captured emulator screenshot {width}x{height} ({os.path.getsize(path)} bytes)")'
validation_status=$?
if [ "$validation_status" -ne 0 ]; then
    exit "$validation_status"
fi
if [ "$test_status" -ne 0 ]; then
    exit "$test_status"
fi
