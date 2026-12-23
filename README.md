# OpenBot Native

A native Android client for [OpenBot](https://openbot.run), built with Kotlin,
Jetpack Compose and Material 3 Expressive.

> **Beta.** OpenBot Native is under active development and currently ships as
> release candidates (`1.3.0-rc20`). It works against a live OpenBot host, but
> it is not yet a stable release: expect rough edges, changing behaviour
> between builds, and features that still need on-device verification. Do not
> rely on it as your only client yet.

## What it does

OpenBot Native connects to your OpenBot host and gives you a fast, native
mobile experience for your agents:

- **Chat** — smooth streaming replies, swipe-to-reply, long-press reactions
  with a full emoji picker, threads, search, attachments, tasks and pins.
- **Bots** — fluffy OpenBot avatars with deep customisation (shape, eyes,
  colour, tonal palettes), bot profiles, instructions, memory, skills,
  permissions and routines.
- **Marketplace** — skills, apps, connectors, bot profiles and templates in
  horizontal rails with search and filters.
- **Artifacts** — files, images and documents your agents create, in one shelf.
- **Providers & models** — host-driven provider sign-in (including multiple
  Codex, Claude and Antigravity accounts), favourite models, a reasoning
  slider and a fast-mode toggle, right inside the composer.
- **Connectors & apps** — in-app sign-in flows for MCP servers and messaging
  connectors (Google, GitHub, Linear, Slack, Discord, Telegram, WhatsApp and
  more), with honest connection status.
- **Cards & approvals** — typed approval, question, credential and vault cards
  rendered natively in chat; secrets go to the host vault, never into chat.
- **Browser handoff** — when an agent asks you to take control, a native
  browser view with a centre-bottom **Hand back** button.
- **Voice** — live call support with your own Gemini API key, plus read-aloud.
- **Feel** — finger-tracked gestures, predictive-back shrink-into-row,
  sliding pinned-bots carousel, cached-first screens with background
  reconnect, and full Material 3 Expressive design throughout.

## Requirements

- Android 8.0 (API 26) or newer; current builds target arm64-v8a.
- A running OpenBot host (developed and tested against OpenBot v0.95).
- An OpenBot account, or a pairing link/QR from your host.

## Getting started

1. Install a signed release-candidate APK (builds are produced by the
   [Android workflow](.github/workflows/android.yml); there is no Play Store
   listing yet).
2. Sign in with your OpenBot account and pick your server from the list, or
   pair with a QR code / pairing link from your host.
3. Your bots, chats and settings sync from the host. Providers and connectors
   are signed in from inside the app.

## Building from source

Use JDK 17 or 21 and the Android SDK (platform 36). The Gradle wrapper is
included.

```sh
./gradlew :protocol:test :app:testReleaseUnitTest
./gradlew :app:assembleRelease -PopenbotNativeReleaseAbi=arm64-v8a
```

Release builds are signed with the project's release key in CI; local release
builds without that key are unsigned.

## Project layout

| Path | What it is |
|---|---|
| `app/` | The Android app (Compose UI, data layer, platform integrations). |
| `protocol/` | OpenBot Team/Signal protocol codecs and their tests. |
| `benchmark/` | Macrobenchmark module. |
| `docs/PARITY.md` | Feature-parity ledger against the OpenBot host, including known gaps and blockers. |
| `docs/OPENBOT_NATIVE_AUDIT.md` | Original source audit and acceptance gates. |

Application ID: `io.github.ichiro786.openbotnative`
(Kotlin namespace `bot.openbot.nativeapp`).

## Beta status and known gaps

Honest list, tracked in detail in [docs/PARITY.md](docs/PARITY.md):

- Push notifications need Firebase registration for this app ID; until then,
  background wake-ups are limited.
- Some host features have no client route yet (for example vault-receipt
  redemption and silent background reactions); the app says so instead of
  pretending.
- Connector sign-in is verified in source and tests; every provider still
  needs a live on-device pass against a real host.
- No stable release channel, Play Store listing or auto-update yet.

## Contributing

Issues and pull requests are welcome. Please read
[CONTRIBUTING.md](CONTRIBUTING.md) first — in particular, new screens must be
Material 3 Expressive, existing gestures/animations must be preserved, and
connector or card changes need a live-host check, not just green CI.

## Avatar credits

The native Canvas renderer uses [Bloub](https://github.com/meowsora/bloub) shapes, expressions and character references by Jérémy Perret and MeowSora under the [MIT license](app/src/main/assets/licenses/Bloub-MIT). The procedural strands are inspired by the Bloub plush playground. The upstream repository contains WebP plush artwork and does not include the WebGL fur demo.

## License

PolyForm Noncommercial License 1.0.0 — see [LICENSE](LICENSE).
Required Notice: Copyright 2026 dusk bot. Commercial use requires a separate
license: https://dusk.bot/license

OpenBot itself is a separate project; its license and notices ship in
`app/src/main/assets/licenses/`. OpenBot Native is an independent client and
is not affiliated with or endorsed by OpenBot.
