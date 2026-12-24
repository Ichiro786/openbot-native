# OpenBot Native 1.3.0-rc22 audit

[Feature matrix](RC22-MATRIX.md) · [Source inventory](RC22-INVENTORY.tsv) · [Prior parity work](PARITY.md) · [rc13 proposals](RC13-AUDIT-TOP10.md)

## Scope and confidence

The review covers 114 feature slices. Nine have a narrowly tested implementation, 83 are partial, 18 are missing and four need a host contract. No remaining defect has a confirmed failing reproduction in the final local suite. A live parity claim would require a paired Team server, accounts and Android hardware. Device speed, battery consumption, OAuth completion and pixel parity are open.

The [inventory](RC22-INVENTORY.tsv) is a reproducible index of 811 distinct /v1 path declarations from the base route object and top-level Team protocol files, 167 route handler files, 311 current router files, three removed router files, 564 top-level MobileWorkspaceContextValue members, 15 Android bridge modules and Wear. A path may have several verbs or bodies. The inventory includes constants and path templates. It cannot enumerate runtime-generated paths, prove routing or show whether a permission is granted. Review areas are keyword navigation aids. The index also extracts 657 local adminRoute decoder references or expressions with source lines. In fields(required, optional), the second object is optional. The 85 rows with matching Kotlin string literals are navigation candidates. Path builders, generic clients and interpolated parameters are deliberately excluded. A blank decoder or literal column is inconclusive. The feature matrix groups operations and names the nearest code, evidence and remaining work. Individual payload verification remains incomplete outside the fixture set.

## Sources checked on 24 December 2026

The public nightly-labs/openbot URL resolves to openbot-hub/openbot. Use the pins below for file and line references.

