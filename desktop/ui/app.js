"use strict";
// All text from the library is written with textContent, never as HTML.

const { invoke, convertFileSrc } = window.__TAURI__.core;
const { listen } = window.__TAURI__.event;
const $ = (id) => document.getElementById(id);
const audio = $("audio");

let view = { library: { tracks: [], playlists: [] }, repeated: [], listening: {}, phone: null, lastSync: 0, pending: 0, music: "" };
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
const count = (n) => (n === 1 ? "1 sonido" : n + " sonidos");
const minutes = (ms) => { const n = Math.floor((ms || 0) / 60000); return n.toLocaleString("es-ES", { useGrouping: "always" }) + (n === 1 ? " minuto" : " minutos"); };
const plain = (s) => s.normalize("NFD").replace(/\p{Mn}+/gu, "").toLowerCase();
const track = (id) => view.library.tracks.find((t) => t.id === id);
const playlist = (id) => view.library.playlists.find((p) => p.id === id);
const tracksOf = (p) => p.trackIds.map(track).filter(Boolean);
const favorites = () => view.library.tracks.filter((t) => t.favorite);
const fileUrl = (name) => convertFileSrc(view.music + (view.music.includes("\\") ? "\\" : "/") + name);

let toastTimer;
function toast(text) {
  $("toast").textContent = text;
  $("toast").hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => ($("toast").hidden = true), 5000);
}

function cover(t, symbol = "wave", cls = "") {
  const box = el("span", { className: "cover " + cls });
  if (t && t.coverFile) box.append(el("img", { src: fileUrl(t.coverFile), alt: "", loading: "lazy", on: { error: (e) => e.target.replaceWith(icon("wave")) } }));
  else box.append(icon(symbol));
  return box;
}

