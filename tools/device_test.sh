#!/usr/bin/env bash
# Installs the APKs on the running emulator, runs the on-device tests and collects the screenshots.
set -u
# Usage: device_test.sh <apks dir> <results dir> <core|all>
# Every push runs the core tests, to keep it quick. Starting the workflow by hand runs all of them.
apks=$1; out=$2; suite=$3; pkg=com.skygrade.app
mkdir -p "$out"
filter=()
if [ "$suite" = core ]; then
  filter=(-e class "$pkg.GradeEffectTest,$pkg.LutTest#importFromFiles_compareByFinger_andSwitchLooks,$pkg.LutTest#allThreeSizes_areExactOnScreen_andSavedForNextTime,$pkg.LutTest#lutStaysOn_whilePlaying_scrubbing_andInLandscape,$pkg.PlaybackTest#galleryImport_play_pause_scrub_replay_andOriginalUntouched")
fi
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
# Android's one-time "Viewing full screen" tip would cover the app.
adb shell settings put secure immersive_mode_confirmations confirmed
adb logcat -c
adb install -r "$apks/release/app-release.apk" || exit 1
adb install -r "$apks/androidTest/release/app-release-androidTest.apk" || exit 1
timeout 1200 adb shell am instrument -w "${filter[@]}" $pkg.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/tests.txt"
adb logcat -d > "$out/logcat.txt"
adb root >/dev/null; sleep 3; adb wait-for-device
adb pull /sdcard/Android/data/$pkg/files/shots "$out/shots"
grep -q '^OK (' "$out/tests.txt"
