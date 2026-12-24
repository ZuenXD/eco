//! One TLS connection to the phone. The phone's certificate is its own, so instead of asking an authority
//! it is compared with the one seen when both were paired.

use ring::{digest, hmac, pbkdf2, rand::SecureRandom};
use rustls::client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier};
use rustls::crypto::{ring as provider, verify_tls12_signature, verify_tls13_signature, CryptoProvider};
use rustls::pki_types::{CertificateDer, ServerName, UnixTime};
use rustls::{ClientConfig, ClientConnection, DigitallySignedStruct, SignatureScheme, StreamOwned};
use std::io::{self, BufRead, BufReader, Read, Write};
use std::net::{SocketAddr, TcpStream};
use std::num::NonZeroU32;
use std::sync::Arc;
use std::time::Duration;

pub type Fingerprint = [u8; 32];

pub fn random<const N: usize>() -> [u8; N] {
    let mut out = [0; N];
    ring::rand::SystemRandom::new().fill(&mut out).expect("system random");
    out
}

fn sha256(data: &[u8]) -> Fingerprint {
    digest::digest(&digest::SHA256, data).as_ref().try_into().expect("32 bytes")
}

/// Same as `Pairing.key` on the phone.
pub fn pairing_key(code: &str, phone: &Fingerprint) -> [u8; 32] {
    let mut key = [0; 32];
    pbkdf2::derive(pbkdf2::PBKDF2_HMAC_SHA256, NonZeroU32::new(200_000).unwrap(), phone, code.as_bytes(), &mut key);
    key
}

/// Same as `Pairing.proof` on the phone.
pub fn proof(key: &[u8; 32], role: &str, nonce: &[u8; 32], phone: &Fingerprint) -> Vec<u8> {
    let mut mac = hmac::Context::with_key(&hmac::Key::new(hmac::HMAC_SHA256, key));
    mac.update(format!("eco1|{role}|").as_bytes());
    mac.update(nonce);
    mac.update(phone);
    mac.sign().as_ref().to_vec()
}

#[derive(Debug)]
struct Pinned {
    expected: Option<Fingerprint>,
    crypto: Arc<CryptoProvider>,
}

impl ServerCertVerifier for Pinned {
    fn verify_server_cert(&self, cert: &CertificateDer<'_>, _: &[CertificateDer<'_>], _: &ServerName<'_>, _: &[u8], _: UnixTime) -> Result<ServerCertVerified, rustls::Error> {
        match self.expected {
            Some(e) if e != sha256(cert) => Err(rustls::Error::General("another phone".into())),
            _ => Ok(ServerCertVerified::assertion()),
        }
    }
    fn verify_tls12_signature(&self, m: &[u8], c: &CertificateDer<'_>, d: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, rustls::Error> {
        verify_tls12_signature(m, c, d, &self.crypto.signature_verification_algorithms)
    }
    fn verify_tls13_signature(&self, m: &[u8], c: &CertificateDer<'_>, d: &DigitallySignedStruct) -> Result<HandshakeSignatureValid, rustls::Error> {
        verify_tls13_signature(m, c, d, &self.crypto.signature_verification_algorithms)
    }
    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.crypto.signature_verification_algorithms.supported_schemes()
    }
}

pub struct Client {
    stream: BufReader<StreamOwned<ClientConnection, TcpStream>>,
    pub fingerprint: Fingerprint,
}

impl Client {
    /// With `expected`, any device other than the paired phone is refused during the handshake.
    pub fn connect(address: SocketAddr, expected: Option<Fingerprint>, timeout: Duration) -> io::Result<Client> {
        // Marked deprecated only for lacking post-quantum algorithms, which Android does not offer either.
        #[allow(deprecated)]
        let crypto = Arc::new(provider::default_provider());
        let config = ClientConfig::builder_with_provider(crypto.clone())
            .with_safe_default_protocol_versions()
            .map_err(io::Error::other)?
            .dangerous()
            .with_custom_certificate_verifier(Arc::new(Pinned { expected, crypto }))
            .with_no_client_auth();
        let mut tcp = TcpStream::connect_timeout(&address, timeout)?;
        tcp.set_read_timeout(Some(Duration::from_secs(20)))?;
        tcp.set_write_timeout(Some(Duration::from_secs(20)))?;
        tcp.set_nodelay(true)?;
        let mut tls = ClientConnection::new(Arc::new(config), ServerName::IpAddress(address.ip().into())).map_err(io::Error::other)?;
        while tls.is_handshaking() {
            tls.complete_io(&mut tcp)?;
        }
        let fingerprint = sha256(tls.peer_certificates().and_then(|c| c.first()).ok_or(io::ErrorKind::InvalidData)?);
        Ok(Client { stream: BufReader::with_capacity(64 * 1024, StreamOwned::new(tls, tcp)), fingerprint })
    }

    /// Sends a request and returns the status and the length of the body that follows.
    fn ask(&mut self, method: &str, path: &str, token: Option<&str>, body: &[u8]) -> io::Result<(u16, u64)> {
        let auth = token.map(|t| format!("Authorization: Bearer {t}\r\n")).unwrap_or_default();
        let out = self.stream.get_mut();
        out.write_all(format!("{method} {path} HTTP/1.1\r\n{auth}Content-Length: {}\r\n\r\n", body.len()).as_bytes())?;
        out.write_all(body)?;
        out.flush()?;
        let first = self.line()?;
        let status = first.split(' ').nth(1).and_then(|s| s.parse().ok()).ok_or(io::ErrorKind::InvalidData)?;
        let mut length = 0;
        loop {
            let line = self.line()?;
            if line.is_empty() {
                return Ok((status, length));
            }
            if let Some((name, value)) = line.split_once(':') {
                if name.eq_ignore_ascii_case("content-length") {
                    length = value.trim().parse().map_err(|_| io::ErrorKind::InvalidData)?;
                }
            }
        }
    }

    fn line(&mut self) -> io::Result<String> {
        let mut line = String::new();
        (&mut self.stream).take(8 * 1024).read_line(&mut line)?;
        if !line.ends_with('\n') {
            return Err(io::ErrorKind::UnexpectedEof.into());
        }
        Ok(line.trim_end().to_string())
    }

    pub fn post(&mut self, path: &str, token: Option<&str>, body: &[u8]) -> io::Result<(u16, Vec<u8>)> {
        const LIMIT: u64 = 100_000_000;
        let (status, length) = self.ask("POST", path, token, body)?;
        if length > LIMIT {
            return Err(io::ErrorKind::InvalidData.into());
        }
        let mut out = Vec::new();
        (&mut self.stream).take(length).read_to_end(&mut out)?;
        if out.len() as u64 != length {
            return Err(io::ErrorKind::UnexpectedEof.into());
        }
        Ok((status, out))
    }

    /// Copies a file of exactly `size` bytes into `out`.
    pub fn file(&mut self, name: &str, token: &str, size: u64, out: &mut impl Write) -> io::Result<()> {
        let (status, length) = self.ask("GET", &format!("/file/{name}"), Some(token), b"")?;
        if status != 200 || length != size {
            return Err(io::Error::other(format!("file {name}: {status}")));
        }
        if io::copy(&mut (&mut self.stream).take(length), out)? != length {
            return Err(io::ErrorKind::UnexpectedEof.into());
        }
        Ok(())
    }
}
