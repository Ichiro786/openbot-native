# OpenBot Native · Android migration audit

**Go for a bounded interoperability and motion spike. Hold the full port and release.** Keep OpenBot Native's Compose presentation and replace its application state and wire client. The two highest risks are losing the measured row during a live update and getting only the happy path of an authenticated Team session working. A third release dependency is delivery of sealed push to a separately signed app. No device results or provider approvals are implied.

## Scope and evidence key

- D = `./OpenBot Native` main fb7f490, 1.2.0 (D/app/build.gradle.kts:19). K = D/app/src/main/kotlin/bot/OpenBot/nativeapp and U = K/ui.
- O = `./openbot` f157072, root 0.92.0 (O/package.json:5). M = O/apps/mobile, mobile 1.4.17 (M/app.json:6). F = M/src/features, C = O/packages/contracts/src, T = O/packages/team-client/src, W = F/workspace/context/mobile-workspace-context.tsx.
- L = `~/github/openbot-local` **tag apk-0.86.1 at 9c464c08c7**, inspected via git show without switching the working tree. LF = L/apps/mobile/src/features at that tag. Checkout HEAD a49309fbed describes from apk-0.81.1. The tag says 0.60.0 in L/package.json:5 and 1.4.16 in L/apps/mobile/package.json:3. Use the tag commit to reproduce this comparison.
- Static source audit for one phone with multiple servers, simultaneous agents, long histories, background calls and companion devices. The appendices enumerate the full Expo route tree and the workspace interface. They establish source coverage, not reachability for every account or end-to-end behavior. I sampled implementations and test sources, without running builds, endpoints, CI or hardware. All gates and thresholds below are proposed acceptance criteria. No repository scaffold was created.

## 1. Coupling map

| Boundary | Evidence and migration decision |
|---|---|
| Composition root | D/settings.gradle.kts:17–18 and D/app/build.gradle.kts:166 link the app to OpenBot protocol. 46 of 77 Kotlin files under U import a OpenBot protocol namespace directly (count files matching `^import bot[.]theme.*protocol`). K/OpenBotApp.kt:11–17 and K/MainActivity.kt:77–124 also need new startup, resume, link and notification handling. A socket swap leaves product logic intact. |
| Session and durable state | K/AppModel.kt:66–124,210–226,264–324 combines destinations, drafts, credentials, account, phone bridge, sync, workspace and push. K/data/Workspace.kt:122–148,197–250,700–717,777,1098–1138 and K/data/PlaceStore.kt:24–50 bind snapshots, events, cursors and sends to OpenBot. Replace the store and client together. Start empty, isolate data by account and server, and key chat state by target kind, ID and thread. Never import OpenBot secrets, pending sends or cursors. |
| UI action boundaries | U/chat/Chat.kt:223–270,539 scopes chat state and reaches the backend. U/chat/Transcript.kt:195,958, U/chat/Composer.kt:1141 and U/chat/ModelSheet.kt:221 cover file/artifact and model actions. U/home/Folders.kt:130,155, U/profile/Agent.kt:195,298,380,451,636, U/rooms/Rooms.kt:345,385 and U/settings/Plugins.kt:780,949 also need OpenBot actions. Bind immutable screen data and callbacks to server-scoped selectors. Map rooms visually to channels, retaining distinct task, thread and agent semantics. |
| Theme | K/data/Settings.kt:19–53 and U/theme/Theme.kt:191–210,285–300. Keep AMOLED Pixel, Tonal Expressive and Quiet Ink, independent home/chat presets, light/dark/black/system, dynamic color, skins, type scale, haptics, reduced motion, tool/footer visibility and voice preferences. Replace Bot tint with resolved agent color. Reuse shape, type, surfaces, transitions and controls on every new screen. |
| Navigation | U/App.kt:398–445,470–529,532–590, U/common/Transitions.kt:61–66,122–145,198, U/common/RowAnchors.kt:19–91 and U/common/OverlayBack.kt:25–55. Keep shared launch bounds, NavHost seeking, root and closing guards, paused/cancelled recovery, reversal during open, incoming parallax and separate overlay handling. Measure rows below the transform. Resolve chat or room by kind and ID on return to Home, using existing edge/disposed-row fallback. Extend keys with server scope. Keep a stable workspace owner across stream ticks because line 489 remembers anchors by workspace. |
| Pins and ordering | U/home/Carousel.kt:6–10, U/home/FlatHome.kt:200–277,293,327. Preserve LazyRow decay and leave slow releases alone. Settle only away from ends at absolute velocity ≥250 dp/s and a nonzero offset strictly below 35% of width. Keep stable keys, logical RTL offsets, edge fades, scale, alpha, +9/−5 dp parallax, font-scaled 228 dp cards, anchors and reduced-motion branch. Preserve compact Tonal pins, drag modes and folder order (U/home/TonalHome.kt:160, U/home/Home.kt:195–206,309–328). |

**OpenBot route crosswalk.** U/App.kt:122–160 declares 39 route constants. Pair/scan/code become the OpenBot entry flows. Keep home, search, chat, room, profile, creation, agent pages, settings and appearance as the visual starting points. Map places to servers, phones to sessions where equivalent, connection log to support, providers and connectors to server administration, plugins and templates to marketplace, inbox to attention, vault to server vault, calls to live voice, artifacts to library and previews. Preserve routines, MCP, account, about, feedback, advanced, browser, desktop and update interactions. Track unmatched InstaBox, phone-app and chat-app actions separately. No one-to-one host API for OpenBot phone tool execution was established. Do not copy device grants or OpenBot APK sources (K/data/PhoneTools.kt:39–46, K/data/Updater.kt:49–98).

**Design precedence.** Use the OpenBot interaction as the default whenever two apps expose the same action. Official mobile disables predictive back (M/app.json:40), while D enables it (D/app/src/main/AndroidManifest.xml:48). Retain D's setting. Add missing actions through the existing M3E menus, sheets, nested pages and adaptive panes. Keep the fork's alternate motion selectable. Require explicit review of any remaining gesture conflict.

## 2. Android feature inventory

Appendix A lists each route, parameterized filename, stack and handler with its export line. Appendix B covers operations without a unique route. Track every row through implementation, capability denial and device acceptance. Several screens share an editor with different page arguments. Count redirects separately from distinct user tasks.

### User journeys and embedded interactions

- **Entry and onboarding.** Signed-out sign-in and QR, protected connected shell, incoming links and shares (M/src/app/_layout.tsx:184–218). Preserve hello, server, agent, look, name, role, task and ready steps (F/onboarding/components/onboarding-flow.tsx:57–63). Parse invite, pairing, plugin, agent template, email and invalid links, company/MCP/messaging returns, call, live updates and widgets (F/links/model/incoming-links.ts:1–17, M/src/app/+native-intent.tsx:12–29). Restore pending navigation only after unlock and resolve server, channel and task from fresh state (M/src/app/(app)/_layout.tsx:263–322).
- **Home.** Server switching and connection status, drawer, attention, unread/read-from, folders/sections, nesting, drag, pin, sort, hidden and deleted recovery, search, create agent/channel, large-screen split and no-chat state (F/agents/screens/connected-screen.tsx:1190–1246,1297–1394, F/workspace/model/workspace-types.ts:377–405,995–1008). Preserve OpenBot's pinned carousel when presenting these actions.
- **Conversation.** Agent, task, channel, thread and side question. Draft, mention agent/skill/reference, suggestions, quote or selection, swipe, pull, reply, branch, reactions with rollback, delete confirmation, unread, pins, forward to channel, stop, retry/model, queue edit and run as task, history, context compact/reset, turn detail, progress, subagents, memory diffs and keep working (F/chat/components/chat-view.tsx:137–199,372,1097,1324–1360,1568–1599, chat-message-actions.tsx:45–96, chat-message-list.tsx:481–601, chat-event-rows.tsx:53–215). Respect read-only state on every action.
- **Structured content.** Preserve question forms, confirmation, choices, plan, tool activity, browser secret, vault, location, provider sign-in, skill/site notices, media generation and custom UI previews. See F/chat/components/chat-ui-block-cards.tsx:61–113,371,548 and, in that directory, chat-plan.tsx:209, browser-secret-card.tsx:95,176,243, chat-vault-request.tsx:24, chat-location-request.tsx:28, chat-provider-sign-in-row.tsx:16, chat-image-generation.tsx:25–33, chat-video-generation.tsx:19, scan-crop-editor.tsx:118 and composer-paste-target.tsx:37–80. Keep Markdown and tables, math, source preview, diagrams/Mermaid, PDF, spreadsheets, HTML, image gallery, video/audio, camera document capture and crop, file paste, upload, save, copy and share. See F/chat/components/chat-markdown.tsx:1381–1407, chat-math.tsx:336, mermaid-renderer.dom.tsx:31, pdf-preview.tsx:12, spreadsheet-preview.dom.tsx:65, html-preview.dom.tsx:19, chat-camera-panel.tsx:147 and attachment-preview.tsx:65–102,169–184,324–410. Isolate remote HTML from session, filesystem and transport bridges.
- **Agents and channels.** Create, install, publish, configure identity, model and backups, runtime, permissions, instructions, host, notifications, voice, files, shared tables, skills, memory, schedules, usage and browser profiles. Channel membership, photo, folders, memory, routines and actions have independent routes. Preserve per-agent overrides and server defaults, role and capability checks. See Appendix A under add-agent, agent-info, add-channel, channel-info and server-settings.
- **Server work.** Dashboard, metrics, library and folder naming, marketplace listing/install/connect, tasks, routine calendar, triggers, missed runs, webhook and results, workflow editor, steps, GitHub, media, assets, chat, pause and usage. Preserve hosted offers/setup/join and local creation. Local creation operates on a selected online owner computer (F/servers/screens/create-local-server-screen.tsx:25–40). No bundled fork engine is needed for that action.
- **Administration.** Retain identity, logo, roles, member access, invitations, ownership transfer, key rotation, audit, quotas, credit movement, storage, hosted sites, timezone, updates, restart, Signal home, import/export/copy, provider accounts/keys/environment/models/sign-in, custom agents, ACP, GitHub, Google, password managers, messaging, WhatsApp, vault items and two-step setup. Keep external MCP servers distinct from OpenBot MCP creation, linking, permissions, connections and activity. See the full server-settings stack and capability list in F/workspace/model/workspace-types.ts:1023–1159.
- **Browser, desktop and audio.** Tabs, viewport, clipboard, context menus, navigation, permission and HTTP sign-in answers, takeover and help. Remote desktop needs its own stream, input, help, stats and network failure handling (F/workspace/model/workspace-types.ts:360–388, F/workspace/model/server-capabilities.ts:41–43, F/browser/screens/browser-screen.tsx:119, F/remote-desktop/screens/remote-desktop-screen.tsx:108–124, F/workspace/components/remote-team-transport.tsx:53–82). Preserve dictation, playback, agent voice, live calls, interruption, speaker checks, languages, model setup and voice providers (F/voice/model/speech-native.ts:49–51, M/modules/speech/android/src/main/java/run/openbot/speech/VoiceFocus.kt:50–169).
- **Personal and account.** Profile, credits, balances, purchase and history, billing, plan limits, invitations, device sessions, privacy, lock, analytics choice, language, haptics, proactivity and sources, support logs, rating, about and update notices. Preserve dismissal, release notes and rollback UX through a native release mechanism (F/analytics/preference.ts:62–78,139–154, F/app-update/model/app-update.ts:42–72,118–146). Include all settings routes below and §5.

### Android integrations outside navigation

