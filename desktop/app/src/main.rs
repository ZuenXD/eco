#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use base64::{engine::general_purpose::STANDARD as B64, Engine};
use eco_sync::add::{self, AddError, Card, Draft, Heard};
use eco_sync::client::Client;
use eco_sync::model::{Library, Operation, Sounds, Years};
use eco_sync::tiktok::{self, Page};
use eco_sync::update::{Release, UpdateError, Updater};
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
use tauri::{AppHandle, Emitter, Manager, RunEvent, State};

struct Eco {
    store: Mutex<Store>,
    syncing: AtomicBool,
    /// The sound being added, until it is saved.
    draft: Mutex<Option<Draft>>,
    updater: Updater,
    update: Mutex<Update>,
    /// Open connection with the phone, to know what plays there.
    line: Mutex<Option<Client>>,
    /// Told by hand to update, whatever the setting says.
    wanted: AtomicBool,
}

/// How the search for a new version is going.
#[derive(Clone, Default, Serialize)]
#[serde(tag = "state", rename_all = "camelCase")]
enum Update {
    #[default]
    Idle,
    Checking,
    Latest,
    /// Could not be looked for.
    Failed,
    Found { version: String, notes: String, #[serde(skip)] release: Release },
    Downloading { version: String },
    /// Could not be downloaded.
    Cut,
    /// Its signature is not Eco's.
    Refused,
    Ready { version: String },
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
    auto_update: bool,
    update: Update,
}

fn explain(e: Error) -> String {
    match e {
        Error::NotFound => "No encuentro el móvil. Comprueba que los dos estén en el mismo wifi y que Eco esté abierto en el móvil. La primera vez, además, en la pantalla «Conectar con el ordenador».",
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
        auto_update: !s.state.no_auto_update,
        update: eco.update.lock().unwrap().clone(),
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

/// Tells the phone what is playing here and brings back what plays there. The window asks at each "tick".
#[tauri::command]
async fn player(app: AppHandle, ask: serde_json::Value) -> Result<serde_json::Value, &'static str> {
    tauri::async_runtime::spawn_blocking(move || {
        let eco = app.state::<Eco>();
        eco_sync::player(&eco.store, &eco.line, &ask).map_err(|e| if e == Error::OldPhone { "old" } else { "away" })
    })
    .await
    .map_err(|_| "away")?
}

/// The window's own clocks almost stop while it is minimised, so this one is kept here.
fn keep_ticking(app: AppHandle) {
    std::thread::spawn(move || loop {
        std::thread::sleep(Duration::from_secs(1));
        if app.state::<Eco>().store.lock().unwrap().state.link.is_some() {
            let _ = app.emit("tick", ());
        }
    });
}

/// Leaves a picture made in the window among the person's own, and shows where it is.
#[tauri::command]
async fn save_picture(app: AppHandle, request: Request<'_>) -> Result<(), String> {
    use tauri_plugin_opener::OpenerExt;
    let (data, year) = (body(&request), header(&request, "year"));
    let named = year.len() == 4 && year.bytes().all(|b| b.is_ascii_digit());
    away(app, move |app, _| {
        if !named || !data.starts_with(b"\x89PNG") {
            return Err(AddError::Disk);
        }
        let folder = app.path().picture_dir().or_else(|_| app.path().download_dir()).map_err(|_| AddError::Disk)?;
        let file = folder.join(format!("Eco {year}.png"));
        std::fs::create_dir_all(&folder).and_then(|_| std::fs::write(&file, data)).map_err(|_| AddError::Disk)?;
        let _ = app.opener().reveal_item_in_dir(&file);
        Ok(())
    })
    .await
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
    if path != "issues/new?template=sugerencia.yml" && path != "issues/new?template=fallo.yml" {
        return Err(explain(Error::BadAddress));
    }
    let version = concat!("&version=", env!("CARGO_PKG_VERSION"), "+(Windows)");
    app.opener().open_url(format!("https://github.com/{}/{path}{version}", env!("ECO_REPO")), None::<&str>).map_err(|e| e.to_string())
}

fn show(app: &AppHandle, eco: &Eco, update: Update) {
    *eco.update.lock().unwrap() = update.clone();
    let _ = app.emit("update", update);
}

fn automatic(eco: &Eco) -> bool {
    !eco.store.lock().unwrap().state.no_auto_update
}

fn is_busy(update: &Update) -> bool {
    matches!(update, Update::Checking | Update::Downloading { .. })
}

/// Looks for a new version. By itself, Eco also downloads it, and keeps quiet about anything that goes wrong.
fn look(app: &AppHandle, by_hand: bool) {
    let eco = app.state::<Eco>();
    let before = {
        let mut now = eco.update.lock().unwrap();
        if is_busy(&now) {
            return;
        }
        std::mem::replace(&mut *now, Update::Checking)
    };
    let _ = app.emit("update", Update::Checking);
    let waiting = eco.updater.ready();
    let next = match eco.updater.find() {
        // The one already here is still the newest.
        Ok(Some(r)) if waiting.as_deref() == Some(&r.version) => Update::Ready { version: r.version },
        Ok(Some(r)) if automatic(&eco) => return fetch(app, r, by_hand),
        Ok(Some(r)) => Update::Found { version: r.version.clone(), notes: r.notes.clone(), release: r },
        Ok(None) => Update::Latest,
        Err(_) => match waiting {
            Some(version) => Update::Ready { version },
            None if by_hand => Update::Failed,
            None => before,
        },
    };
    show(app, &eco, next);
}

fn fetch(app: &AppHandle, release: Release, by_hand: bool) {
    let eco = app.state::<Eco>();
    show(app, &eco, Update::Downloading { version: release.version.clone() });
    let next = match eco.updater.download(&release) {
        Ok(()) if by_hand || automatic(&eco) => Update::Ready { version: release.version },
        // Turned off while it was downloading.
        Ok(()) => {
            eco.updater.discard();
            Update::Idle
        }
        Err(UpdateError::BadSignature) => Update::Refused,
        Err(_) if by_hand => Update::Cut,
        Err(_) => Update::Idle,
    };
    show(app, &eco, next);
}

#[tauri::command]
async fn look_for_update(app: AppHandle) {
    let _ = tauri::async_runtime::spawn_blocking(move || look(&app, true)).await;
}

/// Downloads the version that was found, to install it when Eco closes.
#[tauri::command]
async fn get_update(app: AppHandle) {
    let _ = tauri::async_runtime::spawn_blocking(move || {
        let eco = app.state::<Eco>();
        let Update::Found { release, .. } = eco.update.lock().unwrap().clone() else { return };
        eco.wanted.store(true, Ordering::SeqCst);
        fetch(&app, release, true);
    })
    .await;
}

#[tauri::command]
async fn set_auto_update(app: AppHandle, on: bool) -> Result<(), String> {
    let saved = {
        let eco = app.state::<Eco>();
        let mut store = eco.store.lock().unwrap();
        store.state.no_auto_update = !on;
        store.save()
    };
    let _ = tauri::async_runtime::spawn_blocking(move || {
        let eco = app.state::<Eco>();
        if on {
            look(&app, false);
        } else {
            eco.wanted.store(false, Ordering::SeqCst);
            if !is_busy(&eco.update.lock().unwrap()) {
                eco.updater.discard();
                show(&app, &eco, Update::Idle);
            }
        }
    })
    .await;
    saved.map_err(|_| explain(Error::Disk))
}

/// Once Eco is open, and then a few times a day for whoever leaves it open.
fn keep_updated(app: AppHandle) {
    std::thread::spawn(move || loop {
        std::thread::sleep(Duration::from_secs(3));
        if automatic(&app.state::<Eco>()) {
            look(&app, false);
        }
        std::thread::sleep(Duration::from_secs(8 * 3600));
    });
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
            let updater = Updater::new(app.path().app_local_data_dir()?.join("update"), env!("ECO_SITE"), env!("ECO_REPO"), env!("ECO_KEY"), env!("CARGO_PKG_VERSION"));
            app.manage(Eco { store: Mutex::new(store), syncing: AtomicBool::new(false), draft: Mutex::new(None), updater, line: Mutex::new(None), update: Mutex::default(), wanted: AtomicBool::new(false) });
            keep_updated(app.handle().clone());
            keep_ticking(app.handle().clone());
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![view, pair, sync, edit, listened, strings, open_page, find, open_file, draft_cover, draft_audio, draft_heard, save, unheard, learn, remove, rename, look_for_update, get_update, set_auto_update, player, save_picture])
        .build(tauri::generate_context!())
        .expect("Eco could not start")
        .run(|app, event| {
            if let RunEvent::Exit = event {
                let eco = app.state::<Eco>();
                if cfg!(windows) && (automatic(&eco) || eco.wanted.load(Ordering::SeqCst)) {
                    eco.updater.install();
                }
            }
        });
}
