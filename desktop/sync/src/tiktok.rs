//! Which addresses may be contacted and what a TikTok page says: the same rules as `Links.kt` and `TikTokPage.kt`.

use serde_json::Value;
use url::Url;

const TIKTOK: [&str; 7] = ["tiktok.com", "tiktokv.com", "tiktokv.us", "tiktokv.eu", "tiktokcdn.com", "tiktokcdn-us.com", "tiktokcdn-eu.com"];

/// Host of a plain https address, or nothing when anything about the address is unusual.
fn host(url: &Url) -> Option<&str> {
    (url.scheme() == "https" && url.username().is_empty() && url.password().is_none() && url.port().is_none()).then(|| url.host_str()).flatten()
}

fn within(host: &str, domain: &str) -> bool {
    host.strip_suffix(domain).is_some_and(|rest| rest.is_empty() || rest.ends_with('.'))
}

pub fn is_tiktok(url: &Url) -> bool {
    host(url).is_some_and(|h| TIKTOK.iter().any(|d| within(h, d)))
}

/// The TikTok site itself, without its media servers.
pub fn is_site(url: &Url) -> bool {
    host(url).is_some_and(|h| within(h, "tiktok.com"))
}

/// First genuine TikTok link in a text, as https.
pub fn find_link(text: &str) -> Option<Url> {
    text.split(|c: char| c.is_whitespace() || "\"'<>()[]{}".contains(c)).take(2_000).find_map(|word| {
        let word = word.trim_end_matches(['.', ',', ';', ':', '!', '?']);
        let bare = ["https://", "http://"].iter().find_map(|s| word.get(..s.len()).filter(|w| w.eq_ignore_ascii_case(s)).map(|_| &word[s.len()..])).unwrap_or(word);
        let url = Url::parse(&format!("https://{bare}")).ok()?;
        (is_site(&url) && url.path().len() > 1).then_some(url)
    })
}

/// TikTok only includes the sound when a photo post is asked for as if it were a video.
pub fn photo_as_video(url: &Url) -> Option<Url> {
    if !is_site(url) {
        return None;
    }
    let parts: Vec<_> = url.path().trim_end_matches('/').split('/').collect();
    match parts[..] {
        ["", user, "photo", id] if user.starts_with('@') && !id.is_empty() && id.bytes().all(|b| b.is_ascii_digit()) => Url::parse(&format!("https://www.tiktok.com/{user}/video/{id}")).ok(),
        _ => None,
    }
}

#[derive(Clone, Debug, PartialEq)]
pub struct Sound {
    pub id: String,
    /// Empty when the post says nothing: the window gives it a name.
    pub title: String,
    pub artist: String,
    pub covers: Vec<Url>,
    /// Best first. The video carries the exact audio that was heard.
    pub videos: Vec<Url>,
    pub music: Option<Url>,
}

#[derive(Debug, PartialEq)]
pub enum Page {
    Found(Sound),
    /// Deleted, private or region-locked.
    Unavailable,
    NoSound,
    /// Not a page we understand, such as TikTok's "please wait".
    Unreadable,
}

pub fn read_page(html: &str) -> Page {
    let data = html.split("<script").skip(1).find_map(|s| {
        let (tag, rest) = s.split_once('>')?;
        tag.contains("id=\"__UNIVERSAL_DATA_FOR_REHYDRATION__\"").then(|| rest.split("</script>").next()).flatten()
    });
    data.map_or(Page::Unreadable, read_data)
}

const ORIGINAL: [&str; 9] = ["original sound", "sonido original", "son original", "som original", "suono originale", "originalton", "оригинальный звук", "オリジナル楽曲", "original audio"];

fn text(v: &Value) -> Option<String> {
    match v {
        Value::String(s) if !s.is_empty() => Some(s.clone()),
        Value::Number(n) => Some(n.to_string()),
        _ => None,
    }
}

fn media(v: &Value) -> Option<Url> {
    let raw = v.as_str()?;
    let url = Url::parse(&if raw.starts_with("//") { format!("https:{raw}") } else { raw.into() }).ok()?;
    is_tiktok(&url).then_some(url)
}