- Single and multiple wildcard shares, inbound drafts, quick actions, icon aliases, lock and content capture need native components (M/app.json:156–175 and module index below). Preserve Android large-screen and rotation handling (M/app.json:55–61). Use catalog keys, formatting and RTL throughout (M/AGENTS.md:24–28).
- Five Android widget families cover Needs You, Favorite Agents, Recent Chats, Routines and Custom Widget with template, size and rename flows. Agent Actions has Android null (M/app.json:259–385). Include background task registration, restricted status, refresh on push and cleanup (F/background-refresh/android-background-refresh.android.ts:25–50), ongoing agent and call updates (F/live-activity/agent-live-activity.android.ts:30–68, voice-call-activity.android.ts:19).
- **Android Auto** uses the car-play module name. Include server and voice navigation, options, microphone and headless lifecycle (F/car-play/car-play-native.ts:30–34, F/voice/screens/voice-settings-screen.tsx:155–172, M/modules/car-play/android/src/main/java/run/openbot/car/CarHost.kt:34–130). **Wear OS** has its own app, complications, phone link and messaging services (M/wear/src/main/AndroidManifest.xml:28–106, M/app.json:61). Wear routes include home, servers, agent, detail, questions, listen, channel, channelDetail, channelListen, reviewMessage, reviewChannel and reviewAnswer with encoded server, ID, text and request context (M/wear/src/main/java/run/openbot/mobile/wear/ui/Routes.kt:8–59). Test paired and direct disconnected-phone paths (same wear root, core/WatchDirect.kt:30–87). Auto screens under the CarHost directory are HomeScreen.kt:27, ServerListScreen.kt:14, VoiceScreen.kt:13 and OptionsScreen.kt:14.
- **Platform limits.** Shortcuts and shortcut-agent appear in the shared router. The optional Shortcuts and Health modules declare Apple only (M/modules/shortcuts/expo-module.config.json:2, M/modules/health/expo-module.config.json:1, F/shortcuts/shortcuts-native.ts:48–50, F/settings/screens/settings-screen.tsx:153–160). Retain supported fallback UI and Android quick actions. Do not count Apple-only execution as an Android parity pass. Check conditional rows against actual device, account tier, server version, role and permissions.

## 3. Remote protocol and trust boundaries

1. **Pair and authenticate.** C/mobile-connect.ts:1–7,87–118 accepts `openbot://mobile-connect` with unique api/ticket and optional paired host/fingerprint fields. Reject bad path, fragments, extra or duplicate fields and non-HTTPS origins except defined development hosts. The app then requires the host, prevents replacing an active account and redeems ticket plus device ID, name and platform at POST `/v1/mobile-auth/redeem`. Validate returned binding before persisting (F/auth/api/mobile-auth.ts:83–128). Keep email start/verify, company start/exchange, human checks, retry and expired code UX (same file:155–258,341–361). A server invite is a separate signed-in action. Preserve bearer session refresh/validation, bookmarks, conditional removal on 401, list/revoke devices including desktop and retry logout (:412–472,697–710,802–839). Use protected per-account storage, clear caches and pending intents on revocation and redact tickets, identifiers and content in diagnostics.
2. **Find and connect.** T/remote-directory.ts:502–559,668–678 creates a logical session at POST `/v2/remote/sessions/`, reuses an eligible session or obtains a client-key-bound ticket inline, live or via /ticket. Explicitly end via /end. O/remote/README.md:10–33 describes membership, ES256 ticket with host/user/role/protocol/authEpoch, WSS /v1/signal, SDP, ICE and TURN credentials. Distinguish direct WebRTC and TURN from the separate encrypted Team relay. Preserve 10-minute resume validation, revalidation after restart/expiry, revocation and network recovery (T/remote-peer.ts:791–845,1400–1410,1547–1549,1624–1688).
3. **Relay fallback.** Both peers must advertise support and Signal must offer team-relay-v1. Private network hosts opt out. O/remote/README.md:35–57 specifies one-use paired grants, first frame within 5 seconds and both within 20 seconds of issue, WSS /v1/team-relay, authenticated key binding, encrypted binary frames up to 32,768 bytes and coupled shutdown. Keep grants out of logs and URLs. Never silently bypass a host's network policy.
4. **Runtime choice.** F/workspace/components/server-connection.tsx:108–109,209–285,444–449 selects native when available, handles failure to WebView and suppresses duplicate event sources. native-team-transport.ts:64–76,102–131,225–246 is TypeScript with a WebRTC runtime, bootstrap and file lanes. remote-team-bridge.dom.tsx:143–175 is a second path. W:3791 handles voice handover. First run the official peer as a reference against the same test host. Prefer native Kotlin with established WebRTC and crypto libraries after differential tests. An isolated, bundled official client runtime behind a typed interface is a contingency requiring an explicit architecture decision and the same gates. Never mount the Expo UI as the native shell.
5. **Host identity and RPC.** C/team-protocol/webrtc-framing.ts:9–22,39–81 and T/remote-peer.ts:1348,2263–2352 define ordered openbot-team-v2-rpc, -events and -files channels. Follow auth-init, auth-ready, auth-complete, auth-confirmed. Verify Ed25519 over the official transcript including session, host, ticket, client key, nonces and fingerprints, then verify confirmation before online state or replay. Retain inline compatibility, negotiated capabilities and explicit unsupported errors. Framing version 2 and negotiated Team protocol level are separate. Team API route constants map to operation payloads, request IDs, results and errors. Treat account HTTP and peer RPC separately.
6. **Streaming and persistence.** C/team-protocol/webrtc-framing.ts:82–96,260–279, T/remote-peer.ts:2210–2241 and C/team-protocol/sync-v1.ts:3–65 cover sequenced events, through-sequence ACK, gap/reset, snapshot, typing, versioned collection subscriptions, changes/deletes, barriers, cursor paging and unavailable states. W:2326,2362–2390 distinguishes task and conversation deltas from turn progress. Replay newer journal entries over late pages as in F/workspace/model/conversation-store.ts:402–415,509–539. Deduplicate by stream identity, preserve send IDs across retries, discard stale connection callbacks and coalesce UI paints without dropping state changes. Test reorder, replay, process death and host switch during a send.
7. **Human decisions.** W:2032–2052,2286–2289,2796–2846 tracks pending requests by server and request ID, checks online/active state, fetches full details and handles phone feedback. F/chat/components/chat-approval-card.tsx:137–180 gates scoped allow on details and support. Keep deny, allow and allow-for-request distinct. Reconcile conflicting answers from another device before retry. C/team-api-routes.ts:86–89 separates /v1/prompts/respond, /v1/approvals/respond and /v1/browser-takeovers/respond (T/team-api-requests.ts:964). Never turn notification navigation into automatic consent.
8. **Artifacts.** Model stored files, message references, draft attachments and generated previews individually. C/team-api-routes.ts:15–17, T/stored-files.ts:46–69, T/team-api-requests.ts:209–227,448–455,496–521 and W:1003–1004 cover upload, discard, send references, download and client IDs. C/team-protocol/webrtc-framing.ts:7–22,97–116 defines 100 MiB per file, 250 MiB per set, 64 KiB binary and 2 MiB JSON caps, 4/1 MiB high/low watermarks, offset chunks, ACK, hash, completion and cancel. Implement bounded transfer queues, progress and timeout, verify SHA-256 before exposing bytes and clean partial files (T/file-upload.ts:60–78,119–146, T/file-download.ts:242–260). The mobile automatic threshold is 10 MiB. Above that ask unless automatic or explicitly requested, and direct over-limit files to desktop (T/file-upload.ts:25, F/chat/model/large-files.ts:8–28). Keep interactive traffic responsive during large downloads. No generic OpenBot artifact endpoint was assumed.
9. **Android push.** F/push-notifications/android-push-notifications.android.ts:9–34 covers permission, channels, FCM token rotation, keys and unopened payload cleanup. Register per capable online host using push-notifications-android-v1 and /v1/push-notifications/android-registration or its /remove path. Preserve derived secret, locale, away, level, mute, preview, sound and thread policy (F/push-notifications/use-push-notifications.ts:157–182,206–262, C/team-protocol/push-notifications-android-v1.ts:20–40). O/apps/auth-api/src/server/android-notification-relay.ts:50–93,175–188 sends sealed data. M/modules/android-notifications/android/src/main/java/run/openbot/mobile/notifications/OpenBotMessagingService.kt:15–77 handles process-absent receipt, unreadable payloads, grouping, avatars, sound and Expo handoff. Replace Expo routing with locked, scoped native intents. Keep ongoing updates distinct (W:1053,1079). **Unproven dependency** — M/app.config.js:4–14 permits a build without Firebase. A working new sender/project pairing needs confirmation and real delivery tests.

## 4. Gap and disposition table

| Area | Decision | Completion condition |
|---|---|---|
| M3E visual system, navigation, row anchors, carousel, gestures, accessibility and benchmarks | Reuse | Match OpenBot recordings and tests across presets and device classes. |
| Home, conversation, folder, profile, room, media, voice, browser and settings components | Adapt | Remove direct OpenBot model calls. Every action resolves to a supported OpenBot operation and real error state. |
| Session, trust, directory, peer, sync, durable cache, queue and approval semantics | New | Pass §3 differential and live-host tests. Keep official contracts as reference. |
| OpenBot-only nested screens, dashboard, library, workflow, admin, billing, vault, marketplace and desktop | New | Cover every applicable Appendix A entry in OpenBot components and exercise Appendix B actions. |
| Original avatars, settings previews, fork motion, color and gesture controls | Adapt | Reproduce seed, texture, timing, persistence and undo on independent agents. |
| Android notifications, audio, shares, widgets, quick actions, Wear and Auto | Adapt native pieces, new integration | Remove Expo dependencies at boundaries. Verify background, disconnected, locked and denied states. |
| OpenBot-specific account, relay, plugin backend, updater, phone bridge and fork engine | Exclude backend | Retain applicable UI through official OpenBot equivalents. Inventory unmatched actions before removing controls. No production OpenBot network, storage or credentials. |
| Fork engine-only DM context and rich UI generation preferences | Defer pending host support | Track as open customization gaps until an equivalent remote capability is confirmed or an explicit scope decision is made. Preserve display of received structured UI. |
| Apple-only module execution | Platform exclusion | Preserve Android alternatives and fallbacks identified in §2. |
| Distribution, provider callbacks and sender enrollment | Defer release | Verify rights, identity, signed install and real service integration. No Android parity waiver. |

## 5. Fluffy faces and customization

**Use official Bloub as the identity source.** O/package.json:43,826,947 pins 0.7.0 and a patch. L/package.json:43,524 lists the same catalog version but an older 0.6.4 patch entry. Resolve the exact upstream package and patch, confirm asset redistribution rights and record checksums before copying. Texture references alone do not verify licensed binaries.

