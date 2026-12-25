//! Saves sounds on this computer by itself, from a TikTok link or a file, as `SoundSaver.kt` does on the phone.

use crate::model::{Operation, Track};
use crate::store::Store;
use crate::tiktok::{cut, find_link, photo_as_video, read_page, Page, Sound};
use crate::web::{Web, WebError};
use crate::{mp4, print};
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use ring::digest;
use serde::Serialize;
use std::sync::{Arc, Mutex};
use std::time::{SystemTime, UNIX_EPOCH};
use std::{fs, io};
use url::Url;

pub const MAX_FILE: usize = 500_000_000;
const MAX_VIDEO: u64 = 200_000_000;

#[derive(Debug, PartialEq)]
pub enum AddError {
    NoLink,
    NotTikTok,
    Offline,
    Unavailable,
    NoSound,
    Unreadable,
    NoAudio,
    NoDownload,
    TooLarge,
    /// The person has already started with another sound.
    Gone,
    Disk,
}

impl From<WebError> for AddError {
    fn from(e: WebError) -> Self {
        match e {
            WebError::Blocked => AddError::NotTikTok,
            WebError::Offline => AddError::Offline,
            WebError::TooLarge => AddError::TooLarge,
            WebError::Failed => AddError::Unreadable,
        }
    }
}

/// A sound that has been recognised but not saved yet.
#[derive(Default)]
pub struct Draft {
    pub id: String,
    web: Arc<Web>,
    sound: Option<Sound>,
    audio: Option<Arc<Vec<u8>>>,
    print: Vec<u32>,
    wave: Vec<u8>,
    repeats: Option<String>,
}

/// What the window shows of it.
#[derive(Debug, Serialize)]
pub struct Card {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub saved: bool,
}

#[derive(Debug, Serialize)]
pub struct Heard {
    /// Title of the sound this one repeats.
    pub repeats: Option<String>,
}

fn card(store: &Mutex<Store>, id: &str, title: &str, artist: &str) -> Card {
    Card { id: id.into(), title: title.into(), artist: artist.into(), saved: store.lock().unwrap().library.tracks.iter().any(|t| t.id == id) }
}

/// `browse` is the second attempt, with a real browser window, for when TikTok does not answer the direct request.
pub fn from_link(store: &Mutex<Store>, text: &str, browse: impl FnOnce(&Url, &Web) -> Page) -> Result<(Draft, Card), AddError> {
    let link = find_link(text).ok_or(AddError::NoLink)?;
    let web = Web::default();
    let mut address = link.clone();
    let direct = (|| {
        let (mut page, at) = web.get(&address, true, 8_000_000)?;
        if let Some(video) = photo_as_video(&at) {
            address = video;
            page = web.get(&address, true, 8_000_000)?.0;
        }
        Ok(read_page(&String::from_utf8_lossy(&page)))
    })();
    let page = match direct {
        Err(e @ (WebError::Blocked | WebError::Offline)) => return Err(e.into()),
        Err(_) | Ok(Page::Unreadable) => browse(&address, &web),
        Ok(page) => page,
    };
    let sound = match page {
        Page::Found(s) => s,
        Page::Unavailable => return Err(AddError::Unavailable),
        Page::NoSound => return Err(AddError::NoSound),
        Page::Unreadable => return Err(AddError::Unreadable),
    };
    let id = format!("tt-{}", sound.id);
    let card = card(store, &id, &sound.title, &sound.artist);
    Ok((Draft { id, web: Arc::new(web), sound: Some(sound), ..Default::default() }, card))
}

/// `name` is the file's own; the window gives a title to those that say nothing.
pub fn from_file(store: &Mutex<Store>, data: Vec<u8>, name: &str) -> Result<(Draft, Card), AddError> {
    if data.len() > MAX_FILE {
        return Err(AddError::TooLarge);
    }
    let hash: String = digest::digest(&digest::SHA256, &data).as_ref().iter().take(12).map(|b| format!("{b:02x}")).collect();
    let id = format!("f-{hash}");
    let name = name.rsplit_once('.').map_or(name, |(stem, _)| stem);
    let code = name.len() >= 16 && name.bytes().take(16).all(|b| b.is_ascii_hexdigit());
    let title = if name.chars().any(char::is_alphabetic) && !code { cut(name) } else { String::new() };
    let audio = mp4::audio_only(&data).unwrap_or(data);
    let card = card(store, &id, &title, "");
    Ok((Draft { id, audio: Some(Arc::new(audio)), ..Default::default() }, card))
}

