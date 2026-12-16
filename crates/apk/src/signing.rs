//! The verified signers of an APK signed with APK Signature Scheme v2, v3 or v3.1: the
//! "APK Sig Block 42" just before the zip central directory, whose v3.1, v3 or v2 value lists
//! signers ([`signers`]). The signer it picks must verify as Android verifies it: one of its
//! signatures (the strongest algorithm we support) over its signed data with its public key,
//! which must be its first certificate's; the content digest of that algorithm over the
//! APK's zip sections (entries, central directory, end record pointing at the block); for
//! v3, a proof-of-rotation lineage whose every certificate signed the next, ending at the
//! signer's. Anything else is an error: an APK whose block claims a signer it can't prove
//! has no signers to trust. v1 JAR signatures are verified in [`crate::jar`].
//!
//! Every certificate is returned as its DER bytes, as Android's `Signature` holds it.
//! References: <https://source.android.com/docs/security/features/apksigning/v2>, `v3`,
//! and AOSP `tools/apksig` (`ApkSigningBlockUtils`, `ApkSignatureSchemeV2Verifier`,
//! `V3SchemeVerifier`, `SigningCertificateLineage`, `SignatureAlgorithm`); RFC 5280 (X.509)
//! and X.690 (DER).

use std::io::{self, Read, Seek, SeekFrom};

use ring::{digest, signature};

use crate::dsa;

const V2_ID: u32 = 0x7109_871a;
const V3_ID: u32 = 0xf053_68c0;
const V31_ID: u32 = 0x1b93_ad61;
/// v3 signed-data attribute holding the signing certificate lineage.
const PROOF_OF_ROTATION_ID: u32 = 0x3ba0_6f8c;
const MAGIC: &[u8; 16] = b"APK Sig Block 42";
/// The platform whose signer a v3 block with several SDK ranges resolves to.
const PLATFORM_SDK: u32 = 35;
/// Content digests are made of chunks of this size.
const CHUNK: usize = 1 << 20;

/// The signers an APK Signature Scheme block names, verified.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Signers {
    /// 2 or 3 (v3.1 reports 3, as Android does); 1 for JAR signatures.
    pub scheme: u32,
    /// Each signer's certificate (the first of its chain), DER.
    pub certs: Vec<Vec<u8>>,
    /// v3 rotation lineage, original certificate first, current last; empty without one.
    pub history: Vec<Vec<u8>>,
}

pub(crate) fn invalid_data(what: &str) -> io::Error {
    io::Error::new(io::ErrorKind::InvalidData, what.to_owned())
}

/// Where an APK's zip ends: its end of central directory record (EOCD), the central
/// directory, and the signing block before it, if any.
struct Layout {
    eocd_offset: u64,
    eocd: Vec<u8>,
    cd_offset: u64,
    /// The block's offset in the file and its pairs region (without the size fields and
    /// magic).
    block: Option<(u64, Vec<u8>)>,
}

fn layout<R: Read + Seek>(apk: &mut R) -> io::Result<Layout> {
    // End of central directory: 22 bytes plus a comment of up to 65535.
    let len = apk.seek(SeekFrom::End(0))?;
    let tail_len = len.min(22 + 0xffff);
    apk.seek(SeekFrom::Start(len - tail_len))?;
    let mut tail = vec![0; tail_len as usize];
    apk.read_exact(&mut tail)?;
    let eocd = (0..tail.len().saturating_sub(21))
        .rev()
        .find(|&i| {
            tail[i..i + 4] == [0x50, 0x4b, 0x05, 0x06]
                && u16::from_le_bytes([tail[i + 20], tail[i + 21]]) as usize == tail.len() - i - 22
        })
        .ok_or_else(|| invalid_data("no zip end of central directory"))?;
    let eocd_offset = len - tail_len + eocd as u64;
    let word = |at: usize| u32::from_le_bytes(tail[eocd + at..eocd + at + 4].try_into().unwrap());
    let (cd_size, cd_offset) = (word(12) as u64, word(16) as u64);
    let mut out = Layout {
        eocd_offset,
        eocd: tail[eocd..].to_vec(),
        cd_offset,
        block: None,
    };
    if cd_offset < 32 || cd_offset > eocd_offset {
        return Ok(out);
    }
    // Footer: u64 block size, then the magic.
    apk.seek(SeekFrom::Start(cd_offset - 24))?;
    let mut footer = [0; 24];
    apk.read_exact(&mut footer)?;
    if &footer[8..] != MAGIC {
        return Ok(out);
    }
    // Signed: nothing may sit between the central directory and its end record.
    if cd_offset + cd_size != eocd_offset {
        return Err(invalid_data(
            "zip central directory does not end at its end record",
        ));
    }
    let size = u64::from_le_bytes(footer[..8].try_into().unwrap());
    // The size counts everything after the leading size field: pairs, size, magic.
    if size < 24 || size > cd_offset - 8 {
        return Err(invalid_data("APK signing block size out of range"));
    }
    let start = cd_offset - size - 8;
    apk.seek(SeekFrom::Start(start))?;
    let mut leading = [0; 8];
    apk.read_exact(&mut leading)?;
    if u64::from_le_bytes(leading) != size {
        return Err(invalid_data("APK signing block sizes differ"));
    }
    let mut pairs = vec![0; (size - 24) as usize];
    apk.read_exact(&mut pairs)?;
    out.block = Some((start, pairs));
    Ok(out)
}