- F/agents/model/plush/plush-assets.ts:16–41,50–66 loads 14 forme-*.webp bodies, fred-oeil0-x.webp, fred-oeil0-y.webp and boule.webp with tint and bounded caches. O/packages/brand/src/bloub-avatar.ts:11–78,94–148,161–181,231–283 excludes goutte from selection while retaining seeded compatibility. Cover cercle, galet, squircle, capsule, triangle, hexagone, nuage, carre, losange, pentagone, fantome, meduse and poulpe. Preserve named-shape mapping, ordered expressions, stable indexing, seed search and plush/flat encoding, ten hues and seven additional presets, explicit color over hue over seeded defaults. Avoid assigning every agent a single mascot.
- F/workspace/model/workspace-types.ts:329–350 records avatar URL, seed, hue and color. F/agents/components/agent-appearance-picker.tsx:86–192,253–266,340–380 provides preview, photo, style, silhouette, face, shuffle, color and reset. Preserve omitted versus null edits and the separate avatar save on create/edit. Show partial failures and retry only the failed step (F/agents/screens/add-agent-screen.tsx:31–47,69–71,107, edit-agent-screen.tsx:258–277,314–341,425–438). Include server shape, color and reset (LF/servers/components/server-appearance-picker.tsx:35–115), profile, channel and logo crop routes.
- O/packages/brand/src/bloub-avatar-motion.ts:7–23 maps idle, working, waiting, failed, responded, connecting and asleep to distinct expressions, rings, breath and swirl. The plush renderer has a separate mapping. Working and connecting use thinking, waiting uses notify, and failed and asleep have dedicated poses. Keep the 316-unit view box, 1.15 body scale, eye samples, thinking dots, sleep Zs and tint ramp (F/agents/model/plush/plush-felt.ts:21–43,283–287,345–416). Compare the fork’s 1.4 ColorOS scale separately (LF/agents/components/bloub-avatar.tsx:53–63). F/agents/model/plush/plush-frames.ts:38–55,208–274 defines 30 fps, six-second loops, transitions and stills. F/agents/components/bloub-avatar.tsx:167–228 handles focus, pause, offline desaturation and flat versus canvas rendering. Port the layered renderer with shared geometry and bounded, size-aware caches. Stop offscreen clocks. Compare fixed-time frames, simultaneous different moods and reduced-motion stills on rows, pins, headers, pickers, widgets and notifications (F/push-notifications/notification-avatars.ts:7–20,37–53).
- **Theme and chat.** Preserve fork preview tabs for theme, colors, backdrop and chat, text scale, alternate app icons, message colors and bubbles, chat background, thinking, subagents, memory changes, routine collapse and full visuals (LF/settings/screens/appearance-settings-screen.tsx:68–115,187–215,307,430–445). AMOLED and API 31+ wallpaper color are independent saved switches (LF/settings/model/theme-style.ts:4–28). Apply them through OpenBot tokens including sheets and composer. LF/settings/model/chat-backdrop.ts:9–54 supports none, scenes, photo or agent HTML, bubble data, undo and 10–100% strength with 55% default. Preserve original ownership and sandbox agent pages.
- **Size and movement.** LF/settings/model/avatar-size.ts:4–30 and LF/agents/components/bloub-avatar.tsx:48–64,147–173,223 specify ColorOS scaling at 80–130% in 5% steps, 100% default with slot constraints. LF/settings/model/motion.ts:4–30 and LF/settings/screens/animations-settings-screen.tsx:27–50 cover master, faces, composer resize, text reveal, search and ColorOS spring/glass/stretch/zoom. Composer resize is a stored preference without an independent row there. The fork defaults ColorOS on. Propose opt-in here to protect the required OpenBot default. System reduced motion must override effects. Preserve the theme sweep and optional glass header (LF/settings/components/theme-sweep.tsx:80–110, LF/chat/components/chat-header-coloros.tsx:52–63). L/apps/mobile/src/shared/motion/ColorOSMotionRoot.tsx:7–30 records black blur panels and a stuck scaled navigator with an ancestor target. Test interrupted zoom with menu and keyboard open and keep blur targets local.
- **Behavior.** LF/settings/screens/conversations-settings-screen.tsx:84–168 covers compact/full, swipe to question, threads, browser or off, pull for info, large files and photo quality. LF/settings/model/agent-defaults.ts:24–45 covers default/on/off for automation, new chat, quick acknowledgement and steering. Persist device choices locally, use server/account APIs for shared values and test restart, reset, rejection and identity changes. F/auth/api/mobile-auth.ts:531–591 covers follow-ups, chat color, profile and avatar.
- **Unresolved.** LF/local-engine/dm-context-section.tsx:1–18,78–101 and LF/local-engine/openbot-ui-setting.ts:1–15 depend on engine files for DM sharing in groups, rich replies and low/balanced/high usage. No matching remote setting was established in F/workspace/model/workspace-types.ts:377–1008. Never implement sharing through client-side transcript injection or label an inert switch functional.

## 6. Scaffold, package, signing and CI

- **Start clean.** Reuse D/settings.gradle.kts:17–18, D/build.gradle.kts:1–7 and D/app/build.gradle.kts:8–28,103–136,151–185 as the build reference. Keep :app, :benchmark and replace :protocol contents with OpenBot contracts and interoperability tests. Add a Wear application module. Pin AGP 8.13.0, Kotlin 2.2.21, Java 17, compile/target 36, phone min 26, Compose 1.9.0, Navigation 2.9.3 and Material3 1.4.0 with expressive opt-in during extraction. Validate new native libraries against that floor. Remove the English-only locale filter and reassess packaging exclusions. M/README.md:3–18 describes Expo CNG, so use its plugins, configuration and native modules as integration references.
- **Isolate identity.** Use an owner-controlled reverse-DNS namespace and application ID, pending owner selection. Keep .debug and .benchmark separate. Avoid bot.theme.nativeapp, run.openbot.mobile and run.openbot.local (D/app/build.gradle.kts:9–19, M/app.json:9,33, L/apps/mobile/app.json:9,26–27). Change launcher aliases, labels, authority prefixes, shortcuts, OAuth and verification callbacks, notifications, test filters, benchmark package query and constant, baseline profiles and update links (D/benchmark/src/main/AndroidManifest.xml:4, D/benchmark/src/main/kotlin/bot/OpenBot/nativeapp/benchmark/ChatOpenBenchmark.kt:90). Preserve QR payload parsing even with a separate launch scheme. Verify invite links, company, MCP and connector return allowlists with official app installed alongside. Never assume ownership of official HTTPS hosts.
- **Manifest.** D/app/src/main/AndroidManifest.xml:5–24,38–56,67–109 has OpenBot filters, microphone service, provider and permissions. Preserve backup exclusions, predictive back and RTL. Replace OpenBot intents and services. D/app/src/main/res/xml/network_security_config.xml:2–8 allows cleartext globally. Restrict to required development cases per C/mobile-connect.ts:112–118. Map permissions to actual features, preserve M/app.json:41–48 blocked broad media and overlay permissions, use scoped pickers, verify content-capture suppression and lock on return. Keep installer permission out of Play (D/app/src/play/AndroidManifest.xml:2).
- **Signing.** D/app/build.gradle.kts:30–101 uses a public debug key, optional release signing, R8/resource shrinking, separate arm64-v8a and armeabi-v7a APK builds, play, benchmark and profile variants. Create independent keys, namespaces and monotonic version codes. Keep signing material in protected release jobs, fail publication if missing, verify expected certificate, test same-key upgrade and remove temporary material. Check all supplied native ABIs on device and inspect the AAB since release defaults to arm64. M/wear/build.gradle:16–36 shares the phone ID, reserves codes from 100,000,000, uses its own namespace, minimum 30 and package-specific Firebase lookup. Align phone/watch signing and update that lookup together.
- **CI.** D/.github/workflows/android.yml:3–31,42–96,128–156,175–184 runs PR/manual builds, JVM tests, lint, instrumentation assembly, benchmark/profile compilation, bundle inspection and API 35 x86_64 emulator with animations and IME. Keep these jobs, replace OpenBot fixtures and hardcoded package names. Add route and workspace drift checks, host contract tests, no-OpenBot dependency and network checks, resource/locale and R8 checks. Keep release secrets away from PR builds. Test signed APK and Play upgrade separately. Compare O/.github/workflows/release-android-apk.yml:5–11,80–96 for the separation of staging and publishing. Do not reuse upstream publishing credentials.
- **Distribution hold.** D/LICENSE:1–5 names a required notice and commercial license condition. O/LICENSE:1–3 and O/NOTICE:1–15 identify PolyForm Noncommercial, attribution, commercial contact and third-party components. Preserve notices and review intended use, branding, fork changes, Bloub assets, dependencies and service access with the rights holders before distribution. No grant for a new package was verified here.

## 7. Delivery waves and smoke tests

Write failing fixture, interaction and accessibility tests before each slice. Record source commit, account role, host capabilities, OS, device, refresh rate, build, reproduction steps and before/after evidence. A deferred row stays open.

| Wave | Deliverable | Exit checkpoint |
|---|---|---|
| 0 · Feasibility | Parallel evidence for OpenBot motion, real Team peer, multi-face rendering and new package integrations | Pass §8 before committing to the port. Capture OpenBot recordings and frame traces with the same data used by the candidate. |
| 1 · Internal MVP | Identity, onboarding, QR/email, server switch, cache, home, pin carousel, agent chat, stream, send/stop/retry, approval, attachment round trip, original faces and notification tap | Fresh install → pair → open pinned row → stream → background → resume → decide → return to row → restart → revoke. Two servers with overlapping IDs must stay isolated. This is a test build only. |
| 2 · Daily conversations | Channels, tasks, threads, side questions, queues, selection and rich content, search, folders, hidden/deleted, read state, full media capture, shares, voice, browser and desktop | Interrupt a send and a transfer, switch networks, retry, deny mic/camera, open a protected file, rotate mid-call and recover. Test offline/read-only and simultaneous desktop edits. |
| 3 · Workspace | All agent/channel editors, usage, marketplace, library, dashboards, tables, routines, workflow versions/runs/editor and hosted/local server setup | Create and edit records, trigger a routine, inspect missed runs, restore a workflow version where supported and verify host state after reconnect. Test owner, member, restricted and older host. |
| 4 · Controls and personalization | Complete server-settings, connectors, providers, vault, transfer, billing, sessions, support, privacy, all fork-supported preferences, animations and new M3E pages | Use test accounts for purchases, transfers and provider returns. Exercise cancellation, failed save, two-step flows and lock. Restore preferences after restart and check every screen at large text, light/dark and RTL. |
| 5 · Companion and release | Full push policy, live updates, background refresh, widget families, Wear, Auto, launcher actions, translations, signed minified builds and update path | Cold/warm/killed process, token rotation, offline watch, Auto disconnect, locked widget tap, Play manifest and ABI inspection, signed upgrade and rollback rehearsal. Close both appendices with evidence or explicit decisions. |

**Device matrix.** Include minimum API 26, API 31 dynamic colors, gesture and three-button navigation, predictive-back devices on 34–36, an OEM 120 Hz phone and a 60 Hz reference, low-memory hardware and tablet/foldable split view. Exercise TalkBack, switch focus, 200% font, disabled animations, landscape, keyboard and permission denial. Include a physical FCM device, Wear 30+ and Android Auto host. An emulator alone cannot establish motion, microphone, notification or companion parity.

## 8. Go/no-go spike gate

Use stock f157072 host behavior as the interoperability oracle. OpenBot reference tests live under D/app/src/test/kotlin/bot/OpenBot/nativeapp and D/app/src/androidTest/kotlin/bot/OpenBot/nativeapp. Port ui/home/CarouselTest.kt:6–18, ui/common/BackMotionTest.kt:47–123, ui/common/RowAnchorsTest.kt:13–33, ChatBackTest.kt:34, ContainerBackTest.kt:34 and MotionTest.kt:113,171. Use O/scripts/team-webrtc-wire-parity-e2e.ts:396–410, O/scripts/mobile-native-team-transport-e2e.ts:783–881 and O/scripts/mobile-stream-reconcile-e2e.ts:3–18 as differential test references. None ran in this audit.

