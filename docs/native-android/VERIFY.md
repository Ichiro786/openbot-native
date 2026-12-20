# Android 1.0.0 release checks

Use JDK 17 and Android SDK 36 from the standalone repository root.

```sh
./gradlew :protocol:test :app:testDebugUnitTest :app:lintDebug
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest :benchmark:compileBenchmarkKotlin :benchmark:compileProfileKotlin
./gradlew :app:assembleRelease :app:bundlePlay
```

## Install and upgrade

1. Start with a paired 0.4.3 installation. Record the package, build number, active workspace and a draft.
2. Install the same build type signed by the same key with a higher version code. The public 0.4.3 prerelease uses the debug package. Run `adb install -r app/build/outputs/apk/debug/app-debug.apk` for that package.
3. Verify pairing, draft, preferences and workspace connection. Run `UpgradeTest` with instrumentation argument `upgradedFrom=0.4.3` on the paired Rivet fixture. Use a separate clean emulator for the offline checks.

## Back and accessibility gates

On a clean API 35 emulator with animations enabled, CI runs the following commands.

```sh
adb shell settings put secure show_ime_with_hard_keyboard 1
./gradlew :app:connectedDebugAndroidTest -PtestMotion -Pandroid.testInstrumentationRunnerArguments.offlineFixture=true -Pandroid.testInstrumentationRunnerArguments.class=bot.dusk.nativeapp.ChatBackTest,bot.dusk.nativeapp.ComposerKeyboardTest,bot.dusk.nativeapp.AccessibilityTest,bot.dusk.nativeapp.CallServiceTest,bot.dusk.nativeapp.AttachmentUiTest,bot.dusk.nativeapp.ChatPartsUiTest,bot.dusk.nativeapp.GenUiUiTest
```

The back test dispatches predictive progress, cancel and commit through the activity. It checks the foreground destination, chat semantics and Back after a notification-style link. Compare before, cancelled and returned screenshots in the emulator results when the runner provides additional test output. On a gesture-navigation phone, also inspect the pixels.

- Open both a pinned tile and a row. Cancel a slow edge swipe, then commit. Repeat immediately during opening and with rapid back taps. Confirm one return, the approved shrink and no translucent chat over Your bots.
- Interrupt the gesture or settle by leaving the app. Reopen via Recents and launcher. Check cancellation keeps chat, a committed pop keeps Home, and the next open and close work. Repeat after a cold notification link and with Restore last chat.
- Open `duskbot://bot/a%2Fb` and scan `duskbot://signin?c=%zz`. Both must leave the app usable.
- Test TalkBack, keyboard navigation and 200% fonts. Check dialog actions, menu and sheet dismissal, Find below the status and chat bars, and call controls. Check connection and call announcements. Measure contrast in light and dark themes.
- Rotate or change font size during a call. Verify the mic stays active, headset and speaker selection work and audio continues with the screen off. Check one notification after recreation. Mute and unmute, end from the notification, then verify capture and the notification stop. Repeat with microphone permission denied and with notifications disabled.
- On disposable test data, simulate vault failure. Retry and Cancel must preserve the file. Confirm reset separately. Test offline edits, rejected approvals, Retry and Discard after restart.

## Phase 3 integration

- Use isolated test accounts and mock mail. Keep passwords, tokens, return URLs, clipboard data, QR codes and message contents out of screenshots and logs.
- During browser and device sign-in, switch networks, wait for reconnection and finish without restarting. Switch workspace and confirm a single cancellation. Set the phone clock ahead and verify the workspace decides expiry. Check Composio waiting → Refresh → enabled and a declined flow.
- Check email setup is hidden without the capability. Test discovery over 45 seconds, a wrong app password, manual IMAP and SMTP, and a mailbox that can only read. Restart the server with its identity intact and confirm one reseal. A replay must fail. On a disposable pairing, change identity and confirm the phone refuses to submit.
- Pair two workspaces on a push-enabled phone. Rotate the token, check both registrations and verify a preview and a generic fallback. Deliver an old read after a newer message. Forget the inactive workspace and check removal. Inspect presence while viewing a thread, after 25 seconds and after backgrounding.
- On Android 14 or later, hang up immediately, start twice and redial quickly. Check that the latest call retains its notification and that ending it releases the microphone.
- After site deployment, install the signed release and run `adb shell pm verify-app-links --re-verify bot.dusk.nativeapp`. Wait for verification and run `adb shell pm get-app-links bot.dusk.nativeapp`. Expect dusk.bot verified. Repeat with a Play-signed installation once its certificate is listed.

