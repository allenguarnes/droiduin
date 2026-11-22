//! Signer certificates of an APK, read without verifying anything.
//!
//! - APK Signature Scheme v2/v3/v3.1: the "APK Sig Block 42" just before the zip central
//!   directory ([`find_signing_block`]), whose v3.1, v3 or v2 value lists signers; each
//!   signer's signed data holds its X.509 certificates, the v3 ones also a proof-of-rotation
//!   lineage ([`block_signers`]).
//! - v1 JAR signing: the PKCS#7 `SignedData` in `META-INF/*.RSA|DSA|EC`, whose
//!   certificates [`pkcs7_certificates`] returns.
//!
//! Every certificate is returned as its DER bytes, as Android's `Signature` holds it.
//! References: <https://source.android.com/docs/security/features/apksigning/v2>, `v3`,
//! and AOSP `tools/apksig` (`ApkSigningBlockUtils`, `V3SchemeConstants`,
//! `SigningCertificateLineage`); RFC 2315 (PKCS#7) and X.690 (DER).

use std::io::{self, Read, Seek, SeekFrom};

use crate::{Error, Result};

const V2_ID: u32 = 0x7109_871a;
const V3_ID: u32 = 0xf053_68c0;
const V31_ID: u32 = 0x1b93_ad61;
/// v3 signed-data attribute holding the signing certificate lineage.
const PROOF_OF_ROTATION_ID: u32 = 0x3ba0_6f8c;
const MAGIC: &[u8; 16] = b"APK Sig Block 42";
/// The platform whose signer a v3 block with several SDK ranges resolves to.
const PLATFORM_SDK: u32 = 35;

/// The signers an APK Signature Scheme block names.
#[derive(Debug, Clone, PartialEq, Eq)]
pub struct Signers {
    /// 2 or 3 (v3.1 reports 3, as Android does).
    pub scheme: u32,
    /// Each signer's certificate (the first of its chain), DER.
    pub certs: Vec<Vec<u8>>,
    /// v3 rotation lineage, original certificate first, current last; empty without one.
    pub history: Vec<Vec<u8>>,
}

/// The APK Signing Block (pairs region, without the size fields and magic) that sits
/// before `apk`'s zip central directory, if it has one.
pub fn find_signing_block<R: Read + Seek>(apk: &mut R) -> io::Result<Option<Vec<u8>>> {
    let invalid = |what: &str| io::Error::new(io::ErrorKind::InvalidData, what.to_owned());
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
        .ok_or_else(|| invalid("no zip end of central directory"))?;
    let cd_offset = u32::from_le_bytes(tail[eocd + 16..eocd + 20].try_into().unwrap()) as u64;
    if cd_offset < 32 {
        return Ok(None);
    }
    // Footer: u64 block size, then the magic.
    apk.seek(SeekFrom::Start(cd_offset - 24))?;
    let mut footer = [0; 24];
    apk.read_exact(&mut footer)?;
    if &footer[8..] != MAGIC {
        return Ok(None);
    }
    let size = u64::from_le_bytes(footer[..8].try_into().unwrap());
    // The size counts everything after the leading size field: pairs, size, magic.
    if size < 24 || size > cd_offset - 8 {
        return Err(invalid("APK signing block size out of range"));
    }
    apk.seek(SeekFrom::Start(cd_offset - size))?;
    let mut pairs = vec![0; (size - 24) as usize];
    apk.read_exact(&mut pairs)?;
    Ok(Some(pairs))
}

