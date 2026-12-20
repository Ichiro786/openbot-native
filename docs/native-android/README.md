# dusk bot native Android companion: phase 1

Read-only analysis and visual concepts for a Kotlin and Jetpack Compose companion. No production code exists yet;
implementation waits for design approval.

## Reference

| | |
|---|---|
| Fork | `Ichiro786/duskbot`, `main` at `4070f7aaa9749a9ee8aafe12abec7d765c16145e` (release 0.2.43) |
| Upstream | `DuskBotAI/duskbot` `main` at the same commit: the fork has no commits of its own ahead of upstream today |
| Licence | PolyForm Noncommercial 1.0.0 with a Required Notice (`LICENSE`). A native client is a new work under that licence: noncommercial use only, and it must carry the notice. Commercial distribution (including a paid Play listing) needs a separate licence from dusk bot. |
| Rules read | `AGENTS.md`, `CLAUDE.md`, `docs/verification/README.md` (isolated fixture via `scripts/control-dusk.ts launch`, never the live app), `docs/mobile-readiness.md`, `docs/phone-web-app.md` |

## What the existing phone app is

`src/mobile/` (React) runs inside a Capacitor shell (`apps/mobile/`, applicationId `bot.dusk.mobile`). It runs the
**desktop's own store and reducer** over the workspace's REST API and its `/api/events` stream. That is the biggest
parity cost: the native app must reimplement, in Kotlin, the client half of `shared/wire.ts` (1,050 lines) and the parts
of `src/state/` the phone uses: snapshot reads, the event stream, optimistic sends, the outbox and read state.

Native Android code that already exists in the Capacitor shell and can be ported directly:
`SseStreamPlugin`, `SpeechRecognizerPlugin`, `DeviceVoicePlugin` (TTS), `DuskMessagingService` and
`NotificationChannels` (FCM), `PushSetupPlugin`, `HapticsPlugin`, `InsetsPlugin`, `ShortcutsPlugin`.

## Wire contracts to keep

All from `shared/mobile-link.ts` unless noted. None of them change.

| Contract | Detail |
|---|---|
| Pairing grant | Desktop: `POST /api/mobile/pairing` makes a grant shown three ways: QR of `https://dusk.bot/...` universal link, `duskbot://pair?m=` deep link, typed 12-symbol code `XXXX-XXXX-XXXX`. Grant TTL 10 min, timed on the phone's own clock from first read (`grantLapsed`). |
| Typed code | `HKDF-SHA256(code, salt "omb-mobile-v1", info "lookup", 16)` hex as lookup id, `info "seal", 32` as AES-256-GCM key. `GET {relay}/v1/lookups/{id}` → `{sealed}`, opened with AAD = lookup id. Default relay `https://link.dusk.bot`. |
| Other accepted inputs | `host CODE` typed pairs, a server's own `https://host/pair#code=...` QR, dusk cloud sign-in links, 8-letter account codes, the store QR (answered with guidance). `parseTypedPairing`, `readScanned` in `src/mobile/connection/pair.ts`. |
| Redeem | `POST /api/mobile/redeem` `{secret, attemptId, device{name, platform, app, install}, relay?{pub, verifier}}` → `{token: dusk_sess_…, device, workspace, scopes, relay?}`. `attemptId` is stable per attempt so a lost answer can be fetched again. `install` id replaces an earlier pairing of this install. |
| Routes | `https` (optional SPKI pin for self-made certificates), `relay` (channel, token, key), `companion` (Mac sidecar, plain http on LAN or tailnet, port 8810, no Origin header). Order and racing: `route-order.ts`. `GET /api/mobile/routes` re-learns them; `POST /api/mobile/relay` opens a late relay channel. |
| Relay | `POST {base}/v1/channels/{ch}/to-vps` `{frames, epoch, seq}`, `GET .../to-app?wait=25&stream=1` NDJSON, `DELETE` to forget. Frames AES-256-GCM, AAD `{channel}|to-vps` / `|to-app`, timestamped and replay-checked. Device channel key: X25519 ECDH + HKDF exactly as `electron/vps-link-protocol.mjs` `sealKeyOf`. "No such channel" means removed, not offline. |
| Direct path | WebRTC data channel `dusk-link` to the link agent, offer/answer as a sealed control op over the relay, same sealed records (`direct-records.ts`). Optional: the relay alone works. |
| Session | Bearer `dusk_sess_…` on every route. A refused request or event stream → check the session once → "This phone was unlinked" and back to pairing. |
| Content | `GET /api/bots` snapshot, then `/api/events` SSE from its cursor; a stream that cannot resume asks for a fresh snapshot. Sends carry an idempotent `sendId`. Read state lives on the workspace. |
| Push | `POST /api/mobile/push` registration with FCM token; the workspace decides when to push from presence beats (`docs/phone-push.md`). |
| Capabilities | `MobileCapabilities`: chat, uploads, computerView, computerControl, routines, settingsWrite, notifications, openOnDesktop. Taken from the server, never guessed. |

