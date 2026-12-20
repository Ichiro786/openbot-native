# Rooms: several bots in one conversation

A room is one conversation with several bots. The workspace already runs rooms: who answers, turn-taking, holds and
handoffs all happen on the server. The phone shows rooms, makes them and changes them through the same routes the
desktop uses. It never decides on its own which bot answers.

## Who answers

A room's `defaultResponder` says who answers a message that names nobody. The phone offers the four kinds the
server accepts (`checkedGroupResponder`):

| Mode on the phone | Wire | What happens |
|---|---|---|
| dusk picks | `{"kind":"auto"}` | The workspace picks the member best placed to answer each message (the default for new rooms) |
| Everyone answers | `{"kind":"everyone"}` | Every member replies, side by side |
| Only who you @mention | `{"kind":"mentions"}` | Members stay quiet until a message names them |
| One lead | `{"kind":"member","botId":…,"leader":true}` | One member answers and hands parts to the others |

`protocol/Rooms.kt` models this as `Responder`, which converts to and from that JSON.

## Making and changing rooms

- **New room.** It can be opened three ways:
  - from a bot's hold menu ("New room with …");
  - from the selection bar after picking bots;
  - with the bots preselected.

  The sheet has a name (optional: the workspace names it after the first member otherwise), member chips with each bot's
  face, and the mode, plus who leads when one does. It needs two bots or more. It sends
  `POST /api/groups {name, memberIds, setup: {bulletin: "", defaultResponder}}`, so the room is set up at once, then
  opens the room.
- **Room sheet.** Tapping a room's header opens its members and its mode. Changing the mode sends
  `PATCH /api/groups/:id {defaultResponder}`. The workspace allows that only for an admin session, so the sheet lets
  only a phone paired with admin rights change it, and says so otherwise.
- **@mentions.** Typing `@` in a room suggests its members by name. Choosing one completes `@Name `. On send,
  `mentioned()` finds the members named with an `@` (a longer name wins over one it contains, and an email address is
  not a mention) and sends their ids as `mentions` with the message. Mentions are kept in the outbox with the message,
  so a queued message keeps them.

## Faces

A room's avatar tiles its members' pixel faces in one squircle: one, two side by side, one and two, or four. With more
than four members, the fourth tile counts the rest. It is used in both home styles' rows and in the room's header.

## Home list

- A pinned bot appears once, in the pinned tiles, and never again in the list below (it used to appear twice).
- Other bots follow the fleet's saved order, the same order the desktop sidebar uses. Rooms come after them, newest
  first.
- **Reorder pinned** (from a pinned bot's hold menu) turns the tiles into a list with drag handles. Dropping a bot saves
  the order with `PUT /api/bots/order {botIds}`, which moves only those bots and leaves every other bot in place. So the
  desktop and other phones show the same order. A refusal puts the old order back. Each row also has Move up and Move
  down accessibility actions.
- **Select** (hold a bot, or hold a room) picks chats. Taps then add or remove chats. The bar offers:
  - Pin or Unpin;
  - Mark as read;
  - a new room with the picked bots.

  Back or × ends picking.

## Verification

| What | How | Category |
|---|---|---|
| Responder JSON, partial reorder, mention parsing, an outbox from before mentions | `RoomsTest` | unit |
| Reorder pinned by dragging; the list shows no pinned bot; select; a new room with two bots where everyone answers; `@` suggests a member and the message sends; room sheet; the new room on home | `JourneyTest.rooms` on the CI emulator, screenshots 38–43 | end-to-end (CI emulator) |
| Changing a room's mode from the phone | The CI phone is not paired with admin rights. The sheet's read-only state is what runs | untested (admin path) |
