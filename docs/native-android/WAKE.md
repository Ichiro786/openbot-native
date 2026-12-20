# Waking a sleeping Cloud from the native app

A dusk Cloud (the "InstaBox" VM) goes to sleep when nobody uses it, so its owner pays nothing while it idles. The phone
has to get it back without the person thinking about it. It must also never keep the machine awake, and never say
"connected" before the workspace can take a message.

## What the edge does, and what that rules out

A Cloud home sits behind a public edge. While the home sleeps, the edge answers in its place:

| Answer | Means | Phone reads it as |
|---|---|---|
| `503`, `x-dusk-cloud-power: asleep` | Asleep, nobody is waking it | `Power.Asleep` |
| `503`, `x-dusk-cloud-power: waking` (or a bare `Retry-After`) | The machine is starting | `Power.Waking(retryAfter)` |
| `429`, plain text "woken too often" | Wake limit reached for this hour | `Power.Limited(retryAfter)` |
| `410`, `x-dusk-cloud-power: gone` | The Cloud was deleted | `Power.Gone` |
| `5xx` provider pause page | The provider paused the sandbox | `Power.Waking(5 s)` |

A read (`GET`) never wakes the machine. A credentialed `POST` does, and the edge holds that request until the home
answers, for up to about 25 seconds. So pinging a sleeping VM wakes nothing. Polling would cost reads and could still
leave the machine asleep, and a keep-alive would cost the owner money. The phone does none of these.

The older edge header, `x-omb-cloud-power`, is still read.

## The phone's side

`protocol/CloudPower.kt` reads those answers (`Power.of`) from every refusal (`Reply.refusal()` → `HttpError.power`).
`Connector.connect` reports the power word ahead of any other route error, so one dead LAN route can't hide
"asleep".

`CloudWake.untilReady(open, wake, stage)` brings a home up:

1. One wake request: `POST /api/cloud/wake {"intent":"click"}`, with a 40 s timeout to cover the edge's hold. It goes
   only to the public edge (`Connector.wake`): first the address whose refusal carried the edge's power word, then the
   paired origin, then any other HTTPS route. A LAN address, the relay and the home's own tunnel are never asked,
   because nothing there can start a paused machine. A wake that got no answer at all is sent again on the next try.
2. Reads with bounded backoff (2, 4, 8, 15 and 30 s) while the machine starts. It wakes again only if a read finds the
   home asleep, which is what a wake that never took leaves behind.
3. It stops at once on `Limited` (shows when the Cloud can wake again), `Gone` or `401`.
4. It gives up after the last try, and the workspace falls back to its normal offline backoff.

