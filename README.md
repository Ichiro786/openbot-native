<div align="center">

<img src="docs/native-android/assets/duskbot-native-1.0.0-banner.jpg" alt="DuskBot Native 1.0.0 — Fully native. Built in Jetpack Compose and Kotlin. Beautifully smooth for Android." width="100%">

# DuskBot Native

**Your DuskBot workspace, in a native Android app.**

Kotlin · Jetpack Compose · Material 3 Expressive · Android 8.0+

[Published APKs](https://github.com/Ichiro786/duskbot-native/releases) · [What’s new](docs/native-android/CHANGELOG.md) · [Feature coverage](docs/native-android/PARITY.md)

<br>

<img src="docs/native-android/screenshots/01-home-amoled.png" width="200" alt="AMOLED Pixel home with pinned bots">
<img src="docs/native-android/screenshots/02-chat-amoled.png" width="200" alt="AMOLED Pixel conversation">
<img src="docs/native-android/screenshots/50-providers.png" width="200" alt="Provider settings on Android">

<sub>Actual app screens from the emulator, using a test workspace.</sub>

</div>

DuskBot Native is an **unofficial Android client** for [dusk bot](https://github.com/DuskBotAI/duskbot). Pair it with your existing workspace to chat with bots, manage rooms, and use their browser from your phone. The Android interface is built in Compose, not a React or Capacitor shell. You still need a compatible DuskBot workspace: this repo doesn’t include or host the server.

## Make it yours

Pick the home layout and conversation style separately. **AMOLED Pixel** is the default. **Tonal Expressive** uses a softer palette and a frosted chat header; **Quiet Ink** keeps the layout spare. New in 0.4.3: a darker, translucent Tonal search bar, frosted headers for Tonal and Ink, and less work while replies stream.

| AMOLED Pixel | Tonal Expressive | Quiet Ink |
| :--: | :--: | :--: |
| <img src="docs/native-android/screenshots/04-chat-sent-amoled.png" width="175" alt="AMOLED Pixel chat"> | <img src="docs/native-android/screenshots/motion-tonal-chat.png" width="175" alt="Tonal Expressive chat"> | <img src="docs/native-android/screenshots/motion-ink-chat.png" width="175" alt="Quiet Ink chat"> |

## What you can do

- **Chat and organize:** stream replies, attach files, react to messages, pin bots and rooms, and use room mentions.
- **Work from your phone:** control a paired workspace’s browser, choose a model and reasoning level from the composer, and check supported providers in Settings. Some sign-ins and API-key setup still need the computer.
- **Wake a linked InstaBox machine:** configure it under **Settings → Workspaces → InstaBox wake**. Wake was reported working on the author’s free-plan workspace; provider cooldowns can still apply. [Wake guide](docs/native-android/WAKE.md)

## Install and pair

1. Choose a signed APK from [Releases](https://github.com/Ichiro786/duskbot-native/releases) and verify its checksum. See the [1.0.0 release notes](docs/native-android/CHANGELOG.md).
2. Install it on Android 8.0 or later. For an upgrade, match the existing package and signing identity.
3. Open the app and scan your workspace’s pairing QR or enter its pairing code. See the [architecture notes](docs/native-android/ARCHITECTURE.md) for pairing and connection details.

> **1.0.0.** Install the signed release APK and check `SHA256SUMS`. Closed-app push is included as gated plumbing and needs the Firebase Android app registration described in the release notes; in-app notices work without it.

## Build locally

Use **JDK 17** and **Android SDK platform 36**.

```sh
./gradlew :app:assembleDebug :protocol:test :app:testDebugUnitTest :app:lintDebug
```

The APK goes to `app/build/outputs/apk/debug/app-debug.apk`. The [Android workflow](.github/workflows/android.yml) runs on pull requests and manual dispatch. It checks a Play bundle and runs offline emulator checks. The original fork hosts the server-backed integration fixture. See [release checks](docs/native-android/VERIFY.md).

## Credits and license

Imported from [Ichiro786/duskbot PR #1](https://github.com/Ichiro786/duskbot/pull/1), with app source at [71ac470](https://github.com/Ichiro786/duskbot/commit/71ac4703675efe6bedec20d87bf5f1f643675e24) and screenshots at [7ea3d7d](https://github.com/Ichiro786/duskbot/commit/7ea3d7dcbce7c487c3d37806ff6052e236314099). Original history stays in the fork. The import preserves dusk bot’s [PolyForm Noncommercial license and required notice](LICENSE) and the app’s [third-party notices](app/src/main/assets/licenses/third-party.txt).
