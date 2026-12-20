// An isolated workspace for the native app's interop tests (docs/verification/README.md): a fake-engine harness, a
// local link service with the workspace's phone hub and a companion sidecar, its bots' browser on a real Chrome when
// NATIVE_FIXTURE_CHROME names one. Writes what a phone needs to pair to the file given, then serves until stopped.
//   node --experimental-strip-types apps/android-native/tools/phone-fixture.ts <out.json>
import { randomBytes } from "node:crypto";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { createServer, type Server } from "node:http";
import { tmpdir } from "node:os";
import { join } from "node:path";

import { createMobileSessions } from "../../companion/src/mobile.ts";
import { createProxyHandler } from "../../companion/src/proxy.ts";
import { sha256hex, x25519Pair } from "../../../electron/vps-link-protocol.mjs";
import { createPhoneHub, harnessSync } from "../../link-service/agent.mjs";
import { createLinkService } from "../../link-service/src/app.mjs";
import { installAgentBrowserBinary } from "../../../server/browser-engine.ts";
import { launchVerificationServer } from "../../../scripts/control-dusk.ts";

const out = process.argv[2];
if (!out) throw new Error("usage: phone-fixture.ts <out.json>");
const listen = (server: Server) => new Promise<number>((resolve) => server.listen(0, "127.0.0.1", () => resolve((server.address() as { port: number }).port)));
const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));
/** One bot with a long conversation of mixed lengths, for measuring frames while it scrolls. */
function longChat(now: number) {
  const lines = [
    "Can you plan the week's meals around what's already in the fridge?",
    "Sure. **Monday**: the chicken thighs with the last of the rice.\n\n- marinate tonight\n- roast at 200°C for 35 minutes\n\nTuesday can use the leftover rice for a quick fried rice.",
    "What about something vegetarian midweek?",
    "Wednesday: a chickpea and spinach curry. It takes 25 minutes and keeps well, so make a double batch for Thursday's lunch.",
    "ok",
    "And for the weekend, a slow ragù on Saturday leaves enough for Sunday lasagne. I'll add the shopping list below:\n\n1. tinned tomatoes ×3\n2. mince, 500 g\n3. lasagne sheets\n4. parmesan",
  ];
  const messages = Array.from({ length: 80 }, (_, i) => ({
    id: `ledger-${i + 1}`, role: i % 2 === 0 ? "user" : "bot", text: lines[i % lines.length],
    at: now - (80 - i) * 90_000, parentId: i === 0 ? null : `ledger-${i}`,
  }));
  return {
    format: "dusk.backup", version: 1, name: "long chat", exportedAt: now, warnings: [], groups: [], routines: [],
    bots: [{
      key: "ledger", name: "Ledger", title: "", description: "", soul: "", section: "", color: "teal", mascotBody: "loaf",
      chiefOfStaff: false, hidden: false, playbooks: [], activeTask: "week",
      tasks: [{ key: "week", title: "Meals this week", createdAt: messages[0].at - 60_000, activeLeafId: messages.at(-1)!.id, messages }],
    }],
  };
}

const cleanups: Array<() => unknown> = [];
const stop = async () => { for (const cleanup of cleanups.reverse()) { try { await cleanup(); } catch { /* best effort */ } } process.exit(0); };
process.on("SIGINT", stop);
process.on("SIGTERM", stop);

const dir = mkdtempSync(join(tmpdir(), "dusk-native-fixture-"));
cleanups.push(() => rmSync(dir, { recursive: true, force: true }));
const chrome = process.env.NATIVE_FIXTURE_CHROME?.trim();
const browser = chrome ? { binaryPath: await installAgentBrowserBinary({ dataDir: join(dir, "agent-browser") }), executablePath: chrome } : undefined;
const server = await launchVerificationServer(process.env, undefined, undefined, browser);
cleanups.push(() => server.close());
const harness = server.info.url;
const owner = async (method: string, path: string, body?: unknown) => {
  const response = await fetch(`${harness}${path}`, { method, headers: body === undefined ? {} : { "content-type": "application/json" }, body: body === undefined ? undefined : JSON.stringify(body) });
  return { status: response.status, body: await response.json().catch(() => null) as any };
};

