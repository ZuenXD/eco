"use strict";
// All text from the library is written with textContent, never as HTML.

const { invoke, convertFileSrc } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);
const audio = $("audio");

let view = { library: { tracks: [], playlists: [] }, originals: {}, waves: {}, listening: {}, sounds: {}, phone: null, lastSync: 0, pending: 0, local: [], music: "", version: "", autoUpdate: true, update: { state: "idle" } };
let place = { name: "home" };
let query = "";
let busy = null; // text while the phone is being contacted
let queue = [], order = [], at = -1;
let shuffle = false, repeat = "off", dragging = false;
let sleep = null; // null, "end" of the sound, or the moment when it stops
let phone = { here: false, now: null }; // whether its Eco answers, and what it plays
let moving = false; // the music is on its way from one device to the other

// ---- small helpers

function el(tag, props = {}, ...children) {
  const node = document.createElement(tag);
  for (const [k, v] of Object.entries(props)) {
    if (k === "on") for (const [event, f] of Object.entries(v)) node.addEventListener(event, f);
    else if (k === "text") node.textContent = v;
    else if (k in node && k !== "list") node[k] = v;
    else if (v !== undefined && v !== null) node.setAttribute(k, v);
  }
  node.append(...children.filter((c) => c !== null && c !== undefined && c !== false));
  return node;
}
function icon(name) {
  const svg = document.createElementNS("http://www.w3.org/2000/svg", "svg");
  const use = document.createElementNS("http://www.w3.org/2000/svg", "use");
  use.setAttribute("href", "#i-" + name);
  svg.append(use);
  svg.setAttribute("aria-hidden", "true");
  return svg;
}
const button = (name, label, click, cls = "icon") => el("button", { className: cls, "aria-label": label, title: label, on: { click } }, icon(name));
const FADE = 15000; // the last moments before stopping, quieter and quieter
const time = (ms) => { const s = Math.floor(ms / 1000); return Math.floor(s / 60) + ":" + String(s % 60).padStart(2, "0"); };

// Texts are written in Spanish and looked up in the same files as the phone's (i18n/strings).
const languages = { es: "Español", en: "English", pt: "Português", fr: "Français", it: "Italiano", de: "Deutsch" };
let language = "es", table = {};
async function useLanguage() {
  const chosen = localStorage.getItem("language"), system = navigator.language.slice(0, 2).toLowerCase();
  language = languages[chosen] ? chosen : languages[system] ? system : "en";
  table = JSON.parse(await invoke("strings", { language }));
  document.documentElement.lang = language;
}
const t = (text, ...values) => (table[text] ?? text).replace(/\{(\d)\}/g, (m, i) => values[i] ?? m);
const tn = (one, many, n) => t(n === 1 ? one : many, number(n));
const number = (n) => n.toLocaleString(language, { useGrouping: "always" });
const count = (n) => tn("{0} sonido", "{0} sonidos", n);
const minutes = (ms) => tn("{0} minuto", "{0} minutos", Math.floor((ms || 0) / 60000));
const times = (n) => tn("{0} vez", "unas {0} veces", n);
const heardFor = (h) => (h.ms < 60000 ? "" : minutes(h.ms) + " · ") + times(Math.max(1, Math.floor(h.ms / Math.max(1000, playedMs(h.track)))));
const notArtists = () => ["TikTok", "Desde tu móvil", t("Desde tu móvil"), "Desde tu ordenador", t("Desde tu ordenador")];
const plain = (s) => s.normalize("NFD").replace(/\p{Mn}+/gu, "").toLowerCase();
const track = (id) => view.library.tracks.find((song) => song.id === id);
const playlist = (id) => view.library.playlists.find((p) => p.id === id);
const tracksOf = (p) => p.trackIds.map(track).filter(Boolean);
const favorites = () => view.library.tracks.filter((song) => song.favorite);
const fileUrl = (name) => convertFileSrc(view.music + (view.music.includes("\\") ? "\\" : "/") + name);

let toastTimer;
function toast(text) {
  $("toast").textContent = text;
  $("toast").hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => ($("toast").hidden = true), 5000);
}

function cover(song, symbol = "wave", cls = "") {
  const box = el("span", { className: "cover " + cls });
  if (song && song.coverFile) box.append(el("img", { src: fileUrl(song.coverFile), alt: "", loading: "lazy", on: { error: (e) => e.target.replaceWith(icon("wave")) } }));
  else box.append(icon(symbol));
  return box;
}

/** Dark tone of a cover, for the background behind it. */
const tints = new Map();
async function tint(song) {
  if (!song || !song.coverFile) return "#5b2c1b";
  if (tints.has(song.id)) return tints.get(song.id);
  let color = "#5b2c1b";
  try {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.src = fileUrl(song.coverFile);
    await img.decode();
    const c = el("canvas", { width: 16, height: 16 }).getContext("2d", { willReadFrequently: true });
    c.drawImage(img, 0, 0, 16, 16);
    const d = c.getImageData(0, 0, 16, 16).data;
    let r = 0, g = 0, b = 0, w = 0;
    for (let i = 0; i < d.length; i += 4) {
      const k = 8 + Math.max(d[i], d[i + 1], d[i + 2]) - Math.min(d[i], d[i + 1], d[i + 2]);
      r += d[i] * k; g += d[i + 1] * k; b += d[i + 2] * k; w += k;
    }
    const top = Math.max(r, g, b) / w || 1, f = Math.min(1, 115 / top);
    color = `rgb(${Math.round((r / w) * f)} ${Math.round((g / w) * f)} ${Math.round((b / w) * f)})`;
  } catch { /* keep the usual tone */ }
  tints.set(song.id, color);
  return color;
}

// ---- data

async function load() {
  view = await invoke("view");
  queue = queue.filter((id) => track(id) || id === current());
  // Changed here or on the phone while it plays: it goes on from the same place.
  if (audio.src && track(current()) && playingAs !== shape(track(current()))) start(audio.duration ? audio.currentTime / audio.duration : 0, !audio.paused);
  draw();
}

async function edit(op) {
  try { await invoke("edit", { op }); } catch (e) { toast(t(String(e))); }
  await load();
  quietSync();
}

async function syncNow(search) {
  if (busy) return;
  busy = t("Buscando el móvil…");
  drawSide();
  try { await invoke("sync", { search }); if (search) toast(t("Todo al día.")); }
  catch (e) { if (search || String(e).includes("desvinculado")) toast(t(String(e))); }
  busy = null;
  await load();
}

/** Without searching the network or complaining: only checks whether the phone is listening where it was. */
let lastTry = 0;
function quietSync() {
  if (!view.phone || busy || document.hidden || Date.now() - lastTry < 5000) return;
  if (!view.pending && Date.now() - view.lastSync < 60000) return;
  lastTry = Date.now();
  invoke("sync", { search: false }).then(load, (e) => { if (String(e).includes("desvinculado")) { toast(t(String(e))); load(); } });
}
setInterval(quietSync, 10000);

listen("progress", ({ payload: [done, total] }) => {
  if (!total) return;
  busy = done < total ? t("Copiando {0} de {1}…", done + 1, total) : null;
  if (busy || done === total) drawSide();
  const bar = document.querySelector(".bar i");
  if (bar) bar.style.width = (100 * done) / total + "%";
  if (done === total || done % 10 === 0) load();
});

// ---- player

const current = () => (at >= 0 ? order[at] : undefined);

function play(ids, id, mixed = shuffle) {
  queue = ids.slice();
  shuffle = mixed;
  arrange(id ?? queue[Math.floor(Math.random() * queue.length)]);
  start();
}
/** Puts the queue in order, or mixes it leaving `first` at the start. */
function arrange(first) {
  if (!shuffle) { order = queue.slice(); at = Math.max(0, order.indexOf(first)); return; }
  const rest = queue.filter((id) => id !== first);
  for (let i = rest.length - 1; i > 0; i--) { const j = Math.floor(Math.random() * (i + 1)); [rest[i], rest[j]] = [rest[j], rest[i]]; }
  order = first === undefined ? rest : [first, ...rest];
  at = 0;
}
const shape = (song) => song.id + (isAsSaved(song.adjust) ? "" : JSON.stringify(song.adjust));
/** The last sounds that were made, so that going back to one or repeating it is immediate. */
const made = new Map();
async function source(song) {
  const key = shape(song);
  if (!made.has(key)) {
    const bytes = await (await fetch(fileUrl(song.audioFile))).arrayBuffer();
    made.set(key, URL.createObjectURL(await adjusted(bytes, song.adjust)));
    for (const [old, url] of made) { if (made.size <= 4) break; if (old !== playingAs) { URL.revokeObjectURL(url); made.delete(old); } }
  }
  return made.get(key);
}
let starting = 0, playingAs = "";
/** `from` is the part of the sound already played, from 0 to 1. */
async function start(from = 0, wanted = true) {
  const song = track(current());
  if (!song) return;
  const mine = ++starting;
  // What was heard so far belongs to the sound before this one.
  report();
  playingId = song.id;
  playingAs = shape(song);
  let place = fileUrl(song.audioFile);
  if (!isAsSaved(song.adjust)) {
    if (!from) audio.pause();
    // One that cannot be changed is at least heard as it was saved.
    place = await source(song).catch(() => place);
    if (mine !== starting) return;
    if (track(song.id) && playingAs !== shape(track(song.id))) return start(from, wanted);
  }
  audio.src = place;
  if (from) audio.currentTime = (from * playedMs(song)) / 1000;
  if (wanted) audio.play().catch(() => {});
  if ("mediaSession" in navigator)
    navigator.mediaSession.metadata = new MediaMetadata({ title: song.title, artist: song.artist, album: "Eco", artwork: song.coverFile ? [{ src: fileUrl(song.coverFile), sizes: "640x640", type: "image/jpeg" }] : [] });
  draw();
}
function step(by, wanted = true) {
  if (!order.length) return;
  if (by < 0 && audio.currentTime > 3) { audio.currentTime = 0; return; }
  let next = at + by;
  if (next >= order.length) {
    if (repeat === "off" && !wanted) { draw(); return; }
    if (shuffle) arrange(); next = 0;
  }
  if (next < 0) next = 0;
  at = next;
  start();
}
function toggle() { if (audio.src) { if (audio.paused) audio.play().catch(() => {}); else audio.pause(); } }