| Gate | Proposed pass evidence | Stop condition |
|---|---|---|
| Navigation and pins | Record both edges and cancel/commit at 10, 50 and 90% progress. Include re-grab, interrupted launch, open keyboard, pop overlay first, pinned/unpinned/channel, offscreen or removed target, reorder during stream, RTL and reduced motion. Compare frame overlays and final row bounds to reference within 1 dp. Test 249/250 dp/s and offsets just below/at 35%. | Wrong row, blank frame, jump, lost scroll, accidental send, changed settle or any unexplained visual deviation. |
| Performance and faces | On matched release-like builds replay 30 opens/flings per device with simultaneous animated pins and a long streaming Markdown history. Compare frame traces, p95 frame time and missed-frame fraction to repeated OpenBot baseline runs. Check every supported shape, face seed, photo fallback and mood at fixed timestamps. | Regression outside measured baseline variation, unbounded cache growth, clipped faces, stale mood or failed reduced motion. |
| Identity and transport | QR binding, email/company callbacks, direct, TURN and negotiated relay, private-network restriction, reconnect on network change, expired resume, revoke and logout. Compare captured sanitized operation outcomes with official client. | Wrong identity accepted, lost session isolation, duplicate mutation, unauthorized fallback, token in logs or dependence on OpenBot. |
| State and decisions | Reconcile 60 streamed chunks byte-for-byte across page overlap, duplicate/gap/reset, offline and restarted client. Answer allow, deny, scoped and stale requests, prompt, browser and vault independently. | Duplicate or missing content, reordered final history, incorrect scope, action after revocation or a second decision. |
| Files and real push | Verify upload/download digest, cancellation, corrupt transfer rejection, 10/100 MiB boundaries and set limit. Test sealed FCM to the proposed signed ID while killed, foreground, locked, muted, rotated and revoked. Confirm correct target, preview and avatar. | Integrity failure, exposed private data, wrong destination or unconfirmed sender support. |
| Completeness | Maintain mapping from each Appendix A and B entry plus Android integration and fork setting to Kotlin destination/action, supported states and test evidence. Independently review screen recordings, distribution rights and service approvals. | Any unexplained omission, unsupported fork behavior presented as complete, or unresolved distribution dependency blocks the corresponding claim. |

**Decision today.** Proceed only with the spike. Require recorded passes for the technical paths before scaling implementation. If a gate fails, isolate that boundary and repeat against the same fixtures. Keep the release blocked until the final ledger, permissions and service dependencies are resolved. No calendar estimate is supported by this static review.


## Appendix A · Screen and integration ledger

All 272 files under M/src/app at f157072 are below. This includes 239 page or redirect files, 32 layouts and one system intent handler. Paths are relative to M/src/app. The line points to the export or wrapper. The (app) group, index files and layouts follow Expo Router conventions. The right column names the destination or selected page and, where applicable, the implementation import without extension. Shared crop screens use M/src/shared/components/avatar-crop-screen. A route declaration alone gives no guarantee of Android eligibility.

