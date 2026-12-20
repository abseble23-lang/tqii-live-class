#!/usr/bin/env bash
# Re-signs release APKs for signing-key rotation (APK Signature Scheme v3).
#   - v1/v2 signatures stay on the original key, so Android 6-8 phones keep updating.
#   - v3 carries a proof-of-rotation lineage (old key -> new key), so Android 9+
#     phones switch to the new key on their next update with no reinstall.
#   - The old key is not allowed to roll back: once a phone has the new-key build,
#     an APK signed only with the old (leaked) key is refused as an update.
# Needs KEYSTORE_FILE/KEYSTORE_PASSWORD (old key) and NEW_KEYSTORE_FILE/NEW_KEYSTORE_PASSWORD.
set -euo pipefail

if [ -z "${NEW_KEYSTORE_FILE:-}" ] || [ -z "${KEYSTORE_FILE:-}" ]; then
  echo "No new signing key: APKs keep their original signature only."
  exit 0
fi

# Check each keystore first so a bad secret is named clearly.
check_ks() { # file, password-env-name, secret names
  if keytool -list -keystore "$1" -storetype PKCS12 -storepass:env "$2" >/dev/null 2>&1; then
    echo "OK: $3 opens with $2 (sha256 $(sha256sum "$1" | cut -c1-16))"
  else
    echo "::error::$3 does not open with $2 (file sha256 $(sha256sum "$1" | cut -c1-16), $(stat -c %s "$1") bytes). Re-paste both secrets."
    return 1
  fi
}
ok=0
check_ks "$KEYSTORE_FILE" KEYSTORE_PASSWORD KEYSTORE_BASE64 || ok=1
check_ks "$NEW_KEYSTORE_FILE" NEW_KEYSTORE_PASSWORD NEW_KEYSTORE_BASE64 || ok=1
[ "$ok" = 0 ] || exit 1

BT=$(ls -d "$ANDROID_HOME"/build-tools/* | sort -V | tail -1)
APKSIGNER="$BT/apksigner"
echo "Using $APKSIGNER"

LINEAGE="$RUNNER_TEMP/signing-lineage"
"$APKSIGNER" rotate --out "$LINEAGE" \
  --old-signer --ks "$KEYSTORE_FILE" --ks-pass env:KEYSTORE_PASSWORD --ks-key-alias tqii \
  --new-signer --ks "$NEW_KEYSTORE_FILE" --ks-pass env:NEW_KEYSTORE_PASSWORD --ks-key-alias tqii

for apk in "$@"; do
  "$APKSIGNER" sign \
    --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
    --rotation-min-sdk-version 28 --lineage "$LINEAGE" \
    --ks "$KEYSTORE_FILE" --ks-pass env:KEYSTORE_PASSWORD --ks-key-alias tqii \
    --next-signer --ks "$NEW_KEYSTORE_FILE" --ks-pass env:NEW_KEYSTORE_PASSWORD --ks-key-alias tqii \
    "$apk"
  echo "== $apk"
  "$APKSIGNER" verify -v --print-certs "$apk"
done