audio.addEventListener("ended", () => { if (sleep === "end") { setSleep(null); drawPlayer(); return; } if (repeat === "one") { audio.currentTime = 0; audio.play(); } else step(1, false); });
audio.addEventListener("error", () => { if (audio.src && current()) { audio.pause(); drawPlayer(); toast(t("No se ha podido reproducir este sonido.")); } });
for (const e of ["play", "pause"]) audio.addEventListener(e, () => { drawPlayer(); markPlaying(); drawWave(); });
audio.addEventListener("timeupdate", drawTime);
audio.addEventListener("seeked", () => drawWave());
audio.addEventListener("loadedmetadata", drawTime);

if ("mediaSession" in navigator) {
  const set = (name, f) => { try { navigator.mediaSession.setActionHandler(name, f); } catch { /* not offered here */ } };
  set("play", toggle); set("pause", toggle); set("nexttrack", () => step(1)); set("previoustrack", () => step(-1));
  set("seekto", (d) => { audio.currentTime = d.seekTime; });
}

// Counts real listening time and hands it over every few seconds.
let heard = 0, since = null, playingId = null;
const mark = () => { const now = performance.now(); if (since !== null) heard += now - since; since = audio.paused || audio.ended || audio.readyState < 3 ? null : now; };
for (const e of ["playing", "pause", "waiting", "ended", "emptied"]) audio.addEventListener(e, mark);
function report() {
  mark();
  const ms = Math.round(heard);
  if (ms < 300) return;
  heard -= ms;
  const year = new Date().getFullYear(), sound = playingId;
  if (!sound) return;
  view.listening[year] = (view.listening[year] || 0) + ms;
  const heardNow = (view.sounds[year] ??= {});
  heardNow[sound] = (heardNow[sound] || 0) + ms;
  invoke("listened", { year, ms, sound }).catch(() => {});
  if (place.name === "time") drawPage();
}
setInterval(report, 15000);
audio.addEventListener("pause", report);
window.addEventListener("pagehide", report);

// ---- drawing

function go(next) {
  const same = next.name === place.name && next.id === place.id;
  place = next; closeMenu(); draw(); $("page").scrollTop = 0;
  if (same || matchMedia("(prefers-reduced-motion: reduce)").matches) return;
  const from = next.name === "list" ? "translateX(28px)" : next.name === "time" || next.name === "settings" || next.name === "story" ? "scale(.96)" : "translateY(14px)";
  for (const part of $("page").children) part.animate([{ opacity: 0, transform: from }, { opacity: 1, transform: "none" }], { duration: 280, easing: "cubic-bezier(.2,.7,.2,1)" });
}
function draw() { drawSide(); drawPage(); drawPlayer(); drawLyrics(); }

function drawSide() {
  const nav = (name, symbol, text) => el("button", { className: "nav", "aria-current": place.name === name ? "page" : null, on: { click: () => go({ name }) } }, icon(symbol), el("span", { text }));
  const row = (id, name, n, picture) => el("button", { className: "list", "aria-current": place.name === "list" && place.id === id ? "page" : null, on: { click: () => go({ name: "list", id }) } },
    picture, el("span", { className: "text" }, el("b", { className: "cut", text: name }), el("span", { text: count(n) })));
  const ago = () => {
    if (!view.lastSync) return t("Sin sincronizar todavía");
    const m = Math.floor((Date.now() - view.lastSync) / 60000);
    return m < 1 ? t("Al día") : m < 60 ? t("Al día hace {0} min", m) : m < 1440 ? t("Al día hace {0} h", Math.floor(m / 60)) : t("Al día el {0}", new Date(view.lastSync).toLocaleDateString(language));
  };
  $("side").replaceChildren(...[
    el("div", { className: "brand" }, icon("logo"), "Eco"),
    nav("home", "home", t("Inicio")), nav("search", "search", t("Buscar")), nav("add", "plus", t("Añadir un sonido")), nav("time", "bars", t("Tu tiempo de escucha")), nav("settings", "gear", t("Ajustes")),
    el("div", { className: "side-title", text: t("Tu biblioteca") }),
    row("favorites", t("Favoritos"), favorites().length, cover(null, "heart", "tile")),
    row("all", t("Todos los sonidos"), view.library.tracks.length, cover(null, "wave", "tile")),
    repeatedTracks().length > 0 && row("repeated", t("Audios repetidos"), repeatedTracks().length, cover(null, "copy", "tile")),
    ...view.library.playlists.slice().reverse().map((p) => { const song = tracksOf(p); return row(p.id, p.name, song.length, cover(song[0])); }),
    el("button", { className: "nav", on: { click: () => askName(t("Nueva playlist"), "", t("Crear"), (name) => edit({ type: "createPlaylist", id: crypto.randomUUID(), name })) } }, icon("plus"), el("span", { text: t("Crear playlist") })),
    phone.now?.playing && audio.paused && el("div", { className: "elsewhere" }, icon("devices"), el("div", { className: "text" }, el("span", { className: "cut", text: t("Suena en {0}", view.phone) }), el("b", { className: "cut", text: track(phone.now.sound)?.title || "" })), el("button", { className: "plain", disabled: moving, text: t("Traer aquí"), on: { click: bringHere } })),
    el("div", { className: "phone" },
      el("div", { className: "text" }, el("b", { className: "cut", text: view.phone || t("Móvil sin conectar") }), el("span", { className: "muted", text: busy || (!view.phone ? "" : phone.here ? t("Conectado") : ago()) })),
      view.phone ? button("sync", t("Sincronizar con el móvil"), () => syncNow(true)) : null,
      null)].filter(Boolean));
}

function drawPage() {
  const page = $("page");
  // What is being added stays as it is until it is saved or left.
  if (place.name === "add" && $("adding")) return;
  // Redrawing must not take the text being typed away.
  if (page.contains(document.activeElement) && document.activeElement.tagName === "INPUT" && page.dataset.name === place.name) {
    if (place.name === "search") results();
    return;
  }
  page.dataset.name = place.name;
  const draws = { home: homePage, search: searchPage, list: listPage, time: timePage, link: linkPage, settings: settingsPage, add: addPage, welcome: welcomePage };
  const name = view.phone || view.library.tracks.length || place.name !== "home" ? place.name : "welcome";
  page.dataset.name = name;
  page.replaceChildren(...[draws[name]()].flat());
  if (name === "search") { results(); page.querySelector("input").focus(); }
}

function rows(tracks, from) {
  const ids = tracks.map((song) => song.id);
  return tracks.map((song) => el("div", { className: "row", "data-id": song.id, on: { contextmenu: (e) => { e.preventDefault(); trackMenu(e, song, from); }, click: (e) => { if (!e.target.closest("button")) play(ids, song.id); } } },
    cover(song),
    el("button", { className: "open", on: { click: () => play(ids, song.id) } }, el("b", { className: "cut", text: song.title }), el("span", { className: "artist cut", text: song.artist }), repeatNote(song.id) && el("span", { className: "repeated cut", text: repeatNote(song.id) })),
    heart(song), el("time", { text: time(playedMs(song)) }), button("more", t("Opciones de {0}", song.title), (e) => trackMenu(e, song, from))));
}
function heart(song) {
  return button(song.favorite ? "heart" : "heart-line", song.favorite ? t("Quitar de favoritos") : t("Añadir a favoritos"), () => edit({ type: "favorite", trackId: song.id, value: !song.favorite }), "icon" + (song.favorite ? " on" : ""));
}
function markPlaying() { document.querySelectorAll(".row").forEach((r) => r.classList.toggle("playing", r.dataset.id === current())); }

