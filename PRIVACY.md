# Privacy policy: akou companion for iPhone and Android

Last updated: 12 December 2026

akou companion (the app, called akou on the home screen) is a client for an akou server that you run yourself. It records on your phone and sends the recording to that server for transcription. The developer runs no server for the app, receives none of your data and cannot see it.

## What the app sends, and where

- **To the akou servers you add in Settings, and nowhere else.** You set the address of each server, which usually sits on your own network or your own tailnet.
  - On iPhone, the app sends the audio you record, the title, workspace and language you choose for it, and your server key. It reads back your recordings, their transcripts and their audio.
  - On Android, the app sends the audio you record, an id for the recording, and your server key. While you record it streams the audio to the server for live text and reads the words back. It reads the server's name, version and features, and the state of each upload until the server confirms it kept the recording.
- **Nothing to the developer or to anyone else.** The app has no analytics, no advertising, no tracking, no crash reporting service and no account.
- **Nothing at all in the demo.** The demo runs entirely inside the app and opens no network connection.

## What stays on your phone

- Recordings wait on the phone until your server confirms that it kept them. Then they are deleted, unless you turn on "Keep a copy on this phone".
- Each server key is kept on this device only. On iPhone it is in the iOS Keychain; on Android it is encrypted with a key in the Android Keystore. It is never synced, backed up or moved to another device.
- The server list, your workspaces and your settings are kept in the app's own storage. On iPhone, the recent-recordings widget reads a short list of your latest recordings from storage that only the app and its widget share.
- On iPhone, the "last recording" summary is made on the phone by Apple's on-device model where your iPhone has one. Otherwise it uses the transcript's opening sentences.
- The demo's live text is a fixed script; it never listens to what you say. On iPhone, its sample recordings ship with the app, and anything you record in the demo stays on the phone until you leave the demo or the app starts again. On Android, the last recording you make in the demo stays on the phone so you can play it back, until you leave the demo or add a server.

## Permissions

- **Microphone:** to record. Only while you are recording.
- **Local network (iPhone):** to reach a server on your own network.
- **Notifications (Android):** to show the ongoing recording, with its time and its Pause and Stop buttons.
- **Foreground service for the microphone (Android):** so a recording goes on while the screen is off or another app is open. It runs only while you record, and stops when the recording stops.
- **Internet (Android):** to reach your server.

## Your akou server

What happens to a recording after it reaches your server is decided by your server, which you control. See the akou project: https://github.com/GeiserX/akou

## Contact

Questions about this policy: https://github.com/GeiserX/akou-companion/issues
