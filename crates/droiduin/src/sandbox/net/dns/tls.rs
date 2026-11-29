//! DNS over TLS connections to upstream servers (RFC 7858), with rustls, non-blocking in
//! the broker's loop: queries and answers go as 2-byte-length-prefixed messages over one
//! long-lived connection per server, several at a time, matched by their IDs.
//!
//! - **Strict** (Private DNS's host name mode): the server's certificate is checked against
//!   the provider's host name and the host's trusted roots (`rustls-platform-verifier`: the
//!   system's store, as Droiduin's other HTTPS; `SSL_CERT_FILE`/`SSL_CERT_DIR` replace it,
//!   as for OpenSSL), and the name goes as SNI.
//! - **Opportunistic** (automatic mode): any certificate is taken, as Android's opportunistic
//!   mode does: it guards against passive listeners only, and a server that can't do TLS is
//!   asked in plain text instead. The handshake's signatures are still checked.
//!
//! Specs: RFC 7858 (DNS over TLS), RFC 8310 (usage profiles), RFC 7766 (DNS over TCP).

use std::{
    io::{self, Read as _, Write as _},
    net::{SocketAddr, TcpStream},
    os::fd::{AsRawFd as _, OwnedFd},
    sync::Arc,
};

use rustls::{
    ClientConfig, ClientConnection, DigitallySignedStruct, SignatureScheme,
    client::danger::{HandshakeSignatureValid, ServerCertVerified, ServerCertVerifier},
    crypto::CryptoProvider,
    pki_types::{CertificateDer, ServerName, UnixTime},
};

/// The most bytes of answers a connection buffers.
const MAX_BUFFERED: usize = 1 << 20;

/// The TLS configurations, made on first use (strict reads the host's roots).
#[derive(Default)]
pub(super) struct Configs {
    strict: Option<Arc<ClientConfig>>,
    opportunistic: Option<Arc<ClientConfig>>,
}

impl Configs {
    fn get(&mut self, strict: bool) -> Result<Arc<ClientConfig>, rustls::Error> {
        let slot = match strict {
            true => &mut self.strict,
            false => &mut self.opportunistic,
        };
        if let Some(config) = slot {
            return Ok(config.clone());
        }
        let provider = Arc::new(rustls::crypto::ring::default_provider());
        let builder = ClientConfig::builder_with_provider(provider.clone())
            .with_safe_default_protocol_versions()?
            .dangerous();
        let verifier: Arc<dyn ServerCertVerifier> = match strict {
            true => Arc::new(rustls_platform_verifier::Verifier::new(provider)?),
            false => Arc::new(AnyCertificate(provider)),
        };
        let config = Arc::new(
            builder
                .with_custom_certificate_verifier(verifier)
                .with_no_client_auth(),
        );
        Ok(slot.insert(config).clone())
    }
}

/// Opportunistic mode's verifier: any certificate, valid handshake signatures.
#[derive(Debug)]
struct AnyCertificate(Arc<CryptoProvider>);

impl ServerCertVerifier for AnyCertificate {
    fn verify_server_cert(
        &self,
        _: &CertificateDer<'_>,
        _: &[CertificateDer<'_>],
        _: &ServerName<'_>,
        _: &[u8],
        _: UnixTime,
    ) -> Result<ServerCertVerified, rustls::Error> {
        Ok(ServerCertVerified::assertion())
    }

    fn verify_tls12_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, rustls::Error> {
        let algorithms = &self.0.signature_verification_algorithms;
        rustls::crypto::verify_tls12_signature(message, cert, dss, algorithms)
    }

    fn verify_tls13_signature(
        &self,
        message: &[u8],
        cert: &CertificateDer<'_>,
        dss: &DigitallySignedStruct,
    ) -> Result<HandshakeSignatureValid, rustls::Error> {
        let algorithms = &self.0.signature_verification_algorithms;
        rustls::crypto::verify_tls13_signature(message, cert, dss, algorithms)
    }

    fn supported_verify_schemes(&self) -> Vec<SignatureScheme> {
        self.0.signature_verification_algorithms.supported_schemes()
    }
}

/// One DNS over TLS connection.
pub(super) struct Conn {
    pub addr: SocketAddr,
    /// The provider's host name (strict), `None` for opportunistic.
    pub host: Option<String>,
    stream: TcpStream,
    tls: ClientConnection,
    /// The TCP connection is still being made.
    connecting: bool,
    /// Answer bytes not yet a whole message.
    plain: Vec<u8>,
    /// Why it closed, once it has.
    pub closed: Option<String>,
}

impl Conn {
    /// A connection to `addr` over `socket` (non-blocking, its `connect()` started), for
    /// `host` (strict) or opportunistic.
    pub(super) fn open(
        configs: &mut Configs,
        addr: SocketAddr,
        host: Option<&str>,
        socket: OwnedFd,
    ) -> Result<Conn, String> {
        let config = configs.get(host.is_some()).map_err(|e| e.to_string())?;
        let name = match host {
            Some(h) => ServerName::try_from(h.to_owned()).map_err(|e| e.to_string())?,
            None => ServerName::IpAddress(addr.ip().into()),
        };
        let tls = ClientConnection::new(config, name).map_err(|e| e.to_string())?;
        Ok(Conn {
            addr,
            host: host.map(str::to_owned),
            stream: TcpStream::from(socket),
            tls,
            connecting: true,
            plain: Vec::new(),
            closed: None,
        })
    }

