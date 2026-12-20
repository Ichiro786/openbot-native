# OpenBot Native

Android Wave 0/1 spike based on Dusknative 1.2.0. Kotlin, Compose and Material 3 Expressive. Android 8 or newer.

**Internal development only.** The visible app still uses Dusknative data, network services and account flows. Do not enter OpenBot credentials. The new OpenBot interfaces and in-memory fixture are isolated from the running app. No production pairing, live host connection or release channel is configured.

- The application ID is `bot.openbot.nativeapp` with separate `.debug` and `.benchmark` variants. The shell handles `openbot-native://` links through its inherited parser. Official callbacks and verified links remain pending.
- [Protocol contracts and fixture](protocol/src/main/kotlin/bot/openbot/nativeapp/protocol/openbot) model one server. [Fixture tests](protocol/src/test/kotlin/bot/openbot/nativeapp/protocol/openbot/FixtureTest.kt) demonstrate pairing, sending, replay, approvals and files.
- [Parity ledger](docs/PARITY.md) tracks every audited screen, integration and workspace field, including deferred customization. [Original audit](docs/OPENBOT_NATIVE_AUDIT.md) contains source references and acceptance gates. The older `docs/native-android` directory documents the Dusknative reference only. Its service, signing and publishing instructions do not apply here.

## Local checks

Use JDK 17 or 21, Android SDK 36 and the Gradle wrapper.

```sh
./gradlew :protocol:test :app:testDebugUnitTest
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :benchmark:assembleBenchmark
```

Keep the existing predictive-back shrink into the measured row, sliding pinned carousel, gestures, springs, haptics and reduced motion behavior. Compare on device before claiming visual parity. Build new screens with the existing Dusknative tokens and M3 Expressive components.

## Attribution

Required Notice: Copyright 2026 dusk bot. Commercial use requires a separate license: https://dusk.bot/license

See the [Dusknative license](LICENSE), [OpenBot license](app/src/main/assets/licenses/OpenBot-LICENSE) and [OpenBot notices](app/src/main/assets/licenses/OpenBot-NOTICE). Distribution and branding review remain open.
