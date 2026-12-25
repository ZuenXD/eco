// Checks in a browser that adjust.js gives each sound the length, tone, part and volume that were asked for.
// Usage: node sonido.mjs [browser program]
import { chromium } from "playwright-core";
import { readFileSync } from "node:fs";
import assert from "node:assert/strict";

const browser = await chromium.launch(process.argv[2] ? { executablePath: process.argv[2] } : {});
try {
  const page = await browser.newPage();
  await page.addScriptTag({ content: readFileSync(new URL("../ui/adjust.js", import.meta.url), "utf8") });
  /** Four seconds: 440 Hz the first two and 880 Hz the rest, played as `a` says. */
  const hear = (a) => page.evaluate(async (a) => {
    const rate = 44100, x = Float32Array.from({ length: rate * 4 }, (_, i) => 0.4 * Math.sin((2 * Math.PI * (i < rate * 2 ? 440 : 880) * i) / rate));
    const made = await adjusted(await wav([x, x], rate, 1).arrayBuffer(), { ...asSaved(), ...a });
    const b = await new OfflineAudioContext(2, 1, rate).decodeAudioData(await made.arrayBuffer()), y = b.getChannelData(0);
    const tone = (from, to) => { let n = 0, first, last; for (let i = Math.floor(from * y.length) + 1; i < to * y.length; i++) if (y[i - 1] < 0 && y[i] >= 0) { n++; first ??= i; last = i; } return ((n - 1) * rate) / (last - first); };
    let top = 0, jump = 0; for (let i = 1; i < y.length; i++) { top = Math.max(top, Math.abs(y[i])); jump = Math.max(jump, Math.abs(y[i] - y[i - 1])); }
    return { seconds: b.duration, start: tone(0.05, 0.4), end: tone(0.6, 0.95), top, jump, channels: b.numberOfChannels };
  }, a);
  const near = (value, wanted, part, what) => assert.ok(Math.abs(value - wanted) <= wanted * part, `${what}: ${value}, not ${wanted}`);
  const cases = [
    [{}, 4, 440, 880, 0.4],
    [{ speed: 1.25 }, 3.2, 550, 1100, 0.4],
    [{ speed: 0.85 }, 4 / 0.85, 374, 748, 0.4],
    [{ speed: 1.25, tone: 0 }, 3.2, 440, 880, 0.4],
    [{ speed: 0.5, tone: 0 }, 8, 440, 880, 0.4],
    [{ tone: 12 }, 4, 880, 1760, 0.4],
    [{ speed: 2, tone: -12 }, 2, 220, 440, 0.4],
    [{ startMs: 2100, endMs: 3100 }, 1, 880, 880, 0.4],
    [{ volume: 0.5 }, 4, 440, 880, 0.2],
    [{ volume: 2 }, 4, 440, 880, 0.8],
  ];
  for (const [a, seconds, start, end, top] of cases) {
    const h = await hear(a), name = JSON.stringify(a);
    near(h.seconds, seconds, 0.01, `${name} length`); near(h.start, start, 0.01, `${name} tone`); near(h.end, end, 0.01, `${name} tone at the end`); near(h.top, top, 0.08, `${name} volume`);
    assert.equal(h.channels, 2);
    // A piece that does not follow the one before sounds like a click: a jump that no tone of these makes.
    assert.ok(h.jump < 1.5 * h.top * 2 * Math.PI * Math.max(start, end) / 44100, `${name} clicks: ${h.jump}`);
  }
  const loud = await hear({ volume: 2, startMs: 0 });
  assert.ok(loud.top <= 1);
  const long = await page.evaluate(async () => { const x = Float32Array.from({ length: 44100 * 180 }, () => Math.random() - 0.5), from = performance.now(); await stretch([x, x], 1.2, 44100); return performance.now() - from; });
  console.log("sonido: bien ·", cases.length, "casos · tres minutos en", Math.round(long), "ms");
} finally { await browser.close(); }
