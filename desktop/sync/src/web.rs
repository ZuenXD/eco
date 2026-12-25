//! Downloads from TikTok and nowhere else: every address is checked, redirects included.

use crate::tiktok::is_tiktok;
use std::io::Read;
use std::sync::Arc;
use std::time::Duration;
use ureq::tls::{RootCerts, TlsConfig, TlsProvider};
use ureq::Agent;
use url::Url;

pub const USER_AGENT: &str = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0.0.0 Safari/537.36";

#[derive(Debug, PartialEq)]
pub enum WebError {
    /// It leads somewhere that is not TikTok.
    Blocked,
    Offline,
    TooLarge,
    Failed,
}

pub struct Web(Agent);

impl Default for Web {
    fn default() -> Self {
        #[allow(deprecated)]
        let crypto = Arc::new(rustls::crypto::ring::default_provider());
        let tls = TlsConfig::builder().provider(TlsProvider::Rustls).root_certs(RootCerts::PlatformVerifier).unversioned_rustls_crypto_provider(crypto).build();
        let config = Agent::config_builder()
            .https_only(true)
            .tls_config(tls)
            .max_redirects(0)
            .max_redirects_will_error(false)
            .http_status_as_error(false)
            .user_agent(USER_AGENT)
            .timeout_connect(Some(Duration::from_secs(15)))
            .timeout_recv_response(Some(Duration::from_secs(20)))
            .timeout_global(Some(Duration::from_secs(300)))
            .build();
        Web(config.into())
    }
}

impl Web {
    /// The contents and the address they were finally found at.
    pub fn get(&self, start: &Url, page: bool, limit: u64) -> Result<(Vec<u8>, Url), WebError> {
        let mut url = start.clone();
        for _ in 0..8 {
            if !is_tiktok(&url) {
                return Err(WebError::Blocked);
            }
            let ask = self.0.get(url.as_str());
            let ask = if page { ask.header("Accept", "text/html").header("Accept-Language", "es,en;q=0.8") } else { ask.header("Referer", "https://www.tiktok.com/") };
            let mut answer = ask.call().map_err(|e| match e {
                ureq::Error::HostNotFound | ureq::Error::ConnectionFailed => WebError::Offline,
                _ => WebError::Failed,
            })?;
            match answer.status().as_u16() {
                200 | 206 => {
                    let mut out = vec![];
                    answer.body_mut().as_reader().take(limit + 1).read_to_end(&mut out).map_err(|_| WebError::Failed)?;
                    return if out.len() as u64 > limit { Err(WebError::TooLarge) } else { Ok((out, url)) };
                }
                301 | 302 | 303 | 307 | 308 => {
                    let next = answer.headers().get("location").and_then(|l| l.to_str().ok()).ok_or(WebError::Failed)?;
                    url = url.join(next).map_err(|_| WebError::Failed)?;
                }
                _ => return Err(WebError::Failed),
            }
        }
        Err(WebError::Failed)
    }

    /// Adopts what TikTok's page left in the hidden window.
    pub fn add_cookie(&self, name: &str, value: &str) {
        let site = "https://www.tiktok.com/".parse().expect("address");
        if let Ok(c) = ureq::Cookie::parse(format!("{name}={value}; Domain=tiktok.com; Path=/; Secure"), &site) {
            let _ = self.0.cookie_jar_lock().insert(c, &site);
        }
    }
}