/// The verified signers of `apk`'s signing block: those of v3.1 if it has a signer for
/// [`PLATFORM_SDK`], else v3, else v2; `None` without a block or any of them. An error when
/// they don't verify.
pub fn signers<R: Read + Seek>(apk: &mut R) -> io::Result<Option<Signers>> {
    let layout = layout(apk)?;
    let Some((block_offset, pairs)) = &layout.block else {
        return Ok(None);
    };
    let (mut v2, mut v3, mut v31) = (None, None, None);
    let mut r = Reader::new(pairs);
    while !r.is_empty() {
        let len = usize::try_from(r.u64()?).map_err(|_| invalid_data("pair too long"))?;
        let mut pair = Reader::new(r.take(len)?);
        match pair.u32()? {
            V2_ID => v2 = Some(pair),
            V3_ID => v3 = Some(pair),
            V31_ID => v31 = Some(pair),
            _ => {}
        }
    }
    let chosen = match (v31.map(v3_signer).transpose()?.flatten(), v3) {
        (Some(signer), _) => Some((3, vec![signer])),
        (None, Some(v3)) => v3_signer(v3)?.map(|s| (3, vec![s])),
        (None, None) => None,
    };
    let (scheme, signers) = match (chosen, v2) {
        (Some(chosen), _) => chosen,
        (None, Some(v2)) => (2, v2_signers(v2)?),
        (None, None) => return Ok(None),
    };
    if signers.is_empty() {
        return Err(invalid_data("APK signing block without signers"));
    }
    let mut certs = Vec::new();
    let mut history = Vec::new();
    let mut digests: Vec<(&'static digest::Algorithm, &[u8])> = Vec::new();
    for signer in &signers {
        let (alg, digest) = signer.verify()?;
        if !digests.iter().any(|(a, d)| *a == alg && *d == digest) {
            digests.push((alg, digest));
        }
        certs.push(signer.cert.to_vec());
        if let Some(lineage) = signer.lineage {
            history = verified_lineage(lineage, signer.cert)?;
        }
    }
    for (alg, expected) in digests {
        if content_digest(apk, &layout, *block_offset, alg)? != expected {
            return Err(invalid_data(
                "APK content digest does not match its signature",
            ));
        }
    }
    Ok(Some(Signers {
        scheme,
        certs,
        history,
    }))
}

/// One signer of a v2/v3 block, parsed, not yet verified.
struct Signer<'a> {
    /// The signed data, as signed.
    signed: &'a [u8],
    /// (algorithm, content digest) pairs in it.
    digests: Vec<(u32, &'a [u8])>,
    cert: &'a [u8],
    /// v3: the proof-of-rotation attribute's value.
    lineage: Option<&'a [u8]>,
    /// (algorithm, signature) pairs.
    signatures: Vec<(u32, &'a [u8])>,
    public_key: &'a [u8],
}

impl<'a> Signer<'a> {
    /// `signer` of a v2 (`v3 == false`) or v3 block.
    fn parse(mut signer: Reader<'a>, v3: bool) -> io::Result<(Signer<'a>, (u32, u32))> {
        let signed_bytes = signer.prefixed()?;
        let mut signed = Reader::new(signed_bytes.data);
        let mut digests = Vec::new();
        let mut list = signed.prefixed()?;
        while !list.is_empty() {
            let mut d = list.prefixed()?;
            digests.push((d.u32()?, d.prefixed()?.data));
        }
        let mut certs = signed.prefixed()?;
        if certs.is_empty() {
            return Err(invalid_data("signer without certificates"));
        }
        let cert = certs.prefixed()?.data;
        let mut range = (0, u32::MAX);
        let mut lineage = None;
        if v3 {
            let signed_range = (signed.u32()?, signed.u32()?);
            let mut attrs = signed.prefixed()?;
            while !attrs.is_empty() {
                let mut attr = attrs.prefixed()?;
                if attr.u32()? == PROOF_OF_ROTATION_ID {
                    lineage = Some(attr.rest());
                }
            }
            range = (signer.u32()?, signer.u32()?);
            if range != signed_range {
                return Err(invalid_data(
                    "v3 signer's SDK range differs from its signed one",
                ));
            }
        }
        let mut signatures = Vec::new();
        let mut list = signer.prefixed()?;
        while !list.is_empty() {
            let mut s = list.prefixed()?;
            signatures.push((s.u32()?, s.prefixed()?.data));
        }
        let public_key = signer.prefixed()?.data;
        let parsed = Signer {
            signed: signed_bytes.data,
            digests,
            cert,
            lineage,
            signatures,
            public_key,
        };
        Ok((parsed, range))
    }

    /// Checks the strongest supported signature and that the key is the certificate's;
    /// returns the content digest the signature vouches for, with its algorithm.
    fn verify(&self) -> io::Result<(&'static digest::Algorithm, &'a [u8])> {
        let (id, sig) = self
            .signatures
            .iter()
            .filter_map(|&(id, sig)| Some((rank(id)?, id, sig)))
            .max_by_key(|&(rank, ..)| rank)
            .map(|(_, id, sig)| (id, sig))
            .ok_or_else(|| invalid_data("no supported APK signature algorithm"))?;
        let ids: Vec<u32> = self.signatures.iter().map(|s| s.0).collect();
        let digest_ids: Vec<u32> = self.digests.iter().map(|d| d.0).collect();
        if ids != digest_ids {
            return Err(invalid_data(
                "APK signatures and digests name different algorithms",
            ));
        }
        if cert_public_key(self.cert)? != self.public_key {
            return Err(invalid_data("APK signer's key is not its certificate's"));
        }
        let (scheme, content) = scheme(id).unwrap_or_else(|| unreachable!("ranked"));
        verify(self.public_key, scheme, self.signed, sig)?;
        let digest = self.digests.iter().find(|d| d.0 == id).unwrap().1;
        Ok((content, digest))
    }
}

/// A v2 block's signers.
fn v2_signers(mut value: Reader) -> io::Result<Vec<Signer>> {
    let mut signers = Vec::new();
    let mut list = value.prefixed()?;
    while !list.is_empty() {
        signers.push(Signer::parse(list.prefixed()?, false)?.0);
    }
    Ok(signers)
}

/// The v3 (or v3.1) signer whose SDK range holds [`PLATFORM_SDK`] (else the one with the
/// highest range).
fn v3_signer(mut value: Reader) -> io::Result<Option<Signer>> {
    let mut best: Option<(bool, u32, Signer)> = None;
    let mut list = value.prefixed()?;
    while !list.is_empty() {
        let (signer, (min, max)) = Signer::parse(list.prefixed()?, true)?;
        let fits = (min..=max).contains(&PLATFORM_SDK);
        if best.as_ref().is_none_or(|&(f, m, _)| (fits, max) > (f, m)) {
            best = Some((fits, max, signer));
        }
    }
    Ok(best.map(|(.., signer)| signer))
}

/// `SigningCertificateLineage`: a version, then nodes of (signed data (certificate, the
/// algorithm the node before signed it with), flags, the algorithm this node's key signs the
/// next with, signature by the node before), original first. Its last certificate must be
/// `signer`'s. Returns the certificates.
fn verified_lineage(lineage: &[u8], signer: &[u8]) -> io::Result<Vec<Vec<u8>>> {
    let mut r = Reader::new(lineage);
    let _version = r.u32()?;
    let mut certs: Vec<Vec<u8>> = Vec::new();
    let mut previous: Option<(&[u8], u32)> = None;
    while !r.is_empty() {
        let mut node = r.prefixed()?;
        let signed_bytes = node.prefixed()?.data;
        let (_flags, next_id, sig) = (node.u32()?, node.u32()?, node.prefixed()?.data);
        let mut signed = Reader::new(signed_bytes);
        let cert = signed.prefixed()?.data;
        let signed_id = signed.u32()?;
        if let Some((parent, id)) = previous {
            if signed_id != id {
                return Err(invalid_data("lineage node signed with another algorithm"));
            }
            let (scheme, _) = scheme(id).ok_or_else(|| invalid_data("lineage algorithm"))?;
            verify(cert_public_key(parent)?, scheme, signed_bytes, sig)?;
        }
        previous = Some((cert, next_id));
        certs.push(cert.to_vec());
    }
    if certs.last().map(Vec::as_slice) != Some(signer) {
        return Err(invalid_data("lineage does not end at the signer"));
    }
    Ok(certs)
}

/// How strongly Android ranks signature algorithm `id` among those we can verify (higher
/// wins): SHA-512 before SHA-256, then PKCS#1 before PSS before ECDSA before DSA as
/// `apksig` orders them; `None` for those we can't (ECDSA with SHA-512, verity digests).
fn rank(id: u32) -> Option<u8> {
    Some(match id {
        0x0104 => 6,
        0x0102 => 5,
        0x0103 => 3,
        0x0101 => 2,
        0x0201 => 1,
        0x0301 => 0,
        _ => return None,
    })
}

/// The signature scheme and content digest of algorithm `id`.
fn scheme(id: u32) -> Option<(Scheme, &'static digest::Algorithm)> {
    Some(match id {
        0x0101 => (
            Scheme::RsaPss(&signature::RSA_PSS_2048_8192_SHA256),
            &digest::SHA256,
        ),
        0x0102 => (
            Scheme::RsaPss(&signature::RSA_PSS_2048_8192_SHA512),
            &digest::SHA512,
        ),
        0x0103 => (
            Scheme::Rsa(&signature::RSA_PKCS1_1024_8192_SHA256_FOR_LEGACY_USE_ONLY),
            &digest::SHA256,
        ),
        0x0104 => (
            Scheme::Rsa(&signature::RSA_PKCS1_1024_8192_SHA512_FOR_LEGACY_USE_ONLY),
            &digest::SHA512,
        ),
        0x0201 => (Scheme::EcdsaSha256, &digest::SHA256),
        0x0301 => (Scheme::Dsa(&digest::SHA256), &digest::SHA256),
        _ => return None,
    })
}

/// A signature algorithm, as far as the key decides the rest.
#[derive(Clone, Copy)]
pub(crate) enum Scheme {
    Rsa(&'static signature::RsaParameters),
    RsaPss(&'static signature::RsaParameters),
    EcdsaSha256,
    EcdsaSha384,
    /// DSA over the message's digest with this algorithm ([`crate::dsa`]).
    Dsa(&'static digest::Algorithm),
}

pub(crate) const RSA_ENCRYPTION: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x01, 0x01];
/// 1.2.840.10040.4.1
pub(crate) const DSA: &[u8] = &[0x2a, 0x86, 0x48, 0xce, 0x38, 0x04, 0x01];
const EC_PUBLIC_KEY: &[u8] = &[0x2a, 0x86, 0x48, 0xce, 0x3d, 0x02, 0x01];
const P256: &[u8] = &[0x2a, 0x86, 0x48, 0xce, 0x3d, 0x03, 0x01, 0x07];
const P384: &[u8] = &[0x2b, 0x81, 0x04, 0x00, 0x22];

/// Verifies `sig` over `message` with SubjectPublicKeyInfo `spki` (DER) under `scheme`.
pub(crate) fn verify(spki: &[u8], scheme: Scheme, message: &[u8], sig: &[u8]) -> io::Result<()> {
    let bad = || invalid_data("malformed public key");
    let mut top = Der::new(spki);
    let mut info = top.expect(SEQUENCE)?;
    let mut alg = info.expect(SEQUENCE)?;
    let oid = alg.expect_element(OID)?.data;
    let param = alg.next().ok();
    let key = info.expect_element(BIT_STRING)?.data;
    let key = key.strip_prefix(&[0]).ok_or_else(bad)?;
    if let (Scheme::Dsa(hash), DSA, Some(param)) = (scheme, oid, &param) {
        return dsa::verify(
            param.whole,
            key,
            digest::digest(hash, message).as_ref(),
            sig,
        );
    }
    let param = param.map(|e| e.data);
    let alg: &dyn signature::VerificationAlgorithm = match (scheme, oid, param) {
        (Scheme::Rsa(p) | Scheme::RsaPss(p), RSA_ENCRYPTION, _) => p,
        (Scheme::EcdsaSha256, EC_PUBLIC_KEY, Some(P256)) => &signature::ECDSA_P256_SHA256_ASN1,
        (Scheme::EcdsaSha256, EC_PUBLIC_KEY, Some(P384)) => &signature::ECDSA_P384_SHA256_ASN1,
        (Scheme::EcdsaSha384, EC_PUBLIC_KEY, Some(P256)) => &signature::ECDSA_P256_SHA384_ASN1,
        (Scheme::EcdsaSha384, EC_PUBLIC_KEY, Some(P384)) => &signature::ECDSA_P384_SHA384_ASN1,
        _ => return Err(invalid_data("unsupported signing key")),
    };
    signature::UnparsedPublicKey::new(alg, key)
        .verify(message, sig)
        .map_err(|_| invalid_data("signature does not verify"))
}

/// The digest Android signs of `apk`: the chunked digest of its zip entries (up to the
/// signing block), central directory, and end record with the directory's offset set to
/// the block's.
fn content_digest<R: Read + Seek>(
    apk: &mut R,
    layout: &Layout,
    block_offset: u64,
    alg: &'static digest::Algorithm,
) -> io::Result<Vec<u8>> {
    let mut eocd = layout.eocd.clone();
    eocd[16..20].copy_from_slice(
        &u32::try_from(block_offset)
            .map_err(|_| invalid_data("APK too large"))?
            .to_le_bytes(),
    );
    let mut chunks = Vec::new();
    let mut count = 0u32;
    let mut buf = vec![0; CHUNK];
    let mut chunk = |data: &[u8], chunks: &mut Vec<u8>| {
        let mut ctx = digest::Context::new(alg);
        ctx.update(&[0xa5]);
        ctx.update(&(data.len() as u32).to_le_bytes());
        ctx.update(data);
        chunks.extend_from_slice(ctx.finish().as_ref());
        count += 1;
    };
    for (start, end) in [(0, block_offset), (layout.cd_offset, layout.eocd_offset)] {
        apk.seek(SeekFrom::Start(start))?;
        let mut left = end - start;
        while left > 0 {
            let n = left.min(CHUNK as u64) as usize;
            apk.read_exact(&mut buf[..n])?;
            chunk(&buf[..n], &mut chunks);
            left -= n as u64;
        }
    }
    chunk(&eocd, &mut chunks);
    let mut top = digest::Context::new(alg);
    top.update(&[0x5a]);
    top.update(&count.to_le_bytes());
    top.update(&chunks);
    Ok(top.finish().as_ref().to_vec())
}

/// The SubjectPublicKeyInfo (DER) of X.509 certificate `cert`.
pub(crate) fn cert_public_key(cert: &[u8]) -> io::Result<&[u8]> {
    Ok(tbs_fields(cert)?.spki)
}

/// What a certificate's `TBSCertificate` says that we use.
pub(crate) struct TbsFields<'a> {
    /// The serial number's contents and the issuer name's encoding.
    pub serial: &'a [u8],
    pub issuer: &'a [u8],
    pub spki: &'a [u8],
}

pub(crate) fn tbs_fields(cert: &[u8]) -> io::Result<TbsFields<'_>> {
    let mut top = Der::new(cert);
    let mut certificate = top.expect(SEQUENCE)?;
    let mut tbs = certificate.expect(SEQUENCE)?;
    if tbs.peek_tag() == Some(CONTEXT_0) {
        tbs.next()?;
    }
    let serial = tbs.expect_element(INTEGER)?.data;
    let _signature = tbs.next()?;
    let issuer = tbs.next()?.whole;
    let _validity = tbs.next()?;
    let _subject = tbs.next()?;
    let spki = tbs.expect_element(SEQUENCE)?.whole;
    Ok(TbsFields {
        serial,
        issuer,
        spki,
    })
}

/// Little-endian cursor over the signing block's length-prefixed records.
struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Reader<'a> {
    fn new(data: &'a [u8]) -> Self {
        Reader { data, pos: 0 }
    }

    fn is_empty(&self) -> bool {
        self.pos >= self.data.len()
    }

    fn rest(&self) -> &'a [u8] {
        &self.data[self.pos..]
    }

    fn take(&mut self, n: usize) -> io::Result<&'a [u8]> {
        let end = self
            .pos
            .checked_add(n)
            .filter(|&e| e <= self.data.len())
            .ok_or_else(|| invalid_data("APK signing block record past its end"))?;
        let out = &self.data[self.pos..end];
        self.pos = end;
        Ok(out)
    }

    fn u32(&mut self) -> io::Result<u32> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }

    fn u64(&mut self) -> io::Result<u64> {
        Ok(u64::from_le_bytes(self.take(8)?.try_into().unwrap()))
    }

    /// A u32-length-prefixed record.
    fn prefixed(&mut self) -> io::Result<Reader<'a>> {
        let len = self.u32()? as usize;
        Ok(Reader::new(self.take(len)?))
    }
}

