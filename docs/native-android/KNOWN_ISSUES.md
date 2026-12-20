# Android 1.0.0 known issues

## Device checks still required

- Camera hardware, keyboard paste, accessibility and carousel frame pacing need the [pairing and Home checks](VERIFY.md#pair-it-using-a-test-workspace). A server may create a device before revealing a duplicate workspace. Cleanup after cancellation or declining replacement is best effort and needs connectivity and a new device ID. If the server creates a device but the join response is lost, the phone cannot remove it. Check the workspace device list and remove any unused entry.

- Predictive back and shared bounds need a real launcher and gesture check. A test can detect a lingering chat node while a stale graphics layer may only be visible in a screenshot.
- Test the upgrade from 0.4.3, TalkBack, contrast, 200% fonts, hardware keyboard focus, Gemini calls, Bluetooth and wired headset routing. Headsets connected during a call may require toggling Speaker. Older Android versions rely on system routing.
- Verify screen-off calls and notification actions on Android 14 and later. If notifications are disabled, return to the call screen to end capture. Leaving that screen ends the call.
- The benchmark generator requires a paired device. This candidate retains the hand-written baseline profile.

## External dependencies

- Direct email needs a released workspace with `sealedConnect: true`. Older servers still support request cards. Upgrade the web client and server together. The new endpoint rejects plaintext even on loopback.
- Native trusts the first verified signing identity used for a sealed submission. A compromised first connection can substitute that identity. If it changes, stop and confirm the change with the workspace owner on a separate channel before pairing again.
- Push needs a Firebase Android registration for `bot.dusk.nativeapp` in `dusk-bot-514309` and the four inputs in [VERIFY.md](VERIFY.md). Unconfigured builds retain event-stream notices. Registration and removal are best effort when a workspace is unreachable. Confirm removal on the server.
- The owner must deploy the updated [asset links](https://dusk.bot/.well-known/assetlinks.json). Add the Play signing fingerprint when issued. Debug builds use a different package and certificate.
- Slack returns need a setup started on the original workspace by an admin. Native provisioning and separate app-token sign-ins remain open. ChatGPT plan sign-in requires the host computer because the server denies remote browser PKCE. OAuth survives rotation, but process death requires restarting. No automatic localhost listener.
- Play publication still requires a developer account, upload signing, Play app signing and review of microphone service use. The Play build excludes the APK installer permission and updater entry point.
- First-run AI consent needs a product and legal decision. Desktop control lease renewal remains open.

See [Play and privacy drafts](PLAY.md), [VERIFY.md](VERIFY.md) for the release checks and [PARITY.md](PARITY.md) for feature coverage.
