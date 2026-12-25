//! The library on this computer: copied from the phone, and with sounds saved here.

pub mod add;
pub mod client;
pub mod model;
pub mod mp4;
pub mod print;
pub mod store;
pub mod tiktok;
pub mod update;
pub mod web;

use base64::{engine::general_purpose::STANDARD as B64, Engine};
use client::{pairing_key, proof, Client, Fingerprint};
use model::{AddAnswer, Operation, PairAnswer, SyncAnswer, SyncRequest, Track};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File};
use std::io;
use std::net::{IpAddr, Ipv4Addr, SocketAddr, TcpStream};
use std::sync::{mpsc, Mutex};
use std::time::{Duration, SystemTime, UNIX_EPOCH};
use store::{Link, Store};

pub const PORT: u16 = 47813;

#[derive(Debug, PartialEq)]
pub enum Error {
    /// No phone answers: another wifi, or its connection screen is closed.
    NotFound,
    WrongCode,
    BadCode,
    BadAddress,
    /// The phone no longer accepts this computer.
    Unlinked,
    NotLinked,
    /// The connection was cut half way. What was already copied is kept.
    Cut,
    Disk,
    /// The phone's Eco cannot receive sounds yet.
    OldPhone,
}

/// "k7qm2-xpdof" as typed, to the letters the phone means.
pub fn clean_code(typed: &str) -> Option<String> {
    let code: String = typed.chars().filter(|c| c.is_alphanumeric()).map(|c| match c.to_ascii_uppercase() { 'O' => '0', 'I' | 'L' => '1', c => c }).collect();
    (code.len() == 10 && code.chars().all(|c| c.is_ascii_alphanumeric())).then_some(code)
}

/// Pairs with the phone that shows `code`. `address` is only needed when it cannot be found by itself.
pub fn pair(store: &Mutex<Store>, code: &str, address: Option<&str>, computer: &str) -> Result<(), Error> {
    let code = clean_code(code).ok_or(Error::BadCode)?;
    let phones = match address.map(str::trim).filter(|a| !a.is_empty()) {
        Some(a) => vec![parse_address(a).ok_or(Error::BadAddress)?],
        None => search(&home_networks()),
    };
    let device_id = store.lock().unwrap().state.device_id.clone();
    let mut problem = Error::NotFound;
    for address in phones {
        match pair_with(address, &code, &device_id, computer) {
            Ok(link) => {
                let mut s = store.lock().unwrap();
                s.state.link = Some(link);
                return s.save().map_err(|_| Error::Disk);
            }
            Err(e) => problem = e,
        }
    }
    Err(problem)
}

fn pair_with(address: SocketAddr, code: &str, id: &str, name: &str) -> Result<Link, Error> {
    let mut client = Client::connect(address, None, Duration::from_secs(5)).map_err(|_| Error::NotFound)?;
    let phone = client.fingerprint;
    let key = pairing_key(code, &phone);
    let nonce = client::random::<32>();
    let ask = serde_json::json!({ "id": id, "name": name, "nonce": B64.encode(nonce), "proof": B64.encode(proof(&key, "pc", &nonce, &phone)) });
    let (status, body) = client.post("/pair", None, ask.to_string().as_bytes()).map_err(|_| Error::NotFound)?;
    match status {
        200 => {}
        403 => return Err(Error::WrongCode),
        _ => return Err(Error::NotFound),
    }
    let answer: PairAnswer = serde_json::from_slice(&body).map_err(|_| Error::NotFound)?;
    // The phone has to know the code too; anything else is somebody pretending to be it.
    let expected = proof(&key, "phone", &nonce, &phone);
    if B64.decode(&answer.proof).ok().as_deref() != Some(&expected[..]) {
        return Err(Error::NotFound);
    }
    Ok(Link { phone: answer.phone, address: address.to_string(), fingerprint: B64.encode(phone), token: answer.token })
}

