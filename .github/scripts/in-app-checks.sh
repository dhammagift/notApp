#!/usr/bin/env bash
# app/src/androidTest on the running emulator. `am instrument` exits 0 even when a test fails, so its text decides.
set -u
mkdir -p out
adb install -r androidTest/debug/app-debug-androidTest.apk && adb install -r debug/app-debug.apk || exit 1
adb logcat -c
adb shell am instrument -w gift.dhamma.noapp.test/androidx.test.runner.AndroidJUnitRunner | tee out/results.txt
adb pull /sdcard/Android/data/gift.dhamma.noapp/files/shots out/ || true
adb logcat -d -v threadtime > out/logcat.txt
grep -qE '^OK \([1-9]' out/results.txt
