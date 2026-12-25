//! The same library as the phone's (`core/.../Library.kt` and `sync/Messages.kt`).

use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;

pub type Years = BTreeMap<i32, u64>;
/// For each year, the time spent on each sound.
pub type Sounds = BTreeMap<i32, BTreeMap<String, u64>>;

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Track {
    pub id: String,
    pub title: String,
    pub artist: String,
    pub audio_file: String,
    #[serde(default)]
    pub cover_file: Option<String>,
    #[serde(default)]
    pub duration_ms: u64,
    #[serde(default)]
    pub added_at: i64,
    #[serde(default)]
    pub favorite: bool,
    #[serde(default)]
    pub lyrics: Option<String>,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Playlist {
    pub id: String,
    pub name: String,
    #[serde(default)]
    pub track_ids: Vec<String>,
}

#[derive(Clone, Debug, Default, PartialEq, Serialize, Deserialize)]
pub struct Library {
    #[serde(default)]
    pub tracks: Vec<Track>,
    #[serde(default)]
    pub playlists: Vec<Playlist>,
}

/// A change made here that the phone does not know yet.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(tag = "type", rename_all = "camelCase", rename_all_fields = "camelCase")]
pub enum Operation {
    Favorite { track_id: String, value: bool },
    CreatePlaylist { id: String, name: String },
    RenamePlaylist { id: String, name: String },
    DeletePlaylist { id: String },
    AddToPlaylist { playlist_id: String, track_id: String },
    RemoveFromPlaylist { playlist_id: String, track_id: String },
}

impl Library {
    pub fn apply(&mut self, op: &Operation) {
        match op {
            Operation::Favorite { track_id, value } => {
                self.tracks.iter_mut().filter(|t| t.id == *track_id).for_each(|t| t.favorite = *value)
            }
            Operation::CreatePlaylist { id, name } => {
                if !self.playlists.iter().any(|p| p.id == *id) {
                    self.playlists.push(Playlist { id: id.clone(), name: name.clone(), track_ids: vec![] })
                }
            }
            Operation::RenamePlaylist { id, name } => {
                self.playlists.iter_mut().filter(|p| p.id == *id).for_each(|p| p.name = name.clone())
            }
            Operation::DeletePlaylist { id } => self.playlists.retain(|p| p.id != *id),
            Operation::AddToPlaylist { playlist_id, track_id } => {
                let known = self.tracks.iter().any(|t| t.id == *track_id);
                for p in self.playlists.iter_mut().filter(|p| p.id == *playlist_id) {
                    if known && !p.track_ids.contains(track_id) {
                        p.track_ids.push(track_id.clone())
                    }
                }
            }
            Operation::RemoveFromPlaylist { playlist_id, track_id } => {
                self.playlists.iter_mut().filter(|p| p.id == *playlist_id).for_each(|p| p.track_ids.retain(|t| t != track_id))
            }
        }
    }
}

#[derive(Serialize)]
pub struct SyncRequest<'a> {
    pub ops: &'a [Operation],
    pub listening: &'a Years,
    pub sounds: &'a Sounds,
}

#[derive(Deserialize)]
pub struct SyncAnswer {
    pub phone: String,
    pub library: Library,
    #[serde(default)]
    pub listening: Years,
    pub files: BTreeMap<String, u64>,
    /// Each repeated sound with the one it repeats.
    #[serde(default)]
    pub originals: BTreeMap<String, String>,
    #[serde(default)]
    pub sounds: Sounds,
    #[serde(default)]
    pub waves: BTreeMap<String, String>,
}

#[derive(Deserialize)]
pub struct AddAnswer {
    pub missing: Vec<String>,
}

#[derive(Deserialize)]
pub struct PairAnswer {
    pub proof: String,
    pub token: String,
    pub phone: String,
}