`Workspace` (the app's connection loop) decides **when** to wake:

| Trigger | Wakes a sleeping Cloud? |
|---|---|
| The person sends a message | Yes, always |
| The person taps **Wake now** | Yes |
| The app launches or comes to the foreground | Only with **Wake when you open dusk bot** on (per workspace, on by default) |
| The network comes back or changes while the app is open | Same as foreground |
| The app comes to the front while the workspace shows Offline | Same as foreground: the next try may wake it |
| The app is in the background | Never |
| The Cloud falls asleep while the app stays open | No. It shows "asleep" and waits for one of the above. A "power off" event from the workspace skips the offline backoff and goes straight to asleep |

A Cloud found asleep with no reason to wake shows **Asleep** and sends nothing more, with no timer. Wake attempts are
deduplicated: there is one connection loop per workspace, and a wake held by the edge is never asked again.

## Why 0.3.0 did not wake a Cloud in daily use

The wake went to the first route in the connection order: a LAN route if the home had one, else the route that worked
last. A phone learns the home's routes after it connects, and a Cloud home can list its link agent's own tunnel as well
as the edge. Once the phone had used one of those, every wake went there. A paused home answers nothing on them, so the
wake failed without the edge's word. The phone never sent it again and gave up after its tries. Opening the app from
Offline then only read again, and the edge never wakes a home for a read. The tests had one route, so they passed.

0.4.0 sends the wake to the edge only, sends a wake that never arrived again, and lets opening the app from Offline
wake the Cloud too.

## Why 0.4.0 still did not wake a workspace on a free InstaBox machine (0.4.1)

Everything above wakes a **dusk Cloud**: a machine in dusk's own InstaBox workspace, behind dusk's edge, which dusk's
cloud service can start. A workspace you run yourself on **your own InstaBox machine** (a free plan, set up with "Add
your VPS" and reached through its tunnel, Tailscale or the relay) has neither:

- InstaBox suspends an idle machine. On a free plan that happens after 30 minutes of idle time.
- Nothing on a suspended machine answers: not dusk bot, not its link agent, not its tunnel. Its public InstaBox port
  answers a 503 page and does not wake it. dusk's own adapter states this from a live check
  (`apps/cloud-service/src/instabox.ts`, header comment).
- Only InstaBox's API starts it again, and only with a key from the machine's own InstaBox workspace. No part of dusk
  held that key. The account wake reaches only Clouds dusk manages.

So in 0.4.0 `Workspace.open()` saw a failure with no dusk power word (a dead tunnel, a relay that never answers, or
InstaBox's pause page), found no Cloud the account owns, and rethrew it. The phone showed Offline and backed off for
good. No trigger could help, because nothing the phone talked to was able to start the machine.

### How Codync does it

Codync (studied at commit `b6cbaa5`, release 2.57.2):

- **The owner gives Codync an InstaBox API key once** (scopes `machines:read`, `machines:write`). Codync checks it with
  `GET /v1/me` and keeps it sealed ([`cloud/src/cloud-credentials.ts`](https://github.com/leepokai/Codync/blob/b6cbaa513fd542071d7f3af555270b5382b7822d/cloud/src/cloud-credentials.ts)). It sends
  the key as `Authorization: Bearer` (line 167).
- **A driver speaks InstaBox's API** ([`cloud/machines/src/instabox.ts`](https://github.com/leepokai/Codync/blob/b6cbaa513fd542071d7f3af555270b5382b7822d/cloud/machines/src/instabox.ts)):
  - a wake is `POST /v1/machines/{id}/start` with an `Idempotency-Key` (line 145);
  - the state comes from `GET /v1/machines/{id}`, and a running machine whose `runtime.ready` is false still counts as
    starting (line 184);
  - error codes map to kinds the owner can act on (expired key, missing scope, used-up credit) or to a retry.
- **The relay wakes the machine** when a device connects or a message arrives
  ([`cloud/src/relay.ts`](https://github.com/leepokai/Codync/blob/b6cbaa513fd542071d7f3af555270b5382b7822d/cloud/src/relay.ts): `acceptDevice` line 132, `wakeHost` line 220). It sends at most one
  start a minute (`WAKE_DEBOUNCE_MS`) and retries on an alarm (`WAKE_RETRY_MS`).
  [`cloud/src/cloud-machines.ts`](https://github.com/leepokai/Codync/blob/b6cbaa513fd542071d7f3af555270b5382b7822d/cloud/src/cloud-machines.ts) `wake` (line 169) reads the machine first and starts
  it only if stopped.
- **Ready means the host is back**: the resumed machine's host process reconnects to the relay. The host asks to sleep
  after 10 idle minutes ([`host/src/remote/managed.rs`](https://github.com/leepokai/Codync/blob/b6cbaa513fd542071d7f3af555270b5382b7822d/host/src/remote/managed.rs), line 41).
- **The app says what is happening**: "Waking the computer…" and "Sleeping · wakes when you message"
  (`apps/android/.../ConnectionPresentation.kt`).

### What 0.4.1 does

dusk has no always-on relay that holds the owner's key, and adding one would put every owner's InstaBox key on a
server. The phone does the caller's part itself instead:

1. **One-time setup** (Settings → Workspaces → InstaBox wake). The owner creates a key on InstaBox with
   `machines:read` and `machines:write` and pastes it into a masked field. The phone checks it (`GET /v1/me`) and lists
   the workspace's machines. It picks the one whose public ports serve this workspace's address, or the only one, and
   the owner confirms. The key is kept in the Keystore-sealed vault with the pairing. After that the app shows only
   `ibk_…` and the last four characters. It is never logged, and it is sent nowhere but `https://api.instabox.sh`, with
   redirects off.
2. **When the workspace does not answer** and a machine is linked, the phone asks InstaBox about the machine
   (`InstaBoxClient.machine`):
   - running and ready: the failure is real, so the normal offline backoff applies;
   - suspended or stopped and nobody wants the workspace yet: it shows Asleep and sends nothing more;
   - otherwise `MachineWake.untilReady` runs.
3. **`MachineWake.untilReady`** (`protocol/InstaBox.kt`):
   - It starts the machine once: `POST /resume` for a suspended machine (memory kept, about 2 s per dusk's adapter),
     else `POST /start`. A resume InstaBox refuses or does not know is sent again as a start.
   - One `Idempotency-Key` covers the whole wake, so a retry, a second trigger or a lost answer is still one start.
   - It reads the machine every 2 s until it is running with `runtime.ready` (3 minutes at most). A machine that falls
     back asleep is started again, at most 3 times. A busy answer waits for `Retry-After`.
   - Then it connects to dusk bot with backoff (1, 2, 3, 5, 8, 10 s, 3 minutes at most), so "connected" still means
     the event stream said hello.
   - It ends at once on a problem only the owner can fix: key rejected or expired, missing scope, free hours used up,
     plan, account paused, machine gone. Nothing asks InstaBox again until the key is replaced, and the banner says why.
4. **Triggers** are those of a Cloud: sending a message (queued in the sealed outbox and sent once), **Wake now**,
   opening the app or coming back to it (with **Wake when you open dusk bot** on), and a network change while open.
   There is one connection loop per workspace, so concurrent triggers join the same wake. A wake that failed for a
   passing reason holds the next *automatic* wake off for 5 minutes; a message or a tap still wakes at once.
5. **No keep-alive.** The phone never polls a sleeping machine and never keeps it awake. InstaBox suspends it when idle,
   as before, and the phone shows Asleep the next time it fails to reach it.

### Connection log

Settings → Workspaces → Connection log lists what the phone did for the workspace in use, with times:

- the route it connected over;
- why a try failed (kind and HTTP status);
- InstaBox's state for the machine;
- the start it sent (resume or start);
- how long the machine and then dusk bot took to answer.

It keeps the last 120 lines, sealed with the workspace's other files. `ConnectionLog.clean` strips anything shaped like
a key or token and every URL from each line before it is kept. Copy and Share send the same scrubbed text.

## Waking through the dusk account

A machine the provider paused through its API does not start on a visit to its address, so an edge wake alone can
miss it. When this phone is signed in to the dusk account that owns the Cloud (Settings, Account), the wake also goes to
the account service: `POST /api/cloud/desktop/wake {intent:"click"}` with the account's bearer token, plus
`paused: true` when the edge answered with the provider's pause page. The service powers the Cloud on from the
control plane, and with `paused` it first reconciles a machine the provider paused while the service still read it as
running. The phone then sends the edge wake too and reads with the same bounded backoff.

- The account's Clouds come from `GET /api/cloud/desktop/session`. Only Clouds the account owns, outside a team and
  managed by dusk, count. A workspace matches one by its origin or one of its HTTPS routes.
- When no route answers at all and the account says the Cloud sleeps, the phone shows Asleep instead of Offline, and
  wakes it on open if the workspace's setting allows.
- Signing out stops this. Pairing is not affected either way.

## States the person sees

Shown in the connection banner and the home dot:

| State | Banner | Dot |
|---|---|---|
| `Connecting` | Reconnecting… (after 2.5 s) | tertiary |
| `Waking(Waking)` | Waking workspace… | tertiary |
| `Waking(Starting)` | Starting services… | tertiary |
| `Syncing` | Synchronizing… (after 2.5 s) | tertiary |
| `Online` | (hidden) | green |
| `Asleep` | *Cloud* is asleep · Wakes when you message, plus **Wake now** | outline |
| `Limited` | *Cloud* was woken too often · It can wake again in … | outline |
| `Offline` | the reason, a countdown and **Try now** | error |
| `Removed` / `Gone` | This phone was removed / *Cloud* was deleted | error |

`Online` is set only when `/api/events` has answered with its `hello` frame, not when the snapshot arrives
(`Syncing`). So the app never says it is connected before the workspace's services are up.

## Conversations and messages while it sleeps

- **Kept conversations.** A few seconds after the conversations last change, and only once the workspace itself sent
  them, they are written to `noBackupFilesDir/places/<sha256(placeId)>/snapshot.bin`. Each conversation keeps its last
  60 messages. The file is sealed with AES-256-GCM under an Android Keystore key (`dusk.places.v1`) that never leaves
  the device. On launch they are shown before the first connection, so a sleeping Cloud still shows its chats.
- **Outbox.** A message is shown at once and queued with its `sendId` in `outbox.bin`, sealed the same way. The queue
  is sent in order once the workspace says hello. A send whose answer was lost stays at the front and goes again with
  the same `sendId`, which the workspace answers with the message it already took. So each message arrives once, across
  lost answers, sleeps and app restarts. A 4xx that a retry would get again marks the message failed (Retry or
  Discard). Timeouts, throttles, the edge's sleep words and 401s stay queued.
- Forgetting a workspace erases its kept conversations, its queue and its wake setting.

Several workspaces each have their own files, setting and loop. Only the active workspace connects.

## Verification

| What | How | Category |
|---|---|---|
| Edge answers → `Power` | `CloudPowerTest.readsTheEdgesAnswers`, `refusalsCarryTheEdgesWord` | unit |
| One wake, reads while starting, bounded, refusals end it | `CloudPowerTest` (fake clock) | unit |
| Wake against an HTTP edge that holds the POST and refuses reads while asleep | `CloudPowerTest.wakesASleepingHomeThroughItsEdge` (in-process fake edge) | simulated |
| Asleep stays asleep with no further requests; a send wakes it once; the message goes once; live only after hello | `WorkspaceWakeTest` (app module, socket fake Cloud) | simulated |
| Kept chats shown before the wake; a queued message from last time goes once across a lost answer | `WorkspaceWakeTest` | simulated |
| Open-to-wake follows the per-workspace setting | `WorkspaceWakeTest` | simulated |
| Outbox order, dedupe, refusals, encoding, old files | `OutboxTest`, `RoomsTest` | unit |
| A wake goes to the edge even when a dead LAN route and a dead tunnel are tried first; a wake that never arrived is sent again | `CloudPowerTest.theWakeGoesToTheEdgeWhateverRouteWorkedLast`, `aWakeIsNeverSentToALanAddressOrTheRelay`, `aWakeThatNeverArrivedIsSentAgain` (each fails on 0.3.0's routing) | simulated |
| The account service wakes an owned Cloud, with `paused` for a provider-paused machine; only owned, non-team, managed Clouds count | `AccountTest.theSessionListsOnlyTheAccountsOwnCloudsAndWakesThem` (fake account service) | simulated |
| A machine the provider paused wakes through the account; a Cloud the account says sleeps shows Asleep when no route answers | `WorkspaceWakeTest.aMachineTheProviderPausedWakesThroughTheAccount`, `aCloudTheAccountSaysSleepsShowsAsleepWhenNoRouteAnswers` | simulated |
| InstaBox API: request shapes, Bearer key, resume vs start, a refused or unknown resume sent again as a start, error codes → owner problems or retries, no key in any error | `InstaBoxTest` (in-process fake InstaBox API) | unit |
| One start per wake under one idempotency key; a start that did not hold is retried with the same key, at most 3; busy waits `Retry-After`; owner problems end it at once; the service timeout | `InstaBoxTest` (`MachineWake`, fake clock) | unit |
| A machine InstaBox suspended is resumed with the owner's key and the workspace connects; the edge is never asked; the log holds no key or address | `WorkspaceWakeTest.aMachineInstaBoxSuspendedIsResumedWithTheOwnersKeyAndConnects` (socket fake workspace + fake InstaBox API) | simulated |
| A suspended machine stays asleep in the background with no start; a message starts it once and goes once | `WorkspaceWakeTest.aSuspendedMachineWaitsInTheBackgroundUntilAMessageNeedsIt` | simulated |
| An expired key is said once, and InstaBox is not asked again until the key is replaced | `WorkspaceWakeTest.anExpiredKeyIsSaidOnceAndInstaBoxIsNotAskedAgainUntilItIsReplaced` | simulated |
| The setup screen refuses a malformed key on the phone; the connection log opens and shows the route | `JourneyTest` (shots 47 and 48) | emulator |
| Against a real suspended InstaBox machine | **not run: awaiting real-world verification.** This session's network refuses `api.instabox.sh`, and it has no InstaBox account. Steps below | untested |

### Checking it on a real free InstaBox machine

1. Install 0.4.1 over 0.4.0. Pairings and chats stay.
2. On InstaBox, open Dashboard → API keys and create a key with `machines:read` and `machines:write`.
3. In dusk bot, open Settings → Workspaces → InstaBox wake. Tap Open InstaBox API keys if needed, paste the key, tap
   Continue, check the machine it picked, then tap Link machine.
4. Leave the workspace idle until InstaBox shows the machine suspended: on a free plan, 30 minutes with no use and no
   dusk bot window open on another device.
5. **Cold launch.** Force-stop dusk bot, then open it. Expect Waking workspace…, then Starting services…, then the
   chats live with no tap.
6. **Foreground.** Let it suspend again with the app in the background, then bring the app back. Expect the same.
7. **Message.** Turn off Wake when you open dusk bot. Let it suspend, open the app (it shows asleep) and send a message.
   The message shows at once, the machine wakes, and the message arrives once.
8. Open Settings → Workspaces → Connection log and tap Share. The log has no key or address, so it can be sent as is.
   If something failed, it says where: the state InstaBox reported, the start's answer, and how long each step took.

## Credit

The sleep-and-wake experience follows the approach of Codync (Apache License 2.0, © 2026 Po Kai Lee). Its relay wakes
a provider VM when a message arrives, and its client says "Sleeping · wakes when you message" and "Waking the
computer…". 0.4.1 follows the way Codync wakes an owner's own InstaBox machine: the owner's key pasted once, and a start
through InstaBox's API when someone needs the machine (references above, from Codync's source at commit `b6cbaa5`). No
Codync code is included. dusk's InstaBox client and wake loop are written for this app.
