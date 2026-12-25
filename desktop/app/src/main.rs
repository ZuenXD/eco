#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use base64::{engine::general_purpose::STANDARD as B64, Engine};
use eco_sync::add::{self, AddError, Card, Draft, Heard};
use eco_sync::model::{Library, Operation, Sounds, Years};
use eco_sync::tiktok::{self, Page};
use eco_sync::web::Web;
use std::collections::{BTreeMap, BTreeSet};
use std::sync::mpsc;
use std::time::{Duration, Instant};
use tauri::ipc::{InvokeBody, Request, Response};
use tauri::{Url, WebviewUrl, WebviewWindowBuilder};
use eco_sync::store::Store;
use eco_sync::Error;
use serde::Serialize;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use tauri::{AppHandle, Emitter, Manager, State};

struct Eco {
    store: Mutex<Store>,
    syncing: AtomicBool,
    /// The sound being added, until it is saved.
    draft: Mutex<Option<Draft>>,
}

/// Everything the window shows.
#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct View {
    library: Library,
    originals: BTreeMap<String, String>,
    waves: BTreeMap<String, String>,
    listening: Years,
    sounds: Sounds,
    phone: Option<String>,
    last_sync: u64,
    pending: usize,
    /// Sounds saved here that the phone does not have yet.
    local: BTreeSet<String>,
    music: String,
    version: &'static str,
    repo: &'static str,
    system: String,
}

fn explain(e: Error) -> String {
    match e {
        Error::NotFound => "No encuentro el móvil. Comprueba que los dos estén en el mismo wifi y que en Eco del móvil esté abierta la pantalla «Conectar con el ordenador».",
        Error::WrongCode => "Ese código no es correcto. Mira el que sale ahora en el móvil.",
        Error::BadCode => "El código tiene 10 letras y números.",
        Error::BadAddress => "La dirección es como 192.168.1.34. Sale en el móvil, debajo del código.",
        Error::Unlinked => "El móvil ha desvinculado este ordenador. Vuelve a escribir un código.",
        Error::NotLinked => "Primero hay que conectar el móvil.",
        Error::Cut => "Se ha cortado la conexión. Al volver a intentarlo seguirá donde estaba.",
        Error::Disk => "No se ha podido guardar en este ordenador. Comprueba que quede espacio.",
        Error::OldPhone => "Para pasar al móvil lo que has guardado aquí, primero actualiza Eco en el móvil.",
    }
    .into()
}

fn explain_add(e: AddError) -> String {
    match e {
        AddError::NoLink => "Aquí no hay ningún enlace de TikTok.",
        AddError::NotTikTok => "Ese enlace lleva a una página que no es de TikTok.",
        AddError::Offline => "Parece que no hay conexión a internet.",
        AddError::Unavailable => "Esa publicación es privada, se ha borrado o TikTok no deja verla.",
        AddError::NoSound => "Esa publicación no tiene música que se pueda guardar.",
        AddError::Unreadable => "TikTok no ha dejado leer esta publicación.",
        AddError::NoAudio => "Ese vídeo no tiene sonido.",
        AddError::NoDownload => "TikTok no ha dejado descargar el audio.",
        AddError::TooLarge => "Ese archivo es demasiado grande.",
        AddError::Gone => "Vuelve a buscar el sonido.",
        AddError::Disk => return explain(Error::Disk),
    }
    .into()
}

#[tauri::command]
fn view(eco: State<Eco>) -> View {
    let s = eco.store.lock().unwrap();
    let music = s.music();
    let mut library = s.library.clone();
    // A sound appears once its audio has been copied.
    library.tracks.retain(|t| music.join(&t.audio_file).is_file());
    let mut listening = s.state.elsewhere.clone();
    for (year, ms) in &s.state.listening {
        *listening.entry(*year).or_default() += ms;
    }
    let mut sounds = s.state.sounds_elsewhere.clone();
    for (year, heard) in &s.state.sounds {
        let all = sounds.entry(*year).or_default();
        for (id, ms) in heard {
            *all.entry(id.clone()).or_default() += ms;
        }
    }
    View {
        library,
        originals: s.state.originals.clone(),
        waves: s.state.waves.clone(),
        listening,
        sounds,
        phone: s.state.link.as_ref().map(|l| l.phone.clone()),
        last_sync: s.state.last_sync,
        pending: s.state.pending.len() + s.state.local.len(),
        local: s.state.local.clone(),
        music: music.to_string_lossy().into(),
        version: env!("CARGO_PKG_VERSION"),
        repo: env!("ECO_REPO"),
        system: std::env::consts::OS.into(),
    }
}

/// Runs one network job at a time, away from the window.
async fn job(app: AppHandle, work: impl FnOnce(&AppHandle, &Eco) -> Result<(), Error> + Send + 'static) -> Result<(), String> {
    tauri::async_runtime::spawn_blocking(move || {
        let eco = app.state::<Eco>();
        if eco.syncing.swap(true, Ordering::SeqCst) {
            return Ok(());
        }
        let result = work(&app, &eco);
        eco.syncing.store(false, Ordering::SeqCst);
        result.map_err(explain)
    })
    .await
    .map_err(|_| "Algo ha fallado. Cierra Eco y vuelve a abrirlo.".to_string())?
}