Native mapping: OkHttp (SSE via a streaming response, as `SseStreamPlugin` already does; per-route
`CertificatePinner`/custom trust for SPKI pins; cleartext allowed only for private and `ts.net` addresses through a
network security config), `javax.crypto` AES-GCM and HKDF on HMAC-SHA256, X25519 through `KeyAgreement("XDH")` on API
33+ with Tink as the fallback below it, Keystore-wrapped storage for the session token and relay private key,
CameraX + ML Kit (bundled model) for QR, WebRTC only in a later milestone.

## Feature inventory and parity matrix

Status for every row is **not started**; verification is **none yet**. "Backend" names what the desktop must already
provide; "change needed" marks the rows that may need the desktop or account service to change.

| # | Existing feature | Source | Native approach | Backend |
|---|---|---|---|---|
| 1 | Pair by QR (universal link, deep link, server `/pair#code`) | `onboarding/Scanner.tsx`, `connection/pair.ts` | CameraX + ML Kit, same parser ported | `/api/mobile/redeem` |
| 2 | Pair by typed code or link | `onboarding/code-field.ts`, `pair.ts` | Compose field, HKDF lookup | relay lookups |
| 3 | Pair errors: expired, used, unknown, mismatch, refused, limited, unreachable, relay-unavailable, invalid, store-qr, sign-in | `PairError`, `en.json mobile.pair.*` | One error model, same strings | none |
| 4 | App links `https://dusk.bot/...` and `duskbot://` (pair, open chat, notification target) | `mobile-link.ts` `parseMobileOpenLink` | Intent filters; `assetlinks.json` must list the new signing key | **change needed** if the package or key differs |
| 5 | Several places (computers, VPS, dusk clouds), switch, rename, remove | `connection/places.ts`, `connections.ts`, SettingsSheet | Room table of places, Keystore secrets per place | `/api/mobile/devices` |
| 6 | Route racing, re-learning routes, relay, companion, direct | `route-order.ts`, `learn-routes.ts`, `transport/*` | `RouteManager` per place; WebRTC later | as listed above |
| 7 | Unreachable, refused, removed ("unlinked"), deleted cloud, asleep cloud ("wakes when you type") | `connection/Unreachable.tsx`, `ConnectionProblem.tsx`, `lib/cloud-power.ts` | Connection state machine, backoff 1 s to 30 min | `/api/cloud/wake` |
| 8 | Quiet resume, presence beats | `quiet-resume.ts`, `presence.ts` | `ProcessLifecycleOwner` | presence route |
| 9 | Account sign-in (dusk.bot), cloud picker, account deletion | `account/*` | Custom Tabs + same API | account service (not live per `mobile-readiness.md`) |
| 10 | AI data consent | `consent/AiConsent.tsx` | First-run screen | none |
| 11 | Home: pinned, chats, rooms, folders (sidebar sections, collapsible), unread, working, reorder, pin/unpin, mark read/unread, open on desktop, pull to refresh, empty/failed/offline | `HomeScreen.tsx`, `home-folders.ts`, `SwipeRow.tsx` | LazyColumn, drag reorder, swipe actions | `/api/bots`, `/api/sidebar-sections`, `/api/bots/:id/read` |
| 12 | Search (chats, messages, owners, recent) | `sheets/SearchSheet.tsx` | Bottom search bar → expanding search screen | search endpoints the sheet uses |
| 13 | New bot (name, body, colour, live preview) | `sheets/CreateBotSheet.tsx` | Sheet with sprite preview | `POST /api/bots` |
| 14 | Chat: history, streaming, markdown, code, tool activity, digests, thinking, stop, steer and queued messages, failed sends | `components/ChatView.tsx`, `ToolActivity.tsx`, `ComposerQueuedMessages.tsx` | Native renderer (commonmark + custom nodes), no WebView | `/api/bots/:id/messages`, `/interrupt`, `/queue/:id/steer` |
| 15 | Conversations per bot (switcher, new chat, rename) | `ConversationSwitcher.tsx` | Title dropdown sheet | `/api/bots/:id/tasks` |
| 16 | Rooms (group chats, mentions, members) | `GroupView.tsx`, `MentionMenu.tsx` | Same chat screen, member stack | `/api/groups/*` |
| 17 | Message hold actions: copy, edit, pin, react, regenerate, reply (and swipe to reply), report, read aloud, share, select text, link copy/open/share | `MessageHold.tsx`, `swipe-reply.ts` | Long-press menu, `SelectionContainer` | edit, truncate, TTS routes |
| 18 | Chat menu: find in chat, model, copy chat, share chat | `PhoneChatMenu.tsx`, `PhoneModelRow.tsx` | Overflow menu | bot PATCH |
| 19 | Composer: draft per chat, slash commands (/new, /compact, skills), mentions, dictation, voice call slot, send key, quotes and lists | `Composer.tsx` | `BasicTextField` + IME insets | `/api/live/*`, `/api/voice/*` |
| 20 | Attach: Photo library, Take photo, Files; limits and error notices | `ComposerPlusMenu.tsx`, `ComposerFilePickers.tsx` | Photo Picker, `TakePicture`, SAF `OpenMultipleDocuments` | `/api/files`, `/api/attachments` |
| 21 | Approval cards, ask cards, credential, sign-in, connector, setup, routine, webhook, model, skill, MCP, profile, team-setup, purchase, email review, products, offer, wait cards | `ApprovalCard.tsx`, `AskCard.tsx`, `shared/wire.ts` card fields | One Compose card per kind; an unknown kind shows "open on desktop" | `/api/bots/:id/cards/:id` and siblings |
| 22 | Widgets and apps inside messages | `shared/widget.ts`, `shared/app.ts` | These are HTML by design: a sandboxed WebView per card only, never for the chat | none |
| 23 | Viewers: image (zoom), code, table | `viewers/*` | Native viewers | attachments |
| 24 | Computer view and take control (trackpad, browser takeover) | `PhoneTakeoverViewer.tsx`, `ScreenTrackpad.tsx`, `PhoneBrowserTakeover.tsx` | Later milestone; desktop-viewer protocol needs its own spec | `/api/desktop-viewer/*`, computer routes |
| 25 | Routines sheet (on/off, next run) | `sheets/RoutinesSheet.tsx` | List + switches | `/api/routines` |
| 26 | Connectors sheet | `sheets/ConnectorsSheet.tsx` | List, Custom Tabs for OAuth | `/api/connectors/*` |
| 27 | Vault | `sheets/VaultSheet.tsx` | List | vault routes |
| 28 | Notifications feed and settings, push test, live activity | `NotificationsSheet.tsx`, `NotificationSettings.tsx` | FCM + channels from `NotificationChannels.java` | `/api/mobile/push`. **Change needed**: FCM delivers only to an app registered in the workspace's Firebase project, so a new package id needs adding there |
| 29 | Settings: you, appearance (system/light/dark), text size, language, haptics, places, advanced mode, feedback, help, privacy, terms, about, updates, sign out | `sheets/SettingsSheet.tsx`, `AdvancedPage.tsx`, `FeedbackPage.tsx`, `UpdatesPage.tsx` | Settings screens, DataStore | config routes |
| 30 | Outbox while offline, idempotent resend | `outbox.ts` | Room outbox + WorkManager | `sendId` |
| 31 | App shortcuts, share sheet, haptics, status bar following the theme | `shortcuts.ts`, `haptics.ts`, `chrome.ts` | `ShortcutManager`, `ShareCompat`, `HapticFeedback` | none |
| 32 | APK self-update line (sideloaded builds) | `connection/ApkUpdateLine.tsx` | Same check, `PackageInstaller` | updates feed |
| 33 | Bot profile and management | phone: header avatar only; desktop: `BotSettingsDialog.tsx`, soul, skills, memory, routines | Native profile; writes gated on `settingsWrite` | `/api/bots/:id/*` |

