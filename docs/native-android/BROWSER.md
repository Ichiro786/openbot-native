# The bot's browser on the phone: why it was blank, and what changed

## What people saw

In 0.2.0, opening a bot's computer from the chat showed a white band in the middle of a black screen. The header said
"You're in control", but nothing the person did changed anything.

## Root causes

Four separate faults combined into that picture:

1. **No page was ever opened.** A bot's browser that has not been used yet has one tab on `about:blank`. The desktop app
   opens a start page when someone starts driving. The phone did not, so every frame it received was an empty white
   page.
2. **A fixed desktop letterbox.** The phone asked for a 1280×800 viewport whatever its own shape. On a portrait phone
   that is a short, wide white strip with black above and below: the "band".
3. **Control was misread.** The live stream's control frame says `owned` and `controlling` for the viewer the stream
   belongs to. In "together" mode both are true while **nobody** holds the browser (`held` is false). The phone ignored
   `held`, so it showed "You're in control" without a hold, and the workspace dropped its input.
4. **No address or title.** With no URL or title shown, there was no way to tell that the page was `about:blank`.

## Fixes

| Fault | Fix | Where |
|---|---|---|
| 1 | Once this phone holds control and the browser has only blank tabs, it opens the start page, once per session | `BrowserSession.openStartPage`, `Browser.blankPage` |
| 2 | The viewport takes the phone's shape at a desktop width: width = max(panel, 1280), height = panel height × width ÷ panel width, capped at 2× the width. It follows rotation, full screen and the keyboard (250 ms debounce), and is never changed while someone else drives | `BrowserSession.fit`, `resize` |
| 3 | `You` only when `held && owned && controlling`. `Agent` when the bot holds it for this viewer, `AnotherViewer` when someone else does, `Unclaimed` otherwise. **Hand back** stays handed back (`wantsControl`) | `Browser.kt` control parse |
| 4 | A frosted top bar shows the page title and "You're in control · host". Tapping it edits the address in place: a typed host opens it, anything else searches | `Computer.kt` TopBar, `Browser.addressTarget` |

The view also gained:

- a long press that holds the mouse button and drags;
- swipes that scroll the page with momentum;
- two-finger zoom and pan, with a reset pill;
- a key row (Esc, Tab, arrows, Delete, Return);
- full screen and landscape;
- frosted menus and page dialogs;
- recovery after rotation, backgrounding and dropped streams.

Rotation no longer recreates the activity (`configChanges`).

## Typing on the page

Found on the CI emulator once the page showed:

- **Text arrived twice.** The hidden field the phone types into reset itself after every change. A keyboard that is
  composing a word, or a second delivery of the same change, then sent the same text again: Google's box read
  "pixel artpixel art". The field now keeps what the keyboard composes and sends only the difference
  (`typedEdit`), so a repeated delivery sends nothing.
- **Inputs could be queued out of order.** Each input was queued from its own coroutine. They are now queued at once,
  in the order they happen.
- **Return was off screen.** The key row scrolled sideways with Return last; on a 412 dp phone the eight keys need
  about 440 dp, so Return sat beyond the edge until the row was scrolled. Backspace and Return now stay beside Close
  and only the other keys scroll.
- **Titles a script sets later were not shown.** Chrome's `targetInfoChanged` follows the address, not the title, so a
  page that changed its title after a same-document navigation kept its old title in every live view, the desktop's
  too. The workspace now reads titles back shortly after each navigation, load and newly adopted tab while someone
  watches (`server/browser/service.ts`), and a page reports a changed title (`CdpPage.onTitle`).

- **The address and title stayed on the page before a link or an in-page search.** After a navigation the page
  starts itself (a link, a form, Return in a search box), the workspace's `url` event carries the new address while its
  `tabs` list keeps the old address and title until a tab or title changes. The phone read the bar from that list. It
  now follows the `url` event, moves to the front tab's address only when the front tab changes, and shows a tab's
  title only while that tab's address matches the bar, else the host. Reproduced against an isolated workspace with
  its own Chrome.

Open:

- **Return from the phone sometimes did not search: likely cause fixed, awaiting emulator confirmation.** On some CI
  emulator runs the phone sent the text and both Return key events, the workspace accepted all three, and Google's page
  stayed unsearched; the same keys sent separately through the workspace searched every time. What differed was timing:
  the phone's input drain could put the typed text (`insertText`) and Return in **one** `input_batch`, which the
  workspace replays back to back, so Return reached Google's search box before its script had read the new text and it
  searched for nothing. Whether the two shared a batch depended on how fast the drain ran, which is why it was
  intermittent. Now a commit key (Return or Tab) never joins a batch behind other events (`BrowserInput.take`), and the
  phone holds it until 160 ms after the last typed text was sent (`BrowserSession.drain`, `COMMIT_SETTLE_MS`).
  `BrowserReturnTest` covers the batching; the fix has not yet been confirmed by a CI emulator run against real Chrome.

## Verification

| What | How | Category |
|---|---|---|
| Control parsing, blank-page detection, typed addresses, viewport maths, request summaries without typed text | `BrowserTest` | unit |
| Live stream against a real Chrome: frames arrive, resize to the phone's shape, release | `InteropTest.liveBrowser` (the fixture runs the bots' browser on Chrome for Testing) | end-to-end (CI and locally) |
| Typed text and Return open Google's results, whose title reaches the stream, also with the keyboard's shape, a resize before Return and a new tab; a click follows example.com's link | `InteropTest` against the fixture's Chrome | end-to-end (CI) |
| Start page, typing (the text arrives once), Return, the address bar, tapping example.com's link, swipe scroll on a long page, pinch zoom, menu Back, hand back and take control, full screen, landscape, background and resume | `JourneyTest.browser` on the CI emulator, screenshots 21 and 27–34 | end-to-end (CI emulator); Return failed on some runs before the batching fix, see above |
| Bots with their own VM desktop | That viewer streams over a channel that is not ported. Those bots get a sheet that says so and offers their browser | not implemented |
