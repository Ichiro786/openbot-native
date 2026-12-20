# dusk native for Android: changes


## 1.2.0

![Dusknative 1.2.0](assets/duskbot-native-1.2.0-banner.jpg)

- Providers: update Claude Code in-app when an update is available, edit provider name/CLI path/config directory/tools/reply wait, add or replace OpenAI-compatible endpoints, and replace an API key with a new sealed connection.
- Fast model: renamed from Fast mode to match what it does (switches to the provider's fast model), shows the exact target, explains why it is unavailable, ranks candidates deterministically, drops unsupported effort, and remembers the replaced model per bot/thread across sheet reopenings.

- Hermes/Nous model catalog refresh uses the refresh response directly, so the full catalog shows instead of 1 model.
- Routines can be duplicated as a paused copy.
- Empty chats offer weather, live-score and stock prompt cards.
- Voice-input choices sync through the workspace config.
- Computer opens a bot's own NAS/server desktop instead of the built-in browser.
- Pairing links from a newer app say to update, instead of calling the code broken.
- Model search lists matching providers first, with a catalog Refresh action.
- Antigravity sign-in offers Open in browser and Copy link instead of auto-opening.
- Chat no longer auto-scrolls to the bottom while you are scrolled up reading or replying; it only follows new messages when pinned to latest.
- Firebase push client is complete (closed-app delivery, read-elsewhere cancel); live push needs the Firebase app identifiers in the release build.

![DuskBot Native 1.0.0](assets/duskbot-native-1.0.0-banner.jpg)

## 1.0.0 — Fully native. Beautifully smooth.

DuskBot Native 1.0.0 is the first stable release of a fully native Android client for your DuskBot workspace, built in Kotlin and Jetpack Compose with Material 3 Expressive motion. It is not a WebView or Capacitor shell: chats, rooms, pinned bots, browser and computer control, plugins, calls, settings and pairing are designed for Android from the ground up.

Open a bot and the conversation grows out of its Home row; swipe back and it shrinks home again. Pin your favourite bots into a wide sliding carousel, pair a workspace by QR, link or code, sign in to plugins from your phone, and keep working with drafts, offline recovery, background calls and accessibility support throughout.

### Highlights

- **Beautiful onboarding:** Scan QR, Paste pairing link or Enter code, with destination review, segmented code entry, clipboard detection, collapsible server address, keyboard-safe layout and scanner recovery.
- **Predictive back that feels right:** agent chats and rooms deterministically shrink into their originating row or pinned card, with slow-hold, cancel and button-back handling and no launcher-exit or ghost overlay.
- **Pinned bots carousel:** wide sliding cards with next-card peek, spring settle, dynamic scale, corner morph and avatar/text parallax.
- **Settings and dialogs:** grouped searchable settings, proper credential dialogs, Appearance controls including Hide message footer, themes, AMOLED support and reduced motion.
- **Plugin sign-in on the phone:** browser OAuth with paste-the-full-localhost-callback support for MCP plugins such as Vercel, plus Composio, provider and Slack return flows with expiry, retry and cancellation.
- **Browser and computer control:** reliable tap, drag, pinch, dialog and Take control handling, bot-aware desktop selection, retained frames and trackpad support.
- **Calls:** background microphone foreground service with notification Mute and End, accessibility labels and crash-safe hang-up/redial.
- **Accessibility and reliability:** TalkBack headings and announcements, 200% text, larger targets, drafts, offline send recovery, vault/settings recovery and streaming performance work.
- **Sealed email, gated honestly:** the client seals mailbox credentials and refuses plaintext fallback. It becomes live only with a compatible sealed-email server release; older servers keep the request-card route. No server was deployed as part of this Android release.
- **Push plumbing, gated honestly:** registration, encrypted previews, read-state and cold-start routing are included, but closed-app Firebase push still needs the Android Firebase app registration and build inputs. This release does not claim live FCM push or Play Store publication.

### Install

Download the signed APK for your phone from the GitHub release — `arm64-v8a` for almost every modern Android phone, `armeabi-v7a` only for older 32-bit ARM devices — verify it against `SHA256SUMS`, and install it over the previous signed build. Android 8.0 or later and a compatible DuskBot workspace are required.

### Detailed changes

- First launch offers QR scanning, pasting and manual entry. Pairing links show the destination for review, and replacing a saved connection requires confirmation. Cancelling keeps the current workspace.
- Pixel Home has wide pinned cards with motion as you scroll. Tonal and Ink keep their compact tiles. All three let you drag freely and settle near a tile after a fling.

- Browser returns and device sign-in pause during a disconnect and resume on the same workspace. Refresh finishes pending Composio approvals.
- Email setup seals the address, password and optional server settings together. A failed connection keeps the form open. The phone remembers the workspace signing identity for subsequent sealed submissions.
- Calls handle immediate hang-up and quick redial. Mute and Speaker keep their TalkBack labels as their state changes.
- Configured builds register saved workspaces for push, open encrypted previews and match read receipts to the displayed line. Foreground workspaces report presence every 25 seconds.
- Android requests verification for dusk.bot links. Manual builds with signing configured produce a signed Play bundle and its mapping file. Profile capture has a separate unminified variant.

- Plugins and supported providers share browser sign-in with manual return, expiry, retry and cancellation. For Vercel, copy the whole localhost URL even if the browser reports a connection error. Composio finishes workspace sign-in before opening the app connection. Reconnect preserves old accounts until explicitly disconnected.
- External pairing and Slack returns ask for confirmation. Notification taps identify the workspace and thread-only links wait for conversation data. Advanced shows registration results.
- Model controls have larger targets. Custom colours support hue and saturation sliders. CI checks a separate Play bundle and the benchmark covers scrolling.

- Back from chat has a Home fallback when history is missing. Interrupted Home and chat transitions release their overlay on resume. The 0.4.3 upgrade check includes the approved shrink into the originating row or pinned tile.
- Malformed bot and sign-in links are rejected. GitHub install links prefill the import form and still require confirmation.
- An unreadable vault offers retry and a confirmed reset. Settings recover from file corruption. Recreating the activity reuses its notification collector.
- New sends can reach encrypted storage while another send waits. Refused messages retain Retry, Discard and follow-up mode. Failed edits keep their text, and card answers and Undo wait for acceptance.
- Computer control comes from the initial snapshot as well as live updates. Streaming batches rapid text changes.
- Voice calls stay awake and survive configuration changes. A microphone foreground service keeps calls active in the background. The notification offers Mute and End. Microphone errors stop capture and cancelled requests clear the asking indicator.
- Provider setup supports Azure, Bedrock, Vertex and custom endpoint fields. Only the API key is sealed.
- TalkBack gets headings, status announcements and dismissible panes. Chat measures its header including Find. Keyboard users can reach composer actions.

See [verification](VERIFY.md) and [known issues](KNOWN_ISSUES.md) before publishing.

## Earlier changes since the last notes

### Browser views that were left now free their place

- A live view the phone leaves (back, background, a reconnect, the watchdog giving up on a silent view) now closes its
  connection even when the workspace streams it in chunks, which it does. OkHttp kept a chunked body's socket open
  after close, and the relay never told its agent the phone was gone, so each left view kept counting against the
  two the workspace allows per browser. The third open then got "Too many browser views are open. Close another
  browser panel first.", and a reconnect after a network change retried into the same refusal until it stopped.
  Cancelling a request now cancels the call directly, and sends the relay a `cancel` frame (`Reply.abort()`).
- Reproduced against a real workspace (`tools/phone-fixture.ts` with Chrome): before, opening and leaving views was
  refused at the third view, both direct and through the companion. After, five views in a row each get ready on the
  direct, companion and relay routes (`InteropTest.leftViewsFreeTheirPlace*`). `StreamCancelTest` adds chunked live
  view and event stream cases, which failed (90 s and 70 s timeouts) before the fix.

### Release APK from GitHub Actions

- Running **Android build** by hand (`workflow_dispatch`) builds the release variant: R8 full mode, resource shrinking,
  the baseline profile, not debuggable, and native code for arm64-v8a only. The release build no longer carries
  armeabi-v7a (13.2 MB → 9.9 MB). The `benchmark` build is no longer what CI uploads.
- The release APK is signed with the release key when the repository has the secrets `DUSK_ANDROID_KEYSTORE_BASE64`,
  `DUSK_ANDROID_KEYSTORE_PASSWORD`, `DUSK_ANDROID_KEY_ALIAS` and `DUSK_ANDROID_KEY_PASSWORD`, and uploaded as
  `duskbot-native-release-arm64-v8a`. Without them it is uploaded unsigned as
  `duskbot-native-release-arm64-v8a-UNSIGNED` with a warning: no key is committed or generated for a release.

### Browser connection, reconnects and navigation

- The live browser no longer stays on "Connecting…" when the workspace answers "Install the browser first." even though
  its engine is installed. This happens when the computer has no Chrome to start, or when the bot's own computer
  offers none. The view used to reconnect at once, again and again; it now stops and says what is missing, with Try
  again.
- A browser that takes a while to start (a bot's computer booting, Chrome downloading) is no longer cut off after 25 s.
  Before, each cut made the workspace throw away the browser it was starting, so a slow start never finished. The view
  now waits up to 85 s, then stops with a reason instead of looping. Silence counts as a drop only once the view is
  ready, as on the web.
- While it reconnects, the view says "Connecting…" instead of a frozen "Trying again in 1 s".
- Leaving a live view or the event stream closes its connection at once, even while the workspace is silent. Before,
  the connection stayed open up to 70 s (`StreamCancelTest`). That held one of the two views a browser allows, and
  delayed reconnecting after a network change by the same amount.
- Live `bot` and `group` updates parse off the main thread, in order. A bot with 40 messages took about 2 ms to parse
  the first time on a desktop JVM.
- A second tap during a screen transition no longer opens a chat twice. A second tap on a back arrow no longer pops the
  home too and leaves a blank screen.
- Take control opens the computer of the bot that asked. In a room, or when a helper asked in a 1:1 chat, it used to
  open this chat's bot's browser instead.
- Retrying a widget press whose answer never came reuses its send ID, so the workspace takes the press once.

### Opening a chat right after launch

- Workspace snapshots are parsed and kept off the main thread. A 235 KB snapshot's first parse measured 23.9 ms on a
  desktop JVM, and it used to run on Main during launch, often while the chat transform played.
- A chat's timeline and its visible replies' markdown and GenUI shapes are prepared in the background after the first
  frame, and kept in bounded caches, so opening (and reopening) a chat no longer builds them in its first frame.
- An open chat follows only its own bot, room and thread, so other bots' activity and connect progress no longer
  recompose it. A reconnect keeps unchanged messages as they were.
- Opening a chat no longer re-requests the cloud home and instances.
- Fonts are loaded in the background after the first frame instead of on first use.
- Android's Remove animations setting turns on the app's reduced motion.
- A Macrobenchmark module (`:benchmark`) and a profileable `benchmark` build measure launch → open chat on a phone. Trace
  sections: `dusk.chat.open`, `dusk.restore`, `dusk.snapshot.parse`, `dusk.adopt`. See [PERF.md](PERF.md). No phone
  measurements yet.

### Fixes, size and connectors

- Widget presses reach the agent: values are scoped to the pressed control's form and typed (checkboxes as booleans),
  so buttons such as "Charts and table" no longer fail silently. A failed press says why and can be pressed again; list
  items with an action are pressable; in rooms a press explains that widgets aren't answerable there yet.
- The browser no longer loops on "Install the browser first. Trying again in 2 s": it offers Install browser, follows
  the install with progress, shows an install error with a retry, and connects when the browser is ready.
- Settings → Connectors: Phone apps (calendar, contacts, location and messages offered to the workspace's bots while
  dusk bot is open; messages open in Messages or WhatsApp only after you approve, and send only when you tap Send),
  per-bot phone access, and each bot's chat apps (Telegram, Discord, SMS through Twilio, Email).
- Release APK 27.0 MB → 13.2 MB: phone ABIs only (arm64-v8a, armeabi-v7a), English resources only, unused Bouncy Castle
  data removed. R8 full mode and resource shrinking stay on.
- Disk cache budget: 64 MB, files older than 3 days dropped first, then least recently written; the decoded-image memory
  cache (24 MB) halves when the app is backgrounded and empties when Android is short of memory.
- The transcript list tells Compose each row's kind, so scrolling reuses layouts.
- Not built: WhatsApp Linked Devices and Instagram (no workspace platform), the phone-senses HMAC helper on port 8765
  (no protocol available), and reading notifications, SMS, call logs or bank/UPI messages, revealing OTPs, placing calls
  or taking photos (no workspace tool would carry them).

### Generative UI, rooms, notifications and control

- Replies draw native components from their own shapes: task lists as a status timeline, option tables as a comparison
  card, "**Label:** value" lists as a facts card, diffs as a collapsible preview, long code folded, and a closing offer
  as tap-to-send reply chips. A streaming reply's open tail stays markdown until it settles.
- Bot colour is a grid: the workspace's 13 colours (chrome is new), tonal palettes and a custom HSV wheel with hex. A
  colour beyond the 13 is this phone's tint; the workspace keeps the nearest name.
- Rooms show who is replying and who waits, with an animated halo; All at once / One at a time sets who answers; the
  room brief folds into a bar; a right-edge drawer holds the pinned message; `@everyone` and `/everyone` address every
  member; Home avatars pulse while their room or bot works.
- Hold a message → Branch into new chat starts a conversation with that bot, the message quoted and ready.
- Notifications read as conversations: the bot is the sender, the room the title, and the preview loses its markdown.
  Each bot's profile sets this phone's notifications for it: all, @mentions and asks, or muted.
- When a bot asks for help on its computer (a sign-in, 2FA, a check), a pill under its message offers Take control,
  then Hand back. The desktop viewer clicks where the screen is tapped.
- Appearance → Clean mode hides tool steps between messages.
- A search hit in a room opens the room at that message.
- Not built, because the workspace has nothing to back them: in-room polls, a strict turn-taking mode, emoji
  reactions beyond the six the workspace accepts, several pins per conversation.

### Home and folders

- Folders can be reordered by dragging (hold a folder → Reorder folders). The order is kept per workspace on the phone
  and, where the link may write the workspace's UI prefs, synced with the desktop's sidebar order.
- Organize chats (hold a folder → Organize chats) drags a bot from one folder into another; rooms stay in their own
  folder because the workspace has no route to move them. Selected bots can be moved to a folder from the selection bar.
- Folders can be renamed and deleted from their hold menu, and collapsed or expanded one at a time or all at once.
- Dragged rows lift with a spring and slight scale, the others make room with spring placement, and a haptic tick marks
  each slot (a stronger one when crossing into another folder).
- Pull to refresh re-reads the workspace and the synced folder order.

### Motion

- One motion system with the Material 3 Expressive spring tokens: spatial springs for movement and size, effects
  springs (no bounce) for fades and colour. Reduced motion turns every one of them into a snap.
- Opening a chat from Home grows the bot or room row into the conversation (shared bounds) and shrinks back on return;
  other screens move on a shared axis with a fade-through, which removes the double-exposure ghosting on forward
  navigation.
- Holding a message or opening a frosted menu scales the screen behind back to 0.97× in the draw phase, with the blur
  fading in.
- Folder chevrons, tool-step chips, the streaming reply's growth, the attachment picker, upload chips, the reply/edit
  banner and the upload error line use the springs; a new message arrives on a spatial spring.

### Attachments

- A photo re-encoded on Android 8–8.1 is turned upright from its EXIF orientation.
- A photo that is still over 10 MB at the lowest JPEG quality is scaled down step by step instead of being sent as-is
  and refused.

### Browser

- Return (and Tab) from the key row is never sent in the same batch as the typed text before it, and waits 160 ms after
  that text: the likely cause of searches that intermittently did nothing.

### Performance

- A baseline profile (with `profileinstaller`) compiles startup, Home and Chat ahead of time on sideloaded installs.
- Read-only collections are treated as stable by the Compose compiler; every restartable composable is skippable
  (`-PcomposeReports` writes the reports).
- Glass blurs a quarter-resolution backdrop while a list scrolls, and phones with less than 4 GB of memory get the
  styles' opaque tint instead of a live blur.
- Images already decoded are drawn in a row's first frame when it scrolls back into view, so rows no longer jump.

### Workspace and app

- Presence: the app tells the workspace when you are here and which conversation is open.
- Phone app updates: Settings → About checks this app's GitHub releases, downloads a newer APK, verifies it against
  `SHA256SUMS` and opens Android's installer.
- Push through FCM, opt-in per build: a build made with its Firebase app's public identifiers (`duskFcm*` Gradle
  properties or `DUSK_FCM_*`) registers its token with the workspace and draws its data-only pushes while the app is
  closed. A build without them (CI's, today: the workspace's Firebase project lists only the Capacitor app) keeps the
  in-app notices, and Advanced settings says which this build is. Never received on a real device yet.

### Pixel avatars

- Every bot body now has eight states, the same on Home, the chat header, rooms, the profile and calls: idle (blink and
  breath), listening (while you type to it), thinking, working, needs you, happy (one bounce when work finishes),
  error or blocked, and sleeping (asleep Cloud or parked computer). They step at 12 frames a second only while on
  screen, and stand still under Reduced Motion.

### Voice calls

- Settings → Voice calls takes your own Gemini API key (sealed in the vault), checks it and lists the live models and
  voices. The composer's voice button then calls the bot; a long press still dictates.
- The call screen shows the bot's large avatar reacting to listening, thinking and speaking, a live waveform, mute,
  speaker and end, and lets you talk over the bot. Gemini Live is the voice and the bot is the brain: what the call
  can't answer goes to the bot as a real message in its conversation, and its reply is spoken.
- The workspace's own OpenAI or Azure live session needs WebRTC, which this app doesn't bundle. The Gemini wire format
  is covered by unit tests only: **calls have not been tried against the real Gemini Live service.**

### Chat

- **Apps in messages** run live: bot HTML, JSX pages and MCP server UIs load in the server's own sandboxed host page,
  with their calls on the real routes, every request checked against the app's network policy, links opened outside
  only when allowed, and the app's theme. When one can't run, its text shows with the reason.
- **Widgets** draw charts (bar, line, area, stacked), images, tables, progress, icons, radio groups and date, time and
  day pickers, which showed as text before.
- **Cards** name what they ask (routine, webhook, automation, model change, skill, MCP server, profile change,
  purchase, outside send, app action, your computer, usage limit, team setup) with the request's facts; skill cards
  show the exact SKILL.md on request; a change that applied without you reads as a receipt with Undo where the server
  allows it.
- **While the bot works**: hold Send to steer your message into the running turn, queue it for after, or stop and
  restart. Queued messages show above the composer with Steer now and Take back.
- **Thinking** streams into a collapsible block above the live reply, and each reply gets a one-line digest of what its
  turn did (time, tool calls, files) that opens to the model, tokens, tools, files and memory.

### Skills and providers

- A bot's Skills page can write a skill (saved as a SKILL.md, on at once if you like), import skills from GitHub or
  skills.sh (they land off until you read them) and remove one.
- Providers can add another Claude or ChatGPT account, each its own engine, and remove an added account or endpoint.

## 0.4.3

### Glass and surfaces

- Glass is now drawn from one set of tokens per style and per surface (floating bars, headers, sheets and menus), so
  AMOLED Pixel, Tonal Expressive and Quiet Ink each keep their own character in every combination of theme, home
  layout and conversation style.
- The home search bar is translucent in every style. In Tonal it was an opaque grey block; in dark modes it is now a
  black-tinted glass with real blur that lets the list show through, with a hairline edge. Each home style has its own
  height, icon and shadow.
- Tonal and Ink conversations get a frosted header once messages scroll under it: Tonal fades out at a soft edge, Ink
  adds a hairline. Pixel keeps its rounded frosted header.
- The composer, model chip, reaction bar, message menu and pinned bar follow the conversation style rather than the
  app theme. The + button morphs its shape and colour when the attachment picker opens; the send button fades between
  its states.

### Motion

- A streaming reply no longer re-parses its whole Markdown every frame: finished blocks are kept and only the open
  block is parsed again.
- A new message no longer makes the list slip when you are at the bottom; it stays pinned.
- Bubbles no longer measure their position every frame; it is read only when you hold a message.
- Press feedback and selection colours animate without recomposing the screen.

## 0.4.2

### Chat

- A reply's entrance and word-by-word reveal now play once, when it arrives. Before, a recent reply played again every
  time it scrolled back into view, and history loaded after a reconnect could play too.
  - Cause: whether to animate was decided inside each list row, whose state is dropped when the row scrolls away.
  - Now the chat decides once per message: only messages that arrive live after the last one shown, and within the
    last minute, animate.
- Lighter scrolling, for less heat:
  - only the newest message animates its size;
  - the frosted glass blurs a downscaled copy of what is behind it (Haze's automatic input scale);
  - no row replays its reveal, which re-parsed its text on every frame.
- **Model and reasoning from the composer**: a chip above the composer shows the bot's model and reasoning level and
  opens a frosted sheet:
  - the reasoning levels the model offers;
  - every engine's models, with unavailable ones greyed and the reason shown.
  A choice is saved on the workspace for the conversation.

### Providers (Settings → Providers)

- Laid out like the rest of Settings: a summary of how many are ready, then every AI the workspace knows, grouped
  as Ready, Needs sign-in, Not installed, API key and Unavailable. Each row shows its version and model count, or why it
  isn't ready.
- Each provider opens its own page: its status, version, models and account, and its actions as rows. From there you
  can:
  - install it, when the workspace can install it itself, with progress;
  - sign in by pasting a code (Claude) or with a device code;
  - sign out;
  - send a real one-line check;
  - refresh its models.
- Not here yet:
  - **API keys.** A key must be sealed for the workspace before it leaves a device, and the phone can't seal one yet,
    so the screen sends you to the computer and links the provider's key page.
  - **Browser sign-ins that return to the computer** (ChatGPT) finish on the computer, and the screen says so.

## 0.4.1

A reliability hotfix: a workspace on your own free InstaBox machine now wakes by itself. The UI and everything else are
as in 0.4.0.

### Installing over 0.4.0

- Same application ID and signing key, and a higher version code, so it installs in place. Pairings, chats, drafts and
  queued messages are kept. The vault gains one optional field per workspace (the InstaBox link); an older vault reads
  as before.

### Your own InstaBox machine wakes

- Root cause ([WAKE.md](WAKE.md), "Why 0.4.0 still did not wake a workspace on a free InstaBox machine"):
  - InstaBox suspends an idle machine, and then nothing on it answers.
  - Only InstaBox's API starts it again, with a key from the owner's InstaBox workspace, and nothing in dusk held one.
  - 0.4.0's wake reached only Clouds dusk manages, so this workspace showed Offline and backed off for good.
- **One-time setup**, as Codync does it (Settings → Workspaces → InstaBox wake):
  - create a key on InstaBox with `machines:read` and `machines:write`, paste it, and confirm the machine (picked by
    the workspace's address, or the only one);
  - the key is sealed in the vault and shown only as `ibk_…` plus its last four characters;
  - Replace and Remove are on the same screen.
- **Waking:**
  - Opening the app, coming back to it, sending a message or tapping Wake now resumes a suspended machine (or starts a
    stopped one) through InstaBox's API.
  - The phone waits until InstaBox reports it ready and dusk bot answers, then connects. The existing banner shows
    Waking workspace… and Starting services….
  - One idempotency key per wake, so concurrent triggers and retries make one start.
  - A key problem (expired, rejected, missing scope, free hours used up) is said once, and InstaBox is not asked
    again until the key is replaced.
  - Nothing polls and nothing keeps the machine awake.
- **Connection log** (Settings → Workspaces → Connection log): the steps, InstaBox states, answers and timings for the
  workspace in use, with keys, tokens and addresses removed. Copy or share it.
- **Not verified against a real suspended InstaBox machine.** This session's network refuses `api.instabox.sh`.
  Tested against a fake InstaBox API and a fake workspace (`InstaBoxTest`, `WorkspaceWakeTest`) and on the CI
  emulator (setup screen and log, shots 47 and 48). Steps to check it on your machine are in
  [WAKE.md](WAKE.md#checking-it-on-a-real-free-instabox-machine).

### Outside the app (main CI)

- Server tests on Windows: a recorded video's last byte is now sent after its file is closed
  (`server/page-files.ts`), and the host lazy-claim end-to-end test scales its waits for slower hosts.
- Renderer smoke tests: the computer panel test waits for the waking screen that opening the panel now shows, and the
  presets import test waits for the dialog's file input.

## 0.4.0

### Installing over 0.3.0

- Same application ID and signing key, and a higher version code (the CI run number), so it installs in place.
  Pairings, appearance and drafts are kept where 0.3.0 kept them. CI installs the 0.3.0 APK people have, pairs it, installs this build
  over it and checks the pairing still opens the workspace (`UpgradeTest`, shot 46).
- The vault gains two optional fields (the account and a pending browser sign-in); an older vault reads as before.
  A vault that exists but cannot be opened is never overwritten any more: the app says it couldn't save instead.

### Sleeping Clouds wake (InstaBox)

- Root cause found and fixed ([WAKE.md](WAKE.md), "Why 0.3.0 did not wake a Cloud in daily use"). The wake went to the
  first route the phone tried: often a LAN address, the relay or the home's own tunnel, none of which can start a
  paused machine. A wake that never arrived was not sent again, and opening the app while offline only read.
- Now:
  - the wake goes to the public edge, then the workspace's origin, then the other HTTPS routes, never a LAN address
    or the relay;
  - a wake that did not arrive is sent again;
  - opening the app, coming back to it, switching workspace or sending a message all wake a sleeping Cloud.
- When this phone is signed in to the dusk account that owns the Cloud, it also asks the account service to wake it.
  That reaches a machine the provider paused, which a visit to its address does not wake.
- Not verified against a real suspended InstaBox: that needs a paid machine and your account. Simulated end to end
  with a fake edge and a fake account service (`CloudPowerTest`, `WorkspaceWakeTest`, `AccountTest`).

### Account

- Sign in to your dusk account from Settings: Google in the browser (PKCE, with a state sealed on the phone), an
  8-digit email code, or a code from dusk bot on your computer.
- Your photo replaces the generic icon on the home screen, in all three styles.
- The session is kept in the vault and checked at launch. Only the service saying it ended signs you out.
- Sign out keeps your paired workspaces and their chats.

### Home

- One shared header row for all three styles. The account button, workspace chip and New bot keep 10 dp between
  them. The chip slides in only when there is something to choose or say. New bot drops its word before it would
  touch the chip.
- Workspaces can carry a name on this phone only (Settings, Workspaces, the pencil). The workspace itself is not
  renamed.
- Reordering:
  - Hold a pinned bot or room, or a chat, then choose Reorder. Each row lifts with a long press anywhere on it or at
    once by its handle; the others spring aside, and haptics mark each step.
  - Talkback users get Move up and Move down.
  - The order is kept per workspace on this phone. Bot order is also saved to the workspace, as before.
- Rooms can be pinned and unpinned from their own hold menu or the selection bar. A pinned room shows with the
  pinned bots and nowhere else.
- Hold a room for its menu: pin, mark read, reorder, select.

### More

- The launcher icon is the official dusk bot icon, eyes included, with the themed (monochrome) layer.
- Share a whole conversation from the chat menu.
- Long-press the app icon for the pinned bots of the workspace in front.
- The browser's address bar gives its address to accessibility services.
- The browser's address and title follow a link or a search started in the page. They stayed on the page before,
  because the workspace's tab list lags behind its address event ([BROWSER.md](BROWSER.md)).

## 0.3.0

### Installing over 0.2.0

- Installs over 0.2.0 in place, with the same signing key and a higher version code. Pairings, settings and drafts
  carry over. CI installs the actual 0.2.0 APK, pairs it, installs this build over it and checks the pairing still
  opens the workspace (`UpgradeTest`).
- Nothing stored is migrated. The new files (kept conversations and the outbox) start empty and fill as the app runs.

### The bot's browser

- It shows the page. 0.2.0 showed a white band and claimed "You're in control" while nobody held the browser. The root
  cause is in [BROWSER.md](BROWSER.md).
- The page takes the phone's shape at a desktop width, and follows rotation, full screen, landscape and the keyboard.
- A frosted bar shows the title and host. Tap it to type an address or a search.
- Gestures:
  - long press to drag;
  - swipe to scroll with momentum;
  - two fingers to zoom and pan.
- A key row has Esc, Tab, arrows, Delete and Return. Delete and Return stay in view; the other keys scroll.
- Typing sends each change once, so a word no longer arrives twice.
- "You're in control" appears only when this phone holds the browser. **Hand back** stays handed back.
- The workspace now shows titles a page sets after it loads, in every live view (a server change, backward
  compatible).
- Known issues: Return from the key row did not search on some CI emulator runs, and a tab can keep a blank or stale
  title. Both are in [BROWSER.md](BROWSER.md).

### Sleeping Clouds

- A Cloud that has gone to sleep wakes when you send a message, when you tap **Wake now**, or when you open the app.
  Opening the app wakes it only with **Wake when you open dusk bot** on, which you can set per workspace in Settings →
  Workspaces.
- The banner says what is happening: Waking workspace…, Starting services…, Reconnecting…, Synchronizing…. A workspace
  is shown as connected only once its event stream is live.
- Nothing polls a sleeping Cloud or keeps it awake. If it falls asleep while the app is open, it stays asleep until you
  need it.
- Your last conversations are kept on the phone, sealed with a key in the Android Keystore. They show while the Cloud
  wakes.
- Messages you send while it sleeps, or while you are offline, wait in a sealed queue and go once, in order, even if
  the app restarts or an answer is lost on the way.
- Details are in [WAKE.md](WAKE.md).

### Rooms and the home list

- A pinned bot is no longer listed twice.
- Other bots follow the fleet's saved order, and rooms come after them.
- **Reorder pinned:** drag pinned bots into place. The order is saved for the desktop and other phones too.
- **Select:** hold a chat to pick several, then pin, mark as read, or make a room from them.
- **New room:** pick its bots and choose who answers. The choices are dusk picks, everyone, only who you @mention, or
  one lead.
- In a room, `@` suggests its members, and the people you mention are sent with the message.
- A room's avatar tiles its members' pixel faces.
- Tap a room's header to see its members and who answers.
- Details are in [ROOMS.md](ROOMS.md).

### Menus and dialogs

- Every menu is the frosted glass menu, and every confirmation is the frosted glass dialog, with blur behind it on
  Android 12 and later. No Material 2 dropdown or alert dialog is left.

### Limitations

- Waking has been tested against a fake edge that behaves like dusk's, not against a real paid Cloud.
- Changing a room's mode needs a phone paired with admin rights. The CI phone is not, so only the read-only sheet has
  run there.
- The desktop of a bot with its own VM is still not ported. Its browser is.

## 0.2.0

### Installing over the last build

- Every CI build is signed with the same key (`apps/android-native/app/debug.keystore`) and numbered by the CI run, so
  each APK installs over the one before it and keeps chats, pairings and settings.
- Builds made before that key was committed were each signed with a throwaway key on the CI machine. That key is gone,
  so Android will not update one of those installs in place: it has to be uninstalled once. Every build since then
  updates in place.
- Appearance settings carry over. The old single style fills the new theme, home and conversation choices until you
  change them, and nothing stored is rewritten.

### Appearance

- Three separate choices, each with a live preview: the app theme (AMOLED Pixel, the default, Tonal Expressive, Quiet
  Ink or System), the home screen style and the conversation style. Changing one leaves the others alone.
- The selected card springs and shows a check. Motion stops when reduced motion is on.
- In AMOLED Pixel with a monochrome skin, your bubbles are a dark grey instead of a near-white block.

### Messages

- Holding a message lifts it over a blurred, dimmed screen, with a reaction bar and a frosted action card:
  - Reply, Copy, Select text, Share, Read aloud, Regenerate, Edit, Delete from here down, Pin or Unpin, and Report.
  - Links, code, images and files in the message add their own actions.
- Reactions show as chips under the bubble, and a tap toggles one.
- Swipe a message to the right to reply. The arrow arms with a tap of haptics.
- A pinned message sits under the header. Tap it to jump to the message, or unpin it.
- All of this works in the three conversation styles.

### The bot's computer

- A monitor button in the chat header opens the bot's browser, live. It also has a green dot while the bot works.
- You can:
  - take control, hand it back, tap, scroll, zoom and type;
  - paste, use the address bar, go back, forward or reload;
  - switch tabs, answer page dialogs, restart the browser and stop the bot.
- It reconnects by itself and says why when it can't.
- Bots with their own desktop (a VM or cloud computer) open a sheet that explains the phone shows their browser, not
  the desktop.

### Agent settings

- The profile has an Agent section with:
  - the model and thinking level, from the engines the workspace has;
  - instructions, within the workspace's size limit;
  - memory notes to read, edit and delete;
  - skills to read and switch on or off;
  - routines.
- A refusal from the workspace, such as a setting only its owner may change, shows as a message instead of failing
  silently.

### Limitations

See [PARITY.md](PARITY.md) for the full list. The ones that touch this release:

- The desktop view of a bot with its own computer is not ported. Its browser is.
- The live browser has been tested against the protocol's events and on the emulator up to the workspace's "Install the
  browser first" answer. The CI fixture has no browser installed, so live frames, taking control and typing have not
  yet run against a real browser.
- Tool steps have no hold menu; tapping one still opens its detail.
- Approval modes "edits" and "custom" depend on the engine. They appear only when a bot already uses one.
- Creating skills, connectors and the vault are not built.
