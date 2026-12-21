# Android parity ledger

Baseline OpenBot v0.92.0 (`f157072`), Dusknative 1.2.0 and openbot-local `apk-0.86.1` (`9c464c08c7`). The [audit](OPENBOT_NATIVE_AUDIT.md) is the itemized part of this ledger. Every item inherits **deferred** for live OpenBot unless explicitly closed here with evidence. A fixture, route declaration or similar Dusknative screen does not establish working parity.

| Inventory | Coverage and disposition |
|---|---|
| [Appendix A](OPENBOT_NATIVE_AUDIT.md#appendix-a--screen-and-integration-ledger) | All 272 router files, comprising 239 pages or redirects, 32 layouts and one system intent handler. Retain deep links, nested routes, redirects and capability gates. |
| [Native module index](OPENBOT_NATIVE_AUDIT.md#native-module-index) | All 13 Android module entries, including notification updates, app icons, lock, browser keys, Auto, paste, content capture, quick actions, viewer proxy, shares, speech, theme snapshots and watch. |
| [Appendix B](OPENBOT_NATIVE_AUDIT.md#appendix-b--workspace-behavior-ledger) | All 512 workspace state fields, capability checks and actions. Validate read-only, unavailable and permitted behavior separately. |
| [Feature inventory](OPENBOT_NATIVE_AUDIT.md#2-android-feature-inventory) | Embedded interactions, account and device flows outside the workspace interface. Record any platform exclusion with source evidence. Shared routes with Apple-only execution stay tracked. |

## Wave 0/1 evidence

- **Source migrated.** Android identity, package paths, label, share targets, profile, benchmark and CI filters. Signing and Firebase inputs use `OPENBOT_NATIVE_`; release keystore exists locally + GitHub secrets (never committed). applicationId is owner-controlled `io.github.ichiro786.openbotnative` (Kotlin namespace unchanged). Launcher icon is the original OpenBot logo: adaptive foreground/background at all densities plus monochrome layer for Android themed icons/Monet, traced from the original eye scribbles. No release repository or verified HTTPS host. The custom launch scheme maps to the old parser for the shell. Dusk login callbacks and real OpenBot pairing are unverified.
- **Inherited UI.** Keep measured row anchors during predictive-back commit and cancel, pin sliding and reorder, keyboard, menus, scroll restoration, themes, haptics and accessibility. Compare against Dusknative during live updates, rotation and interrupted gestures. Device gates in audit §8 remain open.
- **Fixture only.** One account, server, agent and conversation. Test pairing, scoped reads, message send, partial and final replay, single-use decisions and draft files. Slice 8 uses a separate live adapter. Keep Dusk account, wire, relay, push, plugins and updater separate from OpenBot.
- **Model and stills only.** AgentAvatar ports UTF-16 seed indexing, legacy goutte replacement, named shapes and flat suffix detection. PlushMascot renders the lilac body with idle, wide, wink and happy eyes. OpenBotAppearance adds a device schema with restrained defaults. That initial port left avatar slots, storage and motion clocks unchanged.

## OpenBot plush UI rebrand

- `BotAvatar` and direct `PixelSprite` callers now draw the bundled plush body and eye layers through `PlushMascot`. Home rows, pinned tiles and reorder, chat headers, transcript and composer, room tiles, search, profiles, settings, templates, computer and calls share this path. Notification large icons and direct-share icons use the same idle artwork. The existing color and legacy body key determine the tint. The body picker retains its names and selection behavior with one shared plush silhouette.
- Pairing keeps three animated slots with the OpenBot logo on the center tile. Shared `Empty` uses the existing top padding. Voice settings have no standalone bot image. Text-only placeholders outside `Empty` and photo paths are unchanged.
- `PlushFaceTest` checks all eight mood mappings. `BotAvatarTest` checks the accessible name, 56 dp bounds and fur shading on Android. The frame clock, grid-based motion, row anchors, carousel and reorder logic remain in place. Device checks for rendering, interrupted predictive back, pin movement and reduced motion remain open.
- **Local verification.** AAPT2 compiled and linked the resources with a temporary manifest. Direct Kotlin/Compose compilation covered the avatar sources, the pairing hero and shared empty-state excerpts, and both new tests with a temporary theme provider. JUnit passed `PlushFaceTest`. Gradle could not resolve Android Gradle Plugin 8.13.0. The full app build and Android test remain unverified.
- **Deferred** — the animated Bloub catalog, distinct silhouettes, OpenBot customization persistence and live host verification. See the customization checklist below.

## Wave 2 slice 1 — deferred Wave 0/1 transport

- `MobileConnectTest` covers pairing links, origin normalization, development HTTP limits, ticket syntax and optional paired host fields.
- `TransportTest` uses fake credentials and local MockWebServer responses for redeem, returned binding equality, stored-session JSON validation, error redaction, bearer host listing, inline and fetched tickets, reuse, recreation, signal URL checks and best-effort session cleanup. These are protocol tests only. No live host or end-to-end identity has been verified.
- Directory entries expose `devicePublicKey`; the paired host is checked against the pairing fingerprint (base64url-no-pad SHA-256 of the UTF-8 public-key string, per official `remoteHostFingerprint`). Host-key handover following remains deferred.

## Wave 2 slice 2 — Team protocol v2 JSON framing

- `TeamFramingTest` covers RPC, auth, events, initial sync controls and file control frames. It checks round trips, typed errors, field shapes, safe integers, the 256-entry sync limit, file size and the 2 MiB UTF-8 boundary in both directions.
- Slice 7 supersedes the original opaque sync and RPC assumptions. RPC request IDs and operations use the 128-character wire patterns. Event and RPC payloads allow 32 nested levels and 10,000 entries per container. Other authentication and file assumptions still require live verification.

## Wave 2 slice 3 — Team authentication and binary chunks

- `TeamAuthTest` covers v0.92 transcript ordering and JSON escaping, SDP SHA-256 fingerprint selection, canonical unpadded base64url, random nonces, raw Ed25519 public keys and signature tampering.
- `TeamFileChunkTest` checks the v2 binary header, UTF-8 ID byte length, big-endian offsets through 2^53 − 1, nonempty payloads and negotiated frame limits capped at 64 KiB.
- JVM coverage only. Verify Ed25519 availability on the app's minimum Android API level before integration. The app may need a compatible security provider. Live WebRTC verification, flow control, live authentication, sync execution and host interoperability remain deferred.

## Wave 2 slice 4 — Signal protocol v1

- `SignalCodecTest` checks OpenBot v0.92 client hello and Team relay requests, both relay channels, server controls, unknown types, typed failures, the 64 KiB UTF-8 limit and the 256-session limit. Logging tests cover tokens, TURN credentials and relay grants.
- Known messages reject extra fields. ICE URLs decode to lists and omitted capabilities become empty lists. Millisecond values use nonnegative safe integers and ICE line indices use nonnegative Kotlin integers.
- JVM codec coverage only. Live signaling, resume and reconnect behavior, WebRTC, TURN refresh and encrypted Team relay transport remain unverified.

## Wave 2 slice 5 — native Team peer foundation

- The Android app includes a data-only WebRTC offerer with ordered RPC, events and files channels, SDP fingerprints, ICE and channel callbacks. `TeamPeerTest` covers Signal ICE mapping, ordered labels, connection and ICE states, and delayed channel callbacks on the JVM.

## Wave 2 slice 6 — connection orchestration

- `OpenBotConnection` bootstraps a session, negotiates the Team channel over Signal, sequences ICE and authenticates both SDP fingerprints with Ed25519. It correlates RPC replies, enforces timeouts and gates event and file delivery on authentication.
- `TeamAuthTest` covers public-key PEM. `OpenBotConnectionTest` uses a fake WebSocket and peer, real signatures and a simulated directory to check authentication, early events, RPC, teardown, one resume attempt and expired-ticket refresh.
- Live sync and store wiring, UI integration, backpressure, TURN refresh and Team relay fallback remain deferred. Verify native initialization, Ed25519 support, live host authentication, direct and TURN transfers, reconnect and teardown on device.

## Wave 2 slice 7 — sync and in-memory store

- **Wire evidence.** `Sync.kt`, `SyncCodec` and `TeamFraming` follow v0.92 `packages/contracts/src/team-protocol/{sync-v1,sync-collections,sync-logs,webrtc-framing,provider-aware-codec}.ts`. Initial sync requires compatibility negotiation. Collection deltas contain versioned upserts and delete keys. Singleton collections use key `snapshot`. Runtime snapshots are separate events. Log subscriptions carry an opaque cursor. Changes and pages carry ordered rows, cursors and optional references. Changes may also carry metadata. Unknown event payloads remain opaque. `events-v1.ts` defines admin routine routes. Event delivery uses Team v2.
- **State evidence.** `SyncStore` follows `packages/team-client/src/{remote-peer,sync-client}.ts` and `apps/mobile/src/features/workspace/sync/{server-sync,message-logs}.ts`. Each account/server pair has its own flow and connection generation. Chat keys include kind, ID and thread. Root agent/channel logs follow the mobile scopes. Subscriptions advertise committed versions in chunks of 1,000. Only complete batches publish. Unavailability clears data. Late pages preserve live rows and deletions. Gaps are detected locally and stop ACK advancement. Reset establishes `nextSequence - 1` and clears stale state. A matching recovery barrier completes resync after pending batches finish.
- **RPC evidence.** `OpenBotRpc` uses `OpenBotConnection.request` and the single `http.request` operation in `packages/team-client/src/remote-peer.ts`. The method/path pairs for agents, direct chats, conversation pages, send, interrupt, approval response, attachment upload and search come from `team-protocol/v1.ts` and `provider-aware-codec.ts`. Channel listing comes from `channels-v1.ts`. Capability refusals follow `capability-session-v1.ts` and unsupported operations follow `src/main/team-webrtc-host-peer.ts`. Host error text is discarded.
- **JVM evidence.** `SyncCodecTest`, `TeamFramingTest`, `SyncStoreTest`, `OpenBotRpcTest` and `OpenBotConnectionTest` exercise wire shapes and limits, snapshot replacement, replay, gap/reset, generation and account/server isolation, page tombstones, barrier recovery, timeout forwarding and redacted failures. These tests use local fixtures and fake peers.
- **Deferred.** Connect authenticated callbacks, outbound subscriptions, ACK scheduling, resubscription and recovery to the live transport. Decode domain-specific collection entities and non-sync workspace events, negotiate capabilities, wire RPC bodies, attachment transfers and UI actions, and verify on device against live hosts. Persistence, protected cache, process-death recovery, relay fallback and TURN refresh remain open. No Dusk state, credentials or cursors are imported. All remaining Wave 2–5 work below stays deferred.

## Wave 2 slice 8 — first live adapter

**Status.** Wired in source on the slice 7 store. No device or live-host parity claim. The application ID stays `io.github.ichiro786.openbotnative`. The inherited Android namespace and the Home and Chat navigation, row anchors, carousel, predictive-back transforms, plush artwork and motion clocks stay in place.

- **Pair and restore.** The manifest, `Links.readScanned`, the existing ML Kit scanner, clipboard and masked manual field accept the full `openbot://mobile-connect` link. Review shows the origin and host before redemption. `AppModel` and `PairSession` gate redeem, directory lookup, exact host/fingerprint verification, save and activation. `StoredSession` verifies the PEM and Ed25519 key pair again on restore. The key for each record includes issuer, account and host. The no-backup vault uses a new file and Android Keystore AES-GCM alias. It never opens the Dusk vault. The UI place has an empty legacy token. Legacy pairing remains separate and cannot be mixed with OpenBot sessions.
- **Removal.** Account sign-out and Places → Forget remove the selected record, identity and scoped drafts. Bootstrap 401 and Signal session revocation also trigger removal. Remote credential deletion follows `apps/mobile/src/features/auth/api/mobile-auth.ts` (`DELETE /v1/mobile-auth/session`). Cleanup after cancelled or failed pairing and replacement is best effort. Recheck devices on the host after an unconfirmed revoke. No durable offline revocation queue or key handover yet.
- **Wire.** `OpenBotConnection`, `LiveConnection`, `LiveSync` and `SyncStore` use authenticated Team v2 callbacks, v10 compatibility, baseline/absent capabilities, collection versions, root log cursors, scoped metadata, runtime snapshots, older pages, ACKs and recovery barriers. Gaps reconnect with a new generation. Host resets resubscribe. The active log is released on exit. References include `packages/team-client/src/remote-peer.ts`, mobile `workspace/sync/message-logs.ts`, `team-protocol/{current,v10,sync-v1,sync-logs}.ts` and `src/main/team-webrtc-host-peer.ts`.
- **Core UI.** `Home.kt` in the OpenBot data package projects wire agent and channel summaries, sidebar pin membership and ordered messages into the existing Bot, Room and Message readers. `OpenBotWorkspace` drives the existing workspace state, with no Dusk client or disk outbox. Root text sends follow mobile `features/share/extension/share-sender.ts` and `team-protocol/{message-client-id-v1,channels-v1,v8-adapter}.ts`. Agent retries reuse clientMessageId and channel retries reuse operationId. Dedupe and failed rows are in memory. Agent interrupt requires the active turn. Channel stop requires exactly one running task. Runtime approval cards preserve typed request IDs. Allow once requires a complete command and `approval-request-scope-v1`. Other requests can be denied or reviewed on the host.
- **Verification.** Direct JVM tests use fake peers and localhost MockWebServer. `LiveTest`, `TransportTest`, `PairSessionTest` and `OpenBotConnectionTest` cover link dispatch, host mismatch, key restoration, account/server separation, cancellation, stale completions, removal, authenticated event writes, ACK/gap/reset, unsubscribe recovery, missing capabilities, pins, overlapping chat IDs, channel envelopes, approval gating and send dedupe. Android Keystore, camera, Compose, lifecycle and actual WebRTC interoperability still require a device. The Gradle wrapper failed downloading Gradle 8.14.3-all with an SSL error before Android compilation.
- **Unbound routes.** Search, Profile, Create, Agent pages, Browser, Desktop Viewer, Live Call and Artifact viewer remain deferred. Settings has partial Places and Account support. Appearance, Routines, Phones, Connectors, Phone Apps, Chat Apps, About, Connection Log, Providers and Provider detail, Plugins and Plugin detail, MCP Servers, Templates, Inbox, Vault, Advanced, Feedback, Updates, Voice Calls and Artifacts have no new OpenBot binding. InstaBox is legacy only. Some inherited controls still lead to unavailable actions. Home pin editing/order, folder and hidden/read state sync, direct chats, task/thread switching, non-sync streaming events, attachments, rich replies, offline outbox persistence and permission-specific approval details remain open.

### Slice 8 verification boundaries

The direct suite passed 69 tests and the isolated PairSession suite passed 5. The Kotlin parser accepted all 28 changed Kotlin files. The manifest passed XML parsing.

The direct harness compiles the production and test OpenBot directories in both modules and namespaces, plus Links, Codec, LoopbackReturn and the pairing-version helper from Parity120. It runs JUnitCore against the resulting JVM 17 classes with local loopback enabled. This environment supplies JDK 21, Kotlin from Gradle 9.8.2, Android 36 stubs, WebRTC 150.7871.10, OkHttp 5.1.0, coroutines 1.10.2, serialization 1.11.0 and Bouncy Castle 1.85. The project pins serialization 1.9.0 and Bouncy Castle 1.81. The separate PairSession run uses extracted model declarations. OpenBotWorkspace has a signature-only compile against the inherited model interfaces. Neither isolated check builds Compose or runs the Android Keystore.

## Deferred work by wave

| Wave | Open work and exit evidence |
|---|---|
| 0–1 | Verify QR, link and paste onboarding, Keystore recovery, binding, logout and revocation on device. Prove restart, reconnect, live gap recovery and isolation on two servers with overlapping IDs. Check Home, pinned carousel, gestures, send/stop/retry and approval round trips. Email/company auth, TURN refresh, Team relay, protected cache, file round trips and notification taps remain open. |
| 2 | Complete the live transport and UI work above before channels, tasks, threads, side questions, drafts, mentions, reactions, queue edits, read state, search, folders, hidden and deleted chats, forms, plans, tools, rich messages, media capture, shares, voice, browser and desktop. Exercise offline edits, interrupted transfers and permission denial. |
| 3 | Agent and channel creation, editing, backups, publishing, marketplace, models, usage, dashboard, library, tables, routines, workflow editor, versions, runs and hosted or local server setup. Verify owner, member and older-host behavior. |
| 4 | Roles, invitations, transfer, providers, connectors, vault, billing, credits, purchases, profile, sessions, support, lock, privacy and customization below. Build missing pages with Dusknative M3 Expressive components. Check failed saves, cancellation, RTL and large text. |
| 5 | Sealed push, registration and rotation, live updates, background refresh, Needs You, Favorite Agents, Recent Chats, Routines and custom widgets, Wear, Auto, launcher actions and translations. Verify cold starts, locked taps, offline companions, callbacks, signed upgrades, ABI and Play builds. |

## Faces and deep customization

- Obtain and verify the patched Bloub 0.7.0 catalog and redistribution rights. The mobile renderer references external textures. Implement all 13 selectable silhouettes, ordered expressions, seed search, plush and flat styles, explicit color over hue over seed, photos, crop, shuffle, reset and partial-save retry. Compare seven moods, fixed frames, offline tint, reduced motion and offscreen pause across rows, pins, headers, pickers, widgets and notifications.
- Persist preview tabs, AMOLED and wallpaper switches, text scale, icon variants, message colors, bubble styles, thinking, subagents, memory, routines and visuals. Support scenes, photos and sandboxed agent pages with undo and 10–100% strength. Verify 80–130% avatar sizing in 5% steps.
- Preserve default Dusknative motion. Add optional ColorOS springs, glass, stretch and zoom, theme sweep, composer, face, search and reveal controls respecting system reduced motion. Include compact mode, swipe and pull actions, file quality, automation, acknowledgement and steering defaults. Engine-only DM sharing and rich reply controls need verified remote support.

## Port provenance

OpenBot `packages/brand/src/bloub-avatar.ts`, `packages/ui/src/plush-loader.tsx` and `packages/ui/src/styles/primitives.css` informed the Kotlin ports. Original files from `packages/ui/src/assets/plush/` were copied unchanged to `app/src/main/res/drawable-nodpi/`. See [license](../app/src/main/assets/licenses/OpenBot-LICENSE) and [notices](../app/src/main/assets/licenses/OpenBot-NOTICE).

| Source | SHA-256 |
|---|---|
| body-lilac.webp | c8dd92ac9d2093d29a108950be49de4db8f0f2d19218845e8ae5d28fe048aada |
| eye-left.webp | 5e5427e22f6120bc21946503c48e65fa42fc79403167ba90920d75f3b89b1aa7 |
| eye-right.webp | c29bd06004368a5b3e5843a00add23069e3d4aa1fa0859291b2ae02ca2437db9 |
