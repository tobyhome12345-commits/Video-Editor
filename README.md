# SkyGrade

Colour grading for drone footage and phone videos, right on the phone and fully offline. Kotlin, Jetpack Compose and AndroidX Media3.

**[Download the latest APK](https://github.com/tobyhome12345-commits/Video-Editor/releases/latest/download/SkyGrade.apk)**

**Windows:** the same app for a PC is in [`windows/`](windows/README.md). [Download SkyGrade-Setup.exe](https://github.com/tobyhome12345-commits/Video-Editor/releases/download/windows-v1.0.8/SkyGrade-Setup.exe).

- [x] Step 1: import a video and play it
- [x] Step 2: LUT library and before/after preview
- [x] Step 3: LUT strength, exposure, contrast and saturation
- [x] Step 4: trim and export
- [x] Step 5: built-in stabilisation with Gyroflow
- [x] Animations
- [x] Sliders for single colours
- [x] Vignette
- [x] Glow, and exporting several clips in one go
- [x] Interface laid out for a Galaxy S24 Ultra (384 × 832 dp)
- [x] Tilt-shift, for videos that are finished already
- [x] Film bars, and cropping to a film's shape
- [x] Borders, some with words on them, and titles
- [x] D-Log drone footage, S24 Ultra Log or normal video, each with its own tools

## Starter LUT

`luts/SkyGrade-Starter.cube` turns D-Log into normal colour, for trying the app out. It comes with every release, and `tools/make_starter_lut.py` makes it.

## What kind of video is it?

The app asks this after you pick a clip (`grade/Film.kt`). The sliders work differently for each answer, and that's all in the shader in `grade/GradeEffect.kt`, where 0 is D-Log M. The Windows app uses the same shader and always leaves it at 0. It has its own `Adjustments.kt`, without warmth, highlights, shadows, the vignette and the glow.

- **D-Log drone footage** has everything: three LUTs made for the Avata 2 (`tools/make_vibrant_luts.py`), the sliders and stabilising.
- **S24 Ultra Log** comes with four LUTs, made by `tools/make_s24_luts.py` from the curve and colours in [Samsung's white paper](https://developer.samsung.com/mobile/samsung-log-video.html). No stabilising.
- **Normal video** only has the sliders (without LUT strength) and trim.

All three have sliders for seven single colours (`grade/ColourMix.kt`), which come after everything else and work in Oklab. They start gently, and are tuned to turn a faint sunset golden and for orange and teal.

All of them have a vignette. The first half of the slider darkens the corners, and the second half closes in to a round view. It fits what's between the film bars.

Glow is in `grade/Glow.kt`. The grade is drawn once more at half the size, but only its bright parts. That gets shrunk again and again and added back together, which makes a wide blur, and the grade then lays it over the picture as light. At 0 none of it runs.

## Exporting several clips

Tilt-shift is the fourth answer. It makes a finished video look like a tiny model, and has the sliders for normal video too. `grade/TiltShift.kt` does its work before all the rest, so the shared shader knows nothing about it: a round blur outside a band across the picture (worked out as light, at half the size), stronger colours for everything that has a colour of its own, and pictures that are held for a moment, like stop motion. It can also play faster: the preview uses the player's own speed, and an export leaves out the extra frames, so the video keeps its frame rate. The two lines on the picture in `MiniUi.kt` are the edges of the band.

The button next to Export takes the open clip and any others you add, and gives them all the same LUT, sliders, film bars, border and title (`BatchUi.kt`, and `startBatch` in `PlayerViewModel.kt`). They go one after the other through the same `ClipExporter` as a single export. With stabilising on, each clip uses its own gyro data. A clip that can't be done is skipped, and the app says why.

All of them have film bars (`grade/FilmBars.kt`), which the same shader draws on top. The Crop style really makes the saved video wider, in whole blocks of 8 pixels, and the preview shows it with black bars. Clips that are taller than wide get bars as if they were 16:9.

Borders (`grade/Border.kt`) and titles (`grade/Title.kt`) go around and on whatever the film bars leave, so the three always fit together. `grade/Lettering.kt` draws them as see-through pictures, once and not for every frame, and the same shader lays them over the video. A border that covers the edges makes the picture shrink a little to fit inside. The fonts are Jost, Cinzel, Bebas Neue and Caveat, cut down to Latin letters. Anything else, like emoji, comes from the phone's own fonts.

You can add your own LUTs next to the built-in ones. The two kinds of log each keep their own.

## How it's built

Every push runs `.github/workflows/android.yml`: build and unit tests, then on-device tests in an emulator, then the tested APK is signed and published as a release. The signing key lives only in the `SIGNING_KEY` GitHub secret (see `tools/sign.sh`).

`tools/make_test_clips.py` recreates the test clips.

`native/` is the stabiliser: a small Rust library on top of [Gyroflow](https://github.com/gyroflow/gyroflow)'s `gyroflow-core` and [telemetry-parser](https://github.com/AdrianEddy/telemetry-parser). `tools/build_native.sh arm64-v8a x86_64` builds it, and has to run before Gradle. It needs Rust and the Android NDK. `tools/get_gyro_clip.sh` fetches the GoPro clip that the gyro test uses.

Steadying happens in the same shader as the grading (`grade/StabShader.kt` and `grade/GradeEffect.kt`), before it, with Gyroflow's own lens code from `native/src/lens/`. To compare the shader with Gyroflow's own calculation, run `cargo run --release --example shader_data -- clip.mp4 out` in `native/` and then `node tools/check_shader.mjs native/out`. To check that real footage gets steadier, run the `steady_data` example and then `tools/check_steady.py`, or give that script a clip from before and after. Cameras that don't line up their gyro's clock with the video (Gyroflow knows which) need the timing set under Advanced, as there's no automatic syncing yet. The styles (`gyro/StabStyle.kt`) are sets of Gyroflow's own settings, tuned with the `styles` example, which flies a made-up drone through them and prints how much shake, lean and zoom is left. Not included yet: the extra per-frame lens correction that some Sony cameras store.

All animations take their timing from `Motion.kt` and follow Android's "Remove animations" setting. Those on the video itself (a LUT fading in, the first before/after sweep) are part of the preview's `GradeSettings`. Exports get settings of their own, so animations can't end up in a saved video.

Each LUT shows what it does to three example log photos before you pick it. They sit side by side in `res/drawable-nodpi/lut_scenes.webp`, at 360×270 each. `lut_scenes_s24.webp` has the same three as Samsung Log.

The D-Log sliders are made for D-Log M from a DJI Avata 2. DJI doesn't publish that curve, so `tools/fit_dlog_m.py` measures it from DJI's own LUT.

The release build leaves out unused library code (R8, and link-time optimisation for the stabiliser), and the published APK only has the phone's version of the stabiliser. `native/examples/frames.rs` checks that two builds of the stabiliser give exactly the same results.

`tools/make_licences.py` refreshes the licences on the credits screen. Run it after changing `native/Cargo.toml`.

## Licence

SkyGrade is free software under the GNU General Public License, version 3 or later. See [LICENSE](LICENSE). It contains `gyroflow-core`, copyright Adrian Eddy and the Gyroflow contributors, under GPLv3 or later with an app store exception, unchanged from commit [0534e6aa](https://github.com/gyroflow/gyroflow/tree/0534e6aa909246e1d36069886085db9811af0dc9). The shader and the files in `native/src/lens/` come from Gyroflow too, with small changes noted in them.
