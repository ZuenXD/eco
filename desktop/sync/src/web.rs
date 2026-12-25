//! Downloads from TikTok, or from the addresses a caller names, and nowhere else: every address is checked, redirects included.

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
    /// It leads somewhere that is not allowed.
    Blocked,
    Offline,
    TooLarge,
    Failed,
}

pub struct Web {
    agent: Agent,
    allow: fn(&Url) -> bool,
}

impl Default for Web {
    fn default() -> Self {
        Web::new(is_tiktok, USER_AGENT, true)
    }
}

impl Web {
    pub fn new(allow: fn(&Url) -> bool, user_agent: &str, https_only: bool) -> Self {
        #[allow(deprecated)]
        let crypto = Arc::new(rustls::crypto::ring::default_provider());
        let tls = TlsConfig::builder().provider(TlsProvider::Rustls).root_certs(RootCerts::PlatformVerifier).unversioned_rustls_crypto_provider(crypto).build();
        let config = Agent::config_builder()
            .https_only(https_only)
            .tls_config(tls)
            .max_redirects(0)
            .max_redirects_will_error(false)
            .http_status_as_error(false)
            .user_agent(user_agent)
            .timeout_connect(Some(Duration::from_secs(15)))
            .timeout_recv_response(Some(Duration::from_secs(20)))
            .timeout_global(Some(Duration::from_secs(300)))
            .build();
        Web { agent: config.into(), allow }
    }

    /// A page or a file of TikTok's: the contents and the address they were finally found at.
    pub fn get(&self, start: &Url, page: bool, limit: u64) -> Result<(Vec<u8>, Url), WebError> {
        self.fetch(start, if page { &[("Accept", "text/html"), ("Accept-Language", "es,en;q=0.8")] } else { &[("Referer", "https://www.tiktok.com/")] }, limit)
    }

    pub fn fetch(&self, start: &Url, headers: &[(&str, &str)], limit: u64) -> Result<(Vec<u8>, Url), WebError> {
        let mut url = start.clone();
        for _ in 0..8 {
            if !(self.allow)(&url) {
                return Err(WebError::Blocked);
            }
            let ask = headers.iter().fold(self.agent.get(url.as_str()), |ask, (name, value)| ask.header(*name, *value));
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
            let _ = self.agent.cookie_jar_lock().insert(c, &site);
        }
    }
}
