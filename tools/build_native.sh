#!/usr/bin/env bash
# Builds the stabiliser (native/, on top of Gyroflow's Rust code) for the given kinds of phone chip.
# Usage: build_native.sh arm64-v8a x86_64   (arm64-v8a is for phones, x86_64 for the test emulator)
set -euo pipefail
cd "$(dirname "$0")/../native"
sdk=${ANDROID_HOME:?Set ANDROID_HOME}
ndk=$sdk/ndk/28.2.13676358
bin=$ndk/toolchains/llvm/prebuilt/linux-x86_64/bin
if [ ! -d "$ndk" ]; then
  # "yes" always ends with a broken pipe, so check for the NDK itself instead.
  (yes 2>/dev/null || true) | "$sdk/cmdline-tools/latest/bin/sdkmanager" "ndk;28.2.13676358" >/dev/null
  [ -d "$bin" ] || { echo "The NDK didn't install"; exit 1; }
fi
# Gyroflow's build looks for its lens list inside its own source folder, and always takes the newest one.
cargo fetch --locked
source=$(cargo metadata --locked --format-version 1 | python3 -c 'import json,sys; print(next(p["manifest_path"] for p in json.load(sys.stdin)["packages"] if p["name"]=="gyroflow-core"))')
presets=$(dirname "$source")/../../resources/camera_presets
if [ ! -s "$presets/profiles.cbor.gz" ]; then
  mkdir -p "$presets"
  curl -sSfL --retry 3 -o "$presets/profiles.cbor.gz.part" https://github.com/gyroflow/lens_profiles/releases/latest/download/profiles.cbor.gz
  gzip -t "$presets/profiles.cbor.gz.part"
  mv "$presets/profiles.cbor.gz.part" "$presets/profiles.cbor.gz"
fi
for abi in "$@"; do
  case $abi in
    arm64-v8a) triple=aarch64-linux-android ;;
    x86_64) triple=x86_64-linux-android ;;
    *) echo "Unknown chip: $abi"; exit 2 ;;
  esac
  name=${triple//-/_}
  export "CARGO_TARGET_$(tr a-z A-Z <<< "$name")_LINKER=$bin/${triple}31-clang" \
    "CC_$name=$bin/${triple}31-clang" "CXX_$name=$bin/${triple}31-clang++" "AR_$name=$bin/llvm-ar"
  cargo build --release --locked --lib --target "$triple"
  out=../app/src/main/jniLibs/$abi
  mkdir -p "$out"
  cp "${CARGO_TARGET_DIR:-target}/$triple/release/libskygrade_stab.so" "$out/"
done
