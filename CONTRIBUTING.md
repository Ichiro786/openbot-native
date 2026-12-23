# Contributing to OpenBot Native

Thanks for helping. OpenBot Native is in beta, so the most valuable
contributions are bug reports with a screenshot or screen recording, and
small, verified fixes.

## Ground rules

- **Material 3 Expressive only.** New or redesigned screens use M3E tokens and
  components, grouped inset cards and horizontal rails with "View all" —
  never plain vertical dumps of white pills.
- **Preserve the feel.** The predictive-back shrink-into-row, sliding
  pinned-bots carousel, finger-tracked gestures, springs and haptics are
  features. Fix bugs inside the motion; do not replace it with something
  plainer. Honour reduced-motion settings.
- **Cached-first.** Screens render from cache instantly and reconnect in the
  background. No blocking "connecting" walls.
- **Secrets never enter chat.** Credential and vault cards are typed,
  trusted templates. Secrets go to the host vault or the Android Keystore —
  never into messages, logs or agent prompts.
- **Honest states.** If the host cannot do something, say so in the UI.
  Never show "connected" for an unverified connection.

## Verifying a change

CI green is necessary, not sufficient. Connector, card, auth and streaming
changes must be checked against a live OpenBot host on a real device:
connect, wait for status to settle, background and resume the app, and
confirm the in-chat card or flow completes. Include what you verified (and
what you could not) in the pull request description.

```sh
./gradlew :protocol:test :app:testReleaseUnitTest :app:lintRelease \
  -PopenbotNativeReleaseAbi=arm64-v8a
```

## Pull requests

- Keep diffs minimal and focused; one concern per PR.
- Update `docs/PARITY.md` when behaviour or parity status changes.
- Do not commit signing keys, tokens, pairing links or personal data.
