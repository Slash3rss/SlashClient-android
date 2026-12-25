#!/bin/bash
# Signs the APK of a release with the owner's key, on GitHub: tools/podpisz.sh <folder with the APK and output-metadata.json>
# KEY_BASE64 and KEY_PASSWORD come from the secrets of the environment "wydanie" (README.md).
set -e
OWNER=80a5da053b674fb43133fbe6ced1e15c1c2d769156348d2a26da39e456368382 # the certificate that phones already have the app with
[ "$KEY_BASE64" ] && [ "$KEY_PASSWORD" ] || { echo "::error::KEY_BASE64 or KEY_PASSWORD is missing in the environment \"wydanie\""; exit 1; }
SIGNER=${SIGNER:-$(ls -d "$ANDROID_HOME"/build-tools/*/apksigner | sort -V | tail -1)}
KEY=$(mktemp); trap 'rm -f "$KEY"' EXIT
tr -d '\r\n ' <<< "$KEY_BASE64" | base64 -d > "$KEY"
"$SIGNER" sign --ks "$KEY" --ks-key-alias upload --ks-pass env:KEY_PASSWORD --out "$1/app-release.apk" "$1/app-release-unsigned.apk"
"$SIGNER" verify --print-certs "$1/app-release.apk" | grep -q "SHA-256 digest: $OWNER" || { rm "$1/app-release.apk"; echo "::error::signed with another key: phones would refuse the update"; exit 1; }
rm -f "$1"/*-unsigned.apk "$1"/*.idsig; sed -i 's/app-release-unsigned.apk/app-release.apk/' "$1/output-metadata.json"
