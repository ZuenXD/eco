//! What this computer remembers, in its own folder.

use crate::model::{Library, Operation, Sounds, Years};
use crate::tiktok::cut;
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File};
use std::io::{self, Write};
use std::path::{Path, PathBuf};

/// How to recognise the phone and be recognised by it.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
pub struct Link {
    pub phone: String,
    pub address: String,
    pub fingerprint: String,
    pub token: String,
}

#[derive(Clone, Debug, Default, Serialize, Deserialize)]
#[serde(default)]
pub struct State {
    pub device_id: String,
    pub link: Option<Link>,
    pub pending: Vec<Operation>,
    /// Time listened here, and on the phone and its other computers.
    pub listening: Years,
    pub elsewhere: Years,
    pub sounds: Sounds,
    pub sounds_elsewhere: Sounds,
    /// Each repeated sound with the one it repeats, and the picture of each sound.
    pub originals: BTreeMap<String, String>,
    pub waves: BTreeMap<String, String>,
    pub last_sync: u64,
    /// Sounds saved here that the phone does not have yet.
    pub local: BTreeSet<String>,
    /// Eco updates itself unless told not to.
    pub no_auto_update: bool,
    /// Whether the linked phone understands `Operation::Adjust`.
    pub phone_adjusts: bool,
}

pub struct Store {
    dir: PathBuf,
    pub library: Library,
    pub state: State,
}

impl Store {
    pub fn open(dir: &Path) -> io::Result<Store> {
        fs::create_dir_all(dir.join("music"))?;
        fs::create_dir_all(dir.join("prints"))?;
        let mut state: State = load(&dir.join("state.json"));
        if state.device_id.is_empty() {
            state.device_id = crate::client::random::<16>().iter().map(|b| format!("{b:02x}")).collect();
        }
        Ok(Store { dir: dir.to_path_buf(), library: load(&dir.join("library.json")), state })
    }

    pub fn music(&self) -> PathBuf {
        self.dir.join("music")
    }

    /// Fingerprints of the sounds, to notice repeated ones.
    pub fn prints(&self) -> BTreeMap<String, Vec<u32>> {
        self.library.tracks.iter().filter_map(|t| {
            let bytes = crate::plain_name(&format!("{}.audio", t.id)).then(|| fs::read(self.dir.join("prints").join(&t.id)).ok()).flatten()?;
            Some((t.id.clone(), bytes.chunks_exact(4).map(|b| u32::from_be_bytes([b[0], b[1], b[2], b[3]])).collect()))
        }).collect()
    }

    pub fn has_print(&self, id: &str) -> bool {
        !crate::plain_name(&format!("{id}.audio")) || self.dir.join("prints").join(id).is_file()
    }

    pub fn keep_print(&self, id: &str, print: &[u32]) -> io::Result<()> {
        if !crate::plain_name(&format!("{id}.audio")) {
            return Err(io::ErrorKind::InvalidInput.into());
        }
        fs::write(self.dir.join("prints").join(id), print.iter().flat_map(|p| p.to_be_bytes()).collect::<Vec<u8>>())
    }

    /// What came from a linked phone is only deleted or renamed there; the rest, here.
    pub fn can_change(&self, id: &str) -> bool {
        self.state.link.is_none() || self.state.local.contains(id)
    }

    pub fn remove(&mut self, id: &str) -> io::Result<()> {
        if !self.can_change(id) {
            return Ok(());
        }
        let Some(at) = self.library.tracks.iter().position(|t| t.id == id) else { return Ok(()) };
        let track = self.library.tracks.remove(at);
        self.library.playlists.iter_mut().for_each(|p| p.track_ids.retain(|t| t != id));
        self.state.local.remove(id);
        self.state.waves.remove(id);
        self.state.originals.retain(|copy, of| copy != id && of != id);
        self.save()?;
        for file in std::iter::once(&track.audio_file).chain(&track.cover_file).filter(|f| crate::plain_name(f)) {
            let _ = fs::remove_file(self.music().join(file));
        }
        if crate::plain_name(&format!("{id}.audio")) {
            let _ = fs::remove_file(self.dir.join("prints").join(id));
        }
        Ok(())
    }

    pub fn rename(&mut self, id: &str, title: &str, artist: &str) -> io::Result<()> {
        if self.can_change(id) {
            let (title, artist) = (cut(title), cut(artist));
            for t in self.library.tracks.iter_mut().filter(|t| t.id == id) {
                if !title.is_empty() { t.title = title.clone() }
                if !artist.is_empty() { t.artist = artist.clone() }
            }
        }
        self.save()
    }

    pub fn save(&self) -> io::Result<()> {
        write(&self.dir.join("state.json"), &self.state)?;
        write(&self.dir.join("library.json"), &self.library)
    }

    pub fn edit(&mut self, op: Operation) -> io::Result<()> {
        self.library.apply(&op);
        self.state.pending.push(op);
        self.save()
    }

    pub fn listened(&mut self, year: i32, ms: u64, sound: &str) -> io::Result<()> {
        *self.state.listening.entry(year).or_default() += ms;
        *self.state.sounds.entry(year).or_default().entry(sound.into()).or_default() += ms;
        write(&self.dir.join("state.json"), &self.state)
    }
}

/// A damaged file is set aside, not lost.
fn load<T: DeserializeOwned + Default>(path: &Path) -> T {
    let Ok(text) = fs::read(path) else { return T::default() };
    serde_json::from_slice(&text).unwrap_or_else(|_| {
        let _ = fs::rename(path, path.with_extension("damaged"));
        T::default()
    })
}

/// Replaces the file in one step, so a power cut never leaves it half written.
fn write<T: Serialize>(path: &Path, value: &T) -> io::Result<()> {
    let tmp = path.with_extension("tmp");
    let mut file = File::create(&tmp)?;
    file.write_all(&serde_json::to_vec(value)?)?;
    file.sync_all()?;
    drop(file);
    fs::rename(tmp, path)
}
