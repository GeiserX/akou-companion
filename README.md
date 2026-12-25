<p align="center">
  <img src="docs/images/banner.svg" alt="akou-companion: Record on your phone. Your server transcribes." width="100%">
</p>

<h1 align="center">akou-companion</h1>

<p align="center">
  <a href="https://github.com/GeiserX/akou-companion/actions/workflows/ci.yml"><img src="https://img.shields.io/github/actions/workflow/status/GeiserX/akou-companion/ci.yml?style=flat-square&label=CI" alt="CI"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/GeiserX/akou-companion?style=flat-square" alt="License"></a>
</p>

akou-companion is an iPhone app that records on the phone and shows a live transcript from your own [akou](https://github.com/GeiserX/akou) server. The recording stays on the phone as an Ogg Opus file; when you stop, the server runs its final transcription pass and keeps the audio.

It talks to any akou server you point it at, with a URL and an `ak_` key. Nothing goes through a third party.

Status: early. This repository holds AkouKit (the tested core) and the app's record screen; there is no iPhone build to install yet. The milestones are in [docs/DESIGN.md](docs/DESIGN.md):

- M0, the server's live route: done in akou
- M1, foreground recording with live text and upload: in progress
- M2, locked-screen recording, Action button, Live Activity, offline queue: in progress
- M3, the server as the library, a last-recording summary and a recent-recordings widget: in progress
- M4, QR pairing and the Apple Watch: planned ([docs/M4.md](docs/M4.md))
- M5, several servers and each one's history (calls, dictations, files) as far as its key allows: in progress

## Android testers wanted

**We need your help.** If you find akou for Android useful, please join the Google Play test. Google only lets us publish the app after 12 people have been in the test for 14 days in a row.

1. Join the [testers group](https://groups.google.com/g/geiserx-android-testers) with the Google account you use in the Play Store.
2. Open the [test page](https://play.google.com/apps/testing/io.github.geiserx.akou) with the same account and tap **Become a tester**.
3. Tap **download it on Google Play**, install the app, and keep it installed until the test ends.

More details and help: [issue #53](https://github.com/GeiserX/akou-companion/issues/53).

## Features

What is built today, in AkouKit:

- Opus encoding through libopus at 16 kHz mono, 24 kbit/s, 20 ms frames: about 11 MB per hour
- Ogg pages of 200 ms that are byte-identical to ffmpeg's muxer, checked against an ffmpeg-made file
- A live client for akou's `GET /v1/live`: one WebSocket, Ogg pages up, words down
- A live session on top of it that survives a slow or dropped server: a 5 s send queue, a fresh session with backoff when it falls behind or the network drops, and a marked gap for the audio it missed
- The live transcript: tokens joined into words, lines on sentence ends and pauses, gaps kept in place
- A server probe for the settings screen: is it akou, does the key work, can it show live text
- Playback of a recording's audio kept on the server, streamed with `Range` requests that carry the key in a header, never in a URL
- The `https`-or-private-address rule for where audio and the key may go

In the app: a record screen with a workspace per recording, the elapsed time and the live text, recording into `Application Support/Recordings/<id>.opus`, pausing for a call or Siri and resuming into the same file, and the Live Activity. A Recordings tab lists this app's recordings from the server, by workspace, with the final transcript (tap a word to play from there), playback, rename and delete. The app connects to several akou servers, each with its own key, and records to one of them; with a key that reads history, the Recordings tab shows that akou's calls, dictations and files like the desktop app.

What comes next, milestone by milestone: recording on a locked phone, one press from the Action button, and the Apple Watch.

## Quick start

AkouKit builds and tests on a Mac with Xcode 26 or later; the app needs [XcodeGen](https://github.com/yonaskolb/XcodeGen).

```bash
git clone https://github.com/GeiserX/akou-companion && cd akou-companion
swift test
xcodegen generate --spec App/project.yml && open App/AkouCompanion.xcodeproj
```

To run it on a phone, put your team id in `App/Config/Local.xcconfig` as `DEVELOPMENT_TEAM = <id>`.

The Android app is in `android/` and builds with JDK 17 and the Android SDK: `cd android && ./gradlew :core:test :app:assembleDebug`.

## Documentation

- [Design and milestones](docs/DESIGN.md)
- [M4 plan](docs/M4.md): QR pairing and the Apple Watch
- [TestFlight](docs/TESTFLIGHT.md): putting a build on your own iPhone
- [Android plan](docs/ANDROID.md): the Android app, its milestones and the decisions it needs
- [The live protocol](docs/PROTOCOL.md): akou's `GET /v1/live`, frames, messages, close codes
- [akou server guide](https://github.com/GeiserX/akou/blob/main/docs/server.md): running the server the app talks to

## Useful tools & discounts

If you run your own akou server, or want faster keyboard workflows around it, these pair well with it:

- **[Vast.ai](https://cloud.vast.ai/?ref_id=452772)** — rent a GPU by the hour to run transcription on your akou server.
- **[Raycast](https://raycast.com/?via=sergio-fernandez)** — a macOS launcher to drive your daily tools from the keyboard; **10% off** Raycast Pro.
- **[CashPilot](https://github.com/GeiserX/CashPilot)** — another project by the same author: a self-hosted dashboard that puts idle homelab hardware to work.
- More tools and discounts across GeiserX projects: **[geiserx.github.io/referrals](https://geiserx.github.io/referrals/)**.

<sub>Some links above may be affiliate links — if you use them, the author may earn a small commission at no extra cost to you, which helps keep this project maintained. Direct support: [GitHub Sponsors](https://github.com/sponsors/geiserx) · [Buy Me a Coffee](https://www.buymeacoffee.com/geiser).</sub>

## License

[GPL-3.0-or-later](LICENSE), with an additional permission under section 7 for distribution through Apple's App Store and TestFlight ([NOTICE](NOTICE)).
