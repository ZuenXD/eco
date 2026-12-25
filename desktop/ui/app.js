"use strict";
// All text from the library is written with textContent, never as HTML.

const { invoke, convertFileSrc } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);
const audio = $("audio");

let view = { library: { tracks: [], playlists: [] }, originals: {}, waves: {}, listening: {}, sounds: {}, phone: null, lastSync: 0, pending: 0, local: [], music: "", version: "", repo: "" };
let place = { name: "home" };
let query = "";
let busy = null; // text while the phone is being contacted
let queue = [], order = [], at = -1;
let shuffle = false, repeat = "off", dragging = false;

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
const heardFor = (h) => (h.ms < 60000 ? "" : minutes(h.ms) + " · ") + times(Math.max(1, Math.floor(h.ms / Math.max(1000, h.track.durationMs))));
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
function start() {
  const song = track(current());
  if (!song) return;
  // What was heard so far belongs to the sound before this one.
  report();
  playingId = song.id;
  audio.src = fileUrl(song.audioFile);
  audio.play().catch(() => {});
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

audio.addEventListener("ended", () => { if (repeat === "one") { audio.currentTime = 0; audio.play(); } else step(1, false); });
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
    el("div", { className: "phone" },
      el("div", { className: "text" }, el("b", { className: "cut", text: view.phone || t("Móvil sin conectar") }), el("span", { className: "muted", text: busy || (view.phone ? ago() : "") })),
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
    heart(song), el("time", { text: time(song.durationMs) }), button("more", t("Opciones de {0}", song.title), (e) => trackMenu(e, song, from))));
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
    el("div", {}, el("h1", { text: name }), el("p", { className: "muted", text: count(tracks.length) + " · " + time(tracks.reduce((n, song) => n + song.durationMs, 0)) })));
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
    others.length > 0 && el("div", { className: "years" }, ...others.map((y) => el("button", { on: { click: () => go({ name: "time", year: y === now ? undefined : y }) } }, el("b", { text: y }), el("span", { text: minutes(view.listening[y]) })))),
    view.phone && el("p", { className: "muted", style: "margin-top:28px", text: t("Suma lo que escuchas en el móvil y en este ordenador.") }));
  if (s.top.length) tint(s.top[0].track).then((c) => box.style.setProperty("--tint", c));
  return box;
}

let update = null; // null, "checking", "latest", "failed" or the release found
async function checkUpdates() {
  update = "checking"; drawPage();
  try {
    const answer = await fetch(`https://api.github.com/repos/${view.repo}/releases/latest`, { headers: { Accept: "application/vnd.github+json" }, cache: "no-store" });
    const release = await answer.json(), version = /^v?(\d{1,4}(?:\.\d{1,4}){0,3})$/.exec(release.tag_name || "")?.[1];
    if (!answer.ok || !version) throw 0;
    const newer = version.localeCompare(view.version.replace(/\.0$/, ""), "en", { numeric: true }) > 0 && version !== view.version;
    update = newer ? { version, notes: String(release.body || "").slice(0, 2000) } : "latest";
  } catch { update = "failed"; }
  if (place.name === "settings") drawPage();
}

function settingsPage() {
  const version = view.version.replace(/\.0$/, "");
  const chosen = localStorage.getItem("language");
  const pick = el("select", { className: "field", "aria-label": t("Idioma"), on: { change: async (e) => { if (e.target.value) localStorage.setItem("language", e.target.value); else localStorage.removeItem("language"); await useLanguage(); paintLabels(); draw(); } } },
    el("option", { value: "", text: t("Automático (el del ordenador)"), selected: !languages[chosen] }), ...Object.entries(languages).map(([code, name]) => el("option", { value: code, textContent: name, selected: chosen === code })));
  const state = update === "checking" ? t("Buscando…") : update === "latest" ? t("Ya tienes la última versión, la {0}", version) : update === "failed" ? t("No se ha podido comprobar. Inténtalo más tarde.") : update ? t("Hay una versión nueva: {0}", update.version) : t("Tienes la versión {0}", version);
  const open = (path) => invoke("open_page", { path }).catch((e) => toast(t(String(e))));
  return el("div", { className: "pad settings" }, el("h1", { text: t("Ajustes") }),
    el("section", {}, el("h2", { text: t("Idioma") }), pick),
    el("section", {}, el("h2", { text: t("Tu móvil") }), el("p", { className: "muted", text: view.phone ? t("Conectado con {0}", view.phone) : t("Móvil sin conectar") }), el("button", { className: "plain", text: view.phone ? t("Escribir un código nuevo") : t("Conectar mi móvil"), on: { click: () => go({ name: "link" }) } })),
    el("section", {}, el("h2", { text: t("Actualizaciones") }), el("p", { className: "muted", role: "status", text: state }),
      update?.version && el("p", { className: "notes", textContent: update.notes }),
      update?.version ? el("button", { className: "primary", text: t("Ver y descargar"), on: { click: () => open("releases/tag/v" + update.version) } }) : el("button", { className: "plain", disabled: update === "checking", text: t("Buscar actualizaciones"), on: { click: checkUpdates } })),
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
  document.title = playing ? `${song.title} · Eco` : "Eco";
  drawTime();
}
function drawTime() {
  const total = Number.isFinite(audio.duration) ? audio.duration : (track(current())?.durationMs || 0) / 1000;
  const now = dragging ? ($("seek").value / 1000) * total : audio.currentTime;
  $("t-now").textContent = time(now * 1000);
  $("t-end").textContent = time(total * 1000);
  if (!dragging) $("seek").value = total ? (now / total) * 1000 : 0;
  $("seek").style.setProperty("--at", $("seek").value / 10 + "%");
}
/** Picture of the sound with a bar where it is playing; click or drag to move. Drawn by the phone's analysis. */
function wave(song) {
  const heights = [...atob(view.waves[song.id] || "")].map((c) => c.charCodeAt(0) / 255);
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
$("b-repeat").onclick = () => { repeat = { off: "all", all: "one", one: "off" }[repeat]; drawPlayer(); };
$("b-lyrics").onclick = $("now-cover").onclick = () => { $("lyrics").hidden = !$("lyrics").hidden; drawLyrics(); };
$("seek").addEventListener("input", () => { dragging = true; drawTime(); });
$("seek").addEventListener("change", () => { if (Number.isFinite(audio.duration)) audio.currentTime = ($("seek").value / 1000) * audio.duration; dragging = false; });
const setVolume = () => { audio.volume = ($("volume").value / 100) ** 2; $("volume").style.setProperty("--at", $("volume").value + "%"); localStorage.setItem("volume", $("volume").value); };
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

document.addEventListener("contextmenu", (e) => { if (e.target.tagName !== "INPUT") e.preventDefault(); });
/** Labels of the buttons that are always there. */
function paintLabels() {
  const labels = { "b-shuffle": t("Aleatorio"), "b-previous": t("Anterior"), "b-next": t("Siguiente"), seek: t("Posición"), "b-lyrics": t("Letra"), volume: t("Volumen"), "now-cover": t("Ver la letra"), side: t("Biblioteca"), lyrics: t("Letra") };
  for (const [id, label] of Object.entries(labels)) { $(id).setAttribute("aria-label", label); if (id !== "side" && id !== "lyrics") $(id).title = label; }
}
useLanguage().then(() => { paintLabels(); return load(); }).then(() => (view.phone ? invoke("sync", { search: true }).then(load, load) : null)).then(learnAll);