type Current = Mutex<Option<Draft>>;

fn with<T>(current: &Current, id: &str, work: impl FnOnce(&mut Draft) -> T) -> Result<T, AddError> {
    current.lock().unwrap().as_mut().filter(|d| d.id == id).map(work).ok_or(AddError::Gone)
}

pub fn cover(current: &Current, id: &str) -> Result<Vec<u8>, AddError> {
    let (web, sound) = with(current, id, |d| (d.web.clone(), d.sound.clone()))?;
    Ok(sound.iter().flat_map(|s| &s.covers).take(4).find_map(|u| web.get(u, false, 10_000_000).ok()).map(|c| c.0).unwrap_or_default())
}

/// The video first, because it has the exact audio; attempt by attempt, until the window can hear one of them.
pub fn audio(current: &Current, id: &str, attempt: usize) -> Result<Arc<Vec<u8>>, AddError> {
    let (web, sound, ready) = with(current, id, |d| (d.web.clone(), d.sound.clone(), d.audio.clone()))?;
    let Some(sound) = sound else { return ready.filter(|_| attempt == 0).ok_or(AddError::NoAudio) };
    let places: Vec<_> = sound.videos.iter().take(4).chain(&sound.music).collect();
    let place = places.get(attempt).ok_or(AddError::NoDownload)?;
    let data = web.get(place, false, MAX_VIDEO).map_err(|e| if e == WebError::Failed { AddError::NoDownload } else { e.into() })?.0;
    let data = Arc::new(mp4::audio_only(&data).unwrap_or(data));
    with(current, id, |d| d.audio = Some(data.clone()))?;
    Ok(data)
}

/// Takes what the window has heard: mono samples at [`print::RATE`].
pub fn heard(store: &Mutex<Store>, current: &Current, id: &str, samples: &[f32]) -> Result<Heard, AddError> {
    let (p, wave) = (print::print(samples), print::wave(samples));
    let same = {
        let (prints, mut tracks) = { let s = store.lock().unwrap(); (s.prints(), s.library.tracks.clone()) };
        tracks.sort_by_key(|t| t.added_at);
        tracks.into_iter().find(|t| t.id != id && prints.get(&t.id).is_some_and(|other| print::same(other, &p)))
    };
    let repeats = same.as_ref().map(|t| t.title.clone());
    with(current, id, |d| { d.print = p; d.wave = wave; d.repeats = same.map(|t| t.id) })?;
    Ok(Heard { repeats })
}

pub struct Details {
    pub title: String,
    pub artist: String,
    pub duration_ms: u64,
    pub cover: Option<Vec<u8>>,
    pub playlist: Option<String>,
}

pub fn save(store: &Mutex<Store>, current: &Current, id: &str, details: Details) -> Result<(), AddError> {
    let mut held = current.lock().unwrap();
    let draft = held.as_ref().filter(|d| d.id == id).ok_or(AddError::Gone)?;
    let mut s = store.lock().unwrap();
    if !s.library.tracks.iter().any(|t| t.id == id) {
        let audio = draft.audio.as_ref().filter(|_| details.duration_ms > 0).ok_or(AddError::NoAudio)?;
        let disk = |_: io::Error| AddError::Disk;
        let music = s.music();
        let (audio_file, cover_file) = (format!("{id}.audio"), format!("{id}.jpg"));
        put(&music.join(&audio_file), audio).map_err(disk)?;
        let cover = details.cover.filter(|c| c.starts_with(&[0xff, 0xd8, 0xff]) && c.len() < 5_000_000);
        if let Some(c) = &cover {
            put(&music.join(&cover_file), c).map_err(disk)?;
        }
        s.keep_print(id, &draft.print).map_err(disk)?;
        s.state.waves.insert(id.into(), B64.encode(&draft.wave));
        if let Some(of) = &draft.repeats {
            let first = s.state.originals.get(of).unwrap_or(of).clone();
            s.state.originals.insert(id.into(), first);
        }
        let track = Track {
            id: id.into(),
            title: cut(&details.title),
            artist: cut(&details.artist),
            audio_file,
            cover_file: cover.map(|_| cover_file),
            duration_ms: details.duration_ms,
            added_at: SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as i64).unwrap_or(0),
            ..Default::default()
        };
        s.library.tracks.insert(0, track);
        s.state.local.insert(id.into());
        s.save().map_err(disk)?;
    }
    if let Some(playlist_id) = details.playlist {
        s.edit(Operation::AddToPlaylist { playlist_id, track_id: id.into() }).map_err(|_| AddError::Disk)?;
    }
    drop(s);
    *held = None;
    Ok(())
}