/** Dark tone of a cover, for the background behind it. */
const tints = new Map();
async function tint(t) {
  if (!t || !t.coverFile) return "#5b2c1b";
  if (tints.has(t.id)) return tints.get(t.id);
  let color = "#5b2c1b";
  try {
    const img = new Image();
    img.crossOrigin = "anonymous";
    img.src = fileUrl(t.coverFile);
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
  tints.set(t.id, color);
  return color;
}

// ---- data

async function load() {
  view = await invoke("view");
  queue = queue.filter((id) => track(id) || id === current());
  draw();
}

async function edit(op) {
  try { await invoke("edit", { op }); } catch (e) { toast(e); }
  await load();
  quietSync();
}

async function syncNow(search) {
  if (busy) return;
  busy = "Buscando el móvil…";
  drawSide();
  try { await invoke("sync", { search }); if (search) toast("Todo al día."); }
  catch (e) { if (search || String(e).includes("desvinculado")) toast(e); }
  busy = null;
  await load();
}

/** Without searching the network or complaining: only checks whether the phone is listening where it was. */
let lastTry = 0;
function quietSync() {
  if (!view.phone || busy || document.hidden || Date.now() - lastTry < 5000) return;
  if (!view.pending && Date.now() - view.lastSync < 60000) return;
  lastTry = Date.now();
  invoke("sync", { search: false }).then(load, (e) => { if (String(e).includes("desvinculado")) { toast(e); load(); } });
}
setInterval(quietSync, 10000);

listen("progress", ({ payload: [done, total] }) => {
  if (!total) return;
  busy = done < total ? `Copiando ${done + 1} de ${total}…` : null;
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
  const t = track(current());
  if (!t) return;
  audio.src = fileUrl(t.audioFile);
  audio.play().catch(() => {});
  if ("mediaSession" in navigator)
    navigator.mediaSession.metadata = new MediaMetadata({ title: t.title, artist: t.artist, album: "Eco", artwork: t.coverFile ? [{ src: fileUrl(t.coverFile), sizes: "640x640", type: "image/jpeg" }] : [] });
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
audio.addEventListener("error", () => { if (audio.src && current()) { audio.pause(); drawPlayer(); toast("No se ha podido reproducir este sonido."); } });
for (const e of ["play", "pause"]) audio.addEventListener(e, () => { drawPlayer(); markPlaying(); });
audio.addEventListener("timeupdate", drawTime);
audio.addEventListener("loadedmetadata", drawTime);

if ("mediaSession" in navigator) {
  const set = (name, f) => { try { navigator.mediaSession.setActionHandler(name, f); } catch { /* not offered here */ } };
  set("play", toggle); set("pause", toggle); set("nexttrack", () => step(1)); set("previoustrack", () => step(-1));
  set("seekto", (d) => { audio.currentTime = d.seekTime; });
}

// Counts real listening time and hands it over every few seconds.
let heard = 0, since = null;
const mark = () => { const now = performance.now(); if (since !== null) heard += now - since; since = audio.paused || audio.ended || audio.readyState < 3 ? null : now; };
for (const e of ["playing", "pause", "waiting", "ended", "emptied"]) audio.addEventListener(e, mark);
function report() {
  mark();
  const ms = Math.round(heard);
  if (ms < 1000) return;
  heard -= ms;
  const year = new Date().getFullYear();
  view.listening[year] = (view.listening[year] || 0) + ms;
  invoke("listened", { year, ms }).catch(() => {});
  if (place.name === "time") drawPage();
}
setInterval(report, 15000);
audio.addEventListener("pause", report);
window.addEventListener("pagehide", report);

// ---- drawing

function go(next) { place = next; closeMenu(); draw(); $("page").scrollTop = 0; }
function draw() { drawSide(); drawPage(); drawPlayer(); drawLyrics(); }

function drawSide() {
  const nav = (name, symbol, text) => el("button", { className: "nav", "aria-current": place.name === name ? "page" : null, on: { click: () => go({ name }) } }, icon(symbol), el("span", { text }));
  const row = (id, name, n, picture) => el("button", { className: "list", "aria-current": place.name === "list" && place.id === id ? "page" : null, on: { click: () => go({ name: "list", id }) } },
    picture, el("span", { className: "text" }, el("b", { className: "cut", text: name }), el("span", { text: count(n) })));
  const ago = () => {
    if (!view.lastSync) return "Sin sincronizar todavía";
    const m = Math.floor((Date.now() - view.lastSync) / 60000);
    return m < 1 ? "Al día" : m < 60 ? `Al día hace ${m} min` : m < 1440 ? `Al día hace ${Math.floor(m / 60)} h` : "Al día el " + new Date(view.lastSync).toLocaleDateString("es-ES");
  };
  $("side").replaceChildren(...[
    el("div", { className: "brand" }, icon("logo"), "Eco"),
    nav("home", "home", "Inicio"), nav("search", "search", "Buscar"), nav("time", "bars", "Tu tiempo de escucha"),
    el("div", { className: "side-title", text: "Tu biblioteca" }),
    row("favorites", "Favoritos", favorites().length, cover(null, "heart", "tile")),
    row("all", "Todos los sonidos", view.library.tracks.length, cover(null, "wave", "tile")),
    ...view.library.playlists.slice().reverse().map((p) => { const t = tracksOf(p); return row(p.id, p.name, t.length, cover(t[0])); }),
    view.phone && el("button", { className: "nav", on: { click: () => askName("Nueva playlist", "", "Crear", (name) => edit({ type: "createPlaylist", id: crypto.randomUUID(), name })) } }, icon("plus"), el("span", { text: "Crear playlist" })),
    el("div", { className: "phone" },
      el("div", { className: "text" }, el("b", { className: "cut", text: view.phone || "Móvil sin conectar" }), el("span", { className: "muted", text: busy || (view.phone ? ago() : "") })),
      view.phone ? button("sync", "Sincronizar con el móvil", () => syncNow(true)) : null,
      view.phone ? button("more", "Opciones del móvil", (e) => openMenu(e, [["Conectar otro móvil o escribir un código nuevo", () => go({ name: "link" })]])) : null)].filter(Boolean));
}

function drawPage() {
  const page = $("page");
  // Redrawing must not take the text being typed away.
  if (page.contains(document.activeElement) && document.activeElement.tagName === "INPUT" && page.dataset.name === place.name) {
    if (place.name === "search") results();
    return;
  }
  page.dataset.name = place.name;
  const draws = { home: homePage, search: searchPage, list: listPage, time: timePage, link: linkPage };
  const name = view.phone || view.library.tracks.length ? place.name : "link";
  page.dataset.name = name;
  page.replaceChildren(...[draws[name]()].flat());
  if (name === "search") { results(); page.querySelector("input").focus(); }
}

function rows(tracks, from) {
  const ids = tracks.map((t) => t.id);
  return tracks.map((t) => el("div", { className: "row", "data-id": t.id, on: { contextmenu: (e) => { e.preventDefault(); trackMenu(e, t, from); }, click: (e) => { if (!e.target.closest("button")) play(ids, t.id); } } },
    cover(t),
    el("button", { className: "open", on: { click: () => play(ids, t.id) } }, el("b", { className: "cut", text: t.title }), el("span", { className: "artist cut", text: t.artist }), view.repeated.includes(t.id) && el("span", { className: "repeated", text: "Audio repetido" })),
    heart(t), el("time", { text: time(t.durationMs) }), button("more", "Opciones de " + t.title, (e) => trackMenu(e, t, from))));
}
function heart(t) {
  return button(t.favorite ? "heart" : "heart-line", t.favorite ? "Quitar de favoritos" : "Añadir a favoritos", () => edit({ type: "favorite", trackId: t.id, value: !t.favorite }), "icon" + (t.favorite ? " on" : ""));
}
function markPlaying() { document.querySelectorAll(".row").forEach((r) => r.classList.toggle("playing", r.dataset.id === current())); }

function homePage() {
  const all = view.library.tracks, h = new Date().getHours();
  const quick = (id, name, picture) => el("button", { on: { click: () => go({ name: "list", id }) } }, picture, el("span", { className: "cut", text: name }));
  setTimeout(markPlaying);
  return el("div", { className: "pad" },
    el("h1", { text: h >= 6 && h < 13 ? "Buenos días" : h >= 13 && h < 21 ? "Buenas tardes" : "Buenas noches" }),
    el("div", { className: "quick" }, quick("favorites", "Favoritos", cover(null, "heart", "tile")), quick("all", "Todos", cover(null, "wave", "tile")),
      ...view.library.playlists.slice(-4).reverse().map((p) => quick(p.id, p.name, cover(tracksOf(p)[0])))),
    all.length ? el("h2", { text: "Añadidos hace poco" }) : el("p", { className: "muted", text: busy || "Todavía no hay sonidos. Guarda alguno en el móvil y sincroniza." }),
    el("div", { className: "shelf" }, ...all.slice(0, 10).map((t) => el("button", { on: { click: () => play(all.map((x) => x.id), t.id) } }, cover(t), el("b", { className: "cut", text: t.title }), el("span", { className: "cut", text: t.artist })))),
    all.length && el("h2", { text: "Tus sonidos" }), el("div", { className: "rows" }, ...rows(all)));
}

function searchPage() {
  return el("div", { className: "pad" }, el("h1", { text: "Buscar" }),
    el("input", { className: "field", type: "search", placeholder: "Título o artista", value: query, "aria-label": "Buscar", style: "margin:18px 0", on: { input: (e) => { query = e.target.value; results(); } } }),
    el("div", { className: "rows", id: "results" }));
}
function results() {
  const words = plain(query).split(/\s+/).filter(Boolean);
  const found = words.length ? view.library.tracks.filter((t) => { const text = plain(t.title + " " + t.artist); return words.every((w) => text.includes(w)); }) : [];
  $("results").replaceChildren(...(found.length ? rows(found) : [el("p", { className: "muted", text: words.length ? `Nada con «${query.trim()}».` : "Escribe parte del título o del artista." })]));
  markPlaying();
}

function listPage() {
  const p = playlist(place.id);
  const special = { all: ["Todos los sonidos", view.library.tracks, "wave"], favorites: ["Favoritos", favorites(), "heart"] }[place.id];
  if (!p && !special) { place = { name: "home" }; return homePage(); }
  const [name, tracks, symbol] = special || [p.name, tracksOf(p), "wave"];
  const ids = tracks.map((t) => t.id), here = !audio.paused && ids.includes(current());
  const head = el("div", { className: "head" }, special ? cover(null, symbol, "tile") : cover(tracks[0]),
    el("div", {}, el("h1", { text: name }), el("p", { className: "muted", text: count(tracks.length) + " · " + time(tracks.reduce((n, t) => n + t.durationMs, 0)) })));
  if (!special) tint(tracks[0]).then((c) => head.style.setProperty("--tint", c));
  setTimeout(markPlaying);
  return [head,
    el("div", { className: "tools" },
      tracks.length && button(here ? "pause" : "play", here ? "Pausar" : "Reproducir", () => (here ? toggle() : play(ids, shuffle ? undefined : ids[0])), "play big"),
      tracks.length && button("shuffle", "Reproducir en aleatorio", () => play(ids, undefined, true)),
      p && button("edit", "Cambiar nombre", () => askName("Cambiar nombre", p.name, "Guardar", (n) => edit({ type: "renamePlaylist", id: p.id, name: n }))),
      p && button("delete", "Eliminar playlist", () => ask(`¿Eliminar «${p.name}»?`, "Los sonidos seguirán en tu biblioteca. También se eliminará en el móvil.", "Eliminar", () => { go({ name: "home" }); edit({ type: "deletePlaylist", id: p.id }); }))),
    el("div", { className: "rows in" }, ...(tracks.length ? rows(tracks, p) : [el("p", { className: "muted", text: place.id === "favorites" ? "Toca el corazón de un sonido para verlo aquí." : "Aquí no hay nada todavía. En las opciones de un sonido, elige una playlist." })]))];
}

function timePage() {
  const year = new Date().getFullYear();
  const earlier = Object.keys(view.listening).map(Number).filter((y) => y !== year).sort((a, b) => b - a);
  return el("div", { className: "time" }, el("p", { text: "Tu tiempo de escucha" }), el("div", { className: "year", text: year }), el("div", { className: "minutes", text: minutes(view.listening[year]) }),
    earlier.length && el("dl", {}, ...earlier.flatMap((y) => [el("dt", { text: y }), el("dd", { text: minutes(view.listening[y]) })])),
    el("p", { className: "muted", style: "margin-top:34px", text: "Suma lo que escuchas en el móvil y en este ordenador." }));
}

function linkPage() {
  const code = el("input", { className: "field code", maxLength: 11, placeholder: "XXXXX-XXXXX", autocomplete: "off", spellcheck: false, "aria-label": "Código", on: { input: () => {
    const c = code.value.toUpperCase().replace(/[^0-9A-Z]/g, "").slice(0, 10);
    code.value = c.length > 5 ? c.slice(0, 5) + "-" + c.slice(5) : c;
  } } });
  const address = el("input", { className: "field", placeholder: "192.168.1.34", "aria-label": "Dirección del móvil" });
  const problem = el("p", { className: "problem", role: "alert" });
  const bar = el("div", { className: "bar", hidden: true }, el("i"));
  const send = el("button", { className: "primary", type: "submit", text: "Conectar" });
  const form = el("form", { on: { submit: async (e) => {
    e.preventDefault();
    send.disabled = true; send.textContent = "Conectando…"; problem.textContent = ""; bar.hidden = false;
    let trouble = null;
    try { await invoke("pair", { code: code.value, address: address.value }); } catch (x) { trouble = x; }
    busy = null; send.disabled = false; send.textContent = "Conectar"; bar.hidden = true;
    const linked = view.phone;
    view = await invoke("view");
    // A cut while copying comes after the link is made, so it is not a problem with the code.
    if (trouble && (!view.phone || linked)) { problem.textContent = trouble; return; }
    document.activeElement.blur();
    toast(trouble || "Conectado. Ya tienes tus sonidos.");
    go({ name: "home" });
  } } }, code, el("details", {}, el("summary", { text: "¿No lo encuentra?" }), "Escribe la dirección que sale en el móvil, debajo del código:", address), send, bar, problem);
  const steps = el("ol", {}, ...["En el móvil, abre Eco y entra en Biblioteca → Ordenador y copias", "Pulsa «Conectar con el ordenador»", "Escribe aquí el código que sale"].map((text) => el("li", {}, el("span", { text }))));
  return el("div", { className: "link" }, el("h1", { text: "Conecta tu móvil" }), el("p", { className: "muted", style: "margin-top:8px", text: "Los dos aparatos tienen que estar en el mismo wifi." }), steps, form);
}

function drawPlayer() {
  const t = track(current());
  $("player").hidden = !t;
  if (!t) return;
  $("now-cover").replaceChildren(...cover(t).childNodes);
  $("now-title").textContent = t.title;
  $("now-artist").textContent = t.artist;
  const h = heart(t); h.id = "now-heart"; $("now-heart").replaceWith(h);
  const playing = !audio.paused;
  $("b-play").replaceChildren(icon(playing ? "pause" : "play"));
  $("b-play").setAttribute("aria-label", playing ? "Pausar" : "Reproducir");
  $("b-shuffle").setAttribute("aria-pressed", shuffle);
  $("b-repeat").classList.toggle("on", repeat !== "off");
  $("b-repeat").setAttribute("aria-label", { off: "Sin repetir", all: "Repite la lista", one: "Repite este sonido" }[repeat]);
  $("b-repeat").querySelector("i").hidden = repeat !== "one";
  document.title = playing ? `${t.title} · Eco` : "Eco";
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
function drawLyrics() {
  const t = track(current()), box = $("lyrics");
  if (!t) box.hidden = true;
  $("b-lyrics").setAttribute("aria-pressed", !box.hidden);
  if (box.hidden) return;
  box.replaceChildren(cover(t), el("h2", { text: t.title }), el("span", { className: "muted", text: t.artist }),
    t.lyrics ? el("p", { text: t.lyrics }) : el("p", { className: "muted", text: "Este sonido aún no tiene letra. Puedes buscarla en el móvil y aparecerá aquí al sincronizar." }));
  tint(t).then((c) => box.style.setProperty("--tint", c));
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

function trackMenu(event, t, from) {
  const others = view.library.playlists.filter((p) => !p.trackIds.includes(t.id)).reverse();
  openMenu(event, [
    ["Reproducir a continuación", () => { if (current() === undefined) play([t.id], t.id); else { order.splice(at + 1, 0, t.id); queue.push(t.id); toast("Sonará después."); } }],
    [t.favorite ? "Quitar de favoritos" : "Añadir a favoritos", () => edit({ type: "favorite", trackId: t.id, value: !t.favorite })],
    ...(from ? [["Quitar de esta playlist", () => edit({ type: "removeFromPlaylist", playlistId: from.id, trackId: t.id })]] : []),
    "-", others.length ? "Añadir a" : "Ya está en todas tus playlists",
    ...others.map((p) => [p.name, () => edit({ type: "addToPlaylist", playlistId: p.id, trackId: t.id })]),
  ]);
}

function ask(title, body, confirm, then) {
  const d = $("ask"), content = typeof body === "string" ? el("p", { className: "muted", text: body }) : body;
  d.replaceChildren(el("form", { method: "dialog", on: { submit: (e) => { if (e.submitter?.value === "yes") then(); } } }, el("h2", { text: title }), content,
    el("div", { className: "end" }, el("button", { className: "plain", type: "button", text: "Cancelar", on: { click: () => d.close() } }), el("button", { className: "primary", value: "yes", text: confirm }))));
  d.showModal();
}
function askName(title, value, confirm, then) {
  const input = el("input", { className: "field", value, maxLength: 120, required: true, "aria-label": "Nombre", placeholder: "Nombre" });
  ask(title, input, confirm, () => { if (input.value.trim()) then(input.value.trim()); });
  input.focus(); input.select();
}

document.addEventListener("contextmenu", (e) => { if (e.target.tagName !== "INPUT") e.preventDefault(); });
load().then(() => { if (view.phone) invoke("sync", { search: true }).then(load, load); });
