#!/bin/sh
# Sign the Gradle release output with the upload key. Play holds the distribution key.
set -eu
cd "$(dirname "$0")/.."
version=$(sed -n 's/^versionName=//p' version.properties)
code=$(sed -n 's/^versionCode=//p' version.properties)
keydir="${NEARO_KEY_DIR:-$HOME/.android/keystores/nearo}"
bundletool="${BUNDLETOOL_JAR:?Set BUNDLETOOL_JAR to the official bundletool-all jar}"
test -s "$keydir/upload.p12"
test -s "$keydir/upload.password"
test -s "$bundletool"
test -s "fastlane/metadata/android/en-US/changelogs/$code.txt"
./gradlew testDebugUnitTest lintRelease bundleRelease
mkdir -p "release/$code"
bundle="release/$code/Nearo-$version.aab"
jarsigner -keystore "$keydir/upload.p12" -storepass:file "$keydir/upload.password" \
  -signedjar "$bundle" build/outputs/bundle/release/nearo-android-release.aab nearo-upload
jarsigner -verify -keystore "$keydir/upload.p12" -storepass:file "$keydir/upload.password" \
  -strict "$bundle" nearo-upload
java -jar "$bundletool" validate --bundle="$bundle"
manifest_value() {
  java -jar "$bundletool" dump manifest --bundle="$bundle" --xpath="$1"
}
test "$(manifest_value /manifest/@package)" = com.nearo.connect
test "$(manifest_value /manifest/@android:versionCode)" = "$code"
test "$(manifest_value /manifest/@android:versionName)" = "$version"
shasum -a 256 "$bundle"
