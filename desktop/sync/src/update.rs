//! New versions of Eco for Windows. They are looked for on GitHub, but what decides is the signature: an installer without
//! this project's is never kept nor opened, wherever it came from.
//!
//! The signature travels at the end of the installer itself, so there is nothing else to publish or to forget:
//! `installer · version · length of the version (1 byte) · Ed25519 signature (64) · MARK (8)`.
//! It covers the installer and its version, so an old one cannot be passed off as new.

use crate::web::{Web, WebError};
use base64::{engine::general_purpose::STANDARD as B64, Engine};
use ring::signature::{Ed25519KeyPair, KeyPair, UnparsedPublicKey, ED25519};
use serde::Deserialize;
use std::fs::{self, File};
use std::io::{self, Cursor, Read, Write};
use std::path::{Path, PathBuf};
use url::Url;

const MARK: &[u8; 8] = b"EcoSig01";
const PURPOSE: &[u8] = b"Eco para Windows\0";
const MAX: u64 = 80_000_000;

#[derive(Debug, PartialEq)]
pub enum UpdateError {
    /// No connection, or an answer that is not what was expected.
    Failed,
    /// It is not signed by this project, or not as the version it says to be.
    BadSignature,
    Disk,
}

impl From<WebError> for UpdateError {
    fn from(_: WebError) -> Self {
        UpdateError::Failed
    }
}

#[derive(Clone, Debug, PartialEq)]
pub struct Release {
    pub version: String,
    pub notes: String,
    file: Url,
}

fn numbers(version: &str) -> Option<Vec<u32>> {
    let parts: Vec<u32> = version.split('.').map(|p| p.bytes().all(|b| b.is_ascii_digit()).then(|| p.parse().ok()).flatten()).collect::<Option<_>>()?;
    (parts.len() <= 4 && version.len() <= 20).then_some(parts)
}

pub fn is_newer(candidate: &str, current: &str) -> bool {
    let (Some(mut a), Some(mut b)) = (numbers(candidate), numbers(current)) else { return false };
    a.resize(4, 0);
    b.resize(4, 0);
    a > b
}

fn same(a: &str, b: &str) -> bool {
    numbers(a).is_some() && !is_newer(a, b) && !is_newer(b, a)
}

