#!/usr/bin/env bash
# Installs the APKs on the running emulator, runs the on-device tests and collects the screenshots.
set -u
# Usage: device_test.sh <apks dir> <results dir> <shard> <number of shards>
apks=$1; out=$2; shard=$3; shards=$4; pkg=com.skygrade.app
mkdir -p "$out"
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
# Android's one-time "Viewing full screen" tip would cover the app.
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
adb install -r "$apks/release/app-release.apk" || exit 1
adb install -r "$apks/androidTest/release/app-release-androidTest.apk" || exit 1
timeout 1200 adb shell am instrument -w -e class "$pkg.ProbeTest,$pkg.GradeEffectTest,$pkg.LutTest#importFromFiles_compareByFinger_andSwitchLooks" $pkg.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/tests.txt"
adb logcat -d > "$out/logcat.txt"
adb root >/dev/null; sleep 3; adb wait-for-device
adb pull /sdcard/Android/data/$pkg/files/shots "$out/shots"
grep -q '^OK (' "$out/tests.txt"