    pub(super) fn pollfd(&self) -> libc::pollfd {
        let write = self.connecting || self.tls.wants_write();
        libc::pollfd {
            fd: self.stream.as_raw_fd(),
            events: libc::POLLIN | if write { libc::POLLOUT } else { 0 },
            revents: 0,
        }
    }

    /// Whether the handshake is done (the server does TLS, and passed the check).
    pub(super) fn established(&self) -> bool {
        !self.connecting && !self.tls.is_handshaking()
    }

    /// Queues `msg` (sent once the handshake is done).
    pub(super) fn send(&mut self, msg: &[u8]) {
        let mut framed = Vec::with_capacity(msg.len() + 2);
        framed.extend_from_slice(&(msg.len() as u16).to_be_bytes());
        framed.extend_from_slice(msg);
        if let Err(e) = self.tls.writer().write_all(&framed) {
            self.close(e.to_string());
        }
        self.flush();
    }

    /// Handles readiness `revents`; the whole answers that arrived.
    pub(super) fn ready(&mut self, revents: i16) -> Vec<Vec<u8>> {
        if self.closed.is_some() {
            return Vec::new();
        }
        if self.connecting {
            if revents == 0 {
                return Vec::new();
            }
            match self.stream.take_error() {
                Ok(None) => self.connecting = false,
                Ok(Some(e)) | Err(e) => {
                    self.close(e.to_string());
                    return Vec::new();
                }
            }
        }
        self.receive();
        self.flush();
        let mut out = Vec::new();
        while self.plain.len() >= 2 {
            let len = u16::from_be_bytes([self.plain[0], self.plain[1]]) as usize;
            if self.plain.len() < 2 + len {
                break;
            }
            out.push(self.plain[2..2 + len].to_vec());
            self.plain.drain(..2 + len);
        }
        out
    }

    /// Reads what the socket has into the TLS session, and its plain text out of it.
    fn receive(&mut self) {
        loop {
            match self.tls.read_tls(&mut self.stream) {
                Ok(0) => {
                    self.close("closed by the server".into());
                    break;
                }
                Ok(_) => {
                    if let Err(e) = self.tls.process_new_packets() {
                        // Its alert, if any, goes out before the socket closes.
                        let _ = self.tls.write_tls(&mut self.stream);
                        self.close(e.to_string());
                        return;
                    }
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(e) => {
                    self.close(e.to_string());
                    break;
                }
            }
        }
        let mut buf = [0u8; 4096];
        loop {
            match self.tls.reader().read(&mut buf) {
                Ok(0) => {
                    self.close("closed by the server".into());
                    break;
                }
                Ok(n) => {
                    self.plain.extend_from_slice(&buf[..n]);
                    if self.plain.len() > MAX_BUFFERED {
                        self.close("too much data".into());
                        break;
                    }
                }
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                Err(e) => {
                    self.close(e.to_string());
                    break;
                }
            }
        }
    }

    /// Writes what the TLS session has to send, as far as the socket takes it.
    fn flush(&mut self) {
        if self.connecting || self.closed.is_some() {
            return;
        }
        while self.tls.wants_write() {
            match self.tls.write_tls(&mut self.stream) {
                Ok(_) => {}
                Err(e) if e.kind() == io::ErrorKind::WouldBlock => break,
                Err(e) if e.kind() == io::ErrorKind::Interrupted => {}
                Err(e) => {
                    self.close(e.to_string());
                    break;
                }
            }
        }
    }

    fn close(&mut self, why: String) {
        self.closed.get_or_insert(why);
    }
}