function homePage() {
  const all = view.library.tracks, h = new Date().getHours();
  const quick = (id, name, picture) => el("button", { on: { click: () => go({ name: "list", id }) } }, picture, el("span", { className: "cut", text: name }));
  setTimeout(markPlaying);
  return el("div", { className: "pad" },
    el("h1", { text: h >= 6 && h < 13 ? t("Buenos días") : h >= 13 && h < 21 ? t("Buenas tardes") : t("Buenas noches") }),
    el("div", { className: "quick" }, quick("favorites", t("Favoritos"), cover(null, "heart", "tile")), quick("all", t("Todos"), cover(null, "wave", "tile")),
      ...view.library.playlists.slice(-4).reverse().map((p) => quick(p.id, p.name, cover(tracksOf(p)[0])))),
    all.length ? el("h2", { text: t("Añadidos hace poco") }) : el("p", { className: "muted", text: busy || t("Todavía no hay sonidos. Añade el primero.") }),
    el("div", { className: "shelf" }, ...all.slice(0, 10).map((song) => el("button", { on: { click: () => play(all.map((x) => x.id), song.id) } }, cover(song), el("b", { className: "cut", text: song.title }), el("span", { className: "cut", text: song.artist })))),
    all.length && el("h2", { text: t("Tus sonidos") }), el("div", { className: "rows" }, ...rows(all)));
}

function searchPage() {
  return el("div", { className: "pad" }, el("h1", { text: t("Buscar") }),
    el("input", { className: "field", type: "search", placeholder: t("Título o artista"), value: query, "aria-label": t("Buscar"), style: "margin:18px 0", on: { input: (e) => { query = e.target.value; results(); } } }),
    el("div", { className: "rows", id: "results" }));
}
function results() {
  const words = plain(query).split(/\s+/).filter(Boolean);
  const found = words.length ? view.library.tracks.filter((song) => { const text = plain(song.title + " " + song.artist); return words.every((w) => text.includes(w)); }) : [];
  $("results").replaceChildren(...(found.length ? rows(found) : [el("p", { className: "muted", text: words.length ? t("Nada con «{0}»", query.trim()) : t("Escribe parte del título o del artista.") })]));
  markPlaying();
}

function listPage() {
  const p = playlist(place.id);
  const special = { all: [t("Todos los sonidos"), view.library.tracks, "wave"], favorites: [t("Favoritos"), favorites(), "heart"], repeated: [t("Audios repetidos"), repeatedTracks(), "copy"] }[place.id];
  if (!p && !special) { place = { name: "home" }; return homePage(); }
  const [name, tracks, symbol] = special || [p.name, tracksOf(p), "wave"];
  const ids = tracks.map((song) => song.id), here = !audio.paused && ids.includes(current());
  const head = el("div", { className: "head" }, special ? cover(null, symbol, "tile") : cover(tracks[0]),
    el("div", {}, el("h1", { text: name }), el("p", { className: "muted", text: count(tracks.length) + " · " + time(tracks.reduce((n, song) => n + playedMs(song), 0)) })));
  if (!special) tint(tracks[0]).then((c) => head.style.setProperty("--tint", c));
  setTimeout(markPlaying);
  return [head,
    el("div", { className: "tools" },
      tracks.length && button(here ? "pause" : "play", here ? t("Pausar") : t("Reproducir"), () => (here ? toggle() : play(ids, shuffle ? undefined : ids[0])), "play big"),
      tracks.length && button("shuffle", t("Reproducir en aleatorio"), () => play(ids, undefined, true)),
      p && button("edit", t("Cambiar nombre"), () => askName(t("Cambiar nombre"), p.name, t("Guardar"), (n) => edit({ type: "renamePlaylist", id: p.id, name: n }))),
      p && button("delete", t("Eliminar playlist"), () => ask(t("¿Eliminar «{0}»?", p.name), view.phone ? t("Los sonidos seguirán en tu biblioteca. También se eliminará en el móvil.") : t("Los sonidos seguirán en tu biblioteca."), t("Eliminar"), () => { go({ name: "home" }); edit({ type: "deletePlaylist", id: p.id }); }))),
    el("div", { className: "rows in" }, ...(tracks.length ? rows(tracks, p) : [el("p", { className: "muted", text: place.id === "favorites" ? t("Toca el corazón de un sonido para verlo aquí.") : place.id === "repeated" ? t("No tienes audios repetidos.") : t("Aquí no hay nada todavía. En las opciones de un sonido, elige una playlist.") })]))];
}

/** For both a copy and its original, so that each points to the other. */
function repeatNote(id) {
  const original = track(view.originals[id]);
  if (original) return t("Audio repetido · igual que «{0}»", original.title);
  const copies = Object.entries(view.originals).filter(([copy, of]) => of === id && track(copy)).length;
  return copies ? tn("Audio repetido · tiene {0} copia", "Audio repetido · tiene {0} copias", copies) : null;
}
function repeatedTracks() {
  const groups = {};
  for (const [copy, original] of Object.entries(view.originals)) (groups[original] ??= [original]).push(copy);
  return Object.values(groups).flat().map(track).filter(Boolean);
}

/** The year at a glance: same rules as YearSummary.kt on the phone. */
function summaryOf(year) {
  const all = Object.entries(view.sounds[year] || {}).map(([id, ms]) => ({ track: track(id), ms })).filter((h) => h.track && h.ms >= 5000).sort((a, b) => b.ms - a.ms);
  const artists = {};
  for (const h of all) if (!notArtists().includes(h.track.artist)) artists[h.track.artist] = (artists[h.track.artist] || 0) + h.ms;
  return { top: all.slice(0, 5), artist: Object.entries(artists).sort((a, b) => b[1] - a[1])[0], saved: view.library.tracks.filter((x) => x.addedAt > 0 && new Date(x.addedAt).getFullYear() === year).length };
}

function timePage() {
  const now = new Date().getFullYear(), year = place.year || now;
  const others = [...new Set([now, ...Object.keys(view.listening).map(Number)])].filter((y) => y !== year).sort((a, b) => b - a);
  const s = summaryOf(year), ids = s.top.map((h) => h.track.id);
  const box = el("div", { className: "time" }, el("p", { text: t("Tu tiempo de escucha") }), el("div", { className: "year", text: year }), el("div", { className: "minutes", text: minutes(view.listening[year]) }),
    s.top.length ? el("div", { className: "summary" },
      el("section", {}, el("h2", { text: t("Lo más escuchado") }), ...s.top.map((h, i) => el("button", { className: "heard", on: { click: () => play(ids, h.track.id, false) } }, el("b", { className: "rank", text: i + 1 }), cover(h.track), el("span", { className: "text" }, el("b", { className: "cut", text: h.track.title }), el("span", { text: heardFor(h) }))))),
      el("section", { className: "facts" },
        el("div", {}, el("p", { text: t("Tu sonido del año") }), cover(s.top[0].track), el("strong", { className: "cut", text: s.top[0].track.title })),
        s.artist && el("div", {}, el("p", { text: t("Tu artista del año") }), el("strong", { className: "cut", text: s.artist[0] }), el("span", { text: minutes(s.artist[1]) })),
        el("div", {}, el("p", { text: tn("Has guardado {0} sonido este año.", "Has guardado {0} sonidos este año.", s.saved) }))))
      : el("p", { className: "muted", style: "margin-top:18px", text: t("Aquí saldrán tus sonidos más escuchados en cuanto pongas alguno.") }),
    s.top.length > 0 && el("button", { className: "primary", style: "margin-top:26px", text: t("Guardar como imagen"), on: { click: async (e) => { e.target.disabled = true; await saveYearPicture(year, s); e.target.disabled = false; } } }),
    others.length > 0 && el("div", { className: "years" }, ...others.map((y) => el("button", { on: { click: () => go({ name: "time", year: y === now ? undefined : y }) } }, el("b", { text: y }), el("span", { text: minutes(view.listening[y]) })))),
    view.phone && el("p", { className: "muted", style: "margin-top:28px", text: t("Suma lo que escuchas en el móvil y en este ordenador.") }));
  if (s.top.length) tint(s.top[0].track).then((c) => box.style.setProperty("--tint", c));
  return box;
}

listen("update", ({ payload }) => { view.update = payload; if (place.name === "settings") drawPage(); });

