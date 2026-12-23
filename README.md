# SkyGrade

Colour grading for D-Log drone footage, right on the phone and fully offline. Kotlin, Jetpack Compose and AndroidX Media3.

**[Download the latest APK](https://github.com/tobyhome12345-commits/Video-Editor/releases/latest/download/SkyGrade.apk)**

- [x] Step 1: import a video and play it
- [x] Step 2: LUT library and before/after preview
- [ ] Step 3: LUT strength, exposure, contrast and saturation
- [ ] Step 4: trim and export

## Starter LUT

`luts/SkyGrade-Starter.cube` turns D-Log into normal colour, for trying the app out. It comes with every release, and `tools/make_starter_lut.py` makes it.

## How it's built

Every push runs `.github/workflows/android.yml`: build and unit tests, then on-device tests in an emulator, then the tested APK is signed and published as a release. The signing key lives only in the `SIGNING_KEY` GitHub secret (see `tools/sign.sh`).

`tools/make_test_clips.py` recreates the test clips.
