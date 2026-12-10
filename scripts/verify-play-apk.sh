#!/bin/sh
# Accept only the universal APK downloaded from Play's App Bundle Explorer.
set -eu
cd "$(dirname "$0")/.."
apk="${1:?Pass the Play-signed universal APK path}"
cert="${PLAY_SIGNING_SHA256:?Use the app signing certificate SHA-256 from Play Console}"
expected=$(printf '%s' "$cert" | tr -d ':' | tr 'A-F' 'a-f')
actual=$(apksigner verify --print-certs "$apk")
fingerprint=$(printf '%s\n' "$actual" | sed -n 's/.*certificate SHA-256 digest: //p' | sort -u)
test "${#expected}" -eq 64 && test "$expected" = "$fingerprint" || { echo "Wrong Play signing certificate" >&2; exit 1; }
test "$fingerprint" != cd993b25c8733a383fb2938026cf19f2fcd4e6e3eca6e26fe75eb1cccf25f2a3
version=$(sed -n 's/^versionName=//p' version.properties)
code=$(sed -n 's/^versionCode=//p' version.properties)
package=$(aapt2 dump badging "$apk" | head -n 1)
case "$package" in
  "package: name='com.nearo.connect' versionCode='$code' versionName='$version' "*) ;;
  *) echo "Wrong package or version" >&2; exit 1 ;;
esac
mkdir -p release
cp "$apk" "release/Nearo-v$version.apk"
shasum -a 256 "release/Nearo-v$version.apk"