fn copy(app: &AppHandle, eco: &Eco, search: bool) -> Result<(), Error> {
    eco_sync::sync(&eco.store, search, &|done, total| {
        let _ = app.emit("progress", (done, total));
    })
}

#[tauri::command]
async fn pair(app: AppHandle, code: String, address: String) -> Result<(), String> {
    let name = std::env::var("COMPUTERNAME").or_else(|_| std::env::var("HOSTNAME")).unwrap_or_else(|_| "Ordenador".into());
    job(app, move |app, eco| {
        eco_sync::pair(&eco.store, &code, Some(&address), &name)?;
        copy(app, eco, false)
    })
    .await
}

#[tauri::command]
async fn sync(app: AppHandle, search: bool) -> Result<(), String> {
    job(app, move |app, eco| copy(app, eco, search)).await
}

#[tauri::command]
fn edit(eco: State<Eco>, op: Operation) -> Result<(), String> {
    eco.store.lock().unwrap().edit(op).map_err(|_| explain(Error::Disk))
}

#[tauri::command]
fn listened(eco: State<Eco>, year: i32, ms: u64, sound: String) -> Result<(), String> {
    // The window reports every few seconds; anything longer is a clock jump.
    eco.store.lock().unwrap().listened(year, ms.min(60_000), &sound).map_err(|_| explain(Error::Disk))
}

/// Work that must not hold the window up.
async fn away<T: Send + 'static>(app: AppHandle, work: impl FnOnce(&AppHandle, &Eco) -> Result<T, AddError> + Send + 'static) -> Result<T, String> {
    tauri::async_runtime::spawn_blocking(move || work(&app, &app.state::<Eco>()).map_err(explain_add))
        .await
        .map_err(|_| "Algo ha fallado. Cierra Eco y vuelve a abrirlo.".to_string())?
}

fn start(eco: &Eco, (draft, card): (Draft, Card)) -> Card {
    *eco.draft.lock().unwrap() = Some(draft);
    card
}

/// Reads a TikTok link and gets a sound ready to save.
#[tauri::command]
async fn find(app: AppHandle, text: String) -> Result<Card, String> {
    away(app, move |app, eco| Ok(start(eco, add::from_link(&eco.store, &text, |url, web| browse(app, url, web))?))).await
}

/// Second attempt for links: opens the page in a hidden window with nothing of Eco's in it, that forgets everything
/// when it closes and cannot leave TikTok.
fn browse(app: &AppHandle, url: &Url, web: &Web) -> Page {
    const READ: &str = "(function(){var e=document.getElementById('__UNIVERSAL_DATA_FOR_REHYDRATION__');return e?e.textContent:null})()";
    let window = WebviewWindowBuilder::new(app, "tiktok", WebviewUrl::External(url.clone()))
        .visible(false)
        .focused(false)
        .skip_taskbar(true)
        .incognito(true)
        .initialization_script("HTMLMediaElement.prototype.play = function () { return Promise.reject(new Error('no')); };")
        .on_navigation(tiktok::is_site)
        .build();
    let Ok(window) = window else { return Page::Unreadable };
    let (until, mut as_video) = (Instant::now() + Duration::from_secs(25), false);
    let mut page = Page::Unreadable;
    while page == Page::Unreadable && Instant::now() < until {
        std::thread::sleep(Duration::from_millis(400));
        if let Some(video) = window.url().ok().and_then(|u| tiktok::photo_as_video(&u)).filter(|_| !as_video) {
            as_video = true;
            let _ = window.navigate(video);
            continue;
        }
        let (send, receive) = mpsc::channel();
        if window.eval_with_callback(READ, move |r| { let _ = send.send(r); }).is_err() {
            break;
        }
        let Ok(answer) = receive.recv_timeout(Duration::from_secs(5)) else { continue };
        if let Ok(Some(data)) = serde_json::from_str::<Option<String>>(&answer) {
            page = tiktok::read_data(&data);
        }
    }
    for c in "https://www.tiktok.com/".parse().ok().and_then(|u| window.cookies_for_url(u).ok()).unwrap_or_default() {
        web.add_cookie(c.name(), c.value());
    }
    let _ = window.destroy();
    page
}

fn body(request: &Request<'_>) -> Vec<u8> {
    match request.body() {
        InvokeBody::Raw(data) => data.clone(),
        InvokeBody::Json(value) => serde_json::from_value(value.clone()).unwrap_or_default(),
    }
}

/// Text sent beside raw data, as base 64.
fn header(request: &Request<'_>, name: &str) -> String {
    request.headers().get(name).and_then(|v| B64.decode(v).ok()).and_then(|b| String::from_utf8(b).ok()).unwrap_or_default()
}

