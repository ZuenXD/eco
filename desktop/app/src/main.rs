#![cfg_attr(not(debug_assertions), windows_subsystem = "windows")]

use eco_sync::model::{Library, Operation, Sounds, Years};
use std::collections::BTreeMap;
use eco_sync::store::Store;
use eco_sync::Error;
use serde::Serialize;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use tauri::{AppHandle, Emitter, Manager, State};

struct Eco {
    store: Mutex<Store>,
    syncing: AtomicBool,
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
        pending: s.state.pending.len(),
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
            app.manage(Eco { store: Mutex::new(store), syncing: AtomicBool::new(false) });
            Ok(())
        })
        .invoke_handler(tauri::generate_handler![view, pair, sync, edit, listened, strings, open_page])
        .run(tauri::generate_context!())
        .expect("Eco could not start");
}
