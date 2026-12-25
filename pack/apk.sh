#!/bin/sh
# apk.sh APP_ONLY.apk BASE_FOLDER OUT.apk [PARTS_FOLDER] - puts the packed parts into the app and signs it.
set -e
here=$(cd "$(dirname "$0")/.." && pwd)
t=$(mktemp -d); trap 'rm -rf "$t"' EXIT
cp "$1" "$t/a.apk"
mkdir -p "$t/assets/base" && cp "$2"/* "$t/assets/base/"
if [ -n "$4" ]; then mkdir -p "$t/assets/parts" && cp "$4"/* "$t/assets/parts/"; fi
# Stored, not squeezed again: the parts are packed already.
# Always in the same order and with the same time, so that the same parts give the same file.
(cd "$t" && find assets -type f -exec touch -d 2026-01-01T00:00:00Z {} + && find assets -type f | LC_ALL=C sort | TZ=UTC zip -q -0 -X -D a.apk -@)
zipalign -f -p 4 "$t/a.apk" "$t/b.apk"
# With the app's own key, handed on by Android's test key (keystore/directgames.lineage), which the first
# versions were signed with; without it (DG_KEYSTORE, DG_KEYSTORE_PASSWORD) with the test key alone.
set -- "$1" "$2" "$3" "$t/b.apk"
if [ -n "$DG_KEYSTORE" ]; then
  apksigner sign --ks "$here/keystore/testkey.p12" --ks-type PKCS12 --ks-pass pass:android --ks-key-alias testkey \
    --next-signer --ks "$DG_KEYSTORE" --ks-type PKCS12 --ks-pass env:DG_KEYSTORE_PASSWORD --ks-key-alias directgames \
    --lineage "$here/keystore/directgames.lineage" --rotation-min-sdk-version 28 --min-sdk-version 30 --out "$3" "$4"
  apksigner verify --min-sdk-version 30 --print-certs "$3" | grep -q 462c0acb697ab6370b8ca65dbe585766fefdd75cf43bbab966a9bb5cdcbc7349
else
  echo "signed with the test key only" >&2
  apksigner sign --ks "$here/keystore/testkey.p12" --ks-type PKCS12 --ks-pass pass:android --key-pass pass:android --ks-key-alias testkey --min-sdk-version 30 --out "$3" "$4"
fi
apksigner verify --min-sdk-version 30 "$3"
ls -l "$3"; sha256sum "$3"
