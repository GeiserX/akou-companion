# Changelog: akou for Android

Each release is tagged `android-vX.Y.Z`. The newest is first.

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