| Router file and line | Screen, page or handler |
|---|---|
| `(app)/_layout.tsx:607` | `Stack · AuthenticatedLayout` |
| `(app)/add-agent/_layout.tsx:6` | `Stack · AddAgentLayout` |
| `(app)/add-agent/index.tsx:1` | `AddAgentScreen · F/agents/screens/add-agent-screen` |
| `(app)/add-agent/model-picker.tsx:1` | `AgentModelPickerScreen · F/agents/screens/agent-model-picker-screen` |
| `(app)/add-channel/_layout.tsx:6` | `Stack · AddChannelLayout` |
| `(app)/add-channel/agents.tsx:1` | `ChannelAgentPickerScreen · F/channels/screens/channel-agent-picker-screen` |
| `(app)/add-channel/index.tsx:2` | `ChannelFormScreen create · F/channels/screens/channel-form-screen` |
| `(app)/add-server/_layout.tsx:10` | `Stack · AddServerLayout` |
| `(app)/add-server/index.tsx:3` | `AddServerLinkScreen localServerPathname="/add-server/local" · F/servers/screens/add-server-link-screen` |
| `(app)/add-server/local.tsx:1` | `CreateLocalServerScreen · F/servers/screens/create-local-server-screen` |
| `(app)/add-server/scan.tsx:1` | `ScanInviteScreen · F/servers/screens/scan-invite-screen` |
| `(app)/agent-info/[agentId]/_layout.tsx:9` | `Stack · AgentInfoLayout` |
| `(app)/agent-info/[agentId]/advanced.tsx:2` | `EditAgentScreen page="advanced" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/appearance.tsx:2` | `EditAgentScreen page="appearance" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/backup-model-picker.tsx:2` | `EditAgentScreen page="backup-model-picker" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/backup-models.tsx:2` | `EditAgentScreen page="backup-models" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/browser-profile-agents.tsx:1` | `ServerBrowserProfileAgentsScreen · F/servers/screens/server-browser-profile-agents-screen` |
| `(app)/agent-info/[agentId]/browser-profile-edit.tsx:1` | `ServerBrowserProfileScreen · F/servers/screens/server-browser-profile-screen` |
| `(app)/agent-info/[agentId]/browser-profile-proxy.tsx:1` | `BrowserProfileProxyScreen · F/servers/screens/server-browser-proxy-screen` |
| `(app)/agent-info/[agentId]/browser-profile.tsx:1` | `AgentBrowserProfileScreen · F/agents/components/agent-browser-profile` |
| `(app)/agent-info/[agentId]/browser-profiles.tsx:1` | `AgentBrowserProfilesScreen · F/servers/screens/server-browser-profiles-screen` |
| `(app)/agent-info/[agentId]/browser-proxy.tsx:1` | `ServerBrowserProxyScreen · F/servers/screens/server-browser-proxy-screen` |
| `(app)/agent-info/[agentId]/crop-photo.tsx:1` | `AvatarCropScreen` |
| `(app)/agent-info/[agentId]/files.tsx:2` | `EditAgentScreen page="files" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/folder-browser.tsx:2` | `EditAgentScreen page="folder-browser" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/folders.tsx:2` | `EditAgentScreen page="folders" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/index.tsx:2` | `EditAgentScreen page="info" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/instructions.tsx:2` | `EditAgentScreen page="instructions" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/memories.tsx:2` | `EditAgentScreen page="memories" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/memory.tsx:2` | `EditAgentScreen page="memory" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/model-picker.tsx:1` | `AgentModelPickerScreen · F/agents/screens/agent-model-picker-screen` |
| `(app)/agent-info/[agentId]/notifications.tsx:1` | `NotificationsSettingsScreen · F/settings/screens/notifications-settings-screen` |
| `(app)/agent-info/[agentId]/permissions.tsx:2` | `EditAgentScreen page="permissions" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/publish.tsx:2` | `EditAgentScreen page="publish" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/routine.tsx:2` | `EditAgentScreen page="routine" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/routines.tsx:2` | `EditAgentScreen page="routines" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/runtime.tsx:2` | `EditAgentScreen page="runtime" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/skills.tsx:2` | `EditAgentScreen page="skills" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/tables.tsx:2` | `EditAgentScreen page="tables" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/usage.tsx:2` | `EditAgentScreen page="usage" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-info/[agentId]/voice.tsx:2` | `EditAgentScreen page="voice" · F/agents/screens/edit-agent-screen` |
| `(app)/agent-usage/[agentId].tsx:3` | `Redirect → agent-info/[agentId]/usage` |
| `(app)/browser/[agentId].tsx:1` | `BrowserScreen · F/browser/screens/browser-screen` |
| `(app)/browser-help/_layout.tsx:6` | `Stack · BrowserHelpLayout` |
| `(app)/browser-help/index.tsx:1` | `BrowserHelpScreen · F/browser/screens/browser-help-screen` |
| `(app)/browser-tabs/[agentId].tsx:1` | `BrowserTabsSheet · F/browser/screens/browser-tabs-sheet` |
| `(app)/channel/[channelId].tsx:1` | `ChannelChatScreen · F/channels/screens/channel-chat-screen` |
| `(app)/channel-actions/[channelId]/_layout.tsx:6` | `Stack · ChannelActionsLayout` |
| `(app)/channel-actions/[channelId]/index.tsx:1` | `ChannelActionsScreen · F/channels/screens/channel-actions-screen` |
| `(app)/channel-info/[channelId]/_layout.tsx:9` | `Stack · ChannelInfoLayout` |
| `(app)/channel-info/[channelId]/agents.tsx:1` | `ChannelAgentPickerScreen · F/channels/screens/channel-agent-picker-screen` |
| `(app)/channel-info/[channelId]/crop-photo.tsx:1` | `AvatarCropScreen` |
| `(app)/channel-info/[channelId]/folder-browser.tsx:2` | `ChannelFoldersScreen page="folder-browser" · F/channels/screens/channel-folders-screen` |
| `(app)/channel-info/[channelId]/folders.tsx:2` | `ChannelFoldersScreen page="folders" · F/channels/screens/channel-folders-screen` |
| `(app)/channel-info/[channelId]/index.tsx:1` | `ChannelFormScreen · F/channels/screens/channel-form-screen` |
| `(app)/channel-info/[channelId]/memories.tsx:2` | `ChannelRecordsScreen section="memories" · F/channels/screens/channel-records-screen` |
| `(app)/channel-info/[channelId]/memory.tsx:2` | `ChannelRecordsScreen section="memory" · F/channels/screens/channel-records-screen` |
| `(app)/channel-info/[channelId]/picture.tsx:1` | `ChannelPictureScreen · F/channels/screens/channel-picture-screen` |
| `(app)/channel-info/[channelId]/routine.tsx:2` | `ChannelRecordsScreen section="routine" · F/channels/screens/channel-records-screen` |
| `(app)/channel-info/[channelId]/routines.tsx:2` | `ChannelRecordsScreen section="routines" · F/channels/screens/channel-records-screen` |
| `(app)/chat/[agentId].tsx:1` | `AgentChatScreen · F/chat/screens/agent-chat-screen` |
| `(app)/code-preview/[previewId].tsx:1` | `CodePreviewScreen · F/chat/screens/code-preview-screen` |
| `(app)/connected.tsx:1` | `ConnectedRoute · F/agents/screens/connected-screen` |
| `(app)/context-usage/[agentId]/_layout.tsx:6` | `Stack · ContextUsageLayout` |
| `(app)/context-usage/[agentId]/index.tsx:1` | `ContextUsageScreen · F/chat/screens/context-usage-screen` |
| `(app)/deleted-chats.tsx:1` | `DeletedChatsScreen · F/channels/screens/deleted-chats-screen` |
| `(app)/extension-sign-in/_layout.tsx:6` | `Stack · ExtensionSignInLayout` |
| `(app)/extension-sign-in/index.tsx:1` | `ExtensionSignInScreen · F/auth/screens/extension-sign-in-screen` |
| `(app)/hidden-chats.tsx:1` | `HiddenChatsScreen · F/agents/screens/hidden-chats-screen` |
| `(app)/hosted-server/_layout.tsx:10` | `Stack · HostedServerLayout` |
| `(app)/hosted-server/index.tsx:1` | `HostedServerPlansScreen · F/servers/screens/hosted-server-plans-screen` |
| `(app)/hosted-server/join.tsx:3` | `AddServerLinkScreen scanHref="/hosted-server/scan" underHeader · F/servers/screens/add-server-link-screen` |
| `(app)/hosted-server/local.tsx:1` | `CreateLocalServerScreen · F/servers/screens/create-local-server-screen` |
| `(app)/hosted-server/offers.tsx:1` | `ServerPlansScreen · F/settings/screens/server-plans-screen` |
| `(app)/hosted-server/scan.tsx:3` | `ScanInviteScreen joinPath="/hosted-server/join" underHeader · F/servers/screens/scan-invite-screen` |
| `(app)/hosted-server/setup.tsx:1` | `HostedServerSetupScreen · F/servers/screens/hosted-server-setup-screen` |
| `(app)/image-gallery/[galleryId].tsx:1` | `ImageGalleryScreen · F/chat/screens/image-gallery-screen` |
| `(app)/install-agent/_layout.tsx:6` | `Stack · InstallAgentLayout` |
| `(app)/install-agent/index.tsx:1` | `AgentTemplateInstallScreen · F/links/screens/agent-template-install-screen` |
| `(app)/library-folders/_layout.tsx:3` | `Stack · LibraryFoldersLayout` |
| `(app)/library-folders/index.tsx:1` | `LibraryFoldersScreen · F/servers/screens/library-folders-screen` |
| `(app)/library-folders/name.tsx:1` | `LibraryFolderNameScreen · F/servers/screens/library-folders-screen` |
| `(app)/marketplace-listing/_layout.tsx:5` | `Stack · MarketplaceListingLayout` |
| `(app)/marketplace-listing/agents.tsx:1` | `MarketplaceSkillAgentsScreen · F/marketplace/screens/marketplace-skill-agents-screen` |
| `(app)/marketplace-listing/connect.tsx:1` | `MarketplaceAppConnectScreen · F/marketplace/screens/marketplace-app-connect-screen` |
| `(app)/marketplace-listing/index.tsx:1` | `MarketplaceListingScreen · F/marketplace/screens/marketplace-listing-screen` |
| `(app)/memory-changes/_layout.tsx:6` | `Stack · MemoryChangesLayout` |
| `(app)/memory-changes/index.tsx:1` | `MemoryChangesScreen · F/chat/screens/memory-changes-screen` |
| `(app)/message-actions.tsx:1` | `MessageActionsScreen · F/chat/screens/message-actions-screen` |
| `(app)/new-task/_layout.tsx:6` | `Stack · NewTaskLayout` |
| `(app)/new-task/index.tsx:1` | `NewTaskScreen · F/servers/screens/new-task-screen` |
| `(app)/pinned-messages/_layout.tsx:9` | `Stack · PinnedMessagesLayout` |
| `(app)/pinned-messages/index.tsx:1` | `PinnedMessagesScreen · F/chat/screens/pinned-messages-screen` |
| `(app)/plan-limits/_layout.tsx:6` | `Stack · PlanLimitsLayout` |
| `(app)/plan-limits/index.tsx:1` | `PlanLimitsScreen · F/servers/screens/plan-limits-screen` |
| `(app)/queued-messages/_layout.tsx:9` | `Stack · QueuedMessagesLayout` |
| `(app)/queued-messages/actions.tsx:1` | `QueuedMessageActionsScreen · F/chat/screens/queued-message-actions-screen` |
| `(app)/queued-messages/edit.tsx:1` | `QueuedMessageEditScreen · F/chat/screens/queued-message-edit-screen` |
| `(app)/queued-messages/index.tsx:1` | `QueuedMessagesScreen · F/chat/screens/queued-messages-screen` |
| `(app)/rate-app.tsx:1` | `RatingAskScreen · F/rating-ask/screens/rating-ask-screen` |
| `(app)/remote-desktop/[serverId].tsx:1` | `RemoteDesktopScreen · F/remote-desktop/screens/remote-desktop-screen` |
| `(app)/remote-desktop-help/_layout.tsx:6` | `Stack · RemoteDesktopHelpLayout` |
| `(app)/remote-desktop-help/index.tsx:1` | `RemoteDesktopHelpScreen · F/remote-desktop/screens/remote-desktop-help-screen` |
| `(app)/remote-desktop-stats/_layout.tsx:6` | `Stack · RemoteDesktopStatsLayout` |
| `(app)/remote-desktop-stats/index.tsx:1` | `RemoteDesktopStatsScreen · F/remote-desktop/screens/remote-desktop-stats-screen` |
| `(app)/section-form/_layout.tsx:6` | `Stack · SectionFormLayout` |
| `(app)/section-form/index.tsx:1` | `SectionFormScreen · F/agents/screens/section-form-screen` |
| `(app)/server-dashboard.tsx:1` | `ServerDashboardScreen · F/dashboard/screens/server-dashboard-screen` |
| `(app)/server-library.tsx:1` | `ServerLibraryScreen · F/servers/screens/server-library-screen` |
| `(app)/server-marketplace/index.tsx:1` | `MarketplaceScreen · F/marketplace/screens/marketplace-screen` |
| `(app)/server-routines/agent-routine.tsx:2` | `EditAgentScreen page="routine" · F/agents/screens/edit-agent-screen` |
| `(app)/server-routines/channel-routine.tsx:2` | `ChannelRecordsScreen section="routine" · F/channels/screens/channel-records-screen` |
| `(app)/server-routines/index.tsx:1` | `ServerRoutinesScreen · F/servers/screens/server-routines-screen` |
| `(app)/server-settings/_layout.tsx:9` | `Stack · ServerSettingsLayout` |
| `(app)/server-settings/acp-registry.tsx:1` | `ServerAcpRegistryScreen · F/servers/screens/server-acp-registry-screen` |
| `(app)/server-settings/agent-credit-limit.tsx:1` | `ServerAgentCreditLimitScreen · F/servers/screens/server-agent-credit-limit-screen` |
| `(app)/server-settings/agent-default.tsx:1` | `ServerAgentDefaultScreen · F/servers/screens/server-agent-default-screen` |
| `(app)/server-settings/agent-setting.tsx:1` | `ServerAgentSettingScreen · F/servers/screens/server-agent-setting-screen` |
| `(app)/server-settings/agents.tsx:1` | `ServerAgentsScreen · F/servers/screens/server-agents-screen` |
| `(app)/server-settings/audit.tsx:1` | `ServerAuditScreen · F/servers/screens/server-audit-screen` |
| `(app)/server-settings/browser-profile-agents.tsx:1` | `ServerBrowserProfileAgentsScreen · F/servers/screens/server-browser-profile-agents-screen` |
| `(app)/server-settings/browser-profile-proxy.tsx:1` | `BrowserProfileProxyScreen · F/servers/screens/server-browser-proxy-screen` |
| `(app)/server-settings/browser-profile.tsx:1` | `ServerBrowserProfileScreen · F/servers/screens/server-browser-profile-screen` |
| `(app)/server-settings/browser-profiles.tsx:1` | `ServerBrowserProfilesScreen · F/servers/screens/server-browser-profiles-screen` |
| `(app)/server-settings/browser-proxy.tsx:1` | `ServerBrowserProxyScreen · F/servers/screens/server-browser-proxy-screen` |
| `(app)/server-settings/connector.tsx:1` | `ServerConnectorScreen · F/servers/screens/server-connector-screen` |
| `(app)/server-settings/credits-move.tsx:1` | `MoveCreditsScreen · F/settings/screens/move-credits-screen` |
| `(app)/server-settings/crop-logo.tsx:1` | `AvatarCropScreen` |
| `(app)/server-settings/custom-agent.tsx:1` | `ServerCustomAgentScreen · F/servers/screens/server-custom-agent-screen` |
| `(app)/server-settings/custom-provider.tsx:1` | `ServerCustomProviderScreen · F/servers/screens/server-custom-provider-screen` |
| `(app)/server-settings/github-repositories.tsx:1` | `ServerGitHubRepositoriesScreen · F/servers/screens/server-github-repositories-screen` |
| `(app)/server-settings/google-apps-limit.tsx:1` | `ServerGoogleAppsLimitScreen · F/servers/screens/server-google-apps-limit-screen` |
| `(app)/server-settings/google-apps.tsx:1` | `ServerGoogleAppsScreen · F/servers/screens/server-google-apps-screen` |
| `(app)/server-settings/import-guide.tsx:1` | `ServerImportGuideScreen · F/servers/screens/server-import-guide-screen` |
| `(app)/server-settings/import.tsx:1` | `ServerImportScreen · F/servers/screens/server-import-screen` |
| `(app)/server-settings/index.tsx:1` | `ServerSettingsScreen · F/servers/screens/server-settings-screen` |
| `(app)/server-settings/invite.tsx:1` | `ServerInviteScreen · F/servers/screens/server-invite-screen` |
| `(app)/server-settings/logo.tsx:1` | `ServerLogoScreen · F/servers/screens/server-logo-screen` |
| `(app)/server-settings/mcp-server-agents.tsx:1` | `ServerMcpServerAgentsScreen · F/servers/screens/server-mcp-server-agents-screen` |
| `(app)/server-settings/mcp-server.tsx:1` | `ServerMcpServerScreen · F/servers/screens/server-mcp-server-screen` |
| `(app)/server-settings/member-roles.tsx:1` | `ServerMemberRolesScreen · F/servers/screens/server-member-roles-screen` |
| `(app)/server-settings/member.tsx:1` | `ServerMemberScreen · F/servers/screens/server-member-screen` |
| `(app)/server-settings/members.tsx:1` | `ServerMembersScreen · F/servers/screens/server-members-screen` |
| `(app)/server-settings/openbot-mcp-activity.tsx:1` | `ServerOpenBotMcpActivityScreen · F/servers/screens/server-openbot-mcp-detail-screens` |
| `(app)/server-settings/openbot-mcp-agents.tsx:1` | `ServerOpenBotMcpAgentsScreen · F/servers/screens/server-openbot-mcp-new-screens` |
| `(app)/server-settings/openbot-mcp-connect.tsx:1` | `ServerOpenBotMcpConnectScreen · F/servers/screens/server-openbot-mcp-detail-screens` |
| `(app)/server-settings/openbot-mcp-connection.tsx:1` | `ServerOpenBotMcpConnectionScreen · F/servers/screens/server-openbot-mcp-detail-screens` |
| `(app)/server-settings/openbot-mcp-created.tsx:1` | `ServerOpenBotMcpCreatedScreen · F/servers/screens/server-openbot-mcp-new-screens` |
| `(app)/server-settings/openbot-mcp-link-confirm.tsx:1` | `ServerOpenBotMcpLinkConfirmScreen · F/servers/screens/server-openbot-mcp-link-screens` |
| `(app)/server-settings/openbot-mcp-link.tsx:1` | `ServerOpenBotMcpLinkScreen · F/servers/screens/server-openbot-mcp-link-screens` |
| `(app)/server-settings/openbot-mcp-new.tsx:1` | `ServerOpenBotMcpNewScreen · F/servers/screens/server-openbot-mcp-new-screens` |
| `(app)/server-settings/openbot-mcp-permissions.tsx:1` | `ServerOpenBotMcpPermissionsScreen · F/servers/screens/server-openbot-mcp-new-screens` |
| `(app)/server-settings/openbot-mcp.tsx:1` | `ServerOpenBotMcpScreen · F/servers/screens/server-openbot-mcp-screen` |
| `(app)/server-settings/owner-transfer.tsx:1` | `ServerOwnerTransferScreen · F/servers/screens/server-owner-transfer-screen` |
| `(app)/server-settings/provider-account.tsx:1` | `ServerProviderAccountScreen · F/servers/screens/server-provider-account-screen` |
| `(app)/server-settings/provider-environment.tsx:1` | `ServerProviderEnvironmentScreen · F/servers/screens/server-provider-environment-screen` |
| `(app)/server-settings/provider-key.tsx:1` | `ServerProviderKeyScreen · F/servers/screens/server-provider-key-screen` |
| `(app)/server-settings/provider-models.tsx:1` | `ServerProviderModelsScreen · F/servers/screens/server-provider-models-screen` |
| `(app)/server-settings/provider-sign-in.tsx:1` | `ServerProviderSignInScreen · F/servers/screens/server-provider-sign-in-screen` |
| `(app)/server-settings/provider.tsx:1` | `ServerProviderScreen · F/servers/screens/server-provider-screen` |
| `(app)/server-settings/providers.tsx:1` | `ServerProvidersScreen · F/servers/screens/server-providers-screen` |
| `(app)/server-settings/role-agents.tsx:1` | `ServerRoleAgentsScreen · F/servers/screens/server-role-agents-screen` |
| `(app)/server-settings/role-name.tsx:1` | `ServerRoleNameScreen · F/servers/screens/server-role-name-screen` |
| `(app)/server-settings/role.tsx:1` | `ServerRoleScreen · F/servers/screens/server-role-screen` |
| `(app)/server-settings/roles.tsx:1` | `ServerRolesScreen · F/servers/screens/server-roles-screen` |
| `(app)/server-settings/signal-home.tsx:1` | `ServerSignalHomeScreen · F/servers/screens/server-signal-home-screen` |
| `(app)/server-settings/sites.tsx:1` | `ServerSitesScreen · F/servers/screens/server-sites-screen` |
| `(app)/server-settings/storage-files.tsx:1` | `ServerStorageFilesScreen · F/servers/screens/server-storage-screen` |
| `(app)/server-settings/storage.tsx:1` | `ServerStorageScreen · F/servers/screens/server-storage-screen` |
| `(app)/server-settings/timezone.tsx:1` | `ServerTimezoneScreen · F/servers/screens/server-timezone-screen` |
| `(app)/server-settings/transfer-copy.tsx:1` | `ServerTransferCopyScreen · F/servers/screens/server-transfer-copy-screen` |
| `(app)/server-settings/transfer-export.tsx:1` | `ServerTransferExportScreen · F/servers/screens/server-transfer-export-screen` |
| `(app)/server-settings/transfer-import.tsx:1` | `ServerTransferImportScreen · F/servers/screens/server-transfer-import-screen` |
| `(app)/server-settings/transfer.tsx:1` | `ServerTransferScreen · F/servers/screens/server-transfer-screen` |
| `(app)/server-settings/updates.tsx:1` | `ServerUpdatesScreen · F/servers/screens/server-updates-screen` |
| `(app)/server-settings/vault-item-agents.tsx:1` | `ServerVaultAgentsScreen · F/servers/screens/server-vault-agents-screen` |
| `(app)/server-settings/vault-item.tsx:1` | `ServerVaultItemScreen · F/servers/screens/server-vault-item-screen` |
| `(app)/server-settings/vault-two-step-check.tsx:1` | `ServerVaultTwoStepCheckScreen · F/servers/screens/server-vault-two-step-screen` |
| `(app)/server-settings/vault-two-step-scan.tsx:1` | `ServerVaultTwoStepScanScreen · F/servers/screens/server-vault-two-step-scan-screen` |
| `(app)/server-settings/vault-two-step.tsx:1` | `ServerVaultTwoStepScreen · F/servers/screens/server-vault-two-step-screen` |
| `(app)/server-settings/vault.tsx:1` | `ServerVaultScreen · F/servers/screens/server-vault-screen` |
| `(app)/server-settings/voice-model.tsx:1` | `ServerVoiceModelScreen · F/servers/screens/server-voice-model-screen` |
| `(app)/server-settings/whatsapp-contact.tsx:1` | `ServerWhatsAppContactScreen · F/servers/screens/server-whatsapp-contact-screen` |
| `(app)/server-settings/whatsapp-group.tsx:1` | `ServerWhatsAppGroupScreen · F/servers/screens/server-whatsapp-group-screen` |
| `(app)/server-settings/whatsapp-link.tsx:1` | `ServerWhatsAppLinkScreen · F/servers/screens/server-whatsapp-link-screen` |
| `(app)/server-tasks.tsx:1` | `ServerTasksScreen · F/servers/screens/server-tasks-screen` |
| `(app)/server-usage/index.tsx:1` | `ServerUsageScreen · F/servers/screens/server-usage-screen` |
| `(app)/server-workflows/github-events.tsx:1` | `WorkflowGitHubEventsScreen · F/workflows/screens/workflow-github-events-screen` |
| `(app)/server-workflows/index.tsx:1` | `WorkflowsScreen · F/workflows/screens/workflows-screen` |
| `(app)/server-workflows/run.tsx:1` | `WorkflowRunScreen · F/workflows/screens/workflow-run-screen` |
| `(app)/server-workflows/runs.tsx:1` | `WorkflowRunsScreen · F/workflows/screens/workflow-runs-screen` |
| `(app)/server-workflows/version.tsx:1` | `WorkflowVersionScreen · F/workflows/screens/workflow-version-screen` |
| `(app)/server-workflows/versions.tsx:1` | `WorkflowVersionsScreen · F/workflows/screens/workflow-versions-screen` |
| `(app)/server-workflows/workflow.tsx:1` | `WorkflowScreen · F/workflows/screens/workflow-screen` |
| `(app)/settings/_layout.tsx:10` | `Stack · SettingsLayout` |
| `(app)/settings/about.tsx:1` | `AboutSettingsScreen · F/settings/screens/about-settings-screen` |
| `(app)/settings/animations.tsx:1` | `AnimationsSettingsScreen · F/settings/screens/animations-settings-screen` |
| `(app)/settings/app-icon.tsx:1` | `AppIconSettingsScreen · F/settings/screens/app-icon-settings-screen` |
| `(app)/settings/app-lock-pin.tsx:1` | `AppLockPinScreen · F/app-lock/screens/app-lock-pin-screen` |
| `(app)/settings/app-lock.tsx:1` | `AppLockSettingsScreen · F/app-lock/screens/app-lock-settings-screen` |
| `(app)/settings/appearance.tsx:1` | `AppearanceSettingsScreen · F/settings/screens/appearance-settings-screen` |
| `(app)/settings/billing.tsx:1` | `BillingSettingsScreen · F/settings/screens/billing-settings-screen` |
| `(app)/settings/conversations.tsx:1` | `ConversationsSettingsScreen · F/settings/screens/conversations-settings-screen` |
| `(app)/settings/credits-activity.tsx:1` | `CreditActivityScreen · F/settings/screens/credit-activity-screen` |
| `(app)/settings/credits-balances.tsx:3` | `CreditsSettingsScreen balancesOnly · F/settings/screens/credits-settings-screen` |
| `(app)/settings/credits-buy.tsx:1` | `CreditsBuyScreen · F/settings/screens/credits-buy-screen` |
| `(app)/settings/credits-move.tsx:1` | `MoveCreditsScreen · F/settings/screens/move-credits-screen` |
| `(app)/settings/credits.tsx:1` | `CreditsSettingsScreen · F/settings/screens/credits-settings-screen` |
| `(app)/settings/crop-photo.tsx:1` | `AvatarCropScreen` |
| `(app)/settings/elevenlabs-key.tsx:1` | `ElevenLabsKeyScreen · F/voice/screens/elevenlabs-key-screen` |
| `(app)/settings/elevenlabs.tsx:1` | `ElevenLabsSetupScreen · F/voice/screens/elevenlabs-setup-screen` |
| `(app)/settings/groq.tsx:1` | `GroqSetupScreen · F/voice/screens/groq-setup-screen` |
| `(app)/settings/haptics.tsx:1` | `HapticsSettingsScreen · F/settings/screens/haptics-settings-screen` |
| `(app)/settings/hidden-chats.tsx:1` | `HiddenChatsScreen · F/agents/screens/hidden-chats-screen` |
| `(app)/settings/index.tsx:1` | `SettingsScreen · F/settings/screens/settings-screen` |
| `(app)/settings/invite.tsx:1` | `InviteFriendsScreen · F/settings/screens/invite-friends-screen` |
| `(app)/settings/language.tsx:1` | `LanguageSettingsScreen · F/settings/screens/language-settings-screen` |
| `(app)/settings/notification-exception.tsx:1` | `NotificationExceptionScreen · F/settings/screens/notification-exception-screen` |
| `(app)/settings/notification-sound.tsx:1` | `NotificationSoundScreen · F/settings/screens/notification-sound-screen` |
| `(app)/settings/notifications.tsx:1` | `NotificationsSettingsScreen · F/settings/screens/notifications-settings-screen` |
| `(app)/settings/privacy.tsx:1` | `PrivacySettingsScreen · F/settings/screens/privacy-settings-screen` |
| `(app)/settings/proactivity-edit.tsx:1` | `EditFollowUpScreen · F/servers/screens/follow-ups-screen` |
| `(app)/settings/proactivity-options.tsx:1` | `FollowUpSettingsScreen · F/servers/screens/follow-ups-screen` |
| `(app)/settings/proactivity-sources.tsx:1` | `FollowUpSourcesScreen · F/servers/screens/follow-ups-screen` |
| `(app)/settings/proactivity.tsx:1` | `FollowUpsScreen · F/servers/screens/follow-ups-screen` |
| `(app)/settings/profile.tsx:1` | `ProfileSettingsScreen · F/settings/screens/profile-settings-screen` |
| `(app)/settings/quick-actions.tsx:1` | `QuickActionsSettingsScreen · F/quick-actions/screens/quick-actions-settings-screen` |
| `(app)/settings/server-plans.tsx:1` | `ServerPlansScreen · F/settings/screens/server-plans-screen` |
| `(app)/settings/sessions.tsx:1` | `AccountSessionsScreen · F/settings/screens/account-sessions-screen` |
| `(app)/settings/shortcut-agent.tsx:1` | `ShortcutAgentPickerScreen · F/shortcuts/screens/shortcut-agent-picker-screen` |
| `(app)/settings/shortcuts.tsx:1` | `ShortcutsSettingsScreen · F/shortcuts/screens/shortcuts-settings-screen` |
| `(app)/settings/support-log.tsx:1` | `SupportLogScreen · F/settings/screens/support-log-screen` |
| `(app)/settings/support.tsx:1` | `SupportSettingsScreen · F/settings/screens/support-settings-screen` |
| `(app)/settings/voice-carplay.tsx:1` | `VoiceCarPlayScreen · F/voice/screens/voice-carplay-screen` |
| `(app)/settings/voice-choice.tsx:1` | `VoiceChoiceScreen · F/voice/screens/voice-choice-screen` |
| `(app)/settings/voice-languages.tsx:1` | `VoiceLanguagesScreen · F/voice/screens/voice-languages-screen` |
| `(app)/settings/voice-model-setup.tsx:1` | `VoiceModelSetupScreen · F/voice/screens/voice-model-setup-screen` |
| `(app)/settings/voice-models.tsx:1` | `VoiceModelsScreen · F/voice/screens/voice-models-screen` |
| `(app)/settings/voice-profile.tsx:1` | `VoiceProfileScreen · F/voice/screens/voice-profile-screen` |
| `(app)/settings/voice-server.tsx:1` | `VoiceServerScreen · F/voice/screens/voice-server-screen` |
| `(app)/settings/voice.tsx:1` | `VoiceSettingsScreen · F/voice/screens/voice-settings-screen` |
| `(app)/settings/widget-rename.tsx:1` | `CustomWidgetRenameScreen · F/custom-widgets/screens/custom-widget-rename-screen` |
| `(app)/settings/widget-sizes.tsx:1` | `CustomWidgetSizesScreen · F/custom-widgets/screens/custom-widget-sizes-screen` |
| `(app)/settings/widget-template.tsx:1` | `CustomWidgetTemplateScreen · F/custom-widgets/screens/custom-widget-template-screen` |
| `(app)/settings/widget.tsx:1` | `CustomWidgetScreen · F/custom-widgets/screens/custom-widget-screen` |
| `(app)/settings/widgets.tsx:1` | `CustomWidgetsScreen · F/custom-widgets/screens/custom-widgets-screen` |
| `(app)/share/_layout.tsx:6` | `Stack · ShareLayout` |
| `(app)/share/index.tsx:1` | `ShareScreen · F/share/screens/share-screen` |
| `(app)/side-question/[agentId].tsx:1` | `SideQuestionScreen · F/chat/screens/side-question-screen` |
| `(app)/subagent/_layout.tsx:6` | `Stack · SubagentLayout` |
| `(app)/subagent/detail.tsx:1` | `SubagentScreen · F/chat/screens/subagent-screen` |
| `(app)/subagent/index.tsx:1` | `SubagentsScreen · F/chat/screens/subagent-screen` |
| `(app)/task/[taskId].tsx:1` | `AgentTaskScreen · F/servers/screens/agent-task-screen` |
| `(app)/thread-rename/_layout.tsx:6` | `Stack · ThreadRenameLayout` |
| `(app)/thread-rename/index.tsx:1` | `ThreadRenameScreen · F/servers/screens/thread-rename-screen` |
| `(app)/turn-thinking/_layout.tsx:6` | `Stack · TurnThinkingLayout` |
| `(app)/turn-thinking/index.tsx:1` | `TurnThinkingScreen · F/chat/screens/turn-thinking-screen` |
| `(app)/vault-request/_layout.tsx:5` | `Stack · VaultRequestLayout` |
| `(app)/vault-request/index.tsx:1` | `VaultRequestScreen · F/chat/screens/vault-request-screen` |
| `(app)/workflow-editor/_layout.tsx:11` | `Stack · WorkflowEditorLayout` |
| `(app)/workflow-editor/add/_layout.tsx:6` | `Stack · WorkflowAddStepLayout` |
| `(app)/workflow-editor/add/index.tsx:1` | `WorkflowAddStepScreen · F/workflows/screens/workflow-add-step-screen` |
| `(app)/workflow-editor/github-pick.tsx:1` | `WorkflowGitHubPickScreen · F/workflows/screens/workflow-github-pick-screen` |
| `(app)/workflow-editor/index.tsx:1` | `WorkflowEditorScreen · F/workflows/screens/workflow-editor-screen` |
| `(app)/workflow-editor/step.tsx:1` | `WorkflowStepScreen · F/workflows/screens/workflow-step-screen` |
| `(app)/workflow-editor/trigger.tsx:1` | `WorkflowTriggerScreen · F/workflows/screens/workflow-trigger-screen` |
| `+native-intent.tsx:12` | `redirectSystemPath` |
| `_layout.tsx:232` | `Stack · RootLayout` |
| `incoming-link.tsx:1` | `IncomingLinkScreen · F/links/screens/incoming-link-screen` |
| `incoming-share.tsx:1` | `IncomingShareScreen · F/share/screens/incoming-share-screen` |
| `index.tsx:1` | `SignInScreen · F/auth/screens/sign-in-screen` |
| `scan-qr-code.tsx:1` | `ScanQrCodeScreen · F/auth/screens/scan-qr-code-screen` |

