// Drives the installed Eco on a real Windows, through WebView2's debugging port.
// Eco has to be started with --remote-debugging-port=9222: see .github/workflows/instalador.yml.
// Usage: node windows.mjs <EcoSonidos.exe> <folder with sample sounds> <folder for pictures>
import { chromium } from "playwright-core";
import { spawn } from "node:child_process";
import { copyFileSync, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import assert from "node:assert/strict";

const [exe, samples, pictures] = process.argv.slice(2);
const data = join(process.env.APPDATA, "app.eco.desktop"), music = join(data, "music");
mkdirSync(music, { recursive: true });
mkdirSync(pictures, { recursive: true });

const sounds = [["tune_fast.m4a", "Neón y lluvia"], ["song.mp3", "Mar adentro"], ["w.webm", "Verano 03"]];
const wave = Buffer.from(Array.from({ length: 80 }, (_, i) => 60 + Math.round(120 * Math.abs(Math.sin(i / 6))))).toString("base64");
sounds.forEach(([file], i) => { copyFileSync(join(samples, file), join(music, `s${i}.audio`)); copyFileSync(join(samples, `c${i + 1}.jpg`), join(music, `s${i}.jpg`)); });
writeFileSync(join(data, "library.json"), JSON.stringify({ tracks: sounds.map(([, title], i) => ({ id: `s${i}`, title, artist: "Prueba", audioFile: `s${i}.audio`, coverFile: `s${i}.jpg`, durationMs: 8000, addedAt: Date.now() })), playlists: [] }));
writeFileSync(join(data, "state.json"), JSON.stringify({ device_id: "0".repeat(32), waves: { s0: wave, s1: wave, s2: wave } }));

const app = spawn(exe);
app.on("exit", (code) => console.log("Eco se ha cerrado, código", code));
let browser;
for (let i = 0; !browser; i++) {
  try { browser = await chromium.connectOverCDP("http://127.0.0.1:9222"); }
  catch (e) { if (i > 30) throw e; await new Promise((r) => setTimeout(r, 1000)); }
}
try {
  let page;
  for (let i = 0; !page && i < 30; i++) {
    page = browser.contexts().flatMap((c) => c.pages())[0];
    if (!page) await new Promise((r) => setTimeout(r, 1000));
  }
  assert.ok(page, "the window has no page");
  const problems = [];
  page.on("pageerror", (e) => problems.push(e.message));
  await page.waitForSelector(".row");
  assert.equal(await page.locator("#page .row").count(), 3);
  await page.screenshot({ path: join(pictures, "windows-inicio.png") });
  for (const [i, [file]] of sounds.entries()) {
    await page.locator("#page .row .open").nth(i).click();
    // The first one long enough to count for the summary, which leaves out anything under five seconds.
    await page.waitForFunction((s) => { const a = document.getElementById("audio"); return !a.paused && a.currentTime > s; }, i === 0 ? 6 : 1, { timeout: 30000 });
    console.log("suena", file);
  }
  await page.click("#b-lyrics");
  await page.waitForTimeout(600);
  console.log("onda dibujada:", await page.evaluate(() => { const c = document.getElementById("wave"); return c && c.getContext("2d").getImageData(0, 0, c.width, c.height).data.some((v) => v > 0); }), "· carátulas:", await page.evaluate(() => [...document.querySelectorAll("#page .row img")].filter((i) => i.naturalWidth > 0).length));
  await page.screenshot({ path: join(pictures, "windows-reproductor.png") });
  await page.click("#b-play");
  // Its own sped up of a piece, which goes round and round; then as it was saved again.
  const heard = () => page.evaluate(() => ({ made: audio.src.startsWith("blob:"), seconds: audio.duration, playing: !audio.paused, at: audio.currentTime }));
  await page.locator("#page .row .open").nth(0).click();
  await page.waitForFunction(() => !audio.paused && audio.currentTime > 0.3);
  const whole = (await heard()).seconds;
  await page.click("#b-adjust");
  await page.click(".chips button >> nth=2");
  await page.waitForFunction((s) => audio.src.startsWith("blob:") && !audio.paused && Math.abs(audio.duration - s) < 0.3, whole / 1.25, { timeout: 20000 });
  await page.waitForTimeout(500);
  await page.screenshot({ path: join(pictures, "windows-modificar.png") });
  console.log("modificado:", await heard(), "guardado:", JSON.parse(readFileSync(join(data, "library.json"))).tracks[0].adjust);
  await page.click(".adjust .end .plain");
  await page.waitForFunction((s) => !audio.src.startsWith("blob:") && Math.abs(audio.duration - s) < 0.05, whole);
  await page.click(".adjust .end .primary");
  assert.equal(JSON.parse(readFileSync(join(data, "library.json"))).tracks[0].adjust, undefined);
  await page.evaluate(() => setSleep(Date.now() + 1500));
  await page.waitForFunction(() => audio.paused && sleep === null, null, { timeout: 5000 });
  console.log("el temporizador la para");
  // Adding sounds without a phone: a video, the same one again and one that is no sound.
  const add = () => page.locator("#side .nav").nth(2).click();
  await add();
  await page.setInputFiles("#adding input[type=file]", join(samples, "v.mp4"));
  await page.waitForSelector(".state .primary:enabled", { timeout: 30000 });
  await page.waitForTimeout(1500);
  await page.screenshot({ path: join(pictures, "windows-anadir.png") });
  await page.fill(".card input >> nth=0", "Desde el PC");
  await page.click(".state .primary");
  await page.waitForSelector(".done");
  const saved = JSON.parse(readFileSync(join(data, "library.json"))).tracks[0];
  assert.equal(saved.title, "Desde el PC");
  assert.ok(saved.durationMs > 1000 && statSync(join(music, saved.audioFile)).size < statSync(join(samples, "v.mp4")).size, "the audio was not taken out of the video");
  console.log("archivo guardado:", saved.durationMs, "ms · portada:", !!saved.coverFile);
  await page.setInputFiles("#adding input[type=file]", join(samples, "v.mp4"));
  await page.waitForSelector(".notice");
  await page.click(".state .plain");
  await page.setInputFiles("#adding input[type=file]", { name: "roto.mp4", mimeType: "video/mp4", buffer: Buffer.from("nada") });
  await page.waitForSelector(".problem");
  await page.click(".state .plain");
  await page.locator("#side .list").nth(1).click();
  await page.locator("#page .row .open").first().click();
  await page.waitForFunction(() => { const a = document.getElementById("audio"); return !a.paused && a.currentTime > 0.5; }, null, { timeout: 20000 });
  await page.click("#b-play");
  console.log("suena lo guardado en el PC");
  // A real link. TikTok may refuse a data centre, so its answer is only noted down.
  if (process.env.ECO_TIKTOK) for (const link of process.env.ECO_TIKTOK.split(" ")) {
    await add();
    await page.fill("#adding .field", link);
    await page.keyboard.press("Enter");
    await page.waitForSelector("#adding .state .primary:enabled, #adding .problem", { timeout: 90000 }).catch(() => {});
    await page.waitForTimeout(1500);
    const state = await page.evaluate(() => [...document.querySelectorAll("#adding .problem, #adding .notice")].map((e) => e.textContent).join(" · ") || "lista para guardar: " + [...document.querySelectorAll(".card input")].map((e) => e.value).join(" / "));
    console.log("TikTok:", state);
    await page.screenshot({ path: join(pictures, `windows-tiktok-${link.split("/").pop()}.png`) });
    if (await page.locator("#adding .state .primary:enabled").count()) { await page.click("#adding .state .primary"); await page.waitForSelector(".done"); const t = JSON.parse(readFileSync(join(data, "library.json"))).tracks[0]; console.log("TikTok guardado:", t.title, t.durationMs, "ms", statSync(join(music, t.audioFile)).size, "bytes · portada:", !!t.coverFile); }
    else if (await page.locator("#adding .state .plain").count()) await page.click("#adding .state .plain");
  }
  await page.locator("#side .nav").nth(3).click();
  await page.waitForSelector(".heard");
  await page.screenshot({ path: join(pictures, "windows-resumen.png") });
  await page.click(".time > .primary");
  const picture = join(process.env.USERPROFILE, "Pictures", `Eco ${new Date().getFullYear()}.png`);
  for (let i = 0; !existsSync(picture); i++) { assert.ok(i < 20, "the picture of the year is not saved"); await page.waitForTimeout(500); }
  copyFileSync(picture, join(pictures, "imagen-resumen.png"));
  await page.locator("#side .nav").nth(4).click();
  await page.selectOption("select", "de");
  await page.waitForFunction(() => document.querySelector("#page h1").textContent === "Einstellungen");
  await page.locator(".settings section").nth(2).locator("button").click();
  await page.waitForFunction(() => !/^Suche/.test(document.querySelector(".settings [role=status]").textContent), null, { timeout: 20000 });
  console.log("actualizaciones:", await page.textContent(".settings [role=status]"));
  await page.screenshot({ path: join(pictures, "windows-ajustes.png") });
  assert.deepEqual(problems, []);
} finally {
  await browser.close();
  app.kill();
}
