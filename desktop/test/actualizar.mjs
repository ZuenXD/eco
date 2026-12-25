// Checks on a real Windows that Eco updates itself when it closes, and only to installers with its signature.
// Usage: node actualizar.mjs <installed program> <signed newer installer> <its version>
// The program has to be built with ECO_TEST_SITE=http://127.0.0.1:8099 and ECO_TEST_KEY: see .github/workflows/instalador.yml.
import { execFileSync, spawn } from "node:child_process";
import { existsSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import http from "node:http";
import { join } from "node:path";
import assert from "node:assert/strict";

const [exe, installer, version] = process.argv.slice(2);
const waiting = join(process.env.LOCALAPPDATA, "app.eco.desktop", "update", "Eco-Setup.exe"), state = join(process.env.APPDATA, "app.eco.desktop", "state.json");
const shortcut = join(process.env.USERPROFILE, "Desktop", "Eco.lnk");
const good = readFileSync(installer);
let file = good, asked = 0;
http.createServer((q, r) => {
  asked++;
  if (q.url === "/file") return r.end(file);
  r.end(JSON.stringify({ tag_name: "v" + version, body: "Prueba", assets: [{ name: `Eco-Setup-${version}.exe`, browser_download_url: "http://127.0.0.1:8099/file" }] }));
}).listen(8099, "127.0.0.1");

const sleep = (ms) => new Promise((r) => setTimeout(r, ms));
async function until(what, done, seconds = 60) {
  for (let i = 0; !done(); i++) { assert.ok(i < seconds * 2, what); await sleep(500); }
  console.log("bien:", what);
}
const installed = () => /DisplayVersion\s+REG_SZ\s+(\S+)/.exec(execFileSync("reg", ["query", "HKCU\\Software\\Microsoft\\Windows\\CurrentVersion\\Uninstall\\Eco", "/v", "DisplayVersion"], { encoding: "utf8" }))[1];
function open() { const p = spawn(exe); p.gone = new Promise((r) => p.on("exit", r)); return p; }
/** As a person does, with the window's own button. */
async function close(p) { execFileSync("taskkill", ["/PID", String(p.pid)]); await Promise.race([p.gone, sleep(20000).then(() => assert.fail("it does not close"))]); }

const before = installed(), old = readFileSync(exe);
assert.notEqual(before, version);

// One byte changed on the way: neither kept nor installed.
file = Buffer.from(good); file[file.length >> 1] ^= 1;
let eco = open();
await until("la busca al abrirse", () => asked >= 2);
await sleep(4000);
assert.ok(!existsSync(waiting));
await close(eco); await sleep(5000);
assert.equal(installed(), before);
console.log("bien: una alterada no se instala");

// Turned off: it does not even ask.
const saved = readFileSync(state, "utf8");
writeFileSync(state, JSON.stringify({ ...JSON.parse(saved), no_auto_update: true }));
file = good; asked = 0;
eco = open(); await sleep(8000); await close(eco);
assert.equal(asked, 0);
console.log("bien: apagado en Ajustes no busca nada");

// The good one, with the shortcut taken off the desktop: it must not come back.
writeFileSync(state, saved);
rmSync(shortcut, { force: true });
eco = open();
await until("la descarga", () => existsSync(waiting));
await sleep(3000);
assert.equal(installed(), before);
await close(eco);
await until("se instala sola al cerrarse", () => installed() === version && existsSync(exe) && !readFileSync(exe).equals(old));
assert.ok(!existsSync(shortcut), "the shortcut came back");
await sleep(2000);
eco = open(); await until("la nueva se abre y recoge", () => !existsSync(waiting), 20);
await sleep(3000); assert.equal(eco.exitCode, null);
await close(eco);
console.log("de", before, "a", installed());
process.exit(0);