function settingsPage() {
  const version = view.version.replace(/\.0$/, "");
  const chosen = localStorage.getItem("language");
  const pick = el("select", { className: "field", "aria-label": t("Idioma"), on: { change: async (e) => { if (e.target.value) localStorage.setItem("language", e.target.value); else localStorage.removeItem("language"); await useLanguage(); paintLabels(); draw(); } } },
    el("option", { value: "", text: t("Automático (el del ordenador)"), selected: !languages[chosen] }), ...Object.entries(languages).map(([code, name]) => el("option", { value: code, textContent: name, selected: chosen === code })));
  const u = view.update, busyNow = u.state === "checking" || u.state === "downloading";
  const state = {
    idle: () => t("Tienes la versión {0}", version), checking: () => t("Buscando…"), latest: () => t("Ya tienes la última versión, la {0}", version), failed: () => t("No se ha podido comprobar. Inténtalo más tarde."),
    found: () => t("Hay una versión nueva: {0}", u.version), downloading: () => t("Descargando la versión {0}…", u.version), cut: () => t("No se ha podido descargar. Inténtalo más tarde."),
    refused: () => t("La versión nueva no lleva la firma de Eco, así que no se ha instalado."), ready: () => t("La versión {0} está lista. Se instalará sola al cerrar Eco.", u.version),
  }[u.state]();
  const auto = el("input", { type: "checkbox", role: "switch", checked: view.autoUpdate, on: { change: async () => { view.autoUpdate = auto.checked; try { await invoke("set_auto_update", { on: auto.checked }); } catch (e) { toast(t(String(e))); } } } });
  const open = (path) => invoke("open_page", { path }).catch((e) => toast(t(String(e))));
  return el("div", { className: "pad settings" }, el("h1", { text: t("Ajustes") }),
    el("section", {}, el("h2", { text: t("Idioma") }), pick),
    el("section", {}, el("h2", { text: t("Tu móvil") }), el("p", { className: "muted", text: view.phone ? t("{0} es de confianza: abre Eco en él y se conectan solos, sin código.", view.phone) : t("Móvil sin conectar") }), el("button", { className: "plain", text: view.phone ? t("Conectar otro móvil") : t("Conectar mi móvil"), on: { click: () => go({ name: "link" }) } })),
    el("section", {}, el("h2", { text: t("Actualizaciones") }), el("p", { className: "muted", role: "status", text: state }),
      u.state === "found" && u.notes && el("p", { className: "notes", textContent: u.notes }),
      u.state === "ready" ? null : u.state === "found" ? el("button", { className: "primary", text: t("Descargar"), on: { click: () => invoke("get_update") } }) : el("button", { className: "plain", disabled: busyNow, text: t("Buscar actualizaciones"), on: { click: () => invoke("look_for_update") } }),
      el("label", { className: "switch" }, auto, el("span", {}, el("b", { text: t("Actualizar Eco automáticamente") }), el("span", { className: "muted", text: t("Busca versiones nuevas en GitHub, comprueba su firma y las instala al cerrar Eco.") })))),
    el("section", {}, el("h2", { text: t("Sugerencias") }), el("p", { className: "muted", text: t("Se abrirá la página de Eco en GitHub, donde hace falta una cuenta gratuita. Lo que escribas allí será público.") }),
      el("button", { className: "plain", text: t("Tengo una idea"), on: { click: () => open("issues/new?template=sugerencia.yml") } }), el("button", { className: "plain", text: t("Algo no funciona"), on: { click: () => open("issues/new?template=fallo.yml") } })));
}

function linkPage() {
  const code = el("input", { className: "field code", maxLength: 11, placeholder: "XXXXX-XXXXX", autocomplete: "off", spellcheck: false, "aria-label": t("Código"), on: { input: () => {
    const c = code.value.toUpperCase().replace(/[^0-9A-Z]/g, "").slice(0, 10);
    code.value = c.length > 5 ? c.slice(0, 5) + "-" + c.slice(5) : c;
  } } });
  const address = el("input", { className: "field", placeholder: "192.168.1.34", "aria-label": t("Dirección del móvil") });
  const problem = el("p", { className: "problem", role: "alert" });
  const bar = el("div", { className: "bar", hidden: true }, el("i"));
  const send = el("button", { className: "primary", type: "submit", text: t("Conectar") });
  const form = el("form", { on: { submit: async (e) => {
    e.preventDefault();
    send.disabled = true; send.textContent = t("Conectando…"); problem.textContent = ""; bar.hidden = false;
    let trouble = null;
    try { await invoke("pair", { code: code.value, address: address.value }); } catch (x) { trouble = x; }
    busy = null; send.disabled = false; send.textContent = t("Conectar"); bar.hidden = true;
    const linked = view.phone;
    view = await invoke("view");
    // A cut while copying comes after the link is made, so it is not a problem with the code.
    if (trouble && (!view.phone || linked)) { problem.textContent = t(String(trouble)); return; }
    document.activeElement.blur();
    toast(trouble ? t(String(trouble)) : t("Conectado. Ya tienes tus sonidos."));
    go({ name: "home" });
  } } }, code, el("details", {}, el("summary", { text: t("¿No lo encuentra?") }), t("Escribe la dirección que sale en el móvil, debajo del código:"), address), send, bar, problem);
  const steps = el("ol", {}, ...[t("En el móvil, abre Eco y pulsa la rueda de arriba, Ajustes"), t("Pulsa «Conectar con el ordenador»"), t("Escribe aquí el código que sale")].map((text) => el("li", {}, el("span", { text }))));
  return el("div", { className: "link" }, el("h1", { text: t("Conecta tu móvil") }), el("p", { className: "muted", style: "margin-top:8px", text: t("Los dos aparatos tienen que estar en el mismo wifi.") }), steps, form);
}

// ---- adding sounds from this computer

const RATE = 11025; // the one print.rs works with
const encoded = (text) => btoa(String.fromCharCode(...new TextEncoder().encode(text)));
/** What a sound sounds like: mono and light, only to compare and draw it. Fails when there is no audio that can be opened. */
async function decode(bytes) {
  const heard = await new OfflineAudioContext(1, 1, RATE).decodeAudioData(bytes);
  const mono = heard.getChannelData(0), others = heard.numberOfChannels - 1;
  if (others) {
    for (let c = 1; c <= others; c++) { const more = heard.getChannelData(c); for (let i = 0; i < mono.length; i++) mono[i] += more[i]; }
    for (let i = 0; i < mono.length; i++) mono[i] /= others + 1;
  }
  return { samples: new Uint8Array(mono.buffer, mono.byteOffset, mono.byteLength), durationMs: Math.round(heard.duration * 1000) };
}
const sendRaw = (command, data, headers) => invoke(command, data, { headers: Object.fromEntries(Object.entries(headers).map(([k, v]) => [k, encoded(v)])) });

/** Square JPEG out of a picture or a video frame. */
async function squareCover(source, width, height) {
  const side = Math.min(width, height), size = Math.min(640, side);
  if (!size) return null;
  const canvas = el("canvas", { width: size, height: size });
  canvas.getContext("2d").drawImage(source, (width - side) / 2, (height - side) / 2, side, side, 0, 0, size, size);
  return new Promise((done) => canvas.toBlob(done, "image/jpeg", 0.9));
}
async function frameOf(file) {
  if (!file.type.startsWith("video/")) return null;
  const video = el("video", { muted: true, preload: "auto", src: URL.createObjectURL(file) });
  try {
    const wait = (event) => new Promise((done, fail) => { video.addEventListener(event, done, { once: true }); video.addEventListener("error", fail, { once: true }); setTimeout(fail, 6000); });
    await wait("loadeddata");
    video.currentTime = Math.min(1, video.duration / 2);
    await wait("seeked");
    return await squareCover(video, video.videoWidth, video.videoHeight);
  } catch { return null; } finally { URL.revokeObjectURL(video.src); video.removeAttribute("src"); video.load(); }
}
const base64 = (blob) => new Promise((done) => { const r = new FileReader(); r.onload = () => done(r.result.split(",")[1]); r.readAsDataURL(blob); });

/** `adding.step`: "idle", "finding", "card" or "many". */
let adding = { step: "idle", link: "", problem: "" }, turn = 0;

/** Gets the audio, listens to it and finds out whether it is a repeat. */
async function prepare(id, isFile) {
  let problem;
  for (let attempt = 0; attempt < (isFile ? 1 : 6); attempt++) {
    let bytes;
    try { bytes = await invoke("draft_audio", { id, attempt }); } catch (e) { problem ??= e; continue; }
    try {
      const { samples, durationMs } = await decode(bytes);
      return { durationMs, ...(await sendRaw("draft_heard", samples, { id })) };
    } catch { problem = isFile ? t("No se ha podido abrir. Comprueba que sea un vídeo o un audio.") : "Ese vídeo no tiene sonido."; }
  }
  throw problem;
}

async function addLink(text) {
  const mine = ++turn;
  adding = { step: "finding", link: text, problem: "" };
  if (place.name !== "add") go({ name: "add" }); else paintAdding();
  try {
    const card = await invoke("find", { text });
    if (mine !== turn) return;
    showCard(card, prepare(card.id, false), invoke("draft_cover", { id: card.id }).then(async (bytes) => {
      const picture = await createImageBitmap(new Blob([bytes]));
      return squareCover(picture, picture.width, picture.height);
    }).catch(() => null));
  } catch (e) { if (mine === turn) { adding = { step: "idle", link: text, problem: t(String(e)) }; paintAdding(); } }
}