Things the phone does not have today that the brief asks for, and how the concepts treat them:

- **AMOLED black and Material You.** New on the phone. The desktop skins (Meadow, Lagoon, Linen, Dusk, Pop and the
  rest in `src/lib/skins.ts`) become colour seeds for M3 tonal schemes when wallpaper colour is off.
- **Work until done, approval mode and commands in the tools picker.** These exist in the desktop composer and on the
  same API; today's phone `+` holds only Photos, Camera and Files. The picker concept promotes them; drop them if you
  want strict phone parity.
- **Reading cached chats while the computer is unreachable.** Today's phone shows the Unreachable screen. The native
  app would show the Room cache with a reconnecting banner, and fall back to that screen when nothing is cached.

## Concepts

All screens are 412 × 915 dp rendered at 3× (1236 × 2745). Palettes are generated with Google's
`material-color-utilities` (TonalSpot from a wallpaper seed; AMOLED keeps the dark scheme's roles with `#000000`
surfaces). Avatars are drawn by the repository's own sprite engine (`src/pixel/core.ts`) for the eight test bots.

### Three directions for home and chat

| | Home | Chat |
|---|---|---|
| **A. Tonal Expressive** (recommended) | `concepts/d1-home-tonal.png` | `concepts/d4-chat-tonal.png` |
| **B. Quiet Ink**, closest to today's look | `concepts/d2-home-ink.png` | `concepts/d5-chat-ink.png` |
| **C. AMOLED Pixel**, pinned bots as a carousel | `concepts/d3-home-amoled.png` | `concepts/d6-chat-amoled.png` |