/// Sends what changed here and copies what is new there. With `search_wifi` the phone is also looked for at new addresses.
pub fn sync(store: &Mutex<Store>, search_wifi: bool, progress: &dyn Fn(usize, usize)) -> Result<(), Error> {
    let (link, sent, taken, listening, sounds) = {
        let s = store.lock().unwrap();
        let sent: Vec<Operation> = s.state.pending.iter().filter(|o| s.state.phone_adjusts || !is_adjust(o)).cloned().collect();
        (s.state.link.clone().ok_or(Error::NotLinked)?, sent, s.state.pending.len(), s.state.listening.clone(), s.state.sounds.clone())
    };
    let kept = |o: &Operation, all: bool| is_adjust(o) && !all;
    let phone: Fingerprint = B64.decode(&link.fingerprint).ok().and_then(|f| f.try_into().ok()).ok_or(Error::NotLinked)?;
    let (address, mut client) = reach(&link, phone, search_wifi).ok_or(Error::NotFound)?;

    // Sounds first, so that the changes about them make sense on the phone.
    let own: Vec<Track> = { let s = store.lock().unwrap(); s.library.tracks.iter().filter(|t| s.state.local.contains(&t.id)).rev().cloned().collect() };
    for track in &own {
        match hand_over(&mut client, &link.token, track, store) {
            Err(Error::Unlinked) => return Err(unlink(store)),
            other => other?,
        }
    }

    let ask = serde_json::to_vec(&SyncRequest { ops: &sent, listening: &listening, sounds: &sounds }).map_err(|_| Error::Disk)?;
    let (status, body) = client.post("/sync", Some(&link.token), &ask).map_err(|_| Error::Cut)?;
    if status == 401 {
        return Err(unlink(store));
    }
    let answer: SyncAnswer = if status == 200 { serde_json::from_slice(&body).map_err(|_| Error::Cut)? } else { return Err(Error::Cut) };
    // These become file names here, so only plain ones are accepted.
    let files: BTreeMap<String, u64> = answer.files.into_iter().filter(|(name, _)| plain_name(name)).collect();

    let music = {
        let mut s = store.lock().unwrap();
        // What was changed here while the phone answered is still waiting to be sent.
        let all = s.state.phone_adjusts;
        let late = s.state.pending.split_off(taken);
        s.state.pending.retain(|o| kept(o, all));
        s.state.pending.extend(late);
        s.state.phone_adjusts = answer.adjusts;
        let (old, new) = (std::mem::take(&mut s.library), answer.library);
        s.state.local.retain(|id| !new.tracks.iter().any(|t| t.id == *id));
        s.library = new;
        // Whatever was saved here meanwhile goes with the next sync.
        let late: Vec<Track> = old.tracks.into_iter().filter(|t| s.state.local.contains(&t.id)).collect();
        s.library.tracks.splice(0..0, late);
        for op in s.state.pending.clone() {
            s.library.apply(&op);
        }
        s.state.elsewhere = answer.listening;
        // What was worked out here stands until the phone has listened to those sounds.
        let here: BTreeSet<String> = s.library.tracks.iter().map(|t| t.id.clone()).filter(|id| !answer.waves.contains_key(id)).collect();
        let mut originals = answer.originals;
        originals.extend(s.state.originals.clone().into_iter().filter(|(copy, _)| here.contains(copy)));
        let mut waves = answer.waves;
        waves.extend(s.state.waves.clone().into_iter().filter(|(id, _)| here.contains(id)));
        s.state.originals = originals;
        s.state.sounds_elsewhere = answer.sounds;
        s.state.waves = waves;
        s.state.link = Some(Link { phone: answer.phone, address: address.to_string(), ..link.clone() });
        s.save().map_err(|_| Error::Disk)?;
        s.music()
    };

    let missing: Vec<_> = files.iter().filter(|(name, size)| fs::metadata(music.join(name)).map(|m| m.len()).ok() != Some(**size)).collect();
    progress(0, missing.len());
    for (i, (name, size)) in missing.iter().enumerate() {
        let part = music.join(format!("{name}.part"));
        let mut out = File::create(&part).map_err(|_| Error::Disk)?;
        if let Err(e) = client.file(name, &link.token, **size, &mut out) {
            drop(out);
            let _ = fs::remove_file(&part);
            return Err(if e.kind() == io::ErrorKind::StorageFull { Error::Disk } else { Error::Cut });
        }
        drop(out);
        fs::rename(&part, music.join(name)).map_err(|_| Error::Disk)?;
        progress(i + 1, missing.len());
    }
    let own: BTreeSet<String> = { let s = store.lock().unwrap(); s.library.tracks.iter().filter(|t| s.state.local.contains(&t.id)).flat_map(|t| std::iter::once(t.audio_file.clone()).chain(t.cover_file.clone())).collect() };
    for old in fs::read_dir(&music).map_err(|_| Error::Disk)?.flatten() {
        if old.file_name().to_str().is_some_and(|n| plain_name(n) && !files.contains_key(n) && !own.contains(n)) {
            let _ = fs::remove_file(old.path());
        }
    }
    let _ = client.post("/done", Some(&link.token), b"{}");
    let mut s = store.lock().unwrap();
    s.state.last_sync = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_millis() as u64).unwrap_or(0);
    s.save().map_err(|_| Error::Disk)
}

