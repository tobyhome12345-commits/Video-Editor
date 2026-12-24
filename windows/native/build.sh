#!/usr/bin/env bash
# Builds the stabiliser and fetches ANGLE, into build/natives. Works in Git Bash on Windows, which needs Rust.
# On Linux it only builds the stabiliser, for development.
set -euo pipefail
cd "$(dirname "$0")"
if [ "${OS:-}" = Windows_NT ]; then out=../build/natives/windows-x64 library=skygrade_desktop.dll; else out=../build/natives/linux-x64 library=libskygrade_desktop.so; fi
mkdir -p "$out"

# Gyroflow's build looks for its lens list inside its own source folder, and always takes the newest one.
cargo fetch --locked
source=$(cargo metadata --locked --format-version 1 | python3 -c 'import json,sys; print(next(p["manifest_path"] for p in json.load(sys.stdin)["packages"] if p["name"]=="gyroflow-core").replace("\\", "/"))' | tr -d '\r')
presets=$(dirname "$source")/../../resources/camera_presets
if [ ! -s "$presets/profiles.cbor.gz" ]; then
  mkdir -p "$presets"
  curl -sSfL --retry 3 -o "$presets/profiles.part" https://github.com/gyroflow/lens_profiles/releases/latest/download/profiles.cbor.gz
  gzip -t < "$presets/profiles.part"
  mv "$presets/profiles.part" "$presets/profiles.cbor.gz"
fi
cargo build --release --locked
cp "${CARGO_TARGET_DIR:-target}/release/$library" "$out/"

# ANGLE turns OpenGL ES, which the shaders are written in, into Direct3D 11. This is the build that the Avalonia project publishes.
if [ "${OS:-}" = Windows_NT ] && [ ! -s "$out/av_libglesv2.dll" ]; then
  version=2.1.27548.20260419
  part=$(mktemp -d)
  curl -sSfL --retry 3 -o "$part/angle.zip" "https://api.nuget.org/v3-flatcontainer/avalonia.angle.windows.natives/$version/avalonia.angle.windows.natives.$version.nupkg"
  sha256sum -c <<< "76d67901097e9173d155efc4c2b7d2c8e3122f2c2e0415028eb0c88478a386f9  $part/angle.zip"
  # GitHub's Windows PCs have no unzip.
  python3 -c 'import sys,zipfile; sys.stdout.buffer.write(zipfile.ZipFile(sys.stdin.buffer).read("runtimes/win-x64/native/av_libglesv2.dll"))' < "$part/angle.zip" > "$part/angle.dll"
  mv "$part/angle.dll" "$out/av_libglesv2.dll"
  rm -r "$part"
fi
ls -l "$out"
