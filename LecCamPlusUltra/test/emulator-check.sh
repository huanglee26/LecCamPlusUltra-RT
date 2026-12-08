#!/bin/bash
# The emulator check (run by .github/workflows/check-android-emulator.yml, inside LecCamPlusUltra/):
# installs the test build, starts the app's self-test, gives it the sample video, and waits for its result.
set -u
PKG=com.leccamplusultra.app.lite
APK=app/build/outputs/apk/standard/debug/app-standard-debug.apk
adb wait-for-device
adb install -r -g "$APK" || { echo "The app couldn't be installed"; exit 1; }
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb logcat -c
adb shell am start -n $PKG/com.lecturerecorder.app.MainActivity --ez selftest true
for i in $(seq 1 30); do   # the app makes its own folder; then the sample goes in
  sleep 2
  adb shell ls /sdcard/Android/data/$PKG/files >/dev/null 2>&1 && break
done
adb push test/sample.mp4 /sdcard/Android/data/$PKG/files/sample.mp4.part && adb shell mv /sdcard/Android/data/$PKG/files/sample.mp4.part /sdcard/Android/data/$PKG/files/sample.mp4
result=""
for i in $(seq 1 220); do   # up to 11 minutes
  sleep 3
  result=$(adb logcat -d -s SELFTEST:I | grep "RESULT" | tail -1)
  [ -n "$result" ] && break
  adb logcat -d | grep -q "FATAL EXCEPTION" && { echo "The app crashed"; break; }
done
adb logcat -d > emulator-log.txt
echo "---- self-test ----"
grep "SELFTEST" emulator-log.txt | sed 's/^.*SELFTEST *: *//'
crash=$(grep -A30 "FATAL EXCEPTION" emulator-log.txt | head -60)
if [ -n "$crash" ]; then echo "---- crash ----"; echo "$crash"; exit 1; fi
[ -z "$result" ] && { echo "The self-test didn't finish in time"; exit 1; }
echo "$result" | grep -q "fail=0" || { echo "Some jobs failed (see above)"; exit 1; }
echo "All good"