async function openFile(file) {
  if (file.size > 500e6) throw t("Ese archivo es demasiado grande.");
  const card = await sendRaw("open_file", new Uint8Array(await file.arrayBuffer()), { name: file.name });
  return { ...card, artist: t("Desde tu ordenador") };
}
async function addFiles(files) {
  files = [...files];
  if (!files.length) return;
  const mine = ++turn;
  adding = { step: "finding", link: "", problem: "" };
  if (place.name !== "add") go({ name: "add" }); else paintAdding();
  if (files.length === 1) {
    try { const card = await openFile(files[0]); if (mine === turn) showCard(card, prepare(card.id, true), frameOf(files[0])); }
    catch (e) { if (mine === turn) { adding = { step: "idle", link: "", problem: t(String(e)) }; paintAdding(); } }
    return;
  }
  // Several at once are saved with their own names; the ones already here are left out.
  const done = { saved: 0, repeated: 0, failed: 0 };
  for (const [i, file] of files.entries()) {
    if (mine !== turn) break;
    adding = { step: "many", now: i + 1, total: files.length }; paintAdding();
    try {
      const card = await openFile(file);
      if (card.saved) { done.repeated++; continue; }
      const [heardNow, picture] = await Promise.all([prepare(card.id, true), frameOf(file)]);
      if (heardNow.repeats) { done.repeated++; continue; }
      await invoke("save", { id: card.id, title: card.title || t("Sonido guardado"), artist: card.artist, durationMs: heardNow.durationMs, cover: picture && (await base64(picture)), playlist: null });
      done.saved++;
    } catch { done.failed++; }
  }
  await load();
  if (mine !== turn) return;
  adding = { step: "idle", link: "", problem: "", note: [tn("{0} sonido guardado", "{0} sonidos guardados", done.saved), done.repeated && tn("{0} ya lo tenías", "{0} ya los tenías", done.repeated), done.failed && tn("{0} no se ha podido abrir", "{0} no se han podido abrir", done.failed)].filter(Boolean).join(" · ") };
  paintAdding();
  quietSync();
}

function showCard(card, ready, picture) {
  const mine = turn;
  adding = { step: "card", ...card, title: card.title || t("Sonido original"), playlist: "", state: "preparing", problem: "" };
  if (card.artist === t("Desde tu ordenador") && !card.title) adding.title = t("Sonido guardado");
  paintAdding();
  picture.then((blob) => { if (mine === turn && blob) { adding.cover = blob; adding.coverUrl = URL.createObjectURL(blob); $("adding").querySelector(".cover")?.replaceChildren(el("img", { src: adding.coverUrl, alt: "" })); } });
  adding.picture = picture;
  if (card.saved) { adding.state = "saved"; ready.catch(() => {}); paintAdding(); return; }
  ready.then((heardNow) => { if (mine === turn) { Object.assign(adding, heardNow, { state: "ready" }); paintState(); } }, (e) => { if (mine === turn) { adding.state = "failed"; adding.problem = t(String(e)); paintState(); } });
}

async function saveCard() {
  const mine = turn, card = adding;
  card.state = "saving"; paintState();
  try {
    await card.picture;
    await invoke("save", { id: card.id, title: card.title.trim() || t("Sonido guardado"), artist: card.artist.trim(), durationMs: card.durationMs || 0, cover: card.cover ? await base64(card.cover) : null, playlist: card.playlist || null });
  } catch (e) { if (mine === turn) { card.state = "failed"; card.problem = t(String(e)); paintState(); } return; }
  leaveCard(t("«{0}» ya está en tu biblioteca.", card.title));
  await load();
  quietSync();
}
function leaveCard(note = "") {
  if (adding.coverUrl) URL.revokeObjectURL(adding.coverUrl);
  turn++;
  adding = { step: "idle", link: "", problem: "", note };
  paintAdding();
}

/** Only the notice and the buttons, so that typing is not interrupted. */
function paintState() {
  const box = $("adding")?.querySelector(".state");
  if (!box) return;
  const a = adding, wait = a.state === "preparing" || a.state === "saving";
  box.replaceChildren(...[
    a.state === "saved" ? el("p", { className: "notice", text: t("Ya tienes este sonido") }) : a.repeats ? el("p", { className: "notice", text: t("Audio repetido · igual que «{0}»", a.repeats) }) : null,
    a.state === "failed" && el("p", { className: "problem", role: "alert", text: a.problem }),
    wait && el("p", { className: "muted", role: "status", text: a.state === "saving" ? t("Guardando…") : t("Preparando el audio…") }),
    el("div", { className: "end" }, el("button", { className: "plain", type: "button", text: a.state === "saved" || a.state === "failed" ? t("Volver") : t("Cancelar"), on: { click: () => leaveCard() } }),
      (a.state === "saved" && !a.playlist) || a.state === "failed" ? null : el("button", { className: "primary", disabled: wait, text: a.repeats ? t("Guardar igualmente") : t("Guardar") }))].filter(Boolean));
}

function paintAdding() {
  const box = $("adding"), a = adding;
  if (!box) return;
  if (a.step === "card") {
    const field = (name, label) => el("label", {}, el("span", { text: label }), el("input", { className: "field", value: a[name], maxLength: 120, disabled: a.saved, on: { input: (e) => (a[name] = e.target.value) } }));
    const lists = view.library.playlists;
    box.replaceChildren(el("form", { className: "card", on: { submit: (e) => { e.preventDefault(); saveCard(); } } },
      a.coverUrl ? el("span", { className: "cover" }, el("img", { src: a.coverUrl, alt: "" })) : cover(null),
      el("div", { className: "stack" }, field("title", t("Título")), field("artist", t("Artista")),
        lists.length > 0 && el("label", {}, el("span", { text: t("Añadir a una playlist") }), el("select", { className: "field", on: { change: (e) => { a.playlist = e.target.value; paintState(); } } }, el("option", { value: "", text: "—" }), ...lists.map((p) => el("option", { value: p.id, text: p.name })))),
        el("div", { className: "state", "aria-live": "polite" }))));
    paintState();
    return;
  }
  const wait = a.step !== "idle";
  const link = el("input", { className: "field", value: a.link || "", placeholder: "https://vm.tiktok.com/…", "aria-label": t("Pegar un enlace de TikTok"), autocomplete: "off", spellcheck: false, disabled: wait, on: { input: (e) => (a.link = e.target.value) } });
  const files = el("input", { type: "file", multiple: true, accept: "audio/*,video/*", hidden: true, on: { change: () => addFiles(files.files) } });
  box.replaceChildren(...[
    el("section", {}, el("h2", { text: t("Pegar un enlace de TikTok") }), el("p", { className: "muted", text: t("Primero copia el enlace en TikTok: Compartir > Copiar enlace.") }),
      el("form", { className: "line", on: { submit: (e) => { e.preventDefault(); if (link.value.trim()) addLink(link.value); } } }, link, el("button", { className: "primary", disabled: wait, text: t("Buscar") }))),
    wait && el("p", { className: "muted", role: "status", text: a.step === "many" ? t("Guardando {0} de {1}…", a.now, a.total) : t("Buscando…") }),
    a.problem && el("p", { className: "problem", role: "alert", text: a.problem }),
    a.note && el("p", { className: "done", role: "status", text: a.note }),
    el("section", {}, el("h2", { text: t("Elegir archivos de este ordenador") }), el("p", { className: "muted", text: t("Vídeos o audios. También puedes arrastrarlos hasta esta ventana.") }),
      files, el("button", { className: "plain", disabled: wait, text: t("Elegir archivos"), on: { click: () => files.click() } }))].filter(Boolean));
  if (!wait) link.focus();
}
function addPage() {
  setTimeout(paintAdding);
  return el("div", { className: "pad settings" }, el("h1", { text: t("Añadir un sonido") }), el("div", { id: "adding" }));
}

function welcomePage() {
  return el("div", { className: "link" }, el("h1", { text: t("Guarda tu primer sonido") }), el("p", { className: "muted", style: "margin-top:8px", text: t("Puedes usar Eco solo en este ordenador o tener aquí los mismos sonidos que en tu móvil.") }),
    el("button", { className: "primary", text: t("Añadir un sonido"), on: { click: () => go({ name: "add" }) } }), el("button", { className: "plain wide", text: t("Conectar mi móvil"), on: { click: () => go({ name: "link" }) } }));
}

