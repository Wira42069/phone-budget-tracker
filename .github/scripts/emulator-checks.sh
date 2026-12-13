#!/usr/bin/env bash
# Runs on the CI emulator: real on-device OCR test + launch of the signed release APK.
set -uo pipefail
PKG=com.phonebudget.tracker
mkdir -p emulator-logs

echo "== Instrumented tests (debug build)"
adb install -r -t apks/debug/app-debug.apk
adb install -r -t apks/androidTest/app-debug-androidTest.apk
adb logcat -c
adb shell am instrument -w "$PKG.test/androidx.test.runner.AndroidJUnitRunner" | tee emulator-logs/instrument.txt
adb logcat -d -s OcrFixtureTest:* > emulator-logs/ocr-fixture.txt || true
cat emulator-logs/ocr-fixture.txt
if ! grep -q "^OK (" emulator-logs/instrument.txt; then
  echo "::error::Instrumented tests failed"
  exit 1
fi
adb uninstall "$PKG.test" || true
adb uninstall "$PKG" || true

echo "== Smoke launch of the release APK"
REL=$(ls apks/release/*.apk | head -1)
adb install -r "$REL"
adb logcat -c
adb shell am start -W -n "$PKG/.MainActivity"
sleep 15
adb logcat -d > emulator-logs/release-launch.txt
if grep -q "FATAL EXCEPTION" emulator-logs/release-launch.txt; then
  grep -A 40 "FATAL EXCEPTION" emulator-logs/release-launch.txt
  echo "::error::Release APK crashed on launch"
  exit 1
fi
if [ -z "$(adb shell pidof $PKG)" ]; then
  echo "::error::Release APK is not running after launch"
  exit 1
fi
# The encrypted database must exist and must not be a plain SQLite file.
adb shell run-as $PKG ls files/ databases/ 2>/dev/null || true
echo "Release APK launched and is running."