- [Core v0.95.0](https://github.com/openbot-hub/openbot/tree/13c95167f19780a485063d68ea361b48b1b5c4c5) and its [release history](https://github.com/openbot-hub/openbot/blob/13c95167f19780a485063d68ea361b48b1b5c4c5/CHANGELOG.md). Cross-checked [base routes](https://github.com/openbot-hub/openbot/blob/13c95167f19780a485063d68ea361b48b1b5c4c5/packages/contracts/src/team-api-routes.ts), [versioned decoders](https://github.com/openbot-hub/openbot/tree/13c95167f19780a485063d68ea361b48b1b5c4c5/packages/contracts/src/team-protocol) and [Team handlers](https://github.com/openbot-hub/openbot/tree/13c95167f19780a485063d68ea361b48b1b5c4c5/src/main/team-api). The default branch moves independently of release tags.
- [Android v1.4.19](https://github.com/openbot-hub/openbot/tree/3030d0c0346354f26f9e30e570bd22090025aabb/apps/mobile) and [mobile changelog](https://github.com/openbot-hub/openbot/blob/3030d0c0346354f26f9e30e570bd22090025aabb/apps/mobile/CHANGELOG.md). The app tree grew from 272 router files at v0.92 to 311, with 42 additions and three removals. Added paths include archived memories, channel waits, email, dashboards, MCP installation, gestures, low power and proactivity. A shared iOS entry or an Android release marked skipped is insufficient evidence of a shipped Android feature.
- [Public releases](https://github.com/openbot-hub/openbot/releases). v0.92 on Dec 17 includes request-scoped approvals and mailbox links. v0.93 on Dec 21 covers speech, Meet, agents and skills. v0.94 on Dec 21 covers cross-agent new chats and locale changes. The Dec 22 v0.94.1 changelog section also describes catalog removals. v0.95 on Dec 22 adds public cloud MCP access, model defaults and effort, usage and storage changes. The Android v1.4.18 and v1.4.19 builds are tagged prereleases on Dec 22 and 24. The latter covers Plugent, in-reply pages, payment limits, GPT Live, media and battery behavior. A public release listing does not establish Play rollout.
- Four remote-desktop-runtime prereleases appeared on Dec 23–24, with suffixes beginning 333e12b7, 63290283, e8633d04 and 9b08d83d. They concern the Sunshine and Moonlight Web runtime. Native needs independent viewer, setup and control verification.
- Native base [PR 38](https://github.com/Ichiro786/openbot-native/pull/38) at 243d55b. Reviewed the earlier ledger, top ten and pre-merge changes. Historical /api and SSE support is separate from the active Team adapter.

| Native checkpoint | Regression boundary |
|---|---|
| rc12 6117a93, c721d25 | Login persistence, reaction semantics, cards, model selection, vault privacy and browser handoffs |
| rc13 9d7442b, dab8ce9 | M3E headers, emoji, effort and fast mode, compiler fixes and ten proposals |
| rc14 a916c29, rc15 bea51c4 | In-app auth, deep links, chat cards, custom MCP and connector state |
| rc16 96842a1 | MCP verification, reactions and frame pacing |
| rc17 3e5a352, rc18 12e5e0a | Procedural avatar states, grain, palette and disk cache |
| rc19 b83d097 | Classic default, restored sizing, opt-in procedural coat and springs |
| rc20 d07ebaf | Browser ownership and viewport, optimistic message handoff and chat jumps |
| rc21 e0ef214 | Restored pinned Working sparkle and progress arcs |

## Measurements

The clock experiment compiles both implementations from source and drives each with one second of simulated vsync. Eight ASCII characters arrive every third frame. The rc21 callback resets per chunk. This isolates reveal backlog and counts displayed changes. It measures neither frame time nor network speed.

| Experiment | rc21 | rc22 | Interpretation |
|---|---:|---:|---|
| 90 Hz, target 240 | 142 shown, 30 changes | 216 shown, 30 changes | Backlog 98 → 24 characters |
| 120 Hz, target 320 | 216 shown, 40 changes | 288 shown, 40 changes | Backlog 104 → 32 characters |
| Active log open with inline metadata | 2 subscription controls | 1 subscription control | One redundant metadata subscription removed |
| Full capability example | 4,811 bytes of JSON | 1,717 bytes in one compressed frame | 64.3% smaller than the plain body for this synthetic input only |
| Five concurrent checks for one MCP server in the new cache test | No matched baseline | 1 probe | Tests coalescing, expiry and invalidation, with a fake clock |

Frame counts are from [the repeatable experiment](../tools/rc22-reveal.py). The [Android message log bindings](https://github.com/openbot-hub/openbot/blob/3030d0c0346354f26f9e30e570bd22090025aabb/apps/mobile/src/features/workspace/sync/message-logs.ts#L154) exclude a separate meta subscription when sync-log-meta-v1 is available. Native already requires it. Compression compares the unframed input with a host-encoded frame including its header. It is a codec example, unrelated to the actual pre-negotiation packet size.

### Startup, connection and battery

- Perfetto sections are openbot.application, openbot.cache.read, openbot.home.project and openbot.send.optimistic. The asynchronous cache section requires API 29+. The send section spans publication only. Measure the touch-to-presented-frame interval separately. No measured cold-start, reconnect, send latency, GPU, memory or battery values are available.
- OpenBotApp starts avatar preparation on serialized IO, observes only procedural preference changes, and trims disk caches off main. The app uses manual construction. Synchronous tint and notification preferences remain potential first-use stalls. Changing them before measuring could flash the wrong appearance or notification privacy state. Cached Home is projected off main while joining. Revalidation discards denied history, active cards and queued controls during resync.
- Connection logs include elapsed milliseconds from the current attempt through ticket, Signal, waiting for host, ICE, channel open, optional relay, auth and Home barrier. Existing SDP and candidate ordering, 1.2 s relay fallback, 8 s disconnect grace, 60 s authentication deadline, 30 s Home deadline, 20 s keepalive and jittered 1–30 s backoff remain. A lost network followed by availability triggers one nudge. Duplicate callbacks are ignored. The 350 ms network-change debounce is independent of integration reads. No TURN timer reduction without a relay sample.
- Keep independent color reads off the ACK loop. Request the most recent 100 rows, retain older cursors, collect sync deltas and skip rebuilding transcripts on ACK-only changes. No speculative field projection. Focus and hover prefetch, idle connector preloads and an admin response TTL would expose unnecessary sensitive reads or increase radio use without device evidence.
- Local sends publish before waiting for disk. Serialize outbox encoding off main under the existing write lock. Reuse unchanged bot and room objects. Separate matching IDs from identical text. A process kill before durable persistence remains a risk. An interrupt hides only the targeted turn and its Working notice. A rejected stop restores the buffered reply. Late results for an old turn cannot clear a new one. Queue controls require loaded delivery IDs. Steer also requires the matching active turn.
- [Host delta buffering](https://github.com/openbot-hub/openbot/blob/13c95167f19780a485063d68ea361b48b1b5c4c5/src/backend/agent/delta-buffer.ts) has 100 ms send and 1 s storage timers plus a size trigger. Client coalescing cannot accelerate host generation. Preserve the 24 ms publication delay, fractional reveal progress and final flush. The frame gate can emit immediately on reaching a target. A live row is projected once, and its shown prefix is carried into the final row. The reveal ramp is faster for longer backlogs. Markdown tail rendering and collapsed reasoning stay local to their content. Validate keys, content types, caret, spring, bottom anchoring and scroll-away behavior under actual Compose frame traces.
- Avatar texture LRU is 12 MiB, disk budget 24 MiB. Classic uses a fixed texture. Procedural sizes are 128, 224, 352 and 512 pixels. Preserve the existing worker and warm path. First-frame hits on device, GPU overdraw, blur layers, draw allocations and leak retention remain to measure. No speculative stability annotations or motion changes.
- Screen reads now use the resumed lifecycle, including 2.5 s sign-in checks and relay status reads. Idle connectors exit polling. HTTP tool verification keeps successful tool counts for 30 s per peer with at most 32 entries. It stores no config, headers or credentials. Manual refresh, sign-in and server mutations invalidate it. Tool discovery is distinct from invoking tools. Ongoing state still uses Team events, a 120 s runtime reconciliation and existing platform calendar work. The launcher job uses JobScheduler with network and battery constraints. No additional background service or WorkManager job.
- R8 keeps org.webrtc and the private org.jni_zero.JniZero.init lookup. The release workflow checks the optimized output. Existing benchmark sources include ChatOpenBenchmark and ChatBaselineProfile. No phone or emulator was available to regenerate a startup profile, inspect an optimized APK or verify JNI loading. Workflow, signing and release settings were left unchanged.

## rc13 top ten

| Rank | Decision and dependency |
|---|---|
| 1 | Blocked. No atomic chat vault redemption in prompts/respond. Browser save-and-respond has a different request and owner. Keep secret values out of the chat transport. |
| 2 | Partial. Use supplied tool timestamps to show elapsed time in existing activity rows. No synthetic reasoning or per-token timeline expansion. |
| 3 | Partial. Needs you adds up to ten upcoming and ten recent runs, latest per routine, from the existing calendar refresh with a ±24 h window. Open only an owner in the current workspace. Notification actions remain scoped taps. No run ID is treated as a message ID. |
| 4 | Deferred. A background browser surface needs explicit focus, privacy and takeover lifecycle tests. Preserve the request-bound full viewer. |
| 5 | Partial. System-only memory changes render counts. Diffs contain private content. Undo depends on current permissions and the latest memory version. |
| 6 | Deferred. skill-suggestions/save takes agentId and messageId and returns saved. It supplies no automatic installation consent or replacement policy. |
| 7 | Implemented clock, prefix and bubble changes. Existing markdown tail memoization retained. End-to-end frame and scrolling validation remains. |
| 8 | Deferred. Additional morphs would change the requested visual baseline. |
| 9 | Deferred. The Team Live call lifecycle and permission checks for speaking private prompts are missing. |
| 10 | Added diagnostics in workspace settings with validated host version, Team version, negotiated versus baseline features, last admin check and push status. No raw capability strings or secrets are copied. |

### Server and external constraints

The [reaction handler](https://github.com/openbot-hub/openbot/blob/13c95167f19780a485063d68ea361b48b1b5c4c5/src/backend/agent-service.ts#L9716-L9734) saves the emoji and can start a turn for a new reaction on a completed assistant message. [Upstream PR 37718](https://github.com/openbot-hub/openbot/pull/37718) was open and unmerged at review. No comment, reminder or upstream change was made. Native sends only the supported toggle. A silent option must have an advertised capability and a validated codec before enabling it.

Other host gaps include a general edit for a delivered message, atomic vault redemption for chat and a Team Chief toggle. The existing phone Chief is a local assignment. Remote delegation through ordinary tasks has different semantics. Push needs owner-provided Firebase configuration, a registered device and delivery validation. Sensitive admin, export, history erasure, payment and credential actions were not performed.

## Verification and reproduction

With Native at the repository root, use unmodified sibling checkouts named host at v0.95.0 and upstream at android-v1.4.19 with the v0.92.0 tag. Fixture generation used Node 24 with fflate, marked and emoji-regex resolvable from those checkouts. The experiment uses JDK 17, Gradle 8.14.3 compiler jars, Python 3 and the rc21 git history.

```sh
python3 tools/rc22-inventory.py ../host ../upstream
node tools/rc22-fixtures.mjs ../host ../upstream
python3 tools/rc22-reveal.py "$GRADLE_HOME/lib"
./gradlew :protocol:test :app:testReleaseUnitTest :app:lintRelease -PopenbotNativeReleaseAbi=arm64-v8a
```

The [generator](../tools/rc22-fixtures.mjs) takes literal delta and memory events from src/preload/agent-event-decoding.test.ts and a partial message from src/backend/openbot-database.test.ts. Queue input follows that database test. It uses the pinned sync, event, channel, calendar, request and frame implementations. The max capability set, calendar dates, account IDs, tokens marked test and idle states are synthetic inputs evaluated by real contract code. [Additional requests and responses](RC22-WIRE.json) cover send, interrupt, room commands, calendar, relay status, messaging completion, sign-ins and WhatsApp. Existing local tests and transport stubs check client logic. No user traffic, secrets, permission grants or server captures are present.

## Device acceptance checklist

Use the same arm64 phone, workspace size, data set, display mode and build type for rc21 and rc22. Save anonymized Perfetto and FrameTimeline traces. Run at least ten trials per start or connection mode. Report median, p95, missed frames, longest stall and any timeout. Record the device, Android build, refresh rate, network, sample size and power mode.

1. **Cold and warm startup.** Populate chats and avatars, force-stop without clearing data, launch offline, then with network. Measure first frame and first usable cached Home separately. Check no blank flash, stale requests or cross-account content. Repeat after a warm background return, rotation, process recreation and low-memory eviction. Check the main thread for preference, disk or bitmap work.
2. **Connection and resume.** Compare fresh login, restored ticket and refreshed ticket. Exercise direct ICE, TURN-only and relay fallback, Wi-Fi → cellular → offline → Wi-Fi, brief airplane mode and repeated resumes. Record stage timestamps through Home barrier. Verify one active peer, no 300 ms loops, no stale data after permission loss and no lingering Working notice after completion or disconnect.
3. **Send and streaming.** Record input up to optimistic state publication against the under-16 ms intent and separately to the first presented bubble. Send identical text twice, attach a file, reply, disconnect before ACK, retry, reconnect mid-stream and receive a lagging snapshot. Test long fenced code, tables, emoji, tools, approval pause/resume and stop. At 60/90/120 Hz verify monotonic reveal, single final bubble, stable caret, no spring restart, no flash, no scroll theft and no jump when reading older pages. Check cancel and steer against a changed turn and an ambiguous room mention.
4. **Home and gestures.** Compare screenshots and slow-motion video of rc21 and rc22. Check classic fur first launch, Experimental opt-in after restart, 64 dp pinned and 56 dp list slots, pinned rotating gold Working sparkle and top-end progress arcs, sliding carousel, predictive back shrinking into its row, cancelled back, long-press blur popout peek, finger tracking, M3E rails and View all. Check movement pauses offscreen, return position, tint, reduced motion and memory plateau.
5. **Browser.** Use two bots and two tabs per bot. Open and create tabs, switch bots, navigate, rotate, type and scroll. Verify ownerBotId filtering, viewport alignment, permission denial, HTTP auth cancellation, explicit takeover, release, expiry and disconnect. Never grant another bot's request.
6. **Integrations.** Individually connect GitHub, Slack, Discord, Telegram direct and group, WhatsApp, WhatsApp agent, 1Password, Bitwarden and Proton Pass. For each check idle status, cover the app for 30 seconds, return, cancel, reconnect and open a real system card where emitted. Check wrong nonce, wrong workspace, duplicate and buffered callbacks. For Linear and GitHub MCP compare a live tool count, expired authorization and a disabled server. Verify Gmail installed, signed out, signed in and revoked. Never paste a secret into chat.
7. **Providers and notifications.** Repeat open dialog → external app → resume → rotate → submit or cancel per provider listed in the matrix, including a second Codex, Claude and eligible Antigravity account and Cursor key entry. Verify selected workspace and account, secret redaction, favourites, effort and fast-mode eligibility. Test Android notification permission denied/granted, stale taps, matching and wrong workspace, foreground and background delivery, widget resize and scoped routine links. Firebase delivery requires an enabled CI build.
