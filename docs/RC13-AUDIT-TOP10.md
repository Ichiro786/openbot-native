# OpenBot Native rc13 — Deep Audit: Top 10 Ranked Additions & Improvements

> **Report only.** None of the items below are implemented in rc13 (`fix/rc13-neon-polish`). Each waits for Arshaan's greenlight before scoping into a follow-up PR.
>
> Audited against `fix/rc13-neon-polish` (branched from `origin/main` / rc12 PR #28 `00d6b4f`), the pinned OpenBot v0.94.0 contract ledger (`f919452356f475f61dc656ddf32f3c266c19e20e`, Team protocol 10), and the rc12/rc13 codebase audit. Host v0.95 routes mentioned below reflect observed contract gaps where Native has no verified v0.95 fixture in this repo; each requires live host confirmation before shipping.

---

## Summary Table

| Rank | Item | Category | Effort | Risk |
|---:|---|---|:---:|:---:|
| 1 | Atomic vault-receipt redemption for in-chat secret cards | Card behaviour / Host parity | L | High |
| 2 | Live agentic step timeline & collapsible reasoning trace waterfall | Agentic presentation / Interactions | M | Low |
| 3 | Proactive routine inbox & inline push-to-chat actions | Proactive / Routines | M | Medium |
| 4 | Browser takeover floating PiP & smooth chat-to-browser morph | Browser takeover / Animation | M | Medium |
| 5 | Automatic memory-update receipts & inline "Remembered" diff chips | Memory auto-update | M | Low |
| 6 | Automatic skill-suggestion banner & one-tap bot skill install | Automatic skills | M | Low |
| 7 | Per-frame chat & card scroll perf pass (zero-alloc markdown, hoisted `animateContentSize`) | Perf / Stutter hotspots | M | Low |
| 8 | M3E shared-element morphs for approval cards → receipts & header → profile | Animations | M | Medium |
| 9 | Real-time voice-call / waiting-question read-aloud bridge | Interactions / v0.94 parity | S | Medium |
| 10 | Live v0.94/v0.95 host-capability banner & honest feature-matrix diagnostics | Host v0.94/v0.95 parity | S | Low |

---

## 1. Atomic Vault-Receipt Redemption for In-Chat Secret Cards
- **What:** Replace the split "save to vault, then send empty skip answer" flow with a single host-bound atomic redemption RPC that binds `(agentId, turnId, blockId, requestId)` to either a saved vault entry or encrypted private fields, returning only an opaque receipt ID and terminal status.
- **Why it matters to Arshaan:** Right now, saving a login, card, or API key inside chat works via `/v1/admin/vault/save` or `/v1/admin/vault/v2/save`, but the host's `/v1/prompts/respond` has no receipt binding — so the prompt card can only settle as "skipped", forcing awkward manual resume or confusing "Saved vs. Skipped" status. This is the single biggest trust/UX gap in in-chat credential and custom secret flows.
- **User-visible effect:** Tapping **Save & Continue** with biometric confirmation atomically marks the in-chat card as **Saved to Vault · Resuming**, collapses it into a compact receipt pill, and immediately resumes the bot turn — zero secrets ever enter chat, logs, or prompt answers.
- **Effort:** L (requires coordinated host contract + Native client update)
- **Risk:** High (security boundary: must never fall through to ordinary agent answers in `attention-registry.ts`; requires strict server validation of `agentId`/`turnId`/`blockId`/`requestId` and biometric gate).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/OpenBotPromptCard.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/VaultForm.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/settings/PrivateForm.kt`
  - Host (v0.94/v0.95 blocker): `POST /v1/admin/vault/save`, `POST /v1/admin/vault/v2/save`, `POST /v1/prompts/respond`, proposed new host route `POST /v1/prompts/redeem-vault` (`src/main/team-api/route-vault.ts`, `src/main/team-api/route-agents.ts`, `src/backend/agent/attention-registry.ts`).
- **Acceptance criteria:**
  - Host advertises a capability flag (e.g. `vault-receipt-v1`).
  - Biometric-verified save invokes the atomic route once; card transitions directly to `saved` receipt state without sending an empty skip answer.
  - Aadhaar/identity-number and arbitrary secret fields remain blocked unless explicitly added to the typed host vault schema.
  - Unit + interop test confirms zero plaintext secret bytes appear in chat payload, outbox, or logs.

---

## 2. Live Agentic Step Timeline & Collapsible Reasoning Trace Waterfall
- **What:** Replace flat turn status text with an expressive, collapsible M3E step timeline card showing live tool calls, agent handoffs, durations, error reasons, and final completion receipts — mirroring desktop `TraceWaterfall` and mobile turn-step views.
- **Why it matters to Arshaan:** When bots run multi-step browser/code/research tasks, watching a generic "Working…" leaves you guessing whether the bot is thinking, stuck on a tool, waiting on another bot, or retrying a failure.
- **User-visible effect:** Each active or finished turn shows a compact expandable pill (e.g. `3 steps · 8.2s · Search, Browser, Summary`). Expanding reveals ordered M3E step rows with status glyphs (running shimmer, check, error badge with host reason), elapsed time per step, and agent-handoff avatars — automatically collapsing when the final answer lands.
- **Effort:** M
- **Risk:** Low (read-only projection over existing sync/trace data; must stay throttled during streaming to avoid jank).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/TurnParts.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Transcript.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/ConversationUi.kt`
  - Host routes/events: Team sync message logs & runtime snapshots (`activeTurns`, `failedTurns`, persisted trace metadata; `recipientAgentIds` handoff steps).
- **Acceptance criteria:**
  - Displays running, completed, failed, and stopped steps with host-supplied duration/reason when available.
  - Never fabricates fake durations or hides terminal errors.
  - Collapses cleanly on turn completion without jumping scroll position.
  - Respects `LocalOpenBot.current.reducedMotion` (instant expand/collapse, no pulsing shimmer when disabled).

---

## 3. Proactive Routine Inbox & Inline Push-to-Chat Actions
- **What:** Surface upcoming and recently completed autonomous routines in a dedicated M3E "Proactive" strip/section (inside Home or Calendar) with one-tap **Run now**, **Snooze/Pause**, **Open result in chat**, and grouped notification actions — instead of burying routines inside plain editor rows.
- **Why it matters to Arshaan:** OpenBot's value jumps dramatically when bots proactively monitor, brief, and act on schedules. Right now `AutomationPages.kt` exposes raw list rows under nested editors with minimal visual clarity.
- **User-visible effect:** Users see a calm, scannable daily timeline card of scheduled runs and last-run results (success/failed badge + 1-line summary), and tapping any run opens the exact chat thread/output immediately.
- **Effort:** M
- **Risk:** Medium (must guard against stale routine snapshots and require confirmation for immediate re-runs or deletes).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/editors/AutomationPages.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/AutomationEditors.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/PlatformState.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/platform/Notifications.kt`
  - Host routes: `POST /v1/routine-calendar` (`routine-calendar-v1`), `POST /v1/routines-once/list` (`routines-once-v1`), `/v1/agents/:id/routines`, `/v1/channels/routines/*`.
- **Acceptance criteria:**
  - Cached-first rendering of the next 30 days of scheduled/recent routine runs.
  - Failed runs show honest host error text and a one-tap Retry / Open chat button.
  - Paused routines stay visually distinct from active ones; all actions have 48dp targets.
  - Zero fabricated local schedules when host lacks `routine-calendar-v1`.

---

## 4. Browser Takeover Floating PiP & Smooth Chat-to-Browser Morph
- **What:** When an agent requests an explicit browser handoff (`browser-takeover-requested`), present a compact, finger-dismissible M3E handoff banner inside chat with a live tab thumbnail preview, and morph smoothly into `OpenBotBrowser` while keeping **Hand back** pinned centre-bottom (preserving rc12's explicit-only takeover rule).
- **Why it matters to Arshaan:** Today's takeover works safely (`browserRequests` bound to `botId`/`tabId`/`requestId`), but switching from chat into the full browser screen feels abrupt, and users lose sight of the agent's last message while typing on a page.
- **User-visible effect:** An explicit takeover request slides in as an expressive tonal card with the site title/host and countdown expiry; tapping **Take control** zooms/morphs into the browser view with the requested task context in a subtle top pill and **Hand back** anchored cleanly centre-bottom.
- **Effort:** M
- **Risk:** Medium (must preserve rc12's strict `requestId` + expiry verification so revoked/expired requests can never grant control).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/computer/OpenBotBrowser.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/ControlPill.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/Browser.kt`
  - Host routes/events: `browser-takeover-requested`, `browser-takeover-resolved`, `POST /v1/browser-takeovers/respond`.
- **Acceptance criteria:**
  - Take control only appears for a live, unexpired, bot-and-tab-matched takeover request.
  - Expiry timer ticks smoothly and invalidates control immediately when expired or resolved.
  - Reduced-motion setting switches the zoom morph to a fast fade.
  - Existing `Rc12Test.takeoverRequiresMatchingLiveRequest` remains green.

---

## 5. Automatic Memory-Update Receipts & Inline "Remembered" Diff Chips
- **What:** Show a quiet, undoable inline chip in chat whenever a bot adds or updates a memory automatically (with a one-tap **Edit** or **Forget** action that routes to the existing memory PATCH/DELETE APIs), and surface the exact memory inclusion mode (`Essential` / `Searchable` / `Automatic`).
- **Why it matters to Arshaan:** Right now automatic memories are only inspectable by navigating deep into `Bot profile → Memory` (`Profiles.kt:agentMemory`), making it hard to notice when a bot silently saved an outdated or wrong preference.
- **User-visible effect:** Right beneath the reply that triggered a memory change, a subtle M3E pill reads `Remembered: Prefers concise summaries · Edit · Undo`. Tapping **Edit** opens a clean bottom sheet; tapping **Undo** deletes that memory immediately.
- **Effort:** M
- **Risk:** Low (uses existing CRUD routes; requires host event or delta diff to detect newly written memory IDs without false positives).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/editors/Profiles.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/Editors.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Transcript.kt`
  - Host routes: `GET /v1/agents/:id/memories`, `PATCH /v1/agents/:id/memories/:memoryId`, `DELETE /v1/agents/:id/memories/:memoryId`, `agent-builtin-memory-v1`, `agent-memories-v1` inclusion endpoint.
- **Acceptance criteria:**
  - Only renders when a memory record is actually confirmed created/updated by the host (never inferred from assistant prose).
  - Edit/Undo respect admin permissions and show honest read-only messaging otherwise.
  - Memory constellation in `Profiles.kt` stays intact with consistent M3E styling.

---

## 6. Automatic Skill-Suggestion Banner & One-Tap Bot Skill Install
- **What:** When a user repeats a workflow or a bot reports a missing capability/skill, show a tasteful one-tap **Suggested skill** card inside chat or the bot's Skills drawer that previews the skill's exact instructions and installs/enables it with confirmation (reusing `ListingSheet` + `SkillManager`).
- **Why it matters to Arshaan:** Currently finding and installing skills requires manually leaving chat, opening Templates/Marketplace, switching to Skills, searching, opening a sheet, and picking which bot to install on.
- **User-visible effect:** Users can go from "bot lacks this playbook" → preview instructions & version → **Install on <Bot>** in two taps without losing their chat scroll position.
- **Effort:** M
- **Risk:** Low (never auto-installs silently; explicit user confirmation + host admin check required, preserves modified-skill overwrite warning).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/settings/OpenBotTemplates.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/Marketplace.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Chat.kt`
  - Host routes: `/v1/plugins/catalog`, skill install/set-enabled/uninstall routes, `POST /v1/admin/skills/github/read` (`github-skills-v1`).
- **Acceptance criteria:**
  - Suggestions strictly come from real marketplace/catalog listings or host metadata (never hallucinated skill IDs).
  - Always displays creator, version, and full instructions before install.
  - Respects `agents` admin permissions and offline state.

---

## 7. Per-Frame Chat & Card Scroll Perf Pass (Markdown Memoization & `animateContentSize` Audit)
- **What:** Eliminate recomposition/layout hotspots found during the audit: memoize parsed markdown blocks strictly by `(messageId, revision, textHash)` across `Transcript.kt` / `RichCards.kt`, audit every bare `animateContentSize()` inside lazy lists (`AppFrame.kt:290`, `Connectors.kt:188,350`, `Profile/Agent.kt:364`), and replace `150` scattered `remember`/`animate`/`blur`/`haze` hits in `Chat.kt` + `Transcript.kt` with stable keys and single-source-of-truth motion specs.
- **Why it matters to Arshaan:** Heavy chats (long markdown answers, multiple rich cards, active streaming) are the #1 source of micro-jank on 120Hz phones, especially right as the keyboard animates or a reply streams in.
- **User-visible effect:** Silky 120Hz scrolling through long transcripts and cards, zero mid-fling layout pops, cooler device during long streaming turns.
- **Effort:** M
- **Risk:** Low (internal performance refactor; verify with Macrobenchmark `:benchmark` profile build + `ChatOpenCostTest`).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Chat.kt` (1,201 lines), `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Transcript.kt` (1,108 lines), `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Markdown.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/RichCards.kt` (725 lines), `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/AppFrame.kt`
  - Also split oversized `ModelSheet.kt` (1,531 lines) and `Composer.kt` (1,427 lines) into focused feature files to keep compose compiler stability reports clean.
- **Acceptance criteria:**
  - Compose compiler stability reports (`-PcomposeReports`) show zero unstable hot parameters in `TranscriptRow` and `RichCard`.
  - No bare `animateContentSize()` without `motion.size` inside scrollable lazy items.
  - Benchmark frame p95 improves or holds flat with zero visual regressions.

---

## 8. M3E Shared-Element Morphs: Approval Cards → Receipts & Chat Header → Bot Profile
- **What:** Wire `SharedTransitionLayout` / progress-driven morphs for the two highest-payoff hero moments listed in `compose-m3e`: (a) answering an approval/confirm card morphs the card smoothly into its settled receipt chip instead of snapping, and (b) tapping the chat header avatar/name morphs smoothly into the Bot Profile hero card.
- **Why it matters to Arshaan:** rc12/rc13 nailed search-header collapse, long-press blur peek, and the expressive reasoning slider — these two remaining morphs complete the M3E signature feel across the core chat loop.
- **User-visible effect:** Every approval feels tactile and finalized; opening/closing a bot profile feels spatially connected to the conversation.
- **Effort:** M
- **Risk:** Medium (must NOT touch or interfere with the pinned-bots carousel or shrink-into-row predictive-back closing animation; must honour `LocalOpenBot.current.reducedMotion`).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/OpenBotPromptCard.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/Chat.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/profile/Profile.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/common/Transitions.kt`
- **Acceptance criteria:**
  - Zero ghosting or previous-screen bleed-through during enter/exit.
  - Predictive back from chat into Home row remains pixel-identical.
  - Reduced-motion replaces morphs with fast crossfade (`motion.effectsFast()`).

---

## 9. Live Voice-Call Reading of Pending Question Cards
- **What:** During an active Gemini Live call, automatically detect when the current bot posts a live non-secret pending question/approval card and offer a natural spoken prompt (with explicit screen confirmation for destructive actions or approvals — never auto-approving by voice).
- **Why it matters to Arshaan:** Listed open in `PARITY.md` rc10: when hands-free on a call, users currently miss that the bot is blocked on a question card unless they stare at the screen.
- **User-visible effect:** The voice assistant calmly reads the question and options aloud; for choices it can relay the user's answer back to the thread, while sensitive/destructive approvals still require an explicit tap on screen.
- **Effort:** S
- **Risk:** Medium (security rule: voice must NEVER approve secrets, vault cards, payments, or destructive tool approvals).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/data/VoiceCall.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/call/Call.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/chat/OpenBotPromptCard.kt`
  - Host routes: existing `/v1/prompts/respond` (non-secret choices only).
- **Acceptance criteria:**
  - Secret/vault/payment/destructive cards are summarized as "Needs your tap on screen" without reading sensitive fields.
  - Spoken choice answers require matching `requestId` and active non-expired prompt state.
  - Works with existing mute/end/interruption controls.

---

## 10. Host v0.94/v0.95 Capability Banner & Honest Feature-Matrix Diagnostics
- **What:** Add a clean read-only "Server capabilities" screen under `Settings → About / Advanced` displaying the paired host version, Team protocol version, advertised capabilities (`offered` / `absent`), and exact explanations for any gated features (e.g. `vault-receipt-v1`, `routine-calendar-v1`, `github-skills-v1`, `agent-fast-mode-v1`, `library-folders-v1`, `workflows-pause-v1`, `workflows-github-v1`, `email-v1`, FCM registration state).
- **Why it matters to Arshaan:** As OpenBot evolves rapidly (v0.92 → v0.94 → v0.95), knowing in 1 second whether a missing toggle or button is a Native gap vs. an older/unconfigured host saves hours of debugging.
- **User-visible effect:** One tidy M3E grouped inset card list showing Ready / Missing on host / Admin required / Not configured (e.g. Firebase push keys) — zero silent dead buttons or guessing.
- **Effort:** S
- **Risk:** Low (pure read-only diagnostics over already-negotiated session metadata).
- **Exact files / host routes involved:**
  - Native: `app/src/main/kotlin/bot/openbot/nativeapp/ui/settings/Settings.kt`, `app/src/main/kotlin/bot/openbot/nativeapp/ui/settings/OpenBotAdministration.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/IntegrationSession.kt`, `app/src/main/kotlin/io/github/ichiro786/openbotnative/data/openbot/PlatformState.kt`
  - Host metadata: capability negotiation set (`offered` / `absent`), `/v1/me` role, Team protocol version.
- **Acceptance criteria:**
  - Never leaks tokens, API keys, OAuth URLs, or private server secrets.
  - Clearly distinguishes `host unsupported`, `account lacks admin role`, `offline`, and `client not configured (FCM)`.
  - Copyable redacted diagnostics summary for quick bug reports.

---

## Additional Honest Notes (Host v0.94 / v0.95 Gaps Observed)
- **AG-UI streaming wire protocol:** Neither OpenBot v0.94 desktop/mobile nor the audited host contracts expose a standalone AG-UI SSE endpoint; Native consumes A2UI/CUSTOM payloads embedded in Team protocol-10 messages only.
- **ZIP template import:** Binary archive upload channel is not supported in Native (`OpenBotTemplates.kt` notes this honestly).
- **Hosted servers & billing purchase flows:** Read-only summaries exist in data layer; account purchase/checkout stays out of scope (`ServerPages.kt`).
- **Aadhaar / custom ID numbers & payment authorization:** Host vault schema defines login, card (no CVV), contact (10 fields), and v2 API key only.
- **Firebase push (FCM):** Client code wired, but release builds require `OPENBOT_NATIVE_FCM_*` secrets + matching host registration.
- **Verification note:** No paired v0.94/v0.95 host or physical Android device was attached during this audit; live interop and device feel remain Arshaan's verdict.