fn distinct(urls: impl Iterator<Item = Url>) -> Vec<Url> {
    let mut out = vec![];
    urls.for_each(|u| if !out.contains(&u) { out.push(u) });
    out
}

pub fn read_data(json: &str) -> Page {
    let Ok(all) = serde_json::from_str::<Value>(json) else { return Page::Unreadable };
    let scope = &all["__DEFAULT_SCOPE__"];
    let detail = ["webapp.video-detail", "webapp.reflow.video.detail"].iter().map(|k| &scope[k]).find(|d| !d.is_null()).unwrap_or(&Value::Null);
    let item = &detail["itemInfo"]["itemStruct"];
    // The id becomes a file name later on, so only plain ones are accepted.
    let id = text(&item["id"]).filter(|id| id.len() <= 40 && id.bytes().all(|b| b.is_ascii_alphanumeric() || b == b'_' || b == b'-'));
    let Some(id) = id else {
        let status = text(&detail["statusCode"]).and_then(|s| s.parse::<i64>().ok()).unwrap_or(0);
        return if status != 0 { Page::Unavailable } else { Page::Unreadable };
    };
    let (video, song) = (&item["video"], &item["music"]);
    let none = vec![];
    let list = |v: &'_ Value| v.as_array().unwrap_or(&none).clone();

    let mut addresses = vec![video["playAddr"].clone()];
    for b in list(&video["bitrateInfo"]) {
        // The PC keeps only the audio, so the picture's codec does not matter, except for ByteDance's private container.
        let kind = format!("{} {}", text(&b["PlayAddr"]["UrlKey"]).unwrap_or_default(), text(&b["CodecType"]).unwrap_or_default()).to_lowercase();
        if !kind.contains("bytevc2") && !kind.contains("bvc2") {
            addresses.extend(list(&b["PlayAddr"]["UrlList"]));
        }
    }
    addresses.push(video["downloadAddr"].clone());
    // These two kinds of address answer with an error or with video that has no audio.
    let videos = distinct(addresses.iter().filter_map(media).filter(|u| u.host_str() != Some("www.tiktok.com") && !u.path().ends_with("/media-video-hvc1/")));

    let mut pictures = vec![video["originCover"].clone(), video["cover"].clone()];
    if let Some(first) = list(&item["imagePost"]["images"]).first() {
        pictures.extend(list(&first["imageURL"]["urlList"]));
    }
    pictures.push(song["coverLarge"].clone());
    let music = media(&song["playUrl"]);
    if videos.is_empty() && music.is_none() {
        return Page::NoSound;
    }

    let user = text(&item["author"]["uniqueId"]).or_else(|| text(&item["author"]));
    let name = text(&song["title"]).unwrap_or_default().trim().to_string();
    let lower = name.to_lowercase();
    let original = name.is_empty() || song["original"] == Value::Bool(true) || text(&song["original"]).as_deref() == Some("true")
        || ORIGINAL.iter().any(|o| lower.strip_prefix(o).is_some_and(|rest| !rest.starts_with(char::is_alphanumeric)));
    let caption = text(&item["desc"]).unwrap_or_default().split_whitespace().map(|w| w.split(['#', '@']).next().unwrap_or("")).filter(|w| !w.is_empty()).collect::<Vec<_>>().join(" ");
    let author = if original { None } else { text(&song["authorName"]) };
    Page::Found(Sound {
        id,
        title: cut(if original { &caption } else { &name }),
        artist: cut(&author.or(user.map(|u| format!("@{u}"))).unwrap_or_else(|| "TikTok".into())),
        covers: distinct(pictures.iter().filter_map(media)),
        videos,
        music,
    })
}