## Sign-in and navigation

- On a disposable workspace, test Vercel, a custom MCP server and reconnect from detail and the MCP list. Copy the complete return address directly into the masked dialog. Confirm a mismatched port, path or state fails locally. Check retry, cancel, expiry, rotation and success. Never capture authorization screens, clipboard contents or response bodies in logs or reports.
- Start Composio with a signed-out bridge. Complete the first sign-in, continue to the app and verify status only after returning. Try a browser provider, Antigravity, Claude and a device-code provider. Follow an MCP card to settings.
- Tap a push for the inactive workspace, then a cold thread-only link. Test missing workspaces and a stale cache. Confirm a cancelled pairing link changes nothing. Check Slack on the initiating workspace and verify registration status in Advanced.
- Use TalkBack to set hue, saturation and brightness. Inspect the bottom edge of the shrinking chat during a slow gesture. Run the [paired scroll benchmark](PERF.md) separately.

## Release artifacts

CI checks the unsigned Play archive, profile and absence of installer permission. A manual run with signing credentials rebuilds and verifies the AAB with `jarsigner` and uploads `duskbot-native-play-signed` containing the bundle and matching `mapping.txt`. Confirm the signing certificate is the intended upload certificate. Inspect About for absence of APK updates. The standalone release APK retains updates.

For release and Play on manual runs, set all four repository variables or secrets `DUSK_FCM_APP_ID`, `DUSK_FCM_API_KEY`, `DUSK_FCM_PROJECT_ID` and `DUSK_FCM_SENDER_ID`. Secrets take precedence. Use the native registration in project `dusk-bot-514309`. A partial set fails and an empty set disables push. The debug package needs separate Firebase registration.

The manual **Android build** workflow packages a debug update, signed `arm64-v8a` and `armeabi-v7a` release APKs and `SHA256SUMS`. Release signing requires the four `DUSK_ANDROID_KEYSTORE_BASE64`, `DUSK_ANDROID_KEYSTORE_PASSWORD`, `DUSK_ANDROID_KEY_ALIAS` and `DUSK_ANDROID_KEY_PASSWORD` secrets. Without them the artifact explicitly marks the release APK unsigned.

Run `sha256sum -c SHA256SUMS` in the extracted directory. Verify the release certificate with `apksigner verify --print-certs`. The updater matches `duskbot-native-1.0.0-debug.apk`, `duskbot-native-1.0.0-release-arm64-v8a.apk` or `duskbot-native-1.0.0-release-armeabi-v7a.apk` for the device ABI and requires the checksum file alongside the matching APK. Never publish an unsigned build. Artifact creation does not publish a GitHub release.

## Pair it, using a test workspace

Use a throwaway workspace, not your everyday one. `pnpm demo` starts a separate copy with test bots
(harness 8899, UI 5299, data in `~/.duskbot-demo`). Then, from that workspace's phone pairing screen:

