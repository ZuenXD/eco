//! What this computer remembers, in its own folder.

use crate::model::{Library, Operation, Sounds, Years};
use serde::{de::DeserializeOwned, Deserialize, Serialize};
use std::collections::BTreeMap;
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
}

pub struct Store {
    dir: PathBuf,
    pub library: Library,
    pub state: State,
}

impl Store {
    pub fn open(dir: &Path) -> io::Result<Store> {
        fs::create_dir_all(dir.join("music"))?;
        let mut state: State = load(&dir.join("state.json"));
        if state.device_id.is_empty() {
            state.device_id = crate::client::random::<16>().iter().map(|b| format!("{b:02x}")).collect();
        }
        Ok(Store { dir: dir.to_path_buf(), library: load(&dir.join("library.json")), state })
    }

    pub fn music(&self) -> PathBuf {
        self.dir.join("music")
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