// A link pasted anywhere, or files dropped on the window, go straight there.
document.addEventListener("paste", (e) => {
  const text = e.clipboardData.getData("text");
  if (/^(INPUT|TEXTAREA)$/.test(document.activeElement.tagName) || $("ask").open || !/tiktok\.com\//i.test(text)) return;
  e.preventDefault();
  addLink(text);
});
document.addEventListener("dragover", (e) => { e.preventDefault(); e.dataTransfer.dropEffect = "copy"; });
document.addEventListener("drop", (e) => { e.preventDefault(); if (e.dataTransfer.files.length) addFiles(e.dataTransfer.files); else if (/tiktok\.com\//i.test(e.dataTransfer.getData("text"))) addLink(e.dataTransfer.getData("text")); });

/** Listens once to each sound that came from the phone, little by little, to recognise repeats of it. */
async function learnAll() {
  for (const id of await invoke("unheard").catch(() => [])) {
    const song = track(id);
    if (!song) continue;
    try { await sendRaw("learn", (await decode(await (await fetch(fileUrl(song.audioFile))).arrayBuffer())).samples, { id }); } catch { /* tried again the next time */ }
    await new Promise((r) => setTimeout(r, 400));
  }
}

function drawPlayer() {
  const song = track(current());
  $("player").hidden = !song;
  if (!song) return;
  $("now-cover").replaceChildren(...cover(song).childNodes);
  $("now-title").textContent = song.title;
  $("now-artist").textContent = song.artist;
  const h = heart(song); h.id = "now-heart"; $("now-heart").replaceWith(h);
  const playing = !audio.paused;
  $("b-play").replaceChildren(icon(playing ? "pause" : "play"));
  $("b-play").setAttribute("aria-label", playing ? t("Pausar") : t("Reproducir"));
  $("b-shuffle").setAttribute("aria-pressed", shuffle);
  $("b-repeat").classList.toggle("on", repeat !== "off");
  $("b-repeat").setAttribute("aria-label", { off: t("Sin repetir"), all: t("Repite la lista"), one: t("Repite este sonido") }[repeat]);
  $("b-repeat").querySelector("i").hidden = repeat !== "one";
  audio.loop = repeat === "one" && sleep !== "end";
  $("b-adjust").classList.toggle("on", !isAsSaved(song.adjust));
  drawSleep();
  document.title = playing ? `${song.title} · Eco` : "Eco";
  drawTime();
}
function drawTime() {
  const total = Number.isFinite(audio.duration) ? audio.duration : (track(current()) ? playedMs(track(current())) : 0) / 1000;
  const now = dragging ? ($("seek").value / 1000) * total : audio.currentTime;
  $("t-now").textContent = time(now * 1000);
  $("t-end").textContent = time(total * 1000);
  if (!dragging) $("seek").value = total ? (now / total) * 1000 : 0;
  $("seek").style.setProperty("--at", $("seek").value / 10 + "%");
}
/** Picture of the sound with a bar where it is playing; click or drag to move. Drawn by the phone's analysis. */
const heightsOf = (song) => [...atob(view.waves[song.id] || "")].map((c) => c.charCodeAt(0) / 255);
function wave(song) {
  const whole = heightsOf(song), a = song.adjust, total = song.durationMs || 1;
  const [first, last] = a ? [(a.startMs || 0) / total, (a.endMs ?? total) / total] : [0, 1];
  const heights = whole.map((_, i) => whole[Math.min(whole.length - 1, Math.floor((first + ((last - first) * (i + 0.5)) / whole.length) * whole.length))]);
  if (!heights.length) return null;
  const canvas = el("canvas", { id: "wave", width: 624, height: 128, "aria-hidden": "true" });
  canvas.heights = heights;
  const move = (e) => { const b = canvas.getBoundingClientRect(); return Math.min(1, Math.max(0, (e.clientX - b.left) / b.width)); };
  canvas.addEventListener("pointerdown", (e) => { canvas.setPointerCapture(e.pointerId); canvas.at = move(e); drawWave(); });
  canvas.addEventListener("pointermove", (e) => { if (canvas.at !== undefined) { canvas.at = move(e); drawWave(); } });
  canvas.addEventListener("pointerup", () => { if (canvas.at !== undefined && Number.isFinite(audio.duration)) audio.currentTime = canvas.at * audio.duration; canvas.at = undefined; drawWave(); });
  requestAnimationFrame(drawWave);
  return canvas;
}
let waving = 0;
function drawWave() {
  cancelAnimationFrame(waving);
  const canvas = $("wave");
  if (!canvas || $("lyrics").hidden) return;
  const g = canvas.getContext("2d"), { width, height, heights } = canvas, step = width / heights.length, bar = step * 0.6;
  const at = canvas.at ?? (audio.duration ? audio.currentTime / audio.duration : 0);
  g.clearRect(0, 0, width, height);
  heights.forEach((v, i) => {
    const h = Math.max(6, v * height * 0.92), x = i * step + (step - bar) / 2, y = (height - h) / 2;
    for (const [color, alpha] of [["#f6f1ee", 0.28], ["#ff7a45", Math.min(1, Math.max(0, at * heights.length - i))]]) {
      if (!alpha) continue;
      g.globalAlpha = alpha; g.fillStyle = color; g.beginPath(); g.roundRect(x, y, bar, h, bar / 2); g.fill();
    }
  });
  g.globalAlpha = 1; g.fillStyle = "#f6f1ee"; g.fillRect(at * width - 2, 0, 4, height);
  if (!audio.paused && !document.hidden) waving = requestAnimationFrame(drawWave);
}
document.addEventListener("visibilitychange", drawWave);

function drawLyrics() {
  const song = track(current()), box = $("lyrics");
  if (!song) box.hidden = true;
  $("b-lyrics").setAttribute("aria-pressed", !box.hidden);
  if (box.hidden) return;
  box.replaceChildren(cover(song), el("h2", { text: song.title }), el("span", { className: "muted", text: song.artist }), wave(song),
    song.lyrics ? el("p", { text: song.lyrics }) : el("p", { className: "muted", text: !view.phone ? t("Este sonido aún no tiene letra.") : t("Este sonido aún no tiene letra. Puedes buscarla en el móvil y aparecerá aquí al sincronizar.") }));
  tint(song).then((c) => box.style.setProperty("--tint", c));
}

$("b-play").onclick = toggle;
$("b-next").onclick = () => step(1);
$("b-previous").onclick = () => step(-1);
$("b-shuffle").onclick = () => { shuffle = !shuffle; arrange(current()); drawPlayer(); };
$("b-adjust").onclick = () => askAdjust(track(current()));
$("b-sleep").onclick = sleepMenu;
$("b-device").onclick = deviceMenu;
$("b-repeat").onclick = () => { repeat = { off: "all", all: "one", one: "off" }[repeat]; drawPlayer(); };
$("b-lyrics").onclick = $("now-cover").onclick = () => { $("lyrics").hidden = !$("lyrics").hidden; drawLyrics(); };
$("seek").addEventListener("input", () => { dragging = true; drawTime(); });
$("seek").addEventListener("change", () => { if (Number.isFinite(audio.duration)) audio.currentTime = ($("seek").value / 1000) * audio.duration; dragging = false; });
const sleepFade = () => (typeof sleep === "number" ? Math.min(1, Math.max(0, (sleep - Date.now()) / FADE)) : 1);
const setVolume = () => { audio.volume = ($("volume").value / 100) ** 2 * sleepFade(); $("volume").style.setProperty("--at", $("volume").value + "%"); localStorage.setItem("volume", $("volume").value); };
$("volume").value = localStorage.getItem("volume") ?? 100;
$("volume").addEventListener("input", setVolume);
setVolume();

document.addEventListener("keydown", (e) => {
  if (e.key === "Escape") closeMenu();
  if (e.key === "f" && e.ctrlKey) { e.preventDefault(); go({ name: "search" }); }
  if (e.key === " " && !/^(INPUT|BUTTON|SUMMARY)$/.test(document.activeElement.tagName)) { e.preventDefault(); toggle(); }
});

// ---- menus and dialogs

function openMenu(event, items) {
  const menu = $("menu");
  menu.replaceChildren(...items.map((i) => (i === "-" ? el("hr") : typeof i === "string" ? el("small", { text: i }) : el("button", { role: "menuitem", className: "cut", text: i[0], on: { click: () => { closeMenu(); i[1](); } } }))));
  menu.hidden = false;
  const r = event.currentTarget.getBoundingClientRect?.() ?? { right: event.clientX, bottom: event.clientY };
  const x = event.type === "contextmenu" ? event.clientX : r.right - menu.offsetWidth, y = event.type === "contextmenu" ? event.clientY : r.bottom + 4;
  menu.style.left = Math.max(8, Math.min(x, innerWidth - menu.offsetWidth - 8)) + "px";
  menu.style.top = Math.max(8, Math.min(y, innerHeight - menu.offsetHeight - 8)) + "px";
  menu.querySelector("button")?.focus();
  event.stopPropagation();
}
function closeMenu() { $("menu").hidden = true; }
document.addEventListener("click", (e) => { if (!$("menu").contains(e.target)) closeMenu(); });
$("page").addEventListener("scroll", closeMenu);

function trackMenu(event, song, from) {
  const others = view.library.playlists.filter((p) => !p.trackIds.includes(song.id)).reverse();
  openMenu(event, [
    [t("Reproducir a continuación"), () => { if (current() === undefined) play([song.id], song.id); else { order.splice(at + 1, 0, song.id); queue.push(song.id); toast(t("Sonará después.")); } }],
    [song.favorite ? t("Quitar de favoritos") : t("Añadir a favoritos"), () => edit({ type: "favorite", trackId: song.id, value: !song.favorite })],
    ...(from ? [[t("Quitar de esta playlist"), () => edit({ type: "removeFromPlaylist", playlistId: from.id, trackId: song.id })]] : []),
    [t("Modificar el sonido"), () => askAdjust(song)],
    "-", others.length ? t("Añadir a") : t("Ya está en todas tus playlists"),
    ...others.map((p) => [p.name, () => edit({ type: "addToPlaylist", playlistId: p.id, trackId: song.id })]),
    ...(!view.phone || view.local.includes(song.id) ? ["-", [t("Editar título y artista"), () => askDetails(song)], [t("Eliminar"), () => ask(t("¿Eliminar «{0}»?", song.title), t("Se borrará de este ordenador."), t("Eliminar"), () => removeSound(song.id))]] : []),
  ]);
}

function askDetails(song) {
  const title = el("input", { className: "field", value: song.title, maxLength: 120, required: true, "aria-label": t("Título"), placeholder: t("Título") });
  const artist = el("input", { className: "field", value: song.artist, maxLength: 120, "aria-label": t("Artista"), placeholder: t("Artista") });
  ask(t("Editar título y artista"), el("div", { className: "stack" }, title, artist), t("Guardar"), async () => {
    try { await invoke("rename", { id: song.id, title: title.value, artist: artist.value }); } catch (e) { toast(t(String(e))); }
    load();
  });
}
async function removeSound(id) {
  if (current() === id) { audio.pause(); audio.removeAttribute("src"); audio.load(); }
  order = order.filter((x, i) => { if (x !== id) return true; if (i <= at) at--; return false; });
  queue = queue.filter((x) => x !== id);
  try { await invoke("remove", { id }); } catch (e) { toast(t(String(e))); }
  load();
}

function ask(title, body, confirm, then) {
  const d = $("ask"), content = typeof body === "string" ? el("p", { className: "muted", text: body }) : body;
  d.replaceChildren(el("form", { method: "dialog", on: { submit: (e) => { if (e.submitter?.value === "yes") then(); } } }, el("h2", { text: title }), content,
    el("div", { className: "end" }, el("button", { className: "plain", type: "button", text: t("Cancelar"), on: { click: () => d.close() } }), el("button", { className: "primary", value: "yes", text: confirm }))));
  d.showModal();
}
function askName(title, value, confirm, then) {
  const input = el("input", { className: "field", value, maxLength: 120, required: true, "aria-label": t("Nombre"), placeholder: t("Nombre") });
  ask(title, input, confirm, () => { if (input.value.trim()) then(input.value.trim()); });
  input.focus(); input.select();
}

// ---- changing how a sound is heard

function slider(label, value, [min, max, step], said, change, done) {
  const input = el("input", { type: "range", min, max, step, value, "aria-label": label, on: { input: () => { change(Number(input.value)); paint(); }, change: done } });
  const paint = () => { input.style.setProperty("--at", ((input.value - min) / (max - min)) * 100 + "%"); input.setAttribute("aria-valuetext", said()); };
  paint();
  return input;
}
const decimal = (n, digits) => n.toLocaleString(language, { maximumFractionDigits: digits });

function askAdjust(song) {
  if (!song) return;
  const id = song.id, total = song.durationMs, least = 500, d = $("ask");
  let a = { ...asSaved(), ...song.adjust };
  const end = () => a.endMs ?? total;
  // Everything is heard at once, as soon as the control is let go.
  const keep = (next = {}) => { a = { ...a, ...next }; paint(); edit({ type: "adjust", trackId: id, adjust: a }); };
  const head = (name, value) => el("div", { className: "name" }, el("b", { text: name }), el("strong", { text: value }));
  const ends = (left, right) => el("div", { className: "ends" }, el("span", { text: left }), el("span", { text: right }));
  const toggleLine = (title, detail, on, change) => { const box = el("input", { type: "checkbox", role: "switch", checked: on, on: { change: () => change(box.checked) } }); return el("label", { className: "switch" }, box, el("span", {}, el("b", { text: title }), el("span", { className: "muted", text: detail }))); };
  const range = (label, key, limits, say) => { const title = head(label, say()); return [title, slider(label, a[key], limits, say, (v) => { a[key] = v; title.lastChild.textContent = say(); }, () => keep())]; };

  function trim() {
    if (!(total > 2 * least)) return [];
    const canvas = el("canvas", { width: 860, height: 120, "aria-hidden": "true" }), heights = heightsOf(song).length ? heightsOf(song) : Array(80).fill(0.4);
    const title = head(t("Recortar"), ""), g = canvas.getContext("2d");
    const at = (ms) => 10 + (ms / total) * 840;
    const set = (from, to) => { a.startMs = Math.round(Math.min(Math.max(0, from), total - least)); const e = Math.round(Math.min(total, Math.max(a.startMs + least, to))); a.endMs = e < total ? e : null; show(); };
    const fine = (name, value, move) => { const text = el("b"); text.read = value; return el("div", { className: "fine" }, el("button", { className: "icon", "aria-label": name + " −0,1 s", text: "−", on: { click: () => { move(-100); keep(); } } }), el("span", {}, el("small", { text: name }), text), el("button", { className: "icon", "aria-label": name + " +0,1 s", text: "+", on: { click: () => { move(100); keep(); } } })); };
    const from = fine(t("Empieza"), () => a.startMs, (by) => set(Math.min(a.startMs + by, end() - least), end())), to = fine(t("Termina"), end, (by) => set(a.startMs, end() + by));
    function show() {
      title.lastChild.textContent = t("dura {0}", time((end() - a.startMs) / a.speed));
      for (const f of [from, to]) { const b = f.querySelector("b"), ms = b.read(); b.textContent = time(ms) + "." + (Math.floor(ms / 100) % 10); }
      g.clearRect(0, 0, 860, 120);
      heights.forEach((v, i) => { const x = at(((i + 0.5) / heights.length) * total), h = Math.max(6, v * 96), inside = x >= at(a.startMs) && x <= at(end()); g.fillStyle = inside ? "#ff7a45" : "#f6f1ee38"; g.beginPath(); g.roundRect(x - 3, 60 - h / 2, 6, h, 3); g.fill(); });
      g.fillStyle = "#f6f1ee";
      for (const x of [at(a.startMs), at(end())]) { g.beginPath(); g.roundRect(x - 4, 0, 8, 120, 4); g.fill(); }
    }
    let held = null;
    const where = (e) => { const b = canvas.getBoundingClientRect(); return (((e.clientX - b.left) / b.width) * 860 - 10) / 840 * total; };
    const move = (e) => (held === "start" ? set(Math.min(where(e), end() - least), end()) : set(a.startMs, where(e)));
    canvas.addEventListener("pointerdown", (e) => { canvas.setPointerCapture(e.pointerId); held = Math.abs(where(e) - a.startMs) < Math.abs(where(e) - end()) ? "start" : "end"; move(e); });
    canvas.addEventListener("pointermove", (e) => { if (held) move(e); });
    canvas.addEventListener("pointerup", () => { if (held) { held = null; keep(); } });
    show();
    return [title, canvas, el("div", { className: "ends" }, from, to)];
  }

  function paint() {
    const here = current() === id, focus = document.activeElement?.getAttribute?.("aria-label"), scroll = d.scrollTop;
    const play_ = button(here && !audio.paused ? "pause" : "play", here && !audio.paused ? t("Pausar") : t("Reproducir"), () => { if (current() === id && audio.src) toggle(); else play([id], id); }, "play big");
    d.replaceChildren(el("div", { className: "adjust" },
      el("div", { className: "top" }, el("div", {}, el("h2", { text: t("Modificar el sonido") }), el("p", { className: "muted cut", text: song.title })), play_),
      head(t("Velocidad"), decimal(a.speed, 2) + "×"),
      el("div", { className: "chips" }, ...[[t("Slowed"), 0.85], [t("Normal"), 1], [t("Sped up"), 1.25]].map(([name, speed]) => el("button", { "aria-pressed": Math.abs(a.speed - speed) < 0.005, text: name, on: { click: () => keep({ speed }) } }))),
      range(t("Velocidad"), "speed", [0.5, 2, 0.05], () => decimal(a.speed, 2) + "×")[1],
      toggleLine(t("El tono cambia con la velocidad"), t("Más rápido suena más agudo y más lento, más grave."), a.tone == null, (on) => keep({ tone: on ? null : 0 })),
      ...(a.tone == null ? [] : [...range(t("Tono"), "tone", [-12, 12, 1], () => (a.tone > 0 ? "+" : "") + a.tone), ends(t("Más grave"), t("Más agudo"))]),
      ...range(t("Volumen de este sonido"), "volume", [0.1, 2, 0.05], () => Math.round(a.volume * 100) + " %"), ends(t("Más bajo"), t("Más alto")),
      ...trim(),
      toggleLine(t("Repetir en bucle"), t("Al acabar, este sonido vuelve a empezar."), current() === id && repeat === "one", (on) => { if (current() !== id) play([id], id); repeat = on ? "one" : "off"; drawPlayer(); }),
      el("p", { className: "muted", text: t("El sonido original no se toca: puedes volver a él cuando quieras.") }),
      el("div", { className: "end" }, el("button", { className: "plain", disabled: isAsSaved(a), text: t("Volver al original"), on: { click: () => keep(asSaved()) } }), el("button", { className: "primary", text: t("Listo"), on: { click: () => d.close() } }))));
    d.scrollTop = scroll;
    if (focus) [...d.querySelectorAll("[aria-label]")].find((x) => x.getAttribute("aria-label") === focus)?.focus();
  }
  const follow = () => { const b = d.querySelector(".play"); if (b) b.replaceChildren(icon(current() === id && !audio.paused ? "pause" : "play")); };
  for (const e of ["play", "pause"]) audio.addEventListener(e, follow);
  d.classList.add("wide");
  d.addEventListener("close", () => { d.classList.remove("wide"); for (const e of ["play", "pause"]) audio.removeEventListener(e, follow); }, { once: true });
  paint();
  d.showModal();
}

// ---- stopping by itself

function setSleep(next) { sleep = next; setVolume(); drawPlayer(); }
function sleepMenu(event) {
  openMenu(event, [t("Apagar la música sola"), ...[10, 20, 30, 45, 60].map((n) => [t("En {0} minutos", n), () => setSleep(Date.now() + n * 60000)]), [t("Al acabar este sonido"), () => setSleep("end")], ...(sleep ? ["-", [t("Quitar el temporizador"), () => setSleep(null)]] : [])]);
}
function drawSleep() {
  const left = typeof sleep === "number" ? Math.max(1, Math.ceil((sleep - Date.now()) / 60000)) : null, badge = $("b-sleep").querySelector("i");
  $("b-sleep").classList.toggle("on", sleep !== null);
  badge.hidden = left === null; badge.textContent = left ?? "";
  $("b-sleep").title = left ? t("Se parará en {0}.", left + " min") : sleep ? t("Se parará al acabar este sonido.") : t("Temporizador");
}
setInterval(() => {
  if (typeof sleep !== "number") return;
  if (Date.now() >= sleep) { audio.pause(); setSleep(null); return; }
  if (sleep - Date.now() <= FADE) setVolume();
  drawSleep();
}, 250);

// ---- listening on the phone or here (see PlayerAsk in Messages.kt)

let say = {}, asking = false, rest = 0, tired;
const nowPlaying = (full) => {
  const song = track(current());
  return song ? { sound: song.id, atMs: Math.round(audio.currentTime * 1000), playing: !audio.paused, repeat, shuffle, queue: full ? queue : [] } : null;
};
function begin(what) {
  say = what; moving = true; rest = 0; clearTimeout(tired);
  tired = setTimeout(() => { if (moving) { settle(); toast(t("El otro aparato no contesta. Comprueba que Eco esté abierto en los dos.")); } }, 6000);
  drawSide(); tellPhone();
}
function settle() { moving = false; clearTimeout(tired); drawSide(); }
const bringHere = () => begin({ give: true });
const sendToPhone = () => begin({ play: nowPlaying(true) });

function goOn(p) {
  if (!track(p.sound)) return false;
  queue = p.queue.filter(track); if (!queue.includes(p.sound)) queue = [p.sound];
  shuffle = p.shuffle; repeat = ["off", "all", "one"].includes(p.repeat) ? p.repeat : "off";
  arrange(p.sound);
  start(Math.min(0.999, p.atMs / Math.max(1, playedMs(track(p.sound)))), p.playing);
  return true;
}

async function tellPhone() {
  if (asking || !view.phone || performance.now() < rest) return;
  asking = true;
  const extra = say, before = phone; let again = false;
  say = {};
  try {
    const answer = await invoke("player", { ask: { now: nowPlaying(false), ...extra } });
    phone = { here: true, now: answer.now };
    if (answer.took === true) { audio.pause(); settle(); toast(t("Ahora suena en {0}", view.phone)); }
    if (answer.took === false) { settle(); toast(t("El móvil no ha podido seguir. Comprueba que Eco esté abierto en él y que tenga ese sonido.")); }
    if (answer.play) { say = { took: goOn(answer.play) }; if (say.took === false) toast(t("Ese sonido aún no está en el ordenador. Sincroniza y vuelve a intentarlo.")); settle(); again = true; }
    else if (extra.give) { settle(); }
    if (answer.give && nowPlaying(true)) { say = { play: nowPlaying(true) }; again = true; }
  } catch (e) {
    phone = { here: false, now: null };
    // Sent again if it was cut while something was being moved; otherwise there is no hurry.
    if (moving) say = extra; else rest = performance.now() + (e === "old" ? 60000 : 4000);
  }
  asking = false;
  if (before.here !== phone.here || before.now?.sound !== phone.now?.sound || before.now?.playing !== phone.now?.playing) { drawSide(); drawPlayer(); if (phone.here && !before.here) quietSync(); }
  if (again) tellPhone();
}
listen("tick", tellPhone);

function deviceMenu(event) {
  const there = phone.now?.playing && audio.paused;
  openMenu(event, [t("¿Dónde quieres escucharlo?"), [(there ? "" : "● ") + t("Este ordenador"), () => { if (there) bringHere(); }],
    ...(phone.here ? [[(there ? "● " : "") + view.phone, () => { if (!there) sendToPhone(); }]] : [view.phone ? t("Abre Eco en el móvil, con el mismo wifi, y saldrá aquí.") : t("Para escuchar en el móvil, primero conéctalo en Ajustes.")])]);
}

// ---- the year as a picture, the same as YearPicture.kt

async function saveYearPicture(year, s) {
  const width = 1080, height = 1920, left = 90, right = width - 90;
  const c = el("canvas", { width, height }), g = c.getContext("2d"), back = g.createLinearGradient(0, 0, 0, 1500);
  back.addColorStop(0, "#b4431c"); back.addColorStop(0.45, "#5b2438"); back.addColorStop(1, "#100e11");
  g.fillStyle = back; g.fillRect(0, 0, width, height);
  const write = (text, y, size, { color = "#f6f1ee", x = left, heavy = true, least = size } = {}) => {
    const font = () => (g.font = `${heavy ? 900 : 600} ${size}px "Segoe UI Black","Segoe UI",system-ui,sans-serif`);
    g.fillStyle = color; g.letterSpacing = heavy ? "-0.02em" : "0px"; font();
    while (size > least && g.measureText(text).width > right - x) { size -= 2; font(); }
    if (g.measureText(text).width > right - x) { while (text && g.measureText(text + "…").width > right - x) text = text.slice(0, -1); text += "…"; }
    g.fillText(text, x, y);
  };
  write(t("Tu año en Eco"), 300, 50, { heavy: false });
  write(String(year), 530, 270);
  write(minutes(view.listening[year]), 640, 84, { color: "#ff7a45", least: 50 });
  write(t("Lo más escuchado"), 790, 44, { color: "#f6f1eebf", heavy: false });
  for (const [i, h] of s.top.entries()) {
    const top = 830 + i * 138;
    write(String(i + 1), top + 80, 58, { color: i ? "#f6f1ee" : "#ff7a45" });
    g.save(); g.beginPath(); g.roundRect(left + 70, top, 114, 114, 18); g.clip(); g.fillStyle = "#2a262d"; g.fillRect(left + 70, top, 114, 114);
    if (h.track.coverFile) try { const img = new Image(); img.crossOrigin = "anonymous"; img.src = fileUrl(h.track.coverFile); await img.decode(); g.drawImage(img, left + 70, top, 114, 114); } catch { /* without it */ }
    g.restore();
    write(h.track.title, top + 50, 44, { x: left + 214 });
    write(heardFor(h), top + 98, 34, { x: left + 214, color: "#f6f1eeb3", heavy: false });
  }
  if (s.artist) write(t("Tu artista del año") + ": " + s.artist[0], 1590, 44, { heavy: false });
  write(tn("{0} sonido guardado", "{0} sonidos guardados", s.saved), 1650, 38, { color: "#f6f1eeb3", heavy: false });
  write("Eco", 1740, 56, { color: "#ff7a45" });
  const blob = await new Promise((done) => c.toBlob(done, "image/png"));
  try { await sendRaw("save_picture", new Uint8Array(await blob.arrayBuffer()), { year: String(year) }); toast(t("Guardada en tu carpeta de imágenes.")); }
  catch (e) { toast(t(String(e))); }
}

document.addEventListener("contextmenu", (e) => { if (e.target.tagName !== "INPUT") e.preventDefault(); });
/** Labels of the buttons that are always there. */
function paintLabels() {
  const labels = { "b-shuffle": t("Aleatorio"), "b-previous": t("Anterior"), "b-next": t("Siguiente"), seek: t("Posición"), "b-lyrics": t("Letra"), "b-adjust": t("Modificar el sonido"), "b-sleep": t("Temporizador"), "b-device": t("Dispositivos"), volume: t("Volumen"), "now-cover": t("Ver la letra"), side: t("Biblioteca"), lyrics: t("Letra") };
  for (const [id, label] of Object.entries(labels)) { $(id).setAttribute("aria-label", label); if (id !== "side" && id !== "lyrics") $(id).title = label; }
}
useLanguage().then(() => { paintLabels(); return load(); }).then(() => (view.phone ? invoke("sync", { search: true }).then(load, load) : null)).then(learnAll);