### Native module index

Each M/modules package with an Android source directory has a representative entry here. Check registration and lifecycle alongside each user-facing route.

- `M/modules/android-notifications/android/src/main/java/run/openbot/mobile/notifications/LiveUpdatesModule.kt:8`
- `M/modules/app-icon/android/src/main/java/run/openbot/appicon/AppIconModule.kt:27`
- `M/modules/app-lock/android/src/main/java/run/openbot/applock/AppLockModule.kt:34`
- `M/modules/browser-keys/android/src/main/java/run/openbot/browserkeys/BrowserKeysModule.kt:81`
- `M/modules/car-play/android/src/main/java/run/openbot/car/AndroidAutoModule.kt:11`
- `M/modules/composer-paste/android/src/main/java/run/openbot/composerpaste/ComposerPasteModule.kt:202`
- `M/modules/content-capture/android/src/main/java/run/openbot/contentcapture/ContentCapturePackage.kt:13`
- `M/modules/quick-actions/android/src/main/java/run/openbot/quickactions/QuickActionsModule.kt:29`
- `M/modules/remote-viewer-proxy/android/src/main/java/run/openbot/remoteviewerproxy/RemoteViewerProxyModule.kt:680`
- `M/modules/share-files/android/src/main/java/run/openbot/sharefiles/ShareFilesModule.kt:17`
- `M/modules/speech/android/src/main/java/run/openbot/speech/SpeechModule.kt:100`
- `M/modules/theme-snapshot/android/src/main/java/run/openbot/themesnapshot/ThemeSnapshotModule.kt:24`
- `M/modules/watch/android/src/main/java/run/openbot/watch/WatchModule.kt:9`

