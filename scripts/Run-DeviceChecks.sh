#!/usr/bin/env bash
set -euo pipefail

# Keep device evidence even when instrumentation fails, before the action stops the emulator.
mkdir -p app/build/reports/device
collect_device_logs() {
  adb logcat -d > app/build/reports/device/logcat.txt 2>&1 || true
  adb shell getprop > app/build/reports/device/properties.txt 2>&1 || true
  adb shell df -h /data > app/build/reports/device/storage.txt 2>&1 || true
}
trap collect_device_logs EXIT

adb shell settings put system font_scale 2.0
adb shell settings put global animator_duration_scale 0
./gradlew connectedDebugAndroidTest --console=plain --no-daemon
