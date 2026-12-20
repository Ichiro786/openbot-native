import { writeFileSync } from "node:fs";
import { hkdf, hex, seal, utf8, createRelaySecrets, deviceChannelKey, base64url } from "../../../src/mobile/transport/link-crypto.ts";
import { MOBILE_LOOKUP_SALT, parseMobileLink, mobileTransports, appLinkFromUniversal } from "../../../shared/mobile-link.ts";
import { sealFrame } from "../../../src/mobile/transport/relay.ts";

const out = process.argv[2];
const code = "AB3DEF7HJK9M";
const lookupId = hex(await hkdf(utf8(code), MOBILE_LOOKUP_SALT, "lookup", 16));
const lookupKey = await hkdf(utf8(code), MOBILE_LOOKUP_SALT, "seal", 32);
const payload = {
  v: 2,
  workspace: { name: "Studio Mac", environmentId: "env-123", kind: "mac" },
  grant: { id: "g1", secret: "s3cr3t-grant-value", expiresAt: 4_102_444_800_000, issuedAt: 4_102_444_200_000 },
  via: [
    { kind: "companion", url: "http://192.168.1.20:7777", net: "lan", priority: 30 },
    { kind: "companion", url: "http://studio.tail1234.ts.net:7777", net: "tailnet", priority: 10 },
    { kind: "companion", url: "http://bad.example:7777", net: "tailnet", priority: 5 },
    { kind: "https", url: "https://Box.Example.org:443" },
    { kind: "relay", base: "https://link.dusk.bot", channel: "abcdefgh23", token: "tok_abc-DEF", key: base64url(new Uint8Array(32).fill(7)) },
  ],
};
const sealedLookup = await seal(lookupKey, lookupId, utf8(JSON.stringify(payload)));
const link = `duskbot://pair?m=${Buffer.from(JSON.stringify(payload)).toString("base64url")}`;
const parsed = parseMobileLink(link);
const phone = await createRelaySecrets();
const agent = await createRelaySecrets();
const channel = "qrstuvwx45";
const phoneKey = base64url(await deviceChannelKey(phone.priv, agent.pub, channel));
const agentKey = base64url(await deviceChannelKey(agent.priv, phone.pub, channel));
if (phoneKey !== agentKey) throw new Error("agreement mismatch");
const frameKey = new Uint8Array(32).fill(3);
const frame = await sealFrame(frameKey, channel, "to-app", { t: "head", r: "abcdefghijkl", status: 200, headers: { "content-type": "application/json" } } as never);
const hkdfVector = base64url(await hkdf(utf8("input key"), "", "info", 42));

writeFileSync(out, JSON.stringify({
  code, lookupId, sealedLookup, link, parsed,
  routes: mobileTransports(payload.via),
  universal: { "https://dusk.bot/m/pair#m=abc": appLinkFromUniversal("https://dusk.bot/m/pair#m=abc"), "https://dusk.bot/m/open?bot=b1": appLinkFromUniversal("https://dusk.bot/m/open?bot=b1") },
  x25519: { phonePriv: phone.priv, agentPub: agent.pub, channel, key: phoneKey },
  frame: { key: base64url(frameKey), channel, sealed: frame },
  hkdf: { ikm: "input key", salt: "", info: "info", length: 42, out: hkdfVector },
}, null, 2));