fn samples(data: &[u8]) -> Vec<f32> {
    data.chunks_exact(4).map(|b| f32::from_le_bytes([b[0], b[1], b[2], b[3]])).map(|v| if v.is_finite() { v } else { 0.0 }).collect()
}

/// Gets a file chosen in the window ready to save.
#[tauri::command]
async fn open_file(app: AppHandle, request: Request<'_>) -> Result<Card, String> {
    let (data, name) = (body(&request), header(&request, "name"));
    away(app, move |_, eco| Ok(start(eco, add::from_file(&eco.store, data, &name)?))).await
}

#[tauri::command]
async fn draft_cover(app: AppHandle, id: String) -> Result<Response, String> {
    away(app, move |_, eco| add::cover(&eco.draft, &id).map(Response::new)).await
}

#[tauri::command]
async fn draft_audio(app: AppHandle, id: String, attempt: usize) -> Result<Response, String> {
    away(app, move |_, eco| add::audio(&eco.draft, &id, attempt).map(|a| Response::new(a.to_vec()))).await
}

/// The window decodes the sounds, because it already knows how; what it hears comes here to be compared.
#[tauri::command]
async fn draft_heard(app: AppHandle, request: Request<'_>) -> Result<Heard, String> {
    let (data, id) = (body(&request), header(&request, "id"));
    away(app, move |_, eco| add::heard(&eco.store, &eco.draft, &id, &samples(&data))).await
}

#[tauri::command]
async fn save(app: AppHandle, id: String, title: String, artist: String, duration_ms: u64, cover: Option<String>, playlist: Option<String>) -> Result<(), String> {
    let cover = cover.and_then(|c| B64.decode(c).ok());
    away(app, move |_, eco| add::save(&eco.store, &eco.draft, &id, add::Details { title, artist, duration_ms, cover, playlist })).await
}

/// Sounds that have not been listened to yet, to compare new ones with them.
#[tauri::command]
fn unheard(eco: State<Eco>) -> Vec<String> {
    let s = eco.store.lock().unwrap();
    let music = s.music();
    s.library.tracks.iter().filter(|t| !s.has_print(&t.id) && music.join(&t.audio_file).is_file()).map(|t| t.id.clone()).collect()
}

#[tauri::command]
async fn learn(app: AppHandle, request: Request<'_>) -> Result<(), String> {
    let (data, id) = (body(&request), header(&request, "id"));
    away(app, move |_, eco| {
        let print = eco_sync::print::print(&samples(&data));
        eco.store.lock().unwrap().keep_print(&id, &print).map_err(|_| AddError::Disk)
    })
    .await
}

#[tauri::command]
fn remove(eco: State<Eco>, id: String) -> Result<(), String> {
    eco.store.lock().unwrap().remove(&id).map_err(|_| explain(Error::Disk))
}

#[tauri::command]
fn rename(eco: State<Eco>, id: String, title: String, artist: String) -> Result<(), String> {
    eco.store.lock().unwrap().rename(&id, &title, &artist).map_err(|_| explain(Error::Disk))
}

/// Texts in one of the languages shared with the phone, from i18n/strings.
#[tauri::command]
fn strings(language: String) -> &'static str {
    match language.as_str() {
        "en" => include_str!("../../../i18n/strings/en.json"),
        "pt" => include_str!("../../../i18n/strings/pt.json"),
        "fr" => include_str!("../../../i18n/strings/fr.json"),
        "it" => include_str!("../../../i18n/strings/it.json"),
        "de" => include_str!("../../../i18n/strings/de.json"),
        _ => "{}",
    }
}

/// Opens one of the project's own pages in the browser, and no other.
#[tauri::command]
fn open_page(app: AppHandle, path: String) -> Result<(), String> {
    use tauri_plugin_opener::OpenerExt;
    let known = path.strip_prefix("releases/tag/v").is_some_and(|v| v.bytes().all(|b| b.is_ascii_digit() || b == b'.')) || path == "issues/new?template=sugerencia.yml" || path == "issues/new?template=fallo.yml";
    if !known {
        return Err(explain(Error::BadAddress));
    }
    let version = if path.starts_with("issues") { concat!("&version=", env!("CARGO_PKG_VERSION"), "+(Windows)") } else { "" };
    app.opener().open_url(format!("https://github.com/{}/{path}{version}", env!("ECO_REPO")), None::<&str>).map_err(|e| e.to_string())
}

fn main() {
    tauri::Builder::default()
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_single_instance::init(|app, _, _| {
            if let Some(w) = app.get_webview_window("main") {
                let _ = w.unminimize();
                let _ = w.set_focus();
            }
        }))
        .setup(|app| {
            let store = Store::open(&app.path().app_data_dir()?)?;
            store.save()?;
            app.manage(Eco { store: Mutex::new(store), syncing: AtomicBool::new(false), draft: Mutex::new(None) });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![view, pair, sync, edit, listened, strings, open_page, find, open_file, draft_cover, draft_audio, draft_heard, save, unheard, learn, remove, rename])
        .run(tauri::generate_context!())
        .expect("Eco could not start");
}
