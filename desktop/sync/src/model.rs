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
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub adjust: Option<Adjust>,
}

/// How a sound is played instead of as it was saved: see `Adjust.kt`.
#[derive(Clone, Debug, PartialEq, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct Adjust {
    pub speed: f64,
    pub tone: Option<f64>,
    pub start_ms: i64,
    pub end_ms: Option<i64>,
    pub volume: f64,
}

impl Default for Adjust {
    fn default() -> Self {
        Adjust { speed: 1.0, tone: None, start_ms: 0, end_ms: None, volume: 1.0 }
    }
}

impl Adjust {
    /// Same limits as on the phone. Nothing is left when it would change nothing.
    pub fn clean(&self, duration_ms: u64) -> Option<Adjust> {
        const LEAST: i64 = 500;
        let total = duration_ms.min(i64::MAX as u64) as i64;
        let near = |a: f64, b: f64| (a - b).abs() < 0.005;
        let round = |v: f64| if near(v, 1.0) { 1.0 } else { v };
        let (speed, volume) = (round(self.speed.clamp(0.5, 2.0)), round(self.volume.clamp(0.1, 2.0)));
        let long = total >= LEAST;
        let start_ms = if long { self.start_ms.clamp(0, total - LEAST) } else { 0 };
        let end_ms = self.end_ms.filter(|_| long).map(|e| e.clamp(start_ms + LEAST, total)).filter(|e| *e < total);
        let tone = self.tone.map(|t| t.clamp(-12.0, 12.0)).filter(|t| speed != 1.0 || !near(*t, 0.0));
        Some(Adjust { speed, tone, start_ms, end_ms, volume }).filter(|a| *a != Adjust::default())
    }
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
    /// Only sent to phones that say they understand it.
    Adjust { track_id: String, adjust: Option<Adjust> },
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
            Operation::Adjust { track_id, adjust } => {
                self.tracks.iter_mut().filter(|t| t.id == *track_id).for_each(|t| t.adjust = adjust.as_ref().and_then(|a| a.clean(t.duration_ms)))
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
    /// Whether the phone understands `Operation::Adjust`.
    #[serde(default)]
    pub adjusts: bool,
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
