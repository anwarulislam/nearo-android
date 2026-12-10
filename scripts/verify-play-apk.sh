#!/bin/sh
# Accept only the universal APK downloaded from Play's App Bundle Explorer.
set -eu
cd "$(dirname "$0")/.."
apk="${1:?Pass the Play-signed universal APK path}"
# Play uses the original key through API 36 and a hybrid pair from API 37.
# Pin the public certificate set, excluding Google's independent source stamp.
expected='0888572adfb456e915d49bb1c51ee905eaf4df0831d6e10f710dd26a8b388bbf
58e97ec0e128fbe9b7bf3b83f6ef9636579f1e7ca82ce04d37242e21c04ef6b5
a703e10b92cffcc8e8a2370a5b6c3d3cd35913bc73f367624a390bba0be0f5ec'
actual=$(apksigner verify --verbose --print-certs "$apk")
fingerprints=$(printf '%s\n' "$actual" | sed -n '/^Source Stamp Signer:/d; s/.*certificate SHA-256 digest: //p' | LC_ALL=C sort -u)
test "$expected" = "$fingerprints" || { echo "Wrong Play signing certificates" >&2; exit 1; }
printf '%s\n' "$actual" | grep -q '^Verified for SourceStamp: true$' || { echo "Missing verified source stamp" >&2; exit 1; }
zipalign -c -P 16 4 "$apk"
version=$(sed -n 's/^versionName=//p' version.properties)
code=$(sed -n 's/^versionCode=//p' version.properties)
package=$(aapt2 dump badging "$apk" | head -n 1)
case "$package" in
  "package: name='com.nearo.connect' versionCode='$code' versionName='$version' "*) ;;
  *) echo "Wrong package or version" >&2; exit 1 ;;
esac
# Multiple closed builds can share a marketing version. Keep their files separate.
mkdir -p "release/$code"
dest="release/$code/Nearo-v$version.apk"
if ! cmp -s "$apk" "$dest"; then cp "$apk" "$dest"; fi
(cd "release/$code" && shasum -a 256 "Nearo-v$version.apk" > "Nearo-v$version.apk.sha256")
cat "$dest.sha256"
