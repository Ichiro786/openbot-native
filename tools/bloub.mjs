// Run with node tools/bloub.mjs /path/to/node_modules/@norbert_bodziony/bloub
// from the repository root. Use the version pinned by OpenBot v0.92.
import { readFileSync, writeFileSync, copyFileSync } from "node:fs"
import { resolve } from "node:path"
import { pathToFileURL } from "node:url"

const root = resolve(process.argv[2])
const pkg = JSON.parse(readFileSync(root + "/package.json", "utf8"))
if (pkg.name !== "@norbert_bodziony/bloub" || pkg.version !== "0.7.0") throw Error("Expected Bloub 0.7.0")
const { BotEngine, EXPRESSIONS, SHAPES } = await import(pathToFileURL(root + "/dist/package/server.js"))
const base = "app/src/main/assets/bloub/"
const copy = name => copyFileSync(root + "/dist/package/assets/" + name + ".webp", base + name + ".webp")
const poses = []
const paths = []
const flat = []
function felt(eye) {
  const [a, b, c, d, x, y] = eye.matrix.slice(7, -1).split(",").map(Number)
  // The idle rest pad stays round when the expression lowers the eyelids.
  const w = eye.w * Math.hypot(a, b) / Math.hypot(a, b / eye.rest)
  const h = eye.h * Math.hypot(c, d) / Math.hypot(c, d / eye.rest)
  return [w, h, a, b / eye.open, c, d / eye.open, x, y].map(v => +v.toFixed(4))
}
for (const { id, radii } of SHAPES) {
  if (id === "goutte") continue
  copy("forme-" + id)
  paths.push(id + " " + new BotEngine(100, "idle", radii).sample(0).bodyPath)
  for (const face of EXPRESSIONS) {
    const still = new BotEngine(100, "idle", radii, face).sample(0)
    flat.push([id, face.id, ...still.eyes.flatMap(e => [e.w, e.h, e.matrix.slice(7, -1)])].join(","))
    const engine = new BotEngine(100, "idle", radii, face)
    engine.setLook({ yaw: 0, pitch: 0, mix: 0, spin: 0, wander: 0.4 }, 0, 1 / 30)
    const { eyes } = engine.sample(4)
    poses.push([id, face.id, ...eyes.flatMap(felt)].join(","))
  }
}
// Explicit mobile droplet. Approximate Bloub core's two-circle hull and lower the
// face into its round base. Automatic OpenBot seeds still replace goutte.
paths.push("goutte M-5 -99 Q0 -108 5 -99 L59 -4 A68 68 0 1 1 -59 -4 Z")
for (const rows of [poses, flat]) {
  for (const row of rows.filter(line => line.startsWith("cercle,"))) {
    const fields = row.split(",")
    fields[0] = "goutte"
    for (const i of [2, 3, 8, 9, 10, 11, 16, 17]) {
      fields[i] = +(Number(fields[i]) * .68 + (i === 9 || i === 17 ? 29 : 0)).toFixed(4)
    }
    rows.push(fields.join(","))
  }
}
copy("fred-oeil0-x")
copy("fred-oeil0-y")
writeFileSync(base + "poses.csv", poses.join("\n") + "\n")
writeFileSync(base + "flat.csv", flat.join("\n") + "\n")
writeFileSync(base + "paths.txt", paths.join("\n") + "\n")