/// The signers of a signing block's pairs region: those of v3.1 if it has a signer for
/// [`PLATFORM_SDK`], else v3, else v2; `None` without any of them.
pub fn block_signers(pairs: &[u8]) -> Result<Option<Signers>> {
    let (mut v2, mut v3, mut v31) = (None, None, None);
    let mut r = Reader::new(pairs, 0);
    while !r.is_empty() {
        let len = r.u64()?;
        let start = r.offset();
        let pair = r.take(usize::try_from(len).map_err(|_| Error::new("pair too long", start))?)?;
        let mut pair = Reader::new(pair, start);
        match pair.u32()? {
            V2_ID => v2 = Some(pair),
            V3_ID => v3 = Some(pair),
            V31_ID => v31 = Some(pair),
            _ => {}
        }
    }
    if let Some(v31) = v31
        && let Some(signers) = v3_signers(v31)?
    {
        return Ok(Some(signers));
    }
    if let Some(v3) = v3
        && let Some(signers) = v3_signers(v3)?
    {
        return Ok(Some(signers));
    }
    let Some(mut v2) = v2 else { return Ok(None) };
    let mut certs = Vec::new();
    let mut list = v2.prefixed()?;
    while !list.is_empty() {
        let mut signer = list.prefixed()?;
        let mut signed = signer.prefixed()?;
        let _digests = signed.prefixed()?;
        certs.push(first_cert(signed.prefixed()?)?);
    }
    Ok(Some(Signers {
        scheme: 2,
        certs,
        history: Vec::new(),
    }))
}

/// The v3 (or v3.1) signer whose SDK range holds [`PLATFORM_SDK`] (else the one with the
/// highest range): its certificate and lineage.
fn v3_signers(mut value: Reader) -> Result<Option<Signers>> {
    let mut best: Option<(bool, u32, Reader)> = None;
    let mut list = value.prefixed()?;
    while !list.is_empty() {
        let mut signer = list.prefixed()?;
        let signed = signer.prefixed()?;
        let (min, max) = (signer.u32()?, signer.u32()?);
        let fits = (min..=max).contains(&PLATFORM_SDK);
        if best.as_ref().is_none_or(|&(f, m, _)| (fits, max) > (f, m)) {
            best = Some((fits, max, signed));
        }
    }
    let Some((_, _, mut signed)) = best else {
        return Ok(None);
    };
    let _digests = signed.prefixed()?;
    let cert = first_cert(signed.prefixed()?)?;
    let (_min, _max) = (signed.u32()?, signed.u32()?);
    let mut history = Vec::new();
    let mut attrs = signed.prefixed()?;
    while !attrs.is_empty() {
        let mut attr = attrs.prefixed()?;
        if attr.u32()? == PROOF_OF_ROTATION_ID {
            history = lineage(attr)?;
        }
    }
    Ok(Some(Signers {
        scheme: 3,
        certs: vec![cert],
        history,
    }))
}

/// `SigningCertificateLineage`: a version, then nodes of (signed data (certificate,
/// algorithm), flags, algorithm, signature), original first.
fn lineage(mut r: Reader) -> Result<Vec<Vec<u8>>> {
    let _version = r.u32()?;
    let mut certs = Vec::new();
    while !r.is_empty() {
        let mut node = r.prefixed()?;
        let mut signed = node.prefixed()?;
        certs.push(signed.prefixed()?.rest().to_vec());
    }
    Ok(certs)
}

/// The first certificate of a length-prefixed certificate sequence.
fn first_cert(mut certs: Reader) -> Result<Vec<u8>> {
    let at = certs.offset();
    if certs.is_empty() {
        return Err(Error::new("signer without certificates", at));
    }
    Ok(certs.prefixed()?.rest().to_vec())
}

/// Little-endian cursor over the signing block's length-prefixed records.
struct Reader<'a> {
    data: &'a [u8],
    pos: usize,
    /// Offset of `data` in the block, for errors.
    base: usize,
}

impl<'a> Reader<'a> {
    fn new(data: &'a [u8], base: usize) -> Self {
        Reader { data, pos: 0, base }
    }

    fn offset(&self) -> usize {
        self.base + self.pos
    }

    fn is_empty(&self) -> bool {
        self.pos >= self.data.len()
    }

    fn rest(&self) -> &'a [u8] {
        &self.data[self.pos..]
    }

    fn take(&mut self, n: usize) -> Result<&'a [u8]> {
        let at = self.offset();
        let end = self
            .pos
            .checked_add(n)
            .filter(|&e| e <= self.data.len())
            .ok_or(Error::new("APK signing block record past its end", at))?;
        let out = &self.data[self.pos..end];
        self.pos = end;
        Ok(out)
    }

    fn u32(&mut self) -> Result<u32> {
        Ok(u32::from_le_bytes(self.take(4)?.try_into().unwrap()))
    }

    fn u64(&mut self) -> Result<u64> {
        Ok(u64::from_le_bytes(self.take(8)?.try_into().unwrap()))
    }

    /// A u32-length-prefixed record.
    fn prefixed(&mut self) -> Result<Reader<'a>> {
        let len = self.u32()? as usize;
        let base = self.offset();
        Ok(Reader::new(self.take(len)?, base))
    }
}