/// Written aside and renamed, so a sound is never left half saved.
fn put(path: &std::path::Path, data: &[u8]) -> io::Result<()> {
    let part = path.with_extension("part");
    fs::write(&part, data)?;
    fs::rename(part, path)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn store(name: &str) -> (std::path::PathBuf, Mutex<Store>) {
        let dir = std::env::temp_dir().join(format!("eco-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let s = Store::open(&dir).unwrap();
        (dir, Mutex::new(s))
    }
    fn details(title: &str) -> Details {
        Details { title: title.into(), artist: "Yo".into(), duration_ms: 9_000, cover: Some(vec![0xff, 0xd8, 0xff, 0]), playlist: None }
    }
    fn noise(seed: u32) -> Vec<f32> {
        let (mut x, mut y) = (seed, 0.0);
        (0..print::RATE * 9).map(|_| { x ^= x << 13; x ^= x >> 17; x ^= x << 5; y = y * 0.7 + (x as f32 / u32::MAX as f32 - 0.5) * 0.3; y }).collect()
    }

    #[test]
    fn a_file_is_saved_and_its_repeat_noticed() {
        let (dir, store) = store("file");
        let now = Mutex::new(None);
        let add = |bytes: &[u8], name: &str, sound: u32| {
            let (draft, card) = from_file(&store, bytes.to_vec(), name).unwrap();
            *now.lock().unwrap() = Some(draft);
            assert_eq!(**audio(&now, &card.id, 0).unwrap(), *bytes);
            assert_eq!(audio(&now, &card.id, 1), Err(AddError::NoAudio));
            let repeats = heard(&store, &now, &card.id, &noise(sound)).unwrap().repeats;
            (card, repeats)
        };
        let (a, r) = add(b"uno", "Mi canción.mp3", 5);
        assert_eq!((a.title.as_str(), a.saved, r), ("Mi canción", false, None));
        save(&store, &now, &a.id, details("  Primera\n ")).unwrap();
        assert_eq!(save(&store, &now, &a.id, details("x")), Err(AddError::Gone));
        let (b, r) = add(b"dos", "0123456789abcdef01.mp4", 5);
        assert_eq!((b.title.as_str(), r.as_deref()), ("", Some("Primera")));
        save(&store, &now, &b.id, details("Segunda")).unwrap();
        let (c, r) = add(b"tres", "c.mp3", 5);
        assert_eq!(r.as_deref(), Some("Primera"));
        save(&store, &now, &c.id, details("Tercera")).unwrap();
        assert!(add(b"uno", "a.mp3", 6).0.saved);
        assert_eq!(add(b"cuatro", "d.mp3", 6).1, None);

        let mut s = Store::open(&dir).unwrap();
        assert_eq!(s.library.tracks.iter().map(|t| t.title.as_str()).collect::<Vec<_>>(), ["Tercera", "Segunda", "Primera"]);
        assert_eq!(s.state.originals[&c.id], a.id);
        assert!(s.can_change(&a.id) && dir.join("music").join(format!("{}.jpg", a.id)).is_file());
        // Without the original, the copies stop pointing to it.
        s.remove(&a.id).unwrap();
        assert!(s.library.tracks.len() == 2 && s.state.originals.is_empty() && !dir.join("music").join(format!("{}.audio", a.id)).exists());
        let _ = fs::remove_dir_all(&dir);
    }

    /// Against TikTok itself, with ECO_TIKTOK=<link>.
    #[test]
    fn a_real_link() {
        let Ok(link) = std::env::var("ECO_TIKTOK") else { return };
        let (dir, store) = store("link");
        let (draft, card) = from_link(&store, &link, |_, _| Page::Unreadable).unwrap();
        println!("{card:?} {:#?}", draft.sound);
        let now = Mutex::new(Some(draft));
        println!("portada {} bytes, audio {:?}", cover(&now, &card.id).unwrap().len(), audio(&now, &card.id, 0).map(|a| a.len()));
        let _ = fs::remove_dir_all(&dir);
    }
}