/// The installer as published: by itself, or inside a zip because some browsers refuse to handle programs.
fn read_release(json: &[u8]) -> Option<Release> {
    #[derive(Deserialize)]
    struct Asset { name: String, browser_download_url: String }
    #[derive(Deserialize)]
    struct Answer { tag_name: String, #[serde(default)] body: Option<String>, assets: Vec<Asset> }
    let answer: Answer = serde_json::from_slice(json).ok()?;
    let version = answer.tag_name.strip_prefix('v').unwrap_or(&answer.tag_name).to_string();
    numbers(&version)?;
    let file = [format!("Eco-Setup-{version}.exe"), format!("Eco-Windows-{version}.zip")].iter()
        .find_map(|name| answer.assets.iter().find(|a| a.name.eq_ignore_ascii_case(name)))
        .and_then(|a| a.browser_download_url.parse().ok())?;
    Some(Release { version, notes: answer.body.unwrap_or_default().chars().take(2_000).collect::<String>().trim().into(), file })
}

fn message(installer: &[u8], version: &str) -> Vec<u8> {
    [PURPOSE, version.as_bytes(), b"\0", ring::digest::digest(&ring::digest::SHA256, installer).as_ref()].concat()
}

/// The installer with its signature at the end.
pub fn sign(installer: &[u8], version: &str, key: &Ed25519KeyPair) -> Option<Vec<u8>> {
    numbers(version)?;
    let signature = key.sign(&message(installer, version));
    Some([installer, version.as_bytes(), &[version.len() as u8], signature.as_ref(), MARK].concat())
}

/// The version of a signed installer, or nothing if the signature is not `key`'s.
pub fn verify(file: &[u8], key: &[u8]) -> Option<String> {
    let rest = file.strip_suffix(MARK)?;
    let (rest, signature) = rest.split_at_checked(rest.len().checked_sub(64)?)?;
    let (length, rest) = rest.split_last()?;
    let (installer, version) = rest.split_at_checked(rest.len().checked_sub(*length as usize)?)?;
    let version = std::str::from_utf8(version).ok()?;
    UnparsedPublicKey::new(&ED25519, key).verify(&message(installer, version), signature).ok()?;
    numbers(version).map(|_| version.into())
}

/// A new pair of keys, both as text: the private one, to be kept away from the repository, and the public one.
pub fn new_keys() -> (String, String) {
    let private = Ed25519KeyPair::generate_pkcs8(&ring::rand::SystemRandom::new()).expect("random numbers");
    let pair = Ed25519KeyPair::from_pkcs8(private.as_ref()).expect("new key");
    (B64.encode(private.as_ref()), B64.encode(pair.public_key().as_ref()))
}

pub fn read_key(private: &str) -> Option<Ed25519KeyPair> {
    Ed25519KeyPair::from_pkcs8(&B64.decode(private.trim()).ok()?).ok()
}

pub fn public_text(key: &Ed25519KeyPair) -> String {
    B64.encode(key.public_key().as_ref())
}

fn is_github(url: &Url) -> bool {
    url.scheme() == "https" && url.port().is_none() && url.username().is_empty() && url.password().is_none()
        && matches!(url.host_str(), Some("api.github.com" | "github.com" | "release-assets.githubusercontent.com" | "objects.githubusercontent.com"))
}

/// Stands in for GitHub in the tests.
fn is_here(url: &Url) -> bool {
    url.scheme() == "http" && url.host_str() == Some("127.0.0.1")
}

/// `None` when the zip has no installer.
fn unpack(data: Vec<u8>) -> Option<Vec<u8>> {
    if !data.starts_with(b"PK") {
        return Some(data);
    }
    let mut zip = zip::ZipArchive::new(Cursor::new(data)).ok()?;
    let at = (0..zip.len()).find(|i| zip.by_index(*i).is_ok_and(|f| f.name().is_ok_and(|n| n.to_ascii_lowercase().ends_with(".exe"))))?;
    let mut installer = vec![];
    zip.by_index(at).ok()?.take(MAX).read_to_end(&mut installer).ok()?;
    Some(installer)
}

pub struct Updater {
    dir: PathBuf,
    key: Vec<u8>,
    current: String,
    latest: Url,
    web: Web,
}

impl Updater {
    /// `site` is https://api.github.com except in the tests. `key` is the public one, as text.
    pub fn new(dir: PathBuf, site: &str, repo: &str, key: &str, current: &str) -> Updater {
        let here = site.starts_with("http://127.0.0.1:");
        Updater {
            dir,
            key: B64.decode(key).expect("eco.windowsKey"),
            current: current.into(),
            latest: format!("{site}/repos/{repo}/releases/latest").parse().expect("address"),
            web: Web::new(if here { is_here } else { is_github }, "Eco", !here),
        }
    }

    fn file(&self) -> PathBuf {
        self.dir.join("Eco-Setup.exe")
    }

    /// The published version if it is newer than this one and has something for Windows.
    pub fn find(&self) -> Result<Option<Release>, UpdateError> {
        let answer = self.web.fetch(&self.latest, &[("Accept", "application/vnd.github+json")], 2_000_000)?.0;
        #[derive(Deserialize)]
        struct Any { #[serde(rename = "tag_name")] _tag: String }
        serde_json::from_slice::<Any>(&answer).map_err(|_| UpdateError::Failed)?;
        Ok(read_release(&answer).filter(|r| is_newer(&r.version, &self.current)))
    }

    /// Leaves the installer ready to be opened, once its signature has been checked.
    pub fn download(&self, release: &Release) -> Result<(), UpdateError> {
        let data = self.web.fetch(&release.file, &[("Accept", "application/octet-stream")], MAX)?.0;
        let installer = unpack(data).ok_or(UpdateError::Failed)?;
        if !verify(&installer, &self.key).is_some_and(|v| same(&v, &release.version) && is_newer(&v, &self.current)) {
            return Err(UpdateError::BadSignature);
        }
        let part = self.dir.join("Eco-Setup.part");
        let keep = || -> io::Result<()> {
            fs::create_dir_all(&self.dir)?;
            let mut file = File::create(&part)?;
            file.write_all(&installer)?;
            file.sync_all()?;
            drop(file);
            fs::rename(&part, self.file())
        };
        keep().map_err(|_| UpdateError::Disk)
    }

    /// Opens what was downloaded and checks it again. While the file is held, Windows lets nobody change it.
    fn checked(&self) -> Option<(File, String)> {
        let mut file = open_alone(&self.file()).ok()?;
        let mut data = vec![];
        file.read_to_end(&mut data).ok()?;
        let version = verify(&data, &self.key).filter(|v| is_newer(v, &self.current))?;
        Some((file, version))
    }

    /// Version waiting to be installed. Anything else that was there is thrown away.
    pub fn ready(&self) -> Option<String> {
        let found = self.checked().map(|(_, version)| version);
        if found.is_none() {
            self.discard();
        }
        found
    }

    pub fn discard(&self) {
        let _ = fs::remove_dir_all(&self.dir);
    }

    /// Opens the installer, which waits for Eco to finish closing and shows nothing.
    pub fn install(&self) -> bool {
        let Some((held, _)) = self.checked() else { return false };
        let started = std::process::Command::new(self.file()).args(["/S", "/UPDATE"]).current_dir(std::env::temp_dir()).spawn().is_ok();
        drop(held);
        started
    }
}

#[cfg(windows)]
fn open_alone(path: &Path) -> io::Result<File> {
    use std::os::windows::fs::OpenOptionsExt;
    const FILE_SHARE_READ: u32 = 1;
    fs::OpenOptions::new().read(true).share_mode(FILE_SHARE_READ).open(path)
}

#[cfg(not(windows))]
fn open_alone(path: &Path) -> io::Result<File> {
    File::open(path)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;
    use std::sync::atomic::{AtomicU32, Ordering};

    fn key() -> Ed25519KeyPair {
        read_key(&new_keys().0).unwrap()
    }

    #[test]
    fn versions() {
        assert!(is_newer("1.10", "1.9.9") && is_newer("1.5.1", "1.5.0") && is_newer("2", "1.9"));
        assert!(!is_newer("1.5", "1.5.0") && !is_newer("1.4.9", "1.5.0") && !is_newer("x", "1") && !is_newer("1.-6", "1.5") && !is_newer("", "1"));
        assert!(same("1.5", "1.5.0") && !same("1.5", "1.6") && !same("x", "x"));
    }

    #[test]
    fn only_this_project_s_signature_counts() {
        let (mine, other) = (key(), key());
        let public = mine.public_key().as_ref();
        let signed = sign(b"programa", "1.6", &mine).unwrap();
        assert!(signed.starts_with(b"programa"));
        assert_eq!(verify(&signed, public).as_deref(), Some("1.6"));
        assert_eq!(verify(&sign(b"programa", "1.6", &other).unwrap(), public), None);
        assert_eq!(verify(b"programa", public), None);
        assert_eq!(verify(b"", public), None);
        assert_eq!(verify(MARK, public), None);
        // No byte can be changed: neither the program, nor the version, nor the signature.
        for i in 0..signed.len() {
            let mut changed = signed.clone();
            changed[i] ^= 1;
            assert_eq!(verify(&changed, public), None, "byte {i}");
            assert_eq!(verify(&signed[..i], public), None);
        }
        assert_eq!(sign(b"programa", "1.6-beta", &mine), None);
    }

    #[test]
    fn releases() {
        let json = |tag: &str, names: &[&str]| {
            let assets: Vec<_> = names.iter().map(|n| serde_json::json!({ "name": n, "browser_download_url": format!("https://github.com/yo/eco/releases/download/{tag}/{n}") })).collect();
            read_release(serde_json::json!({ "tag_name": tag, "body": " Novedades ", "assets": assets }).to_string().as_bytes())
        };
        let r = json("v1.6", &["Eco-1.6.apk", "Eco-Windows-1.6.zip", "Eco-Setup-1.6.exe"]).unwrap();
        assert_eq!((r.version.as_str(), r.notes.as_str(), r.file.as_str()), ("1.6", "Novedades", "https://github.com/yo/eco/releases/download/v1.6/Eco-Setup-1.6.exe"));
        assert!(json("v1.6", &["Eco-Windows-1.6.zip"]).unwrap().file.as_str().ends_with("Eco-Windows-1.6.zip"));
        assert_eq!(json("v1.6", &["Eco-1.6.apk", "Eco-Setup-1.5.exe"]), None);
        assert_eq!(json("v1.6/../x", &["Eco-Setup-1.6.exe"]), None);
        assert_eq!(read_release(b"<html>"), None);
    }

    #[test]
    fn addresses() {
        let ok = |u: &str| is_github(&u.parse().unwrap());
        assert!(ok("https://github.com/a") && ok("https://release-assets.githubusercontent.com/a"));
        for bad in ["http://github.com/a", "https://github.com.malo.es/a", "https://malo.es/github.com", "https://a@github.com/a", "https://github.com:8443/a", "https://raw.githubusercontent.com/a", "http://127.0.0.1/a"] {
            assert!(!ok(bad), "{bad}");
        }
    }

    /// Answers like GitHub from this computer: one release with one file.
    fn publish(tag: &'static str, name: &'static str, file: Vec<u8>) -> String {
        let server = TcpListener::bind("127.0.0.1:0").unwrap();
        let site = format!("http://{}", server.local_addr().unwrap());
        let json = serde_json::json!({ "tag_name": tag, "body": "", "assets": [{ "name": name, "browser_download_url": format!("{site}/file") }] }).to_string();
        std::thread::spawn(move || for stream in server.incoming() {
            let mut stream = stream.unwrap();
            let mut ask = [0; 4096];
            let n = stream.read(&mut ask).unwrap();
            let body = if ask[..n].starts_with(b"GET /file ") { &file[..] } else if ask[..n].starts_with(b"GET /repos/yo/eco/releases/latest ") { json.as_bytes() } else { panic!() };
            write!(stream, "HTTP/1.1 200 OK\r\nContent-Length: {}\r\nConnection: close\r\n\r\n", body.len()).unwrap();
            let _ = stream.write_all(body);
        });
        site
    }

    fn updater(site: &str, key: &Ed25519KeyPair) -> Updater {
        static N: AtomicU32 = AtomicU32::new(0);
        let dir = std::env::temp_dir().join(format!("eco-update-{}-{}", std::process::id(), N.fetch_add(1, Ordering::SeqCst)));
        Updater::new(dir, site, "yo/eco", &public_text(key), "1.5.0")
    }

    #[test]
    fn a_signed_version_is_downloaded_and_kept_ready() {
        let key = key();
        let signed = sign(b"MZ programa", "1.6", &key).unwrap();
        let mut zip = zip::ZipWriter::new(Cursor::new(vec![]));
        zip.start_file("Eco-Setup-1.6.exe", zip::write::SimpleFileOptions::default()).unwrap();
        zip.write_all(&signed).unwrap();
        for (name, file) in [("Eco-Setup-1.6.exe", signed.clone()), ("Eco-Windows-1.6.zip", zip.finish().unwrap().into_inner())] {
            let u = updater(&publish("v1.6", name, file), &key);
            assert_eq!(u.ready(), None);
            let release = u.find().unwrap().unwrap();
            u.download(&release).unwrap();
            assert_eq!(u.ready().as_deref(), Some("1.6"));
            // Changed on disk after being checked: neither offered nor opened.
            fs::write(u.file(), b"MZ otra cosa").unwrap();
            assert!(!u.install());
            assert_eq!(u.ready(), None);
            assert!(!u.dir.exists());
        }
    }

    #[test]
    fn nothing_else_is_kept() {
        let mine = key();
        let other = sign(b"MZ", "1.6", &key()).unwrap();
        let old = sign(b"MZ", "1.4", &mine).unwrap();
        for (what, file) in [("unsigned", b"MZ".to_vec()), ("someone else's", other), ("an old one under a new name", old)] {
            let u = updater(&publish("v1.6", "Eco-Setup-1.6.exe", file), &mine);
            let release = u.find().unwrap().unwrap();
            assert_eq!(u.download(&release), Err(UpdateError::BadSignature), "{what}");
            assert!(!u.file().exists(), "{what}");
        }
        let same = updater(&publish("v1.5", "Eco-Setup-1.5.exe", vec![]), &mine);
        assert_eq!(same.find(), Ok(None));
        assert_eq!(updater("http://127.0.0.1:9", &mine).find(), Err(UpdateError::Failed));
    }
}
