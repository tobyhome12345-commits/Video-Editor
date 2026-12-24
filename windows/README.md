# SkyGrade for Windows

The same app as on Android, for Windows 10 and 11 (64-bit): the same screens, colours, animations and features, plus a mouse and a keyboard. It's fully offline, and original videos are only ever read.

`FEATURES.md` lists every feature, and how it was tested.

## How it's built

Kotlin with Compose Multiplatform. It's a build of its own that uses the wrapper in the main folder:

```
bash native/build.sh                         # the stabiliser (needs Rust) and ANGLE. In Git Bash.
../gradlew -p . run                          # start it
../gradlew -p . test                         # check the engine
../gradlew -p . tour -Ptour=src/test/tour.txt   # use the real app with a robot, and take pictures
../gradlew -p . createDistributable          # the finished app, for installer/setup.iss
```

`.github/workflows/windows.yml` does all of this on Windows after every change in here, then installs, uses and uninstalls the result, and publishes `SkyGrade-Setup.exe`. Those releases are never marked "latest", because that link belongs to the Android app.

**Shared with Android.** The colours (`GradeEffect.kt`, `Adjustments.kt`, `CubeLut.kt`), the steadying (`StabShader.kt`, `Stabiliser.kt`, `native/`) and the licences are read from the Android app's own files while building, so they can't drift apart. The screens began as copies of the Android ones.

**The engine** is in `engine/`:

- `ClipReader` decodes with FFmpeg, on the graphics card (D3D11VA) if it can.
- `GpuContext` starts OpenGL ES through ANGLE, on Direct3D 11. Without a usable graphics card, Windows' own software version (WARP) takes over.
- `Painter` runs the Android shaders. The preview and the export both use it, so they match.
- `ClipPlayer` and `Sound` play, and `ClipExporter` saves. Encoders are tried in this order: NVIDIA, Intel, any other card through Media Foundation, and then x264 or x265 on the processor.

`-Dskygrade.software=true` pretends that there's no graphics card. LUTs, settings and a log are in `%LOCALAPPDATA%\SkyGrade\Data`.

## Licence

GPL 3.0 or later, like the Android app. FFmpeg comes from the Bytedeco project in its GPL version, with x264 and x265. The credits screen has everything that's inside, with licences (`src/main/resources/licences`).
