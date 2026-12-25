"use strict";
// Plays a sound with its own speed, tone, part and volume. The saved file is read, changed in memory and never written.

/** Same rules as Adjust.kt on the phone. */
const asSaved = () => ({ speed: 1, tone: null, startMs: 0, endMs: null, volume: 1 });
const isAsSaved = (a) => !a || (Math.abs(a.speed - 1) < 0.005 && !a.tone && !a.startMs && a.endMs == null && Math.abs(a.volume - 1) < 0.005);
const pitchOf = (a) => (a.tone == null ? a.speed : 2 ** (a.tone / 12));
const playedMs = (song) => { const a = song.adjust; return a ? Math.max(0, ((a.endMs ?? song.durationMs) - (a.startMs || 0)) / a.speed) : song.durationMs; };

const breathe = () => new Promise((r) => setTimeout(r));

/**
 * Makes a sound `ratio` times as long without changing its tone. It is cut in overlapping pieces that are laid further apart or
 * closer together, each one taken from where it best continues the one before (WSOLA).
 */
async function stretch(channels, ratio, rate) {
  const length = channels[0].length, half = Math.round(rate * 0.02), reach = Math.round(rate * 0.012), out = Math.floor(length * ratio);
  if (Math.abs(ratio - 1) < 0.001 || length < 4 * half) return channels;
  const mono = channels.length === 1 ? channels[0] : channels[0].map((v, i) => (v + channels[1][i]) / 2);
  const fade = Float32Array.from({ length: half }, (_, i) => 0.5 - 0.5 * Math.cos((Math.PI * (i + 0.5)) / half));
  const results = channels.map(() => new Float32Array(out));
  results.forEach((r, c) => r.set(channels[c].subarray(0, Math.min(half, out))));
  let next = half; // where the last piece would go on by itself
  for (let at = half, n = 0; at < out; at += half, n++) {
    const ideal = Math.round(at / ratio);
    let best = ideal, top = -Infinity;
    const score = (from, step) => { let s = 0, e = 1e-6; for (let i = 0; i < half; i += step) { const v = mono[from + i]; s += v * mono[next + i]; e += v * v; } return s / Math.sqrt(e); };
    const low = Math.max(0, ideal - reach), high = Math.min(length - 2 * half, ideal + reach);
    if (next + half <= length && high >= low) {
      for (let from = low; from <= high; from += 6) { const s = score(from, 6); if (s > top) { top = s; best = from; } }
      const near = best; top = -Infinity;
      for (let from = Math.max(low, near - 5); from <= Math.min(high, near + 5); from++) { const s = score(from, 2); if (s > top) { top = s; best = from; } }
    } else best = Math.max(0, Math.min(length - 2 * half, ideal));
    channels.forEach((x, c) => {
      const r = results[c];
      for (let i = 0; i < half && at + i < out; i++) r[at + i] = (x[next + i] || 0) * (1 - fade[i]) + (x[best + i] || 0) * fade[i];
    });
    next = best + half;
    if (n % 400 === 399) await breathe();
  }
  return results;
}

/** Louder than the file allows, the peaks are rounded instead of cut. */
const soft = (v) => { const a = Math.abs(v); return a <= 0.8 ? v : Math.sign(v) * (0.8 + 0.2 * Math.tanh((a - 0.8) / 0.2)); };

function wav(channels, rate, volume) {
  const n = channels[0].length, count = channels.length, data = new DataView(new ArrayBuffer(44 + n * count * 2));
  const word = (at, text) => { for (let i = 0; i < 4; i++) data.setUint8(at + i, text.charCodeAt(i)); };
  word(0, "RIFF"); data.setUint32(4, 36 + n * count * 2, true); word(8, "WAVE"); word(12, "fmt "); data.setUint32(16, 16, true); data.setUint16(20, 1, true); data.setUint16(22, count, true);
  data.setUint32(24, rate, true); data.setUint32(28, rate * count * 2, true); data.setUint16(32, count * 2, true); data.setUint16(34, 16, true); word(36, "data"); data.setUint32(40, n * count * 2, true);
  const samples = new Int16Array(data.buffer, 44);
  for (let c = 0; c < count; c++) for (let i = 0, x = channels[c]; i < n; i++) samples[i * count + c] = Math.round(soft(x[i] * volume) * 32767);
  return new Blob([data], { type: "audio/wav" });
}

/** The sound as it has to be heard, ready to play. */
async function adjusted(bytes, a) {
  const rate = 44100, whole = await new OfflineAudioContext(1, 1, rate).decodeAudioData(bytes);
  const from = Math.min(whole.length - 1, Math.round((a.startMs / 1000) * rate)), to = Math.min(whole.length, a.endMs == null ? whole.length : Math.round((a.endMs / 1000) * rate));
  const pitch = pitchOf(a);
  let parts = Array.from({ length: Math.min(2, whole.numberOfChannels) }, (_, c) => whole.getChannelData(c).slice(from, Math.max(from + 1, to)));
  parts = await stretch(parts, pitch / a.speed, rate);
  if (Math.abs(pitch - 1) > 0.001) {
    // Played faster or slower, as a tape would: speed and tone change together.
    const context = new OfflineAudioContext(parts.length, Math.max(1, Math.ceil(parts[0].length / pitch)), rate), tape = context.createBufferSource();
    tape.buffer = context.createBuffer(parts.length, parts[0].length, rate);
    parts.forEach((x, c) => tape.buffer.copyToChannel(x, c));
    tape.playbackRate.value = pitch;
    tape.connect(context.destination); tape.start();
    const done = await context.startRendering();
    parts = parts.map((_, c) => done.getChannelData(c));
  }
  // A cut in the middle of a wave clicks, above all in a loop.
  const edge = Math.min(220, parts[0].length >> 1);
  for (const x of parts) for (let i = 0; i < edge; i++) { if (a.startMs) x[i] *= i / edge; if (a.endMs != null) x[x.length - 1 - i] *= i / edge; }
  return wav(parts, rate, a.volume);
}
