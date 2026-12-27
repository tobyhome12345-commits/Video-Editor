#!/usr/bin/env bash
# Installs the APKs on the running emulator, runs the on-device tests and collects the screenshots.
set -u
# Usage: device_test.sh <apks dir> <results dir> <colour|look|luts|film|ownluts|play|export|gyro|motion> <core|all>
# Every push runs the core app tests, to keep it quick. Starting the workflow by hand runs all of them.
apks=$1; out=$2; suite=$3; amount=$4; pkg=com.skygrade.app
mkdir -p "$out"
case "$suite-$amount" in
  colour-*) tests="$pkg.GradeEffectTest" ;;
  look-*) tests="$pkg.AdjustTest" ;;
  luts-core) tests="$pkg.LutTest#importFromFiles_compareByFinger_andSwitchLooks,$pkg.LutTest#previews_showEachLook_beforePickingIt" ;;
  luts-all) tests="$pkg.LutTest" ;;
  film-*) tests="$pkg.FilmTest#eachAnswer_getsItsOwnTools,$pkg.FilmTest#tiltShift_looksTheSameInTheSavedVideo" ;;
  ownluts-*) tests="$pkg.FilmTest#ownLuts_canStillBeAdded_forBothKinds,$pkg.FilmTest#samsungLogWithAnHdrLabel_isLeftAsItWasFilmed" ;;
  export-*) tests="$pkg.ExportTest" ;;
  # The other one only measures how fast an emulator plays, which says nothing about a phone.
  motion-core) tests="$pkg.MotionTest#halfwayFrames_andTapsStillWork,$pkg.MotionTest#export_endsWithATick,$pkg.MotionTest#removedAnimations_areReallyGone" ;;
  motion-all) tests="$pkg.MotionTest" ;;
  gyro-*) tests="$pkg.GyroTest" ;;
  play-core)
    tests="$pkg.LutTest#lutStaysOn_whilePlaying_scrubbing_andInLandscape"
    tests+=",$pkg.PlaybackTest#galleryImport_play_pause_scrub_replay_andOriginalUntouched,$pkg.PlaybackTest#leavingTheApp_pauses_andComesBack" ;;
  play-all) tests="$pkg.PlaybackTest" ;;
  *) echo "Unknown suite: $suite-$amount"; exit 2 ;;
esac
# The same size as the Galaxy S24 Ultra this app is made for: its 1440 x 3120 screen, at the scale it comes with.
adb shell wm density 600
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
# Android's one-time "Viewing full screen" tip would cover the app.
adb shell settings put secure immersive_mode_confirmations confirmed
# Google's own apps update themselves and look for things to do right after the first start. The app needs none of them,
# and they take the power the tests need.
for app in gms googlequicksearchbox tts as apps.safetyhub apps.messaging apps.wellbeing apps.photos apps.maps youtube \
    settings.intelligence projection.gearhead configupdater partnersetup marvin.talkback accessibility.switchaccess; do
  adb shell pm disable-user --user 0 com.google.android.$app >/dev/null 2>&1
done
adb shell pm disable-user --user 0 com.android.chrome >/dev/null 2>&1
adb shell pm disable-user --user 0 com.android.vending >/dev/null 2>&1
adb logcat -c
adb install -r "$apks/release/app-release.apk" || exit 1
adb install -r "$apks/androidTest/release/app-release-androidTest.apk" || exit 1
timeout 1200 adb shell am instrument -w -e class "$tests" $pkg.test/androidx.test.runner.AndroidJUnitRunner | tee "$out/tests.txt"
adb logcat -d > "$out/logcat.txt"
adb root >/dev/null; sleep 3; adb wait-for-device
adb pull /sdcard/Android/data/$pkg/files/shots "$out/shots"
grep -q '^OK (' "$out/tests.txt"