pub(crate) const INTEGER: u8 = 0x02;
pub(crate) const BIT_STRING: u8 = 0x03;
pub(crate) const OCTET_STRING: u8 = 0x04;
pub(crate) const OID: u8 = 0x06;
pub(crate) const SEQUENCE: u8 = 0x30;
pub(crate) const SET: u8 = 0x31;
pub(crate) const CONTEXT_0: u8 = 0xa0;

/// One DER element: its tag, its contents and the whole encoding.
pub(crate) struct Element<'a> {
    pub tag: u8,
    pub data: &'a [u8],
    pub whole: &'a [u8],
}

/// Cursor over a sequence of DER elements (definite lengths only, as DER requires).
pub(crate) struct Der<'a> {
    data: &'a [u8],
    pos: usize,
}

impl<'a> Der<'a> {
    pub fn new(data: &'a [u8]) -> Self {
        Der { data, pos: 0 }
    }

    pub fn is_empty(&self) -> bool {
        self.pos >= self.data.len()
    }

    pub fn peek_tag(&self) -> Option<u8> {
        self.data.get(self.pos).copied()
    }

    pub fn next(&mut self) -> io::Result<Element<'a>> {
        let start = self.pos;
        let d = self.data;
        let tag = *d
            .get(start)
            .ok_or_else(|| invalid_data("DER element past its end"))?;
        if tag & 0x1f == 0x1f {
            return Err(invalid_data("DER high tag numbers unsupported"));
        }
        let first = *d
            .get(start + 1)
            .ok_or_else(|| invalid_data("DER length past its end"))?;
        let (len, header) = match first {
            0..=0x7f => (first as usize, 2),
            0x80 => return Err(invalid_data("DER indefinite length")),
            _ => {
                let n = (first & 0x7f) as usize;
                if n > 4 {
                    return Err(invalid_data("DER length too long"));
                }
                let bytes = d
                    .get(start + 2..start + 2 + n)
                    .ok_or_else(|| invalid_data("DER length past its end"))?;
                (bytes.iter().fold(0, |acc, &b| acc << 8 | b as usize), 2 + n)
            }
        };
        let end = start
            .checked_add(header + len)
            .filter(|&e| e <= d.len())
            .ok_or_else(|| invalid_data("DER element past its end"))?;
        self.pos = end;
        Ok(Element {
            tag,
            data: &d[start + header..end],
            whole: &d[start..end],
        })
    }

    /// The next element, which must have `tag`.
    pub fn expect_element(&mut self, tag: u8) -> io::Result<Element<'a>> {
        let e = self.next()?;
        if e.tag != tag {
            return Err(invalid_data("unexpected DER tag"));
        }
        Ok(e)
    }

    /// The next element, which must have `tag`, as a cursor over its contents.
    pub fn expect(&mut self, tag: u8) -> io::Result<Der<'a>> {
        Ok(Der::new(self.expect_element(tag)?.data))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn signature_ranks_prefer_sha512_then_pkcs1() {
        assert!(rank(0x0104) > rank(0x0102) && rank(0x0102) > rank(0x0103));
        assert!(rank(0x0103) > rank(0x0101) && rank(0x0101) > rank(0x0201));
        assert!(rank(0x0201) > rank(0x0301));
        for unsupported in [0x0202, 0x0421, 0x0423, 0] {
            assert_eq!(rank(unsupported), None);
        }
        for id in [0x0101, 0x0102, 0x0103, 0x0104, 0x0201, 0x0301] {
            assert!(scheme(id).is_some());
        }
    }

    #[test]
    fn truncated_records_are_errors() {
        let mut r = Reader::new(&[5, 0, 0, 0, 1, 2]);
        assert!(r.prefixed().is_err());
        assert!(
            Der::new(&[0x30, 0x84, 0xff, 0xff, 0xff, 0xff])
                .next()
                .is_err()
        );
        assert!(Der::new(&[0x30, 0x80]).next().is_err());
        assert!(tbs_fields(&[0x30, 0x03, 0x30, 0x01, 0x02]).is_err());
    }
}