/// The certificates (DER, in order) of a PKCS#7 `ContentInfo` holding `SignedData`, as in a
/// v1-signed APK's `META-INF/*.RSA`, `*.DSA` or `*.EC`.
pub fn pkcs7_certificates(der: &[u8]) -> Result<Vec<&[u8]>> {
    const SEQUENCE: u8 = 0x30;
    const OID: u8 = 0x06;
    const CONTEXT_0: u8 = 0xa0;
    // 1.2.840.113549.1.7.2
    const SIGNED_DATA: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x02];

    let mut top = Der::new(der, 0);
    let mut content_info = top.expect(SEQUENCE)?;
    let oid_at = content_info.pos;
    if content_info.expect(OID)?.data != SIGNED_DATA {
        return Err(Error::new("PKCS#7 content is not SignedData", oid_at));
    }
    let mut explicit = content_info.expect(CONTEXT_0)?;
    let mut signed = explicit.expect(SEQUENCE)?;
    let _version = signed.next()?;
    let _digest_algorithms = signed.next()?;
    let _content = signed.next()?;
    let mut certs = Vec::new();
    if !signed.is_empty() && signed.peek_tag() == Some(CONTEXT_0) {
        let mut set = signed.expect(CONTEXT_0)?;
        while !set.is_empty() {
            certs.push(set.next()?.whole);
        }
    }
    Ok(certs)
}

/// One DER element: its tag, its contents and the whole encoding.
struct Element<'a> {
    tag: u8,
    data: &'a [u8],
    whole: &'a [u8],
}

/// Cursor over a sequence of DER elements (definite lengths only, as DER requires).
struct Der<'a> {
    data: &'a [u8],
    pos: usize,
    base: usize,
}

impl<'a> Der<'a> {
    fn new(data: &'a [u8], base: usize) -> Self {
        Der { data, pos: 0, base }
    }

    fn is_empty(&self) -> bool {
        self.pos >= self.data.len()
    }

    fn peek_tag(&self) -> Option<u8> {
        self.data.get(self.pos).copied()
    }