const service = createLinkService({ base: "http://link.test", dataDir: join(dir, "link"), scriptPath: "apps/link-service/install.sh", agentPath: "apps/link-service/agent.mjs", trustProxy: false });
const relayServer = createServer((req, res) => void service.handler(req, res));
const relayBase = `http://127.0.0.1:${await listen(relayServer)}`;
cleanups.push(() => { relayServer.closeAllConnections(); relayServer.close(); service.close(); });
const tunnel = "nativetest", vpsToken = randomBytes(32).toString("base64url");
service.store.tunnels.set(tunnel, { id: tunnel, createdAt: Date.now(), vpsVerifier: sha256hex(vpsToken), appVerifier: sha256hex(randomBytes(32).toString("base64url")), seenAt: null });
const port = Number(new URL(harness).port);
const hub = createPhoneHub({ base: relayBase, id: tunnel, token: vpsToken, keys: x25519Pair(), server: { host: "127.0.0.1", port }, sync: harnessSync({ host: "127.0.0.1", port }), log: () => {} });
void hub.run();
cleanups.push(() => hub.stop());

const mobile = createMobileSessions({ file: join(dir, "mobile-sessions.json") });
const proxy = createProxyHandler({ harnessPort: port, mobile, authenticate: () => null, redeem: () => ({ error: "no companion pairing here" }), serverName: () => "Test Mac" });
const companionServer = createServer(proxy);
companionServer.on("upgrade", proxy.upgrade);
const companion = `http://127.0.0.1:${await listen(companionServer)}`;
cleanups.push(() => { companionServer.closeAllConnections(); companionServer.close(); });

const bot = await owner("POST", "/api/bots", { name: "Rivet", color: "orange" });
const botId = bot.body?.bot?.id;
if (typeof botId !== "string") throw new Error(`no bot: ${bot.status}`);

async function pairing(body: unknown, wantRelay: boolean) {
  for (let attempt = 0; attempt < 40; attempt += 1) {
    const answer = await owner("POST", "/api/mobile/pairing", body);
    if (answer.status === 200 && (!wantRelay || answer.body.payload.via.some((one: { kind: string }) => one.kind === "relay"))) return answer.body;
    await sleep(300);
  }
  throw new Error("no pairing");
}
const relayPairing = await pairing({}, true);
// an emulator reaches the computer it runs on at 10.0.2.2
const phoneHost = process.env.PHONE_HOST;
const companionUrl = phoneHost ? companion.replace("127.0.0.1", phoneHost) : companion;
const companionPairing = await pairing({ companion: [{ url: companionUrl, kind: "lan", priority: 30 }] }, false);
// the last release pairs with its own link before it is upgraded to this build
if (process.env.UPGRADE_LINK_OUT) {
  const earlier = await pairing({ companion: [{ url: companionUrl, kind: "lan", priority: 30 }] }, false);
  writeFileSync(process.env.UPGRADE_LINK_OUT, earlier.link);
}

await owner("POST", `/api/bots/${botId}/messages`, { text: "Say hello in one short sentence.", sendId: crypto.randomUUID() });
for (const [name, color, mascotBody, pinned] of [["Quill", "purple", "drip", true], ["Tally", "green", "loaf", true], ["Nova", "blue", "boxo", false]] as const) {
  const made = await owner("POST", "/api/bots", { name });
  if (made.body?.bot?.id) await owner("PATCH", `/api/bots/${made.body.bot.id}`, { color, mascotBody, pinned });
}
await owner("PATCH", `/api/bots/${botId}`, { color: "orange", mascotBody: "hoot", pinned: true });
const ledger = longChat(Date.now());
const imported = await owner("POST", "/api/teams/import?mode=add", ledger);
if (imported.status !== 200 && imported.status !== 201) throw new Error(`no long chat: ${imported.status}`);
writeFileSync(out, JSON.stringify({
  harness, relayBase, companion, botId, browser: Boolean(browser),
  relay: { link: relayPairing.link, code: relayPairing.code ?? null },
  companionLink: companionPairing.link,
}, null, 2));
if (process.env.LINK_OUT) writeFileSync(process.env.LINK_OUT, companionPairing.link);
console.log(`phone fixture ready: ${out}`);
await new Promise(() => {});