fn is_adjust(op: &Operation) -> bool {
    matches!(op, Operation::Adjust { .. })
}

/// Tells the phone what is playing here and hears what plays there: see `PlayerAsk` in Messages.kt. The connection is kept in
/// `line` between one time and the next. The phone is only looked for where it was the last time.
pub fn player(store: &Mutex<Store>, line: &Mutex<Option<Client>>, ask: &serde_json::Value) -> Result<serde_json::Value, Error> {
    let link = store.lock().unwrap().state.link.clone().ok_or(Error::NotLinked)?;
    let phone: Fingerprint = B64.decode(&link.fingerprint).ok().and_then(|f| f.try_into().ok()).ok_or(Error::NotLinked)?;
    let body = serde_json::to_vec(ask).map_err(|_| Error::Cut)?;
    let mut line = line.lock().unwrap();
    let mut client = match line.take() {
        Some(c) if c.fingerprint == phone => c,
        _ => reach(&link, phone, false).ok_or(Error::NotFound)?.1,
    };
    let (status, answer) = client.post("/player", Some(&link.token), &body).map_err(|_| Error::Cut)?;
    match status {
        200 => {
            *line = Some(client);
            serde_json::from_slice(&answer).map_err(|_| Error::Cut)
        }
        404 => Err(Error::OldPhone),
        _ => Err(Error::Cut),
    }
}

fn unlink(store: &Mutex<Store>) -> Error {
    let mut s = store.lock().unwrap();
    s.state.link = None;
    let _ = s.save();
    Error::Unlinked
}

/// Gives the phone a sound saved here: it answers which files it lacks, and once it has them the sound is in its library.
fn hand_over(client: &mut Client, token: &str, track: &Track, store: &Mutex<Store>) -> Result<(), Error> {
    let music = store.lock().unwrap().music();
    let ask = serde_json::to_vec(track).map_err(|_| Error::Disk)?;
    for _ in 0..2 {
        let (status, body) = client.post("/add", Some(token), &ask).map_err(|_| Error::Cut)?;
        let missing: Vec<String> = match status {
            200 => serde_json::from_slice::<AddAnswer>(&body).map_err(|_| Error::Cut)?.missing,
            401 => return Err(Error::Unlinked),
            404 => return Err(Error::OldPhone),
            _ => return Err(Error::Cut),
        };
        if missing.is_empty() {
            return Ok(());
        }
        for name in missing {
            // Only this sound's own files, whatever is asked for.
            if name != track.audio_file && track.cover_file.as_ref() != Some(&name) {
                return Err(Error::Cut);
            }
            let data = fs::read(music.join(&name)).map_err(|_| Error::Disk)?;
            if client.post(&format!("/add/{name}"), Some(token), &data).map_err(|_| Error::Cut)?.0 != 200 {
                return Err(Error::Cut);
            }
        }
    }
    Err(Error::Cut)
}

