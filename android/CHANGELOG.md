# Changelog: akou for Android

Each release is tagged `android-vX.Y.Z`. The newest is first.

## 0.1.3

akou now runs on Android 8 and 9.

- Lower the minimum version from Android 10 (API 29) to Android 8.0 (API 26).
- On Android 8 and 9 a phone call pauses the recording and hanging up resumes it, as on newer versions. Those versions do not tell an app that its microphone is silenced, so akou reads the phone's call state from the audio mode. A call inside another app does not pause the recording there.

## 0.1.2

Broader Android device support.

- Lower the minimum version from Android 12 (API 31) to Android 10 (API 29).
- Add 32-bit ARM (`armeabi-v7a`) native binaries alongside `arm64-v8a` and `x86_64`, so devices running 32-bit Android can install the app.
- Guard Android 11+ foreground-service types, Android 12+ notification deferral, and Android 12+ expedited upload work so Android 10 and 11 run without crashes while Android 12+ behaviour stays unchanged.
- Show "uploading" while an upload is in flight, and note on Android 10 and 11 when Android may hold a pending upload while the phone sleeps.

## 0.1.1

The first Android build, for closed testing on Google Play and as an APK here.

- Record on the phone into an Ogg Opus file, with the screen off or the app in the background. The notification shows the time and has Pause, Resume and Stop.
- Live text from your akou server while you speak, and the recording uploads to it when you stop. A recording made offline, or cut off by the system, uploads once the network is back.
- A phone call pauses the recording; hanging up resumes it.
- One server, with its address, key and a Test button. The key stays on the phone.
- A demo that needs no server: it records with your microphone, shows a fixed script as live text, and plays your recording back. Nothing leaves the phone.

The APK is signed with the key whose certificate SHA-256 is `0C:D3:6F:19:AE:CE:5E:00:57:DB:2A:1D:9D:34:CD:A0:A4:6A:0B:CE:CC:34:70:F2:E5:AA:F9:EF:F2:01:A6:25`. The Google Play build is signed by Google, so an install from one source does not update from the other.

## 0.1.0

Tagged but never published: the release run stopped at its own signing check, which did not read the signer line that the current apksigner prints. 0.1.1 is the same app.
