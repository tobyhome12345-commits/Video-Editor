#!/usr/bin/env bash
# Fetches the gyro test clip: a real GoPro recording that GoPro publishes for this (MIT or Apache 2.0). Too big to keep in the repo.
set -euo pipefail
out="$(dirname "$0")/../app/src/androidTest/assets/gopro_hero6.mp4"
[ -s "$out" ] || curl -sSfL --retry 3 -o "$out" https://raw.githubusercontent.com/gopro/gpmf-parser/40a3826be167b7683a1500d68ef8faad560e7148/samples/hero6a.mp4
sha256sum -c <<< "cb7cdbe9be1122f6f9f25019377e1eacc0ef671d6836c13ab934c9b8f5c22cad  $out"