## Appendix B · Workspace behavior ledger

F/workspace/model/workspace-types.ts:377–1009 declares 512 top-level fields in MobileWorkspaceContextValue. These include state, capability queries and actions. They are not 512 separate RPCs. Each number below is a declaration line in that file. Use these exact names to trace implementations and to distinguish a hidden action from an unsupported or read-only one. Compare capability checks at lines 1023–1159. Auth, device services and app preferences also require the checks above.

- `378 browserViewSupport` · `379 openBrowserView` · `384 controlBrowserTab` · `385 answerBrowserPermission` · `386 answerBrowserHttpSignIn` · `387 respondToApproval` · `388 readsWholeApprovals` · `389 allowsApprovalForRequest` · `390 readWholeApproval` · `391 respondToBrowserTakeover` · `395 respondToBrowserSecret` · `396 sidebarByServer` · `397 mutateSidebarLayout` · `398 moveSidebarChat`
- `402 loadQueue` · `403 canEditQueue` · `404 loadAgentUsageLimits` · `405 canReadAgentUsageLimits` · `406 canReadModelSteering` · `407 canRetryMessage` · `408 canDeleteMessages` · `409 canMarkUnreadFrom` · `410 attachmentSupport` · `411 changeQueue` · `417 editQueue` · `418 setMessageReaction` · `419 deleteMessage` · `420 interruptTurn` · `421 retryTurn` · `422 channelStore` · `423 syncCollections` · `424 servers` · `425 reorderServers`
- `426 memberCountByServer` · `427 teamDirectory` · `428 serverDirectoryState` · `429 serverDirectoryError` · `430 agents` · `431 activeServer` · `432 activeAgents` · `433 hiddenAgents` · `434 pinnedAgentIds` · `435 pinnedChannelIds` · `436 hiddenChannelIds` · `437 hideChannel` · `438 unhideChannel` · `439 toggleChannelPin` · `440 setChatPins` · `441 readChatPins` · `442 folderPinsByServer` · `443 toggleChatFolderPin` · `444 pinnedWorkflowIds` · `445 toggleWorkflowPin` · `446 reconcileWorkflowPins` · `447 collapsedSectionIds` · `448 toggleSectionCollapsed` · `449 conversationStore`
- `450 liveState` · `451 agentRecords` · `452 selectServer` · `453 leaveServer` · `454 removeServer` · `455 setServerHidden` · `456 refreshServers` · `457 refreshServer` · `458 reconnectServer` · `459 hostedServerStarting` · `460 knownServerChecks` · `461 canEditServerIdentity` · `462 canEditServerAppearance` · `463 canSendNotifications` · `464 canSetAgentNotificationLevel` · `465 loadAgentNotificationLevels` · `466 setAgentNotificationLevel` · `470 setOwnServerNotificationLevel`
- `474 canSetNotificationRules` · `475 canSetOnlyMyAgents` · `476 loadNotificationRules` · `477 setNotificationDefaults` · `478 setNotificationException` · `479 removeNotificationException` · `483 updateServerIdentity` · `487 setServerAppearance` · `488 canRotateServerKey` · `489 canTransferOwnership` · `490 rotateServerKey` · `491 reloadServerList` · `492 canCreateLocalServers` · `493 listLocalServers` · `494 createLocalServer` · `495 localServerKind` · `496 deleteLocalServer` · `497 canRestartServerItself`
- `498 restartServerItself` · `499 canManageServerTimezone` · `500 loadServerTimezone` · `501 setServerTimezone` · `502 canManageServerTurnLimits` · `503 loadServerTurnLimits` · `504 setServerTurnLimits` · `505 canManageServerAgentLimit` · `506 loadServerAgentLimit` · `507 setServerAgentLimit` · `508 canManageServerVoiceModel` · `509 canManageServerSignalHome` · `510 servesServerSignalHome` · `511 loadServerSignalHome` · `512 setServerSignalHome` · `513 loadServerVoiceModel` · `514 changeServerVoiceModel` · `515 canManageAgentMemoryLimit` · `516 loadAgentMemoryLimit` · `517 setAgentMemoryLimit` · `518 canManageMediaApprovalCredits` · `519 loadMediaApprovalCredits` · `520 setMediaApprovalCredits`
- `524 canManageGoogleAppsUsage` · `525 loadGoogleAppsUsage` · `526 setGoogleAppsLimit` · `527 canChooseCreditAsks` · `528 canRetryTurn` · `529 canRetryTurnOnModel` · `530 loadCreditAsksMuted` · `531 setCreditAsksMuted` · `532 canManageMemoryReview` · `533 loadMemoryReview` · `534 setMemoryReview` · `535 canManageSkillLearning` · `536 loadSkillLearning` · `537 setSkillLearning` · `538 canManageBrowsingMemory` · `539 loadBrowsingMemory` · `540 setBrowsingMemory` · `541 canManageRemoteChatContent` · `542 servesRemoteChatContent` · `543 predatesRemoteChatContent` · `544 loadRemoteChatContent` · `545 setRemoteChatContent`
- `546 canManageServerPersonality` · `547 servesServerPersonality` · `548 loadServerPersonality` · `549 setServerPersonality` · `550 canManageServerSharedInstructions` · `551 loadServerSharedInstructions` · `552 setServerSharedInstructions` · `556 canManageServerRoles` · `557 hasAgentAccessLimits` · `558 loadServerRoles` · `559 setServerRoles` · `560 canReadServerAudit` · `561 loadServerAuditLog` · `562 canManageConnectors` · `563 canManageOnePasswordConnector` · `564 canManageBitwardenConnector` · `565 canManageWhatsAppConnector` · `566 canManagePasswordManagers` · `567 canManageVault` · `568 canSaveVaultRequest` · `569 canImportVault`
- `570 canImportAgents` · `571 canTransferServer` · `572 canManageVaultApiKeys` · `573 canManageVaultTwoStep` · `574 canManageBrowserProfiles` · `575 canManageBrowserProxies` · `576 githubConnector` · `577 disconnectGitHubAccount` · `578 loadGitHubRepositories` · `579 loadOnePasswordConnector` · `580 connectOnePassword` · `581 disconnectOnePassword` · `582 loadBitwardenConnector` · `583 connectBitwarden` · `584 disconnectBitwarden` · `585 loadPasswordManagers` · `586 connectPasswordManager` · `587 cancelPasswordManager` · `588 disconnectPasswordManager` · `589 loadVault` · `590 loadVaultCodes` · `591 saveVaultItem` · `592 deleteVaultItem` · `593 importVaultCsv`
- `594 checkAgentExport` · `595 stageAgentImport` · `600 applyAgentImport` · `601 discardAgentImport` · `602 loadInstanceTransferSummary` · `603 downloadInstanceTransfer` · `604 stageInstanceTransfer` · `609 stageInstanceTransferFile` · `614 applyInstanceTransfer` · `615 discardInstanceTransfer` · `616 loadBrowserProfiles` · `617 createBrowserProfile`
- `618 updateBrowserProfile` · `619 clearBrowserData` · `620 deleteBrowserProfile` · `621 loadAgentBrowserProfile` · `622 updateAgentBrowserProfile` · `623 loadBrowserProxies` · `624 saveBrowserProxy` · `625 deleteBrowserProxy` · `626 setBrowserProfileProxy` · `627 loadMessagingConnections` · `628 connectMessaging` · `629 completeMessagingInstall` · `633 reconnectMessaging` · `634 disconnectMessaging` · `635 setMessagingEnabled` · `636 addMessagingOrchestrator` · `640 loadWhatsAppConnector` · `641 startWhatsAppLink`
- `642 loadWhatsAppLinkState` · `643 cancelWhatsAppLink` · `644 disconnectWhatsAppNumber` · `645 reconnectWhatsAppNumber` · `646 setWhatsAppEnabled` · `647 addWhatsAppOrchestrator` · `648 loadWhatsAppGroups` · `649 addWhatsAppSender` · `650 removeWhatsAppSender` · `651 answerWhatsAppRequest` · `652 setWhatsAppOwnNumber` · `653 setWhatsAppWorkingMessage` · `654 setWhatsAppStatusReactions` · `655 setWhatsAppSenderReadOnly` · `656 setWhatsAppGroupEveryMessage` · `657 serverUpdateAccess` · `658 canReadServerRelease` · `659 canSetServerEarlyAccess` · `660 loadServerUpdate` · `661 checkServerUpdate` · `662 startServerUpdate`
- `667 cancelServerUpdate` · `668 setServerUpdateSettings` · `669 loadServerEarlyAccess` · `670 setServerEarlyAccess` · `671 loadServerRelease` · `672 checkServerRelease` · `673 canViewHostedSites` · `674 canDeleteHostedSites` · `675 loadHostedSites` · `676 deleteHostedSite` · `677 canManageProviders` · `678 providerAdmin` · `679 canManageOpenBotMcp` · `680 manageOpenBotMcp` · `681 canManageMcpServers` · `682 listMcpServers` · `683 saveMcpServer` · `684 removeMcpServer` · `685 setMcpServerEnabled` · `686 testMcpServer` · `687 canRelayMcpSignIn` · `688 macAppsUnavailable` · `689 hostLoadsPluginCatalog`
- `690 canEditUiBlockPreview` · `691 mcpSignInRelay` · `692 listMcpSignIns` · `693 signOutMcpServer` · `694 canManageMcpAccess` · `695 loadMcpAccess` · `696 setMcpAccess` · `697 addRemoteServer` · `698 createAgent` · `699 updateAgent` · `700 setAgentAvatar` · `701 loadAgentAvatar` · `702 deleteAgent` · `703 duplicateAgent` · `704 saveAgentMemory` · `705 deleteAgentMemory` · `706 createAgentRoutine` · `707 updateAgentRoutine` · `708 deleteAgentRoutine` · `709 testAgentRoutine` · `710 canManageEvents` · `711 canManageMissedRuns` · `712 canUseOnceRoutines` · `713 canManageRoutineResults`
- `714 canManageRoutineCheckScripts` · `715 loadRoutineCheckScripts` · `716 removeRoutineCheckScript` · `717 canGiveWebhookSecretToAgent` · `718 loadRoutineResultOptions` · `719 loadRoutineResultDestination` · `723 setRoutineResultDestination` · `727 listEventRoutines` · `728 saveEventRoutine` · `729 deleteEventRoutine` · `730 testEventRoutine` · `731 rotateEventRoutineSecret` · `732 giveEventRoutineSecretToAgent` · `733 listEventActivity` · `734 loadAgentModels` · `735 loadAgentMemorySelection` · `736 setAgentMemoryInclusion`
- `740 loadAgentMemories` · `741 loadAgentRoutines` · `742 loadOnceAgentRoutines` · `743 loadRoutineCalendar` · `749 loadCompactRoutineCalendar` · `750 loadAgentAnalytics` · `751 loadHostAnalytics` · `752 loadAgentSkills` · `753 canManageAgentSkills` · `754 installAgentSkill` · `755 setAgentSkillEnabled` · `756 uninstallAgentSkill` · `757 loadAgentStorage` · `758 canReadServerStorage` · `759 canOrganizeLibrary` · `760 canUseDashboard` · `761 canUseCustomWidgets`
- `762 canLoadRoutineCalendar` · `763 canReadMachineMetrics` · `764 loadMachineMetrics` · `765 canControlComputer` · `766 remoteDesktopConnection` · `767 loadServerStorage` · `768 loadLibraryFolders` · `769 changeLibraryFolders` · `770 loadDashboard` · `771 changeDashboard` · `772 loadCustomWidgets` · `773 changeCustomWidget` · `774 loadCustomWidgetPicture` · `775 loadServerDisk` · `776 clearServerStorage` · `777 loadAgentAdminSettings` · `778 updateAgentAdminSettings` · `779 canManageAgentAccess` · `780 canManageAgentHostSettings` · `781 loadAgentHostSettings` · `782 updateAgentHostSettings` · `783 canManageAgentBackupModels` · `784 loadAgentBackupModels` · `785 updateAgentBackupModels`
- `786 canManageAgentTaskLimit` · `787 loadAgentTaskLimit` · `788 updateAgentTaskLimit` · `789 canManageAgentNewChat` · `790 loadAgentNewChat` · `791 updateAgentNewChat` · `792 canManageAgentPlanCard` · `793 loadAgentPlanCard` · `794 updateAgentPlanCard` · `795 canManageAgentEmailSend` · `796 loadAgentEmailSend` · `797 updateAgentEmailSend` · `798 canManageAgentBuiltinMemory` · `799 loadAgentBuiltinMemory` · `800 updateAgentBuiltinMemory` · `804 canManageAgentMemorySource` · `805 loadAgentMemorySource` · `806 updateAgentMemorySource`
- `810 canManageAgentDefaults` · `811 loadAgentDefaults` · `812 updateAgentDefaults` · `813 setAgentDefaultChoice` · `814 canManageBackgroundProcesses` · `815 loadBackgroundProcesses` · `816 stopBackgroundProcess` · `817 loadAgentSpeed` · `818 updateAgentSpeed` · `819 canManageAgentInstructions` · `820 loadAgentInstructions` · `821 saveAgentInstructions` · `822 canManageProviderAccounts` · `823 loadProviderAccounts` · `824 loadPlanLimits` · `825 setAgentProviderAccount` · `826 canStartNewChat` · `827 canChooseNewAgentModel` · `828 loadAgentSessionSettings` · `829 setAgentSessionSetting` · `830 resetAgentSessionSetting` · `831 canManageAgentFolders` · `832 canNestSidebarFolders` · `833 canPinChatsInFolders`
- `834 loadAgentFolders` · `835 addAgentFolder` · `836 removeAgentFolder` · `837 excludeAgentFolder` · `838 includeAgentFolder` · `839 browseAgentFolders` · `840 canManageChannelFolders` · `841 loadChannelFolders` · `842 addChannelFolder` · `843 removeChannelFolder` · `844 browseChannelFolders` · `845 startNewChat` · `846 canUseLiveVoice` · `847 canUseAgentVoices` · `848 loadAgentVoices` · `849 setAgentLiveVoice` · `850 startLiveVoice` · `851 prepareVoiceAgent` · `852 stopLiveVoice` · `853 canCompactContext` · `854 compactContext` · `855 canDeleteChatHistory` · `856 deleteAgentHistory` · `857 canManageSharedTables`
- `858 listSharedTables` · `859 deleteSharedTable` · `860 canPublishAgent` · `861 loadAgentTemplatePreview` · `862 publishAgentTemplate` · `863 unpublishAgentTemplate` · `864 canInstallAgentTemplate` · `865 installAgentTemplate` · `866 canAddMarketplaceAgents` · `867 canUpdateMarketplaceAgents` · `868 installMarketplaceAgent` · `869 deleteStoredFile` · `870 searchMessages` · `871 canSearchFiles` · `872 searchFiles` · `873 canUseTasks` · `874 canUseFollowUps` · `875 canUseAttentionQueue` · `876 canRunQueuedMessageAsTask` · `877 canEditThreads` · `878 canReadThreads` · `879 canReadThreadUnread` · `880 canAttachThreadFiles` · `881 canReplyInThreads`
- `882 canPinMessages` · `883 canAskSideQuestion` · `884 canBranchThreads` · `885 canPageThreads` · `886 canUseWorkflows` · `887 listWorkflows` · `888 loadWorkflow` · `889 createWorkflow` · `890 renameWorkflow` · `891 setWorkflowPaused` · `892 deleteWorkflow` · `893 saveWorkflowGraph` · `894 loadWorkflowRuns` · `895 loadWorkflowRun` · `896 startWorkflowRun` · `897 stopWorkflowRun` · `898 runWorkflowStep` · `899 stopWorkflowStep` · `900 retryWorkflowStep` · `901 decideWorkflowStep` · `902 rotateWorkflowWebhookSecret` · `903 loadWorkflowVersions` · `904 loadWorkflowVersionGraph` · `905 restoreWorkflowVersion`
- `906 canUseWorkflowGitHub` · `907 canUseWorkflowChats` · `908 canUseWorkflowMedia` · `909 canUseWorkflowMediaSize` · `910 canUseWorkflowAssets` · `911 canPauseWorkflows` · `912 loadWorkflowMediaModels` · `913 loadWorkflowMediaPrice` · `914 loadWorkflowCreditBalance` · `915 loadWorkflowGitHubCatalog` · `916 loadWorkflowGitHubOptions` · `917 loadWorkflowGitHubHistory` · `918 runWorkflowGitHubLastEvent` · `919 keepWorkflowPicture` · `920 loadAgentTasks` · `921 followUpStatus` · `922 followUpServer` · `923 followUps` · `924 loadAttentionQueue` · `925 loadAgentTaskConversation`
- `930 loadOlderAgentTaskMessages` · `931 startAgentTask` · `935 runQueuedMessageAsTask` · `936 sendAgentTaskMessage` · `945 controlAgentTask` · `946 renameAgentThread` · `947 deleteAgentThread` · `948 branchAgentThread` · `949 loadAgentThreadReads` · `950 loadAgentThreadUnread` · `951 markAgentThreadRead` · `952 loadMessagePins` · `953 setMessagePinned`
- `954 askSideQuestion` · `955 respondToTaskPrompt` · `956 loadConversation` · `957 loadConversationAround` · `963 loadLatestMessages` · `964 loadOlderMessages` · `965 respondToPrompt` · `966 sendMessage` · `975 uploadAttachment`
- `981 downloadAttachment` · `989 hasAttachmentCopies` · `990 downloadAttachmentCopy` · `995 prioritizeAttachmentDownload` · `996 whenServerBack` · `997 downloadMessageFile` · `998 discardAttachment` · `999 hidesAgentsOnServer` · `1000 hiddenAgentsWorkOnServer` · `1001 canUnhideAgent`
- `1002 hideAgent` · `1003 unhideAgent` · `1004 markAgentRead` · `1005 markAgentUnread` · `1006 markAgentUnreadFrom` · `1007 markAllRead` · `1008 toggleAgentPin`