/// Names are limited to 120 characters, as on the phone, and never carry control characters.
pub fn cut(name: &str) -> String {
    name.chars().filter(|c| !c.is_control()).take(120).collect::<String>().trim().into()
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn links() {
        let ok = |t: &str| find_link(t).map(String::from);
        assert_eq!(ok("Mira esto https://vm.tiktok.com/ZMabc/ ¡mola!").as_deref(), Some("https://vm.tiktok.com/ZMabc/"));
        assert_eq!(ok("HTTP://www.tiktok.com/@a/video/1?x=2.").as_deref(), Some("https://www.tiktok.com/@a/video/1?x=2"));
        assert_eq!(ok("tiktok.com/@a/video/1").as_deref(), Some("https://tiktok.com/@a/video/1"));
        for bad in ["", "hola", "https://tiktok.com", "https://tiktok.com.malo.es/a", "https://malotiktok.com/a", "https://malo.es/tiktok.com/a", "https://tiktok.com@malo.es/a", "https://a@www.tiktok.com/a", "https://www.tiktok.com:8443/a", "https://malo.es\\@www.tiktok.com/a", "javascript:tiktok.com/a", "https://p16.tiktokcdn.com/a"] {
            assert_eq!(ok(bad), None, "{bad}");
        }
    }

    #[test]
    fn photos() {
        let as_video = |u: &str| photo_as_video(&Url::parse(u).unwrap()).map(String::from);
        assert_eq!(as_video("https://www.tiktok.com/@a.b/photo/123?x=1").as_deref(), Some("https://www.tiktok.com/@a.b/video/123"));
        assert_eq!(as_video("https://www.tiktok.com/@a/video/123"), None);
        assert_eq!(as_video("https://malo.es/@a/photo/123"), None);
    }

    fn page(item: &str) -> Page {
        read_page(&format!(r#"<html><script id="__UNIVERSAL_DATA_FOR_REHYDRATION__" type="application/json">{{"__DEFAULT_SCOPE__":{{"webapp.video-detail":{item}}}}}</script>"#))
    }

    #[test]
    fn pages() {
        let Page::Found(s) = page(r##"{"itemInfo":{"itemStruct":{"id":"77","desc":"Qué  risa #fyp @ana hoy","author":{"uniqueId":"leo"},
            "video":{"playAddr":"https://v16.tiktokcdn.com/a","originCover":"//p16.tiktokcdn.com/c.jpg","cover":"https://malo.es/c.jpg","downloadAddr":"https://www.tiktok.com/x",
            "bitrateInfo":[{"CodecType":"bvc2","PlayAddr":{"UrlList":["https://v1.tiktokcdn.com/no"]}},{"CodecType":"h265","PlayAddr":{"UrlList":["https://v1.tiktokcdn.com/b","https://v16.tiktokcdn.com/a"]}}]},
            "music":{"title":"sonido original - leo","playUrl":"https://v77.tiktokcdn-eu.com/m"}}}}"##) else { panic!() };
        assert_eq!((s.id.as_str(), s.title.as_str(), s.artist.as_str()), ("77", "Qué risa hoy", "@leo"));
        assert_eq!(s.videos.iter().map(Url::as_str).collect::<Vec<_>>(), ["https://v16.tiktokcdn.com/a", "https://v1.tiktokcdn.com/b"]);
        assert_eq!(s.covers.iter().map(Url::as_str).collect::<Vec<_>>(), ["https://p16.tiktokcdn.com/c.jpg"]);
        assert!(s.music.is_some());
        let Page::Found(s) = page(r#"{"itemInfo":{"itemStruct":{"id":"8","music":{"title":"Originality","authorName":"Banda","playUrl":"https://v.tiktokcdn.com/m"}}}}"#) else { panic!() };
        assert_eq!((s.title.as_str(), s.artist.as_str()), ("Originality", "Banda"));
        assert_eq!(page(r#"{"itemInfo":{"itemStruct":{"id":"8"}}}"#), Page::NoSound);
        assert_eq!(page(r#"{"itemInfo":{"itemStruct":{"id":"../8"}}}"#), Page::Unreadable);
        assert_eq!(page(r#"{"statusCode":10204}"#), Page::Unavailable);
        assert_eq!(read_page("<html>Please wait...</html>"), Page::Unreadable);
    }
}