### Required screens in direction A

| Screen | File |
|---|---|
| Chat, keyboard visible | `concepts/f05-chat-keyboard.png` |
| Chat, expanded multiline composer | `concepts/f06-chat-expanded.png` |
| Attachment and tools picker, keyboard kept open | `concepts/f07-attach-picker.png` |
| Desktop pairing, QR scanner | `concepts/f08-pair-scanner.png` |
| Manual link or code entry, expired-code error | `concepts/f09-pair-manual.png` |
| Disconnected desktop, automatic reconnection | `concepts/f10-reconnecting.png` |
| Bot profile and management | `concepts/f11-bot-profile.png` |
| Settings and theme selection | `concepts/f12-settings-theme.png` |
| Home in AMOLED black | `concepts/f13-home-amoled.png` |
| Tools picker in AMOLED black | `concepts/f14-picker-amoled.png` |

## Open decisions for the owner

1. Direction (A, B, C or a mix) and the revisions you want.
2. Where the code lives: a new `duskbot-native` repository (recommended: keeps the Capacitor app and its CI untouched)
   or `apps/android-native/` in this repository.
3. Package id: reuse `bot.dusk.mobile` (replaces the Capacitor app on a phone; FCM and app links keep working) or a new
   id (both apps side by side; needs a Firebase registration and an `assetlinks.json` entry).
4. Whether the tools picker promotes the desktop composer's actions (row 20 and the note above).
5. The licence question above if the app is ever distributed commercially.
