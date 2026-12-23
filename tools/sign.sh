#!/usr/bin/env bash
# Usage: SIGNING_KEY=... sign.sh in.apk out.apk
# SIGNING_KEY is "password:base64 of a PKCS12 keystore". It lives only in GitHub Secrets.
set -euo pipefail
# Public fingerprint of the one true certificate. A different key would break updates, so refuse it.
EXPECTED=ff962fdf143b242064c350573bcf5d8fc8be6a0581e50b362e2c9df4acb1d7ee

if [ -z "${SIGNING_KEY:-}" ]; then
  echo "::error::The SIGNING_KEY secret is missing. Add it under Settings > Secrets and variables > Actions, then re-run this job."
  exit 1
fi
tools="$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)"
dir=$(mktemp -d); trap 'rm -rf "$dir"' EXIT; umask 077
key=$(tr -d '[:space:]' <<< "$SIGNING_KEY")
export KEY_PASS="${key%%:*}"
echo "::add-mask::$KEY_PASS"
if ! base64 -d <<< "${key#*:}" > "$dir/k.p12" 2>/dev/null; then
  echo "::error::SIGNING_KEY looks incomplete. Copy the whole file again and update the secret."; exit 1
fi
"$tools/apksigner" sign --ks "$dir/k.p12" --ks-type PKCS12 --ks-pass env:KEY_PASS --out "$2" "$1"
actual=$("$tools/apksigner" verify --print-certs "$2" | grep -m1 -oE 'SHA-256 digest: [0-9a-f]+' | grep -oE '[0-9a-f]{64}')
[ "$actual" = "$EXPECTED" ] || { rm -f "$2"; echo "::error::SIGNING_KEY is a different key from the one this app uses."; exit 1; }
echo "Signed with $actual"