    fn next(&mut self) -> Result<Element<'a>> {
        let start = self.pos;
        let err = |what| Error::new(what, self.base + start);
        let d = self.data;
        let tag = *d.get(start).ok_or(err("DER element past its end"))?;
        if tag & 0x1f == 0x1f {
            return Err(err("DER high tag numbers unsupported"));
        }
        let first = *d.get(start + 1).ok_or(err("DER length past its end"))?;
        let (len, header) = match first {
            0..=0x7f => (first as usize, 2),
            0x80 => return Err(err("DER indefinite length")),
            _ => {
                let n = (first & 0x7f) as usize;
                if n > 4 {
                    return Err(err("DER length too long"));
                }
                let bytes = d
                    .get(start + 2..start + 2 + n)
                    .ok_or(err("DER length past its end"))?;
                (bytes.iter().fold(0, |acc, &b| acc << 8 | b as usize), 2 + n)
            }
        };
        let end = start
            .checked_add(header + len)
            .filter(|&e| e <= d.len())
            .ok_or(err("DER element past its end"))?;
        self.pos = end;
        Ok(Element {
            tag,
            data: &d[start + header..end],
            whole: &d[start..end],
        })
    }

    /// The next element, which must have `tag`, as a cursor over its contents.
    fn expect(&mut self, tag: u8) -> Result<Der<'a>> {
        let start = self.base + self.pos;
        let e = self.next()?;
        if e.tag != tag {
            return Err(Error::new("unexpected DER tag", start));
        }
        let header = e.whole.len() - e.data.len();
        Ok(Der::new(e.data, start + header))
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn prefixed(parts: &[&[u8]]) -> Vec<u8> {
        let body: Vec<u8> = parts.concat();
        let mut out = (body.len() as u32).to_le_bytes().to_vec();
        out.extend(body);
        out
    }

    fn pair(id: u32, value: &[u8]) -> Vec<u8> {
        let mut out = ((value.len() + 4) as u64).to_le_bytes().to_vec();
        out.extend(id.to_le_bytes());
        out.extend(value);
        out
    }

    fn v2_value(certs: &[&[u8]]) -> Vec<u8> {
        let certs: Vec<Vec<u8>> = certs.iter().map(|c| prefixed(&[c])).collect();
        let certs: Vec<&[u8]> = certs.iter().map(Vec::as_slice).collect();
        let signed = prefixed(&[&prefixed(&[]), &prefixed(&certs), &prefixed(&[])]);
        let signer = prefixed(&[&signed, &prefixed(&[]), &prefixed(&[b"key"])]);
        prefixed(&[&signer])
    }

    fn v3_signer(cert: &[u8], min: u32, max: u32, attrs: &[u8]) -> Vec<u8> {
        let range = [min.to_le_bytes(), max.to_le_bytes()].concat();
        let signed = prefixed(&[
            &prefixed(&[]),
            &prefixed(&[&prefixed(&[cert])]),
            &range,
            &prefixed(&[attrs]),
        ]);
        prefixed(&[&signed, &range, &prefixed(&[]), &prefixed(&[b"key"])])
    }

    #[test]
    fn v2_signers() {
        let block = [
            pair(0x42, b"padding"),
            pair(V2_ID, &v2_value(&[b"c1", b"c2"])),
        ]
        .concat();
        let s = block_signers(&block).unwrap().unwrap();
        assert_eq!(s.scheme, 2);
        assert_eq!(s.certs, [b"c1".to_vec()]);
        assert!(s.history.is_empty());
    }

    #[test]
    fn v3_wins_with_lineage() {
        let node = |c: &[u8]| {
            prefixed(&[
                &prefixed(&[&prefixed(&[c]), &1u32.to_le_bytes()]),
                &0u32.to_le_bytes(),
                &1u32.to_le_bytes(),
                &prefixed(&[b"sig"]),
            ])
        };
        let lineage = [1u32.to_le_bytes().to_vec(), node(b"old"), node(b"new")].concat();
        let attr = prefixed(&[&PROOF_OF_ROTATION_ID.to_le_bytes(), &lineage]);
        let v3 = prefixed(&[
            &v3_signer(b"low", 24, 27, &[]),
            &v3_signer(b"new", 28, 0x7fff_ffff, &attr),
        ]);
        let block = [pair(V2_ID, &v2_value(&[b"v2"])), pair(V3_ID, &v3)].concat();
        let s = block_signers(&block).unwrap().unwrap();
        assert_eq!(s.scheme, 3);
        assert_eq!(s.certs, [b"new".to_vec()]);
        assert_eq!(s.history, [b"old".to_vec(), b"new".to_vec()]);
    }

    #[test]
    fn truncated_block_is_an_error() {
        let mut block = pair(V2_ID, &v2_value(&[b"c1"]));
        block.truncate(block.len() - 3);
        assert!(block_signers(&block).is_err());
        assert_eq!(block_signers(&pair(0x42, b"x")).unwrap(), None);
    }

    #[test]
    fn pkcs7_certificates_in_order() {
        fn tlv(tag: u8, body: &[u8]) -> Vec<u8> {
            let mut out = vec![tag];
            if body.len() < 0x80 {
                out.push(body.len() as u8);
            } else {
                out.extend([0x82, (body.len() >> 8) as u8, body.len() as u8]);
            }
            out.extend(body);
            out
        }
        let cert1 = tlv(0x30, &[7; 200]);
        let cert2 = tlv(0x30, &[8; 3]);
        let signed = tlv(
            0x30,
            &[
                tlv(0x02, &[1]),
                tlv(0x31, &[]),
                tlv(0x30, &[]),
                tlv(0xa0, &[cert1.clone(), cert2.clone()].concat()),
                tlv(0x31, &[]),
            ]
            .concat(),
        );
        let oid = tlv(
            0x06,
            &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x02],
        );
        let der = tlv(0x30, &[oid, tlv(0xa0, &signed)].concat());
        assert_eq!(pkcs7_certificates(&der).unwrap(), [&cert1[..], &cert2[..]]);
        assert!(pkcs7_certificates(&der[..der.len() - 1]).is_err());
    }
}