fn reach(link: &Link, phone: Fingerprint, search_wifi: bool) -> Option<(SocketAddr, Client)> {
    let known: Option<SocketAddr> = link.address.parse().ok();
    let try_at = |a: SocketAddr| Client::connect(a, Some(phone), Duration::from_secs(3)).ok().map(|c| (a, c));
    known.and_then(try_at).or_else(|| if search_wifi { search(&home_networks()).into_iter().find_map(try_at) } else { None })
}

fn plain_name(name: &str) -> bool {
    name.rsplit_once('.').is_some_and(|(stem, ext)| {
        (ext == "audio" || ext == "jpg") && (1..=80).contains(&stem.len()) && stem.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-')
    })
}

fn parse_address(text: &str) -> Option<SocketAddr> {
    text.parse().ok().or_else(|| text.parse::<Ipv4Addr>().ok().map(|ip| (ip, PORT).into()))
}

/// Own addresses in private networks: the only places where the phone is looked for.
fn home_networks() -> Vec<Ipv4Addr> {
    if_addrs::get_if_addrs().unwrap_or_default().into_iter().filter_map(|i| match i.ip() {
        IpAddr::V4(ip) if ip.is_private() && !i.is_loopback() => Some(ip),
        _ => None,
    }).collect()
}

/// Devices with Eco's port open among the 254 neighbours of each address.
fn search(own: &[Ipv4Addr]) -> Vec<SocketAddr> {
    let mut all: Vec<Ipv4Addr> = own.iter().flat_map(|ip| { let [a, b, c, _] = ip.octets(); (1..255).map(move |d| Ipv4Addr::new(a, b, c, d)) }).collect();
    all.sort();
    all.dedup();
    let queue = Mutex::new(all);
    let (found, results) = mpsc::channel();
    std::thread::scope(|s| {
        for _ in 0..64 {
            let (queue, found) = (&queue, found.clone());
            s.spawn(move || loop {
                let Some(ip) = queue.lock().unwrap().pop() else { break };
                let address = SocketAddr::from((ip, PORT));
                if TcpStream::connect_timeout(&address, Duration::from_millis(700)).is_ok() {
                    let _ = found.send(address);
                }
            });
        }
    });
    drop(found);
    results.into_iter().collect()
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::model::{Adjust, Library};

    #[test]
    fn codes_forgive_how_they_are_typed() {
        assert_eq!(clean_code(" k7qm2-xpdol ").as_deref(), Some("K7QM2XPD01"));
        assert_eq!(clean_code("K7QM2XPD9"), None);
        assert_eq!(clean_code("ñandúñandú"), None);
    }

    #[test]
    fn only_plain_file_names() {
        assert!(plain_name("tt-123_a.audio") && plain_name("f-0.jpg"));
        for bad in ["../a.audio", "a/b.jpg", "a\\b.jpg", "C:a.jpg", "a.exe", ".audio", "a", "a.b.audio"] {
            assert!(!plain_name(bad), "{bad}");
        }
    }

    #[test]
    fn addresses() {
        assert_eq!(parse_address("192.168.1.5").unwrap().to_string(), "192.168.1.5:47813");
        assert_eq!(parse_address("casa"), None);
    }

    #[test]
    fn operations_match_the_phone() {
        let json = r#"[{"type":"favorite","trackId":"a","value":true},{"type":"createPlaylist","id":"p","name":"x"},{"type":"addToPlaylist","playlistId":"p","trackId":"a"},{"type":"addToPlaylist","playlistId":"p","trackId":"zz"}]"#;
        let ops: Vec<Operation> = serde_json::from_str(json).unwrap();
        assert_eq!(serde_json::to_string(&ops).unwrap(), json);
        let mut l = Library { tracks: vec![Track { id: "a".into(), ..Default::default() }], playlists: vec![] };
        for _ in 0..2 { ops.iter().for_each(|o| l.apply(o)); }
        assert!(l.tracks[0].favorite);
        assert_eq!(l.playlists.len(), 1);
        assert_eq!(l.playlists[0].track_ids, ["a"]);
    }

    #[test]
    fn adjustments_match_the_phone() {
        let json = r#"{"type":"adjust","trackId":"a","adjust":{"speed":9.0,"startMs":1000}}"#;
        let op: Operation = serde_json::from_str(json).unwrap();
        let mut l = Library { tracks: vec![Track { id: "a".into(), duration_ms: 20_000, ..Default::default() }], playlists: vec![] };
        l.apply(&op);
        assert_eq!(l.tracks[0].adjust, Some(Adjust { speed: 2.0, start_ms: 1000, ..Default::default() }));
        // What the phone leaves out is as saved.
        assert_eq!(serde_json::from_str::<Track>(r#"{"id":"a","title":"","artist":"","audioFile":"","adjust":{"tone":-2.0}}"#).unwrap().adjust, Some(Adjust { tone: Some(-2.0), ..Default::default() }));
        l.apply(&Operation::Adjust { track_id: "a".into(), adjust: Some(Adjust::default()) });
        assert_eq!(l.tracks[0].adjust, None);
        let clean = |a: Adjust| a.clean(20_000);
        assert_eq!(clean(Adjust { speed: 1.001, end_ms: Some(20_000), ..Default::default() }), None);
        assert_eq!(clean(Adjust { start_ms: 50_000, end_ms: Some(3), ..Default::default() }), Some(Adjust { start_ms: 19_500, ..Default::default() }));
        assert_eq!(clean(Adjust { speed: 1.5, tone: Some(0.0), ..Default::default() }), Some(Adjust { speed: 1.5, tone: Some(0.0), ..Default::default() }));
    }

    /// Needs the real server: `gradle :core:fakePhone --args=<folder>`, with ECO_PHONE=<folder>.
    #[test]
    fn against_the_real_phone_server() {
        let Ok(phone) = std::env::var("ECO_PHONE") else { return };
        let phone = std::path::PathBuf::from(phone);
        let code = || fs::read_to_string(phone.join("code.txt")).unwrap();
        let dir = std::env::temp_dir().join(format!("eco-test-{}", std::process::id()));
        let _ = fs::remove_dir_all(&dir);
        let store = Mutex::new(Store::open(&dir).unwrap());
        let at = Some("127.0.0.1");
        assert_eq!(sync(&store, false, &|_, _| {}), Err(Error::NotLinked));
        assert_eq!(pair(&store, "0000000000", at, "PC"), Err(Error::WrongCode));
        assert_eq!(pair(&store, "00", at, "PC"), Err(Error::BadCode));
        assert_eq!(pair(&store, &code(), Some("127.0.0.1:9"), "PC"), Err(Error::NotFound));
        pair(&store, &code().to_lowercase(), at, "PC de prueba").unwrap();

        store.lock().unwrap().listened(2026, 60_000, "s1").unwrap();
        sync(&store, false, &|_, _| {}).unwrap();
        let first = store.lock().unwrap().library.tracks[0].clone();
        assert_eq!(fs::read(dir.join("music").join(&first.audio_file)).unwrap(), fs::read(phone.join(&first.audio_file)).unwrap());

        // Changes made here come back from the phone; damaged and leftover files are put right.
        let wanted = !first.favorite;
        {
            let mut s = store.lock().unwrap();
            s.edit(Operation::Favorite { track_id: first.id.clone(), value: wanted }).unwrap();
            s.edit(Operation::CreatePlaylist { id: "pc-1".into(), name: "Desde el PC".into() }).unwrap();
            s.edit(Operation::AddToPlaylist { playlist_id: "pc-1".into(), track_id: first.id.clone() }).unwrap();
        }
        fs::write(dir.join("music").join(&first.audio_file), "roto").unwrap();
        fs::write(dir.join("music/viejo.audio"), "x").unwrap();
        let copied = std::cell::Cell::new(0);
        sync(&store, false, &|done, _| copied.set(done)).unwrap();
        assert_eq!(copied.get(), 1);
        assert!(!dir.join("music/viejo.audio").exists());
        let again = Store::open(&dir).unwrap();
        assert!(again.state.pending.is_empty() && again.state.last_sync > 0);
        assert_eq!(again.library.tracks.iter().find(|t| t.id == first.id).unwrap().favorite, wanted);
        assert_eq!(again.library.playlists.iter().find(|p| p.id == "pc-1").unwrap().track_ids, [first.id.clone()]);

        // A sound saved here ends up on the phone, whole, with its playlist.
        let sound: Vec<u8> = (0..700_000u32).map(|i| (i * 31 % 251) as u8).collect();
        let (draft, card) = add::from_file(&store, sound.clone(), "Desde el PC.mp3").unwrap();
        let now = Mutex::new(Some(draft));
        add::heard(&store, &now, &card.id, &[0.5; 50_000]).unwrap();
        add::save(&store, &now, &card.id, add::Details { title: "Desde el PC".into(), artist: "Yo".into(), duration_ms: 5_000, cover: Some(vec![0xff, 0xd8, 0xff, 9]), playlist: Some("pc-1".into()) }).unwrap();
        assert!(store.lock().unwrap().can_change(&card.id));
        sync(&store, false, &|_, _| {}).unwrap();
        assert_eq!(fs::read(phone.join(format!("{}.audio", card.id))).unwrap(), sound);
        {
            let s = store.lock().unwrap();
            assert!(s.state.local.is_empty() && !s.can_change(&card.id) && s.state.waves.contains_key(&card.id));
            assert_eq!(s.library.tracks[0].title, "Desde el PC");
            assert!(s.library.playlists.iter().find(|p| p.id == "pc-1").unwrap().track_ids.contains(&card.id));
            assert!(dir.join("music").join(format!("{}.jpg", card.id)).is_file());
        }

        // A sound changed here is changed there, now that the phone has said that it understands it.
        store.lock().unwrap().edit(Operation::Adjust { track_id: card.id.clone(), adjust: Some(Adjust { speed: 1.25, volume: 0.5, ..Default::default() }) }).unwrap();
        // One changed before knowing it waits without holding up anything else.
        store.lock().unwrap().state.phone_adjusts = false;
        sync(&store, false, &|_, _| {}).unwrap();
        {
            let s = store.lock().unwrap();
            assert!(s.state.pending.len() == 1 && s.state.phone_adjusts);
            assert_eq!(s.library.tracks[0].adjust.as_ref().unwrap().speed, 1.25);
        }
        sync(&store, false, &|_, _| {}).unwrap();
        assert!(store.lock().unwrap().state.pending.is_empty());
        assert_eq!(store.lock().unwrap().library.tracks[0].adjust, Some(Adjust { speed: 1.25, volume: 0.5, ..Default::default() }));

        // The same connection is used again and again to know what plays on the phone.
        let line = Mutex::new(None);
        for _ in 0..3 {
            let answer = player(&store, &line, &serde_json::json!({ "now": { "sound": first.id, "atMs": 5 } })).unwrap();
            assert!(answer["now"].is_null() && line.lock().unwrap().is_some());
        }

        // A device with another certificate is not the phone, even at its address.
        store.lock().unwrap().state.link.as_mut().unwrap().fingerprint = B64.encode([1; 32]);
        assert_eq!(sync(&store, false, &|_, _| {}), Err(Error::NotFound));
        let _ = fs::remove_dir_all(&dir);
    }
}
