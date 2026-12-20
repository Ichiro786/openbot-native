# dusk native for Android: opening a chat right after launch

The report: a chat opened soon after a cold launch stutters. This page lists what was found along the path from
launch to the first drawn transcript, what changed, what was measured and under which conditions, and what still has to
be measured on a phone.

**What wasn't available.** No screen recording reached this session, and it has no emulator or phone (the container has
no KVM). Nothing below is a frame-timing measurement from a device, and this page makes no claim about frame rates or
jank on any phone. The cost figures come from a desktop JVM, and they show where main-thread work was and how much of it
the changes remove. The Macrobenchmark under [Measure it on a phone](#measure-it-on-a-phone) gives device numbers.

## The path, and what was on the main thread

`MainActivity` → `AppModel` (vault read on IO) → `Workspace.start` in `viewModelScope`, which runs on
`Dispatchers.Main.immediate`. The workspace then:

1. restores the kept snapshot from `SealedPlaceStore` (AES-GCM decrypt, then JSON parse),
2. connects, fetches `/api/bots` and parses it (`Snapshot.from`),
3. keeps the new snapshot (JSON serialize, encrypt), and
4. applies SSE frames.

The home draws. A tap on a bot runs the shared-bounds container transform (`chatBounds`, spring motion) into
`ChatScreen`. That composes the header, the transcript (timeline grouping, then markdown and GenUI shaping for each
visible reply) and the composer.

| # | Root cause | Evidence | Fix |
|---|---|---|---|
| 1 | The kept and fresh workspace snapshots were parsed and serialized on the main thread, because `Workspace` coroutines run on Main. A launch parses one or two, often while the chat transform is running. | `ChatOpenCostTest`: parsing a 235 KB snapshot (20 bots × 40 messages) takes 23.9 ms on its first run and 1.2 ms warm. Even warm, 1.2 ms is about 15% of a 120 Hz frame. On a phone running a debuggable build without AOT, a first run can take several times longer. | `Api.snapshot`, `switchTask`, `older`, `PlaceStore.snapshot/saveSnapshot/outbox` parse and serialize on `Dispatchers.Default`. They're traced as `dusk.snapshot.parse`, `dusk.restore` and `dusk.adopt`. |
| 2 | Opening a chat built its timeline and shaped every visible reply's markdown and GenUI during the first composition, on Main. The work was lost when the chat closed, so it was redone on each open. | First run: timeline for 40 messages 5.7 ms, four visible replies 10.3 ms. Together that is about 16 ms of main-thread work in the frame where the transform starts. | `ChatWarmup` caches timelines (by list identity) and shaped replies (by text) in bounded LRUs (16 and 400 entries). After the first frame, `Warmup` fills them in the background for the 8 most recent chats, then refills them 120 ms after each workspace change. Measured after a prewarm: timeline 0.014 ms, replies 0.005 ms. |
| 3 | `ChatScreen` collected the whole `WorkspaceState`, so every change anywhere (another bot working, a rename, connect progress, an SSE frame) recomposed the open conversation. This happens most during the first seconds after launch, while the workspace connects. | Code reading: `collectAsStateWithLifecycle()` on `ws.state`. | `WorkspaceState.forChat(botId, roomId)` slices out the bot, its room, members and helpers, and the thread's working and queue state. The chat collects the slice through `distinctUntilChanged`. The composer's steer queue is sliced the same way. `ChatSliceTest` covers it. |
| 4 | A reconnect replaced every message object with an equal new one. Every row then counted as changed, and each `remember(text)` and timeline cache missed. | Code reading: `keepTranscript` and `BotChanged` took the fresh list. | `reuseMessages` keeps the old list when nothing changed, and old instances for unchanged messages otherwise. `ChatSliceTest.reconnectKeepsUnchangedMessagesAndLists` covers it. |
| 5 | Each chat open sent `/api/config` (cloud home) and the instances request again. | Code reading: `produceState` in `ChatScreen`. | Cached per client. Instances expire after 60 s. |
| 6 | Each Google Sans Flex instance (10) and JetBrains Mono weight (2) is a blocking resource font, created on its first use on Main. The chat is often the first screen to use several of them. | Inferred: `FontListFontFamilyTypefaceAdapter.preload` only loads async fonts. This cost wasn't measured. | After the first frame, `Warmup` resolves every family and weight in `DuskType.weights` on `Dispatchers.Default`. |
| 7 | **The released APK is a debuggable build (0.4.3-debug).** Android runs debuggable apps interpreted or JIT-compiled, ignores the baseline profile (which already covers `ui/chat/**`) and doesn't AOT-compile them. Every first run of chat code is slow. | `README.md` and the release asset. The size of this effect on a phone isn't measured; the Macrobenchmark's `None` vs `Partial` runs show it. | A `benchmark` build type: release code, R8 and the baseline profile, signed with the debug key, `profileable`. **Recommendation: publish a non-debuggable build.** Changing the distribution is the owner's decision, so this PR doesn't do it. |

Also checked and left alone, with reasons:

- **Motion.** The transform is `SharedTransitionLayout` bounds plus a fade (`ScreenMotion.chatEnter`), and home fades and
  scales to 0.96. No entrance animation restarts on a recomposition: arrivals are keyed by message id against the set
  present at open, and rows already present don't animate.
- **Loading.** `Loading` sits only in the transcript area while the thread loads. Header and composer stay in place, so
  the layout doesn't jump.
- **Haze blur behind the header and composer.** This is GPU work during the transform. It's a candidate to confirm with
  a Perfetto trace; it wasn't measurable here.
- **`Frame.BotChanged` still runs `Bot.from` on Main.** It's one bot, small, and in order with the other frames. Moving
  it would reorder frames.
- **`DuskApp.onCreate`.** It reads two small SharedPreferences files (tints, notice rules). Cache trimming already runs
  on its own thread.
- **Streaming.** Already batched by the earlier stream pass ("less work while replies stream", 0.4.3). Nothing new was
  measured that would justify more batching.

**Motion settings.** Compose follows the system animator duration scale. Android's *Remove animations* (scale 0) now
also turns on the app's own reduced motion, so the container transform cuts and the halos and pulses stop, as they do
with Appearance → Reduce motion. The setting is read when the theme first composes. A change made while the app is open
applies after the activity is recreated.

## Measurements

Conditions: `ChatOpenCostTest` alone, 5 fresh-JVM runs, medians reported. OpenJDK 21.0.13, 4 vCPU Intel Xeon at
2.30 GHz, in a Linux container. "First" is the first call in a new JVM. "Warm" is the median of 51 calls after it.
This isn't ART and isn't a phone. Use it to compare before and after on the same machine, not to predict frame times.

| Work, on the thread that opens the chat | Before: first | Before: warm | After |
|---|---|---|---|
| Parse a 235 KB snapshot | 23.9 ms (Main) | 1.2 ms (Main) | Off Main (Default) |
| Timeline, 40 messages | 5.7 ms | 0.058 ms | 0.014 ms (prewarmed cache hit) |
| Shape 4 visible replies (markdown + GenUI) | 10.3 ms | 0.23 ms | 0.005 ms (prewarmed cache hit) |

Run it with `./gradlew :app:testDebugUnitTest --tests '*ChatOpenCostTest*' -Pchatcost`. It prints `CHATCOST` lines.

## Measure it on a phone

The `:benchmark` module (Macrobenchmark 1.4.1) reproduces the report: cold launch, wait for the home's first chat row,
tap it, wait for the transcript.

1. Install the benchmark build: `./gradlew :app:installBenchmark` (`bot.dusk.nativeapp.benchmark`). Open it and pair
   it with enough test bots and messages to scroll both Home and the first transcript. Turn off Restore last chat.
2. Record the phone model, Android version and refresh rate (Settings → Display). Plug in the phone, keep the screen
   on, and close other apps.
3. Run `./gradlew :benchmark:connectedBenchmarkAndroidTest`. Optional arguments:
   `-Pandroid.testInstrumentationRunnerArguments.iterations=20`, and `-Pandroid.testInstrumentationRunnerArguments.bot=<bot name>` to open that bot.
4. Results land in `benchmark/build/outputs/connected_android_test_additional_output/`. That folder holds JSON
   with startup time to initial and full display, `frameDurationCpuMs` and `frameOverrunMs` percentiles,
   `dusk.chat.open` (tap to the first frame of the drawn transcript), `dusk.restore` and `dusk.snapshot.parse`. It also
   holds a Perfetto trace for each iteration.

| Test | Shows |
|---|---|
| `coldOpenChatNoProfile` | A fresh install, or the current debuggable build: no compiled code. |
| `coldOpenChatBaselineProfile` | An installed release after its background compilation. |
| `warmOpenChat` | Reopening from recents. |
| `scrollHomeAndChat` | Frame timing across Home scrolling, chat open, transcript scrolling and return. |

The `ChatBaselineProfile` generator exercises both scroll paths. Check the trace for actual movement before replacing the hand-written profile with measured rules.

To compare before and after on the same phone, copy the `benchmark` build type, `app/src/benchmark` and the `:benchmark`
module onto a checkout from before this change, and run the same tests there. The older code has no trace
sections, so compare the startup and frame metrics. The home calls `ReportDrawnWhen` once
the workspace has loaded, so the full-display time means the content is on screen.

## Second pass: the browser, reconnects and rapid navigation

Conditions are the same as above: a container with no phone, no emulator and no workspace. The tests use a local fake
server. Nothing here was run against a real workspace or phone.

| # | Finding | How it was found | Fix | Verified by |
|---|---|---|---|---|
| 1 | **The browser stays on "Connecting…".** When the engine is installed but the computer has no Chrome (`noBrowser`), or the bot's own computer offers none, the workspace answers the live view "Install the browser first." (server/host/browser.ts `browserIntegration` returns null). `/api/config` still reports the engine as ready, so the view went straight back to connecting, again and again, without a pause. | Code: `BrowserSession.run` → `awaitBrowser` returned at once when the engine was ready; the server's `browserEngineSummary` returns `kind: "engine"` with `noBrowser`. | When the engine was ready all along, try once more after 2 s, then stop with what's missing (`BrowserEngine.cannotStart`) and Try again. | `BrowserEngineTest.aReadyEngineWithoutChromeSaysWhatIsMissing` (message and parsing). The state machine isn't unit-tested. |
| 2 | **A slow-starting browser never connects.** Before `ready`, the workspace sends one `waiting` event and no heartbeats (server/browser/viewers/live-v1.ts). The app's 25 s silence check also ran before `ready`. It cut the request, the workspace closed the browser it was starting ("It went while the browser started: what it opened goes too"), and the next try started over. The relay's 30 s header timeout did the same. | Code: live-v1.ts `open`; src/lib/browser-stream-v1.ts checks silence only once `viewerId` is set. | `LiveWatch`: silence counts only once ready; a start gets 85 s, then the view stops with a reason. The live request waits 90 s for its first byte on both transports. | `BrowserEngineTest.aStartingBrowserIsNeverCutForSilence` |
| 3 | **Leaving a silent stream doesn't close it.** The close ran on the job's *completion*, which a blocking read delays. A left live view stayed open on the workspace, counting against the two views a browser allows (a 429 on resume). A network-change reconnect waited for the old event stream too. | `StreamCancelTest`: before the fix, both tests failed after 70.0 s and 70.3 s (`SocketTimeoutException`). | `Reply.closingOnCancel` closes the reply as soon as the caller cancels. | `StreamCancelTest`: 0.04 s and 0.7 s after the fix. |
| 4 | **The retry countdown stays on screen.** During a reconnect attempt, the cover kept "Trying again in 1 s". | Code: `run` kept the previous status for attempts after the first. | Each try shows Connecting. | By reading the code. |
| 5 | **Live `bot` frames parse on Main.** | `ChatOpenCostTest`, 3 runs: `Bot.from` with 40 messages took 1.8–2.4 ms on first use and 0.05–0.06 ms warm (desktop JVM). | Parsed on Default, still applied in order. A bot changed meanwhile parses again on Main. | `WorkspaceWakeTest.liveBotFramesApplyInOrderAndKeepUnchangedMessages` |
| 6 | **Double taps break navigation.** A double tap on a home row stacked the chat twice. A double tap on a chat's back arrow popped the home too, leaving an empty `NavHost`. | Code: every screen callback called `NavController` without checking which screen was in front. | `ScreenNav`: a screen navigates only while it is the current back-stack entry. Back still works while a screen is coming in. | By reading the code; not run on a device. |
| 7 | **Take control opens the wrong browser.** In a room, or when a helper bot asked for help in a 1:1 chat, Take control opened this chat's bot's browser (1:1), or the helper's chat (room). | Code: `onTake` used the chat's `openBrowser` and `openDesktop`, both bound to the chat's bot. | `openComputer(helper, thread, browser)` opens the helper's browser in this conversation, or its desktop. | By reading the code. |
| 8 | **A retried widget press could reach the workspace twice.** It got a new send ID after a lost answer. | Code, compared with src/components/widget/widget-send.ts. | It reuses the send ID until the workspace answers or refuses. | By reading the code. |

Checked and found working, with no change: the widget payload still matches the workspace's `resolveWidgetAction`
(scope, field types, booleans for Checkbox). The install flow still offers Install and shows progress and errors, and it
doesn't loop. Gap: the app can't send `other` (an answer in the person's own words for a Select or RadioGroup that allows
one); the web client can.

**Size.**
- Release APK: 13,231,266 bytes.
- The disk cache is capped at 64 MB, so the release build plus a full cache stays under 78 MB. That follows from the
  caps; it wasn't measured on a device.
- The debug APK that is distributed today is 51,201,661 bytes. With a full cache it can reach about 115 MB, which is
  over the 100 MB target.
