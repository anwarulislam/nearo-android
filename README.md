# Nearo for Android

Nearo is a port of KDE Connect for Android with additional features, including a Material You interface and Mac Spaces controls. It connects your Android phone, tablet or TV to Nearo on macOS and to devices running KDE Connect.

KDE Connect provides the underlying pairing and encrypted communication, file and clipboard sharing, notification replies, media controls, and remote input.

## Installation

Nearo 1.0.0 is in closed testing. [Join the test](https://play.google.com/apps/testing/com.nearo.connect) with an invited account and install Nearo from Google Play on Android 7.0 or newer. The APK distributed through GitHub will use the same Play signature. Older preview downloads use a debug key.

Open Nearo on Android and Nearo or KDE Connect on the other device. Select the other device under **Devices** and accept the pairing request after comparing codes.

## Android TV

Use the same Nearo release on your phone and TV. On the TV, open Nearo from Apps, select a device on the same local network with the directional pad, and choose **Request pairing**. Compare the code on both devices before accepting. Ethernet works without Wi-Fi hardware. If discovery is restricted to trusted Wi-Fi networks, an Ethernet connection without a recognized network name will stay blocked.

Pairing does not require Accessibility. For optional remote input, review the disclosure on the TV before enabling Nearo in Android Accessibility settings. Only pair devices you trust.

## Connect to a Mac

[Pair your phone with Nearo on macOS](https://anwar.bd/nearo/connect-android-to-mac/). Once connected, [send a file from Android to your Mac](https://anwar.bd/nearo/transfer-files-mac-android-wifi/#android-to-mac) or [receive a file from your Mac](https://anwar.bd/nearo/transfer-files-mac-android-wifi/#mac-to-android).

## Development

Build a debug APK with JDK 21 and the Android SDK installed.

```sh
./gradlew assembleDebug
```

## Android releases

The first release series is **1.0.0**. Each Play upload has its own build code. Signed files and checksums are stored under `release/<code>/`. Set the name and increasing build code in [version.properties](version.properties) for both channels. Add the corresponding Play notes under `fastlane/metadata/android/en-US/changelogs/<code>.txt`. CI verifies the project and keeps an unsigned bundle for inspection. It does not publish on every push.

1. Set `BUNDLETOOL_JAR` to the official [bundletool](https://github.com/google/bundletool/releases) JAR and run `scripts/sign-play-bundle.sh`. Keep the private upload key and password outside the repository. The script reads `upload.p12` and `upload.password` from `~/.android/keystores/nearo/` or `NEARO_KEY_DIR`.
2. Upload the signed bundle to Google Play, keep the installer check off for external distribution and promote the same tested bundle to production. Archive the exact source commit and R8 mapping for the version.
3. Download the signed universal APK from Play Console. Use JDK 25 or newer for ML-DSA verification and Android SDK Build Tools 37.0.0 on PATH. The script pins the public Play signing certificates for both Android 17+ and older devices. If Play rotates a key, verify the new fingerprint in Play Console before updating these pins. Run `scripts/verify-play-apk.sh /absolute/path/to/universal.apk`. Publish the verified APK and corresponding source from the same commit in the GitHub release tagged `v<version>` after Play approval.

Older GitHub preview APKs used a public debug certificate. Save any needed files, uninstall the preview, install the new signed release and pair again. No debug signing key should be used for distribution.

[Android privacy policy](https://anwar.bd/nearo/android-privacy/) · [Support](mailto:hi@anwar.bd)

Report Nearo issues and submit changes in this repository. [Issues](https://github.com/anwarulislam/nearo-android/issues) · [Pull requests](https://github.com/anwarulislam/nearo-android/pulls)

## Credits

**Anwarul Islam** is the main contributor to Nearo. [GitHub profile](https://github.com/anwarulislam)

The original KDE Connect developers and their roles are listed under **Settings → About Nearo → KDE Connect development**. The KDE localization teams provided the upstream translations. [KDE Connect for Android](https://invent.kde.org/network/kdeconnect-android/)

## License

See [COPYING](COPYING) and the [license texts](LICENSES/) for the terms that apply to this project.