- Tap **Scan QR code**. Check the torch, deny permission and return from **Open settings**. Test a device without a rear camera. Cancel a scan with the QR still in view and retry explicitly. A server QR needs review. Account QRs should offer Account without signing in.
- Tap **Enter code**. Type across both group boundaries, move the cursor, delete forward and backward and replace a selection. Try Gboard and Samsung keyboard paste. Check the optional server address with a long tunnel hostname, a trailing slash, a pairing path, invalid ports and HTTP. Connect must stay above the keyboard at 360 × 640 dp.
- Tap **Paste pairing link**. Check the system clipboard notice appears only after tapping with a text clip. Verify the name source, all routes, local HTTP warning and replacement action. Send a different link while reviewing and check the original remains. Do not capture credentials in screenshots or logs.
- From a connected workspace, cancel a pending join, dismiss an error, rotate and switch system theme. Check the original workspace and manual input survive. Decline a duplicate connection and check the test server for device cleanup. Try a removed place and a failed vault write. Only a successful save should open Home.
- At 320 dp and 200% text, check all actions and the full address are reachable. With TalkBack, check headings, one editable code node, count, value and live errors. Verify Light, Dark, Black, AMOLED, skins and RTL. Capture only an empty landing screen and check the hero is visible.
- With enough pinned bots and rooms to overflow, drag slowly and fling in both directions on all Home presets at 120 Hz. Run `ChatOpenBenchmark.scrollHomeAndChat` and inspect frame overruns. Verify tap and predictive return to the correct card after scrolling, hold menus, badges, saved order and reduced motion.

Check, in order:

1. **Home** opens on true black with the pinned bots in a carousel (AMOLED Pixel is the default).
2. **Chat**: open a bot, send a message, and watch it stream. Long-press a message for copy, reply, edit and share.
3. **Keyboard and +**: tap the message field so the keyboard opens, then tap **+**. The keyboard stays open, the
   field keeps its cursor and does not move, and Photos, Camera and Files appear above the field. Tap **+** again to
   close them, and the keyboard is still there.
4. **Attachments**: send a photo, a camera shot and a file, then open the photo full screen and save the file back.
5. **Conversations**: use the switcher in the chat header to start, rename and delete a conversation.
6. **Appearance**: switch between the three styles, and try each in System, Light, Dark and Black, then choose a skin.
   Force-stop the app and reopen it: every choice is still there.
7. **Offline**: stop the workspace. A banner counts down to the next try and **Retry** tries at once. Start the
   workspace again and the app reconnects by itself.
8. **Removed**: remove the phone from the workspace's paired phones. The app says it was removed.
9. **Second place**: pair another workspace from settings, switch between the two from the home header, and forget
   one.

## Paired integration tests

The TypeScript fixture imports the full upstream workspace, companion and link service. Use its monorepo checkout for `apps/android-native/tools/phone-fixture.ts`. Pass the resulting JSON to `./gradlew :protocol:test -Ddusk.fixture=/tmp/fixture.json` here. The offline emulator job needs no server.

## Check the size

`./gradlew :app:assembleRelease :app:bundlePlay`, then `unzip -l app/build/outputs/apk/release/*.apk | sort -n -r | head`. Before the
size pass the release APK was 27,022,656 bytes (four ABIs of ML Kit's `libbarhopper_v3.so`, ~1.3 MB of Bouncy Castle
tables); after it, 13.2 MB; with arm64-v8a only, 9,889,883 bytes. The disk cache stays under 64 MB (`CacheTrim`, run at each start, unit-tested in
`CacheTrimTest`) and decoded images under 24 MB of memory.

## Measure opening a chat

[PERF.md](PERF.md) has the root-cause report for the stutter when a chat is opened right after launch, the JVM cost
measurements, and how to run the `:benchmark` Macrobenchmark on a paired phone (`./gradlew :app:installBenchmark`, pair
it once, then `./gradlew :benchmark:connectedBenchmarkAndroidTest`).

## Capture a baseline profile

Install and pair the unminified profile variant (`:app:assembleProfile`, same .benchmark package as the timing build) on an arm64 device with a visible bot. Run the generator separately from timing measurements.

```sh
./gradlew :benchmark:connectedProfileAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=bot.dusk.nativeapp.benchmark.ChatBaselineProfile
```

Collect the generated baseline profile from the managed test output, review it against `app/src/main/baseline-prof.txt`, and rebuild to verify `assets/dexopt/baseline.prof`. The hand-written profile remains in place until capture and validation.

See [known issues](KNOWN_ISSUES.md) for remaining release dependencies.
