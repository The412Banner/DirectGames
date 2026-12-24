#!/bin/sh
# apk.sh APP_ONLY.apk BASE_FOLDER OUT.apk [PARTS_FOLDER] - puts the packed parts into the app and signs it.
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
cp "$1" "$t/a.apk"
mkdir -p "$t/assets/base" && cp "$2"/* "$t/assets/base/"
if [ -n "$4" ]; then mkdir -p "$t/assets/parts" && cp "$4"/* "$t/assets/parts/"; fi
# Stored, not squeezed again: the parts are packed already.
(cd "$t" && zip -q -0 -r a.apk assets)
zipalign -f -p 4 "$t/a.apk" "$t/b.apk"
apksigner sign --ks "$here/keystore/testkey.p12" --ks-type PKCS12 --ks-pass pass:android --key-pass pass:android --ks-key-alias testkey --min-sdk-version 30 --out "$3" "$t/b.apk"
apksigner verify --min-sdk-version 30 "$3"
ls -l "$3"; sha256sum "$3"
