# dusk native for Android: architecture

The native client lives in `apps/android-native`. It is a separate Gradle build with its own application id
(`bot.dusk.nativeapp`, debug `bot.dusk.nativeapp.debug`), so it installs next to the Capacitor app
(`apps/mobile`) and changes nothing in the desktop, the backend or the Capacitor app.

## Modules

| Module | What it holds | Depends on |
|---|---|---|
| `protocol` | Plain Kotlin/JVM: the pairing link format, typed-code lookup, route racing, the relay channel (X25519 + AES-GCM frames), HTTP transports, SSE parsing, and `WorkspaceClient` for every workspace route the app calls | OkHttp, kotlinx.serialization, coroutines, Bouncy Castle (X25519) |
| `app` | Android: Compose UI, `AppModel` (the one ViewModel), the Keystore vault, DataStore settings, `Workspace` (live state of one paired place) | `protocol`, AndroidX, Material 3, Haze, CameraX, ML Kit |

`protocol` has no Android dependency, so its tests run on any JVM and its interop test runs against a real harness,
link service and companion started by `tools/phone-fixture.ts`.

## Wire compatibility

Everything the app sends or reads follows the TypeScript sources it was ported from:

- **Pairing payload v2** (`shared/pairing-link.ts`): `Links.parseMobileLink`, `Links.readScanned`, the universal
  `https://dusk.bot/...` form and `duskbot://pair`. Companion endpoints follow `qrEndpoints`: kinds
  hosted/tailnet/lan/bonjour, sorted by priority, at most eight.
- **Typed codes**: the HKDF lookup id and the sealed lookup record match `src/mobile` byte for byte;
  `tools/vectors.ts` generates `protocol/src/test/resources/vectors.json` from the TypeScript implementation and
  `VectorsTest` checks the Kotlin port against it.
- **Redeem**: `Pairing.redeem` races routes the way `route-order.ts` does. Companions start first when a relay exists,
  then https, then the relay, and the last route that worked goes first. Head starts are 300 ms, 1 s and 3 s.
- **Relay**: the device key pair is X25519. The channel key is HKDF over the shared secret (`Codec.deviceChannelKey`).
  Frames are AES-GCM with `channel|direction` as AAD, carry a timestamp checked against a five-minute skew, and are
  refused when replayed (`FrameGuard`).
- **Events**: `GET /api/events` as SSE, resumed by cursor. The frames are `Frame.parse` in `Wire.kt`.

## Secrets

- Session tokens and relay private keys live only in `Vault`: one file in `noBackupFilesDir`, encrypted with an
  AES-256-GCM key held in the Android Keystore (`dusk.vault.v1`). Backup and device transfer exclude everything
  (`data_extraction_rules.xml`).
- No secret is logged. Nothing in the app calls `Log` with a token, a key or a pairing payload.
- Certificate validation is the platform's. Cleartext is allowed only because companions serve plain http on the
  local network by design (`network_security_config.xml`). Https routes and the relay are TLS as usual.

## State and data flow

```
MainActivity ──> AppRoot(model) ──> NavHost (screens)
                      │
                  AppModel (ViewModel)
                  ├── Vault (places + tokens, Keystore)
                  ├── Settings (DataStore: appearance, drafts)
                  └── Workspace (active place)
                        ├── Connector.connect(): race routes, snapshot
                        ├── events(): SSE ─> apply(frame) ─> StateFlow<WorkspaceState>
                        └── actions: send, answer, edit, tasks, uploads … via WorkspaceClient
```

- `Workspace.run` connects, re-learns routes (`GET /api/mobile/routes`), listens, and backs off 1 s, 5 s, 15 s, 60 s,
  3 min, 10 min and 30 min while offline. **Try now** skips the wait. A 401 means the phone was removed: the place shows
  as removed instead of retrying.
- `AppModel` listens for the default network and for the app coming to the foreground. Either one skips the backoff
  wait at once. A switch to a different network (Wi-Fi to mobile data, say) also drops the live event stream and
  reconnects, so routes are raced again on the new network instead of waiting for the old socket to time out. The
  banner only appears after 2.5 s without a connection, so a quick reconnect never flashes it.
- Sends are optimistic: the message shows at once as `local-<sendId>` and is replaced when the workspace echoes the
  same `sendId`. A failed send stays with **Retry** and **Discard**. A retry reuses the `sendId`, so the workspace never
  stores it twice.
- Streaming text arrives as `runtime` `content.delta` frames and renders in a live bubble until the turn's message
  lands.

## UI

- **Theme**: `DuskTheme` picks the colour scheme in this order: a chosen skin, then Material You (API 31+), then the
  preset's fallback scheme. Black mode, and AMOLED Pixel in any dark mode, paint pure `#000` grounds.
  `LocalDusk` carries the preset's bubble colours and glass tints. The text size scales `LocalDensity.fontScale`.
- **Presets**: AMOLED Pixel (the fresh-install default: "Your bots" with a pinned-bot carousel, then every chat and
  room by recency on a flat list, tonal bubbles under a glass chat bar), Tonal Expressive (a Chats list of segmented
  rows, cookie-shaped pinned bots, folders, unbubbled replies under a flat app bar) and Quiet Ink (bare pixel sprites
  on paper, the same flat list, grey bot bubbles and black user bubbles). A preset is layout and style only: the colour mode (System, Light, Dark
  or Black) is a separate setting, so every preset works in every mode. The screens are shared
  and read `LocalDusk.current.preset` only where the layout differs.
- **Glass**: `Modifier.glass` blurs whatever the screen's `hazeSource` draws behind it, using Haze 1.6 and RenderEffect
  on API 31+. Older phones get the tint alone.
- **Composer**: `ComposerBar` is a pure composable. The **+** button and the picker options set
  `focusProperties { canFocus = false }`, so opening the picker never moves focus off the field. The keyboard
  stays up, and the picker opens inside the window above the field rather than as a dialog or sheet. The bar sits at
  the bottom of an `imePadding` box over a reversed list, so nothing jumps. `ComposerKeyboardTest` checks this on an
  emulator.

## Build and CI

`.github/workflows/android-native.yml` runs on pushes to `feat/duskbot-native-android` and on pull requests that touch
`apps/android-native/**`:

1. **build, lint, unit tests**: assembles the debug APK and the test APK, runs the `protocol` and `app` unit tests and
   Android lint, and uploads `duskbot-native-debug-apk`.
2. **protocol against an isolated workspace**: starts a throwaway harness, link service and companion
   (`tools/phone-fixture.ts`, data in a temp dir) and runs `InteropTest`. The test pairs over the companion,
   redeems over the relay, and reads events.
3. **emulator tests and screenshots**: runs an API 35 Pixel 7 emulator with the fixture reachable at `10.0.2.2`,
   installs both APKs, runs every instrumented test (`tools/ci-emulator.sh`) and uploads the screenshots. When the commit
   message contains `[shots]`, it also commits them to `docs/native-android/screenshots`.

Errors become one annotation per kind (`tools/ci-annotate.py`), so a failure can be read from the check run without
log access.

Toolchain: AGP 8.13, Kotlin 2.2.21, Gradle 8.14.3, compileSdk 36, minSdk 26, Compose 1.9, Material 3 1.4. The newer
Compose and Material lines need compileSdk 37 and AGP 9.1, so they wait for that toolchain.
