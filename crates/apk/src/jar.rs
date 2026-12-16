//! v1 JAR signatures, for APKs without a signature scheme block: each signer's
//! `META-INF/<name>.SF`, signed by the PKCS#7 `SignedData` in `<name>.RSA`, `.DSA` or `.EC`,
//! holds a digest of `META-INF/MANIFEST.MF` (whole, or each of its sections), which holds a
//! digest of every other entry. [`signers`] checks all of it, as Android's `JarVerifier` and
//! AOSP `tools/apksig` `V1SchemeVerifier` do, and returns the signers' certificates.
//!
//! References: the JAR File Specification (signed JAR files, manifest format), RFC 2315
//! (PKCS#7) and AOSP `tools/apksig` (`V1SchemeVerifier`).

use std::io::{self, Write};

use ring::digest;

use crate::signing::{
    self, CONTEXT_0, Der, INTEGER, OCTET_STRING, OID, SEQUENCE, SET, Scheme, invalid_data,
};

const MANIFEST: &str = "META-INF/MANIFEST.MF";
const BLOCK_EXTENSIONS: [&str; 3] = [".RSA", ".DSA", ".EC"];
/// 1.2.840.113549.1.7.2
const SIGNED_DATA: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x07, 0x02];
/// 1.2.840.113549.1.9.4
const MESSAGE_DIGEST: &[u8] = &[0x2a, 0x86, 0x48, 0x86, 0xf7, 0x0d, 0x01, 0x09, 0x04];

/// The signers' certificates (DER, by signature file name) of a JAR-signed APK whose entries
/// are `names`, reading an entry's contents with `read`; `None` when it has no signature
/// block files. An error when anything does not verify, an entry is not signed, or a name
/// repeats.
pub fn signers(
    names: &[String],
    read: &mut dyn FnMut(&str, &mut dyn Write) -> io::Result<()>,
) -> io::Result<Option<Vec<Vec<u8>>>> {
    let mut sorted: Vec<&str> = names.iter().map(String::as_str).collect();
    sorted.sort_unstable();
    if sorted.windows(2).any(|w| w[0] == w[1]) {
        return Err(invalid_data("duplicate zip entry names"));
    }
    let blocks: Vec<&str> = sorted
        .iter()
        .copied()
        .filter(|n| is_signature_file(n) && !n.ends_with(".SF"))
        .collect();
    if blocks.is_empty() {
        return Ok(None);
    }
    let mut whole = |name: &str| -> io::Result<Vec<u8>> {
        let mut out = Vec::new();
        read(name, &mut out)?;
        Ok(out)
    };
    let manifest = whole(MANIFEST)?;
    let sections = sections(&manifest);
    let mut certs = Vec::new();
    for block in blocks {
        let stem = &block[..block.rfind('.').unwrap()];
        let sf = whole(&format!("{stem}.SF"))?;
        certs.push(pkcs7_signer(&whole(block)?, &sf)?.to_vec());
        check_signature_file(&sf, &manifest, &sections)?;
    }
    // Every entry but directories and the signature files is in the manifest, with its digest.
    for name in sorted {
        if name.ends_with('/') || name == MANIFEST || is_signature_file(name) {
            continue;
        }
        let section = sections
            .iter()
            .find(|s| s.name.as_deref() == Some(name))
            .ok_or_else(|| invalid_data("an APK entry is not signed"))?;
        let (alg, expected) = strongest_digest(&section.attrs, "-Digest")
            .ok_or_else(|| invalid_data("an APK entry has no supported digest"))?;
        let mut hasher = Hasher(digest::Context::new(alg));
        read(name, &mut hasher)?;
        if hasher.0.finish().as_ref() != expected {
            return Err(invalid_data(
                "an APK entry does not match its signed digest",
            ));
        }
    }
    Ok(Some(certs))
}

fn is_signature_file(name: &str) -> bool {
    name.strip_prefix("META-INF/").is_some_and(|f| {
        !f.contains('/')
            && [".SF"]
                .iter()
                .chain(&BLOCK_EXTENSIONS)
                .any(|e| f.ends_with(e))
    })
}

/// Checks `.SF` file `sf` against the manifest: its digest of the whole manifest, else one of
/// each manifest section. An APK signed with a v2+ scheme too (`X-Android-APK-Signed`) must
/// not be verified as v1 only: its block was stripped.
fn check_signature_file(sf: &[u8], manifest: &[u8], sections: &[Section]) -> io::Result<()> {
    let sf_sections = self::sections(sf);
    let main = sf_sections
        .first()
        .ok_or_else(|| invalid_data("empty signature file"))?;
    if let Some(schemes) = attr(&main.attrs, "X-Android-APK-Signed")
        && schemes.split(',').any(|s| matches!(s.trim(), "2" | "3"))
    {
        return Err(invalid_data(
            "the APK says it is signed with APK Signature Scheme v2+, whose block is gone",
        ));
    }
    if let Some((alg, expected)) = strongest_digest(&main.attrs, "-Digest-Manifest")
        && digest::digest(alg, manifest).as_ref() == expected
    {
        return Ok(());
    }
    // Each manifest section (but the main one) by its own digest.
    for section in sections.iter().filter(|s| s.name.is_some()) {
        let signed = sf_sections
            .iter()
            .find(|s| s.name.is_some() && s.name == section.name)
            .ok_or_else(|| invalid_data("a manifest section is not signed"))?;
        let (alg, expected) = strongest_digest(&signed.attrs, "-Digest")
            .ok_or_else(|| invalid_data("a signed section has no supported digest"))?;
        if digest::digest(alg, &manifest[section.range.clone()]).as_ref() != expected {
            return Err(invalid_data(
                "a manifest section does not match its signature",
            ));
        }
    }
    Ok(())
}

/// A manifest or signature file section: its `Name` (`None` for the main section), its
/// attributes and its bytes (with the blank line ending it).
struct Section {
    name: Option<String>,
    attrs: Vec<(String, String)>,
    range: std::ops::Range<usize>,
}

/// The sections of a manifest-format file: lines ending in CR LF, LF or CR; a line starting
/// with a space continues the one before; blank lines end sections.
fn sections(text: &[u8]) -> Vec<Section> {
    let mut out = Vec::new();
    let mut current: Option<Section> = None;
    let mut pos = 0;
    while pos < text.len() {
        let len = text[pos..]
            .iter()
            .position(|&b| b == b'\n' || b == b'\r')
            .unwrap_or(text.len() - pos);
        let line = &text[pos..pos + len];
        let mut end = pos + len;
        match text.get(end) {
            Some(b'\r') if text.get(end + 1) == Some(&b'\n') => end += 2,
            Some(_) => end += 1,
            None => {}
        }
        if line.is_empty() {
            if let Some(mut s) = current.take() {
                s.range.end = end;
                out.push(s);
            }
        } else {
            let s = current.get_or_insert_with(|| Section {
                name: None,
                attrs: Vec::new(),
                range: pos..end,
            });
            s.range.end = end;
            let line = String::from_utf8_lossy(line);
            match line.strip_prefix(' ') {
                Some(more) => {
                    if let Some(last) = s.attrs.last_mut() {
                        last.1.push_str(more);
                    }
                }
                None => {
                    if let Some((k, v)) = line.split_once(':') {
                        s.attrs.push((k.trim().to_owned(), v.trim().to_owned()));
                    }
                }
            }
        }
        pos = end;
    }
    out.extend(current);
    // The first section is the main one only when it has no name.
    for s in &mut out {
        s.name = attr(&s.attrs, "Name").map(str::to_owned);
    }
    if out.first().is_some_and(|s| s.name.is_some()) {
        out.insert(
            0,
            Section {
                name: None,
                attrs: Vec::new(),
                range: 0..0,
            },
        );
    }
    out
}

fn attr<'a>(attrs: &'a [(String, String)], key: &str) -> Option<&'a str> {
    attrs
        .iter()
        .find(|(k, _)| k.eq_ignore_ascii_case(key))
        .map(|(_, v)| v.as_str())
}

/// The strongest supported `<alg><suffix>` digest attribute (base64), decoded.
fn strongest_digest(
    attrs: &[(String, String)],
    suffix: &str,
) -> Option<(&'static digest::Algorithm, Vec<u8>)> {
    const ALGS: [(&str, &digest::Algorithm); 5] = [
        ("SHA-512", &digest::SHA512),
        ("SHA-384", &digest::SHA384),
        ("SHA-256", &digest::SHA256),
        ("SHA-1", &digest::SHA1_FOR_LEGACY_USE_ONLY),
        ("SHA1", &digest::SHA1_FOR_LEGACY_USE_ONLY),
    ];
    ALGS.iter().find_map(|(name, alg)| {
        let value = attr(attrs, &format!("{name}{suffix}"))?;
        Some((*alg, base64(value)?))
    })
}

fn base64(text: &str) -> Option<Vec<u8>> {
    let mut out = Vec::with_capacity(text.len() * 3 / 4);
    let (mut acc, mut bits) = (0u32, 0);
    for c in text.bytes().filter(|&c| c != b'=') {
        let v = match c {
            b'A'..=b'Z' => c - b'A',
            b'a'..=b'z' => c - b'a' + 26,
            b'0'..=b'9' => c - b'0' + 52,
            b'+' => 62,
            b'/' => 63,
            _ => return None,
        };
        acc = acc << 6 | v as u32;
        bits += 6;
        if bits >= 8 {
            bits -= 8;
            out.push((acc >> bits) as u8);
        }
    }
    Some(out)
}

/// The certificate (DER) of the one signer of PKCS#7 `ContentInfo` `der`, after checking
/// its signature over detached content `content` (with authenticated attributes, over them,
/// their message digest being `content`'s).
fn pkcs7_signer<'a>(der: &'a [u8], content: &[u8]) -> io::Result<&'a [u8]> {
    let mut top = Der::new(der);
    let mut content_info = top.expect(SEQUENCE)?;
    if content_info.expect_element(OID)?.data != SIGNED_DATA {
        return Err(invalid_data("PKCS#7 content is not SignedData"));
    }
    let mut signed = content_info.expect(CONTEXT_0)?.expect(SEQUENCE)?;
    let _version = signed.next()?;
    let _digest_algorithms = signed.next()?;
    let _content = signed.next()?;
    let mut certs = Vec::new();
    if signed.peek_tag() == Some(CONTEXT_0) {
        let mut set = signed.expect(CONTEXT_0)?;
        while !set.is_empty() {
            certs.push(set.next()?.whole);
        }
    }
    while signed.peek_tag().is_some_and(|t| t != SET) {
        signed.next()?;
    }
    let mut infos = signed.expect(SET)?;
    let mut info = infos.expect(SEQUENCE)?;
    if !infos.is_empty() {
        return Err(invalid_data("PKCS#7 with several signers"));
    }
    let _version = info.expect_element(INTEGER)?;
    let mut id = info.expect(SEQUENCE)?;
    let issuer = id.next()?.whole;
    let serial = id.expect_element(INTEGER)?.data;
    let digest_alg = digest_algorithm(info.expect(SEQUENCE)?.expect_element(OID)?.data)?;
    let attrs = match info.peek_tag() == Some(CONTEXT_0) {
        true => Some(info.next()?),
        false => None,
    };
    let _encryption = info.expect(SEQUENCE)?;
    let sig = info.expect_element(OCTET_STRING)?.data;
    let cert = certs
        .into_iter()
        .find(|c| signing::tbs_fields(c).is_ok_and(|t| t.serial == serial && t.issuer == issuer))
        .ok_or_else(|| invalid_data("PKCS#7 signer's certificate missing"))?;
    let spki = signing::cert_public_key(cert)?;
    let key_oid = Der::new(spki)
        .expect(SEQUENCE)
        .and_then(|mut s| s.expect(SEQUENCE))
        .and_then(|mut a| a.expect_element(OID))?
        .data;
    let sha1 = &digest::SHA1_FOR_LEGACY_USE_ONLY;
    let scheme = match key_oid {
        signing::RSA_ENCRYPTION => match digest_alg {
            a if a == sha1 => {
                Scheme::Rsa(&ring::signature::RSA_PKCS1_1024_8192_SHA1_FOR_LEGACY_USE_ONLY)
            }
            a if a == &digest::SHA256 => {
                Scheme::Rsa(&ring::signature::RSA_PKCS1_1024_8192_SHA256_FOR_LEGACY_USE_ONLY)
            }
            a if a == &digest::SHA384 => Scheme::Rsa(&ring::signature::RSA_PKCS1_2048_8192_SHA384),
            _ => Scheme::Rsa(&ring::signature::RSA_PKCS1_1024_8192_SHA512_FOR_LEGACY_USE_ONLY),
        },
        // SHA1withDSA (jarsigner's old default) and SHA256withDSA, as apksig accepts.
        signing::DSA if digest_alg == sha1 || digest_alg == &digest::SHA256 => {
            Scheme::Dsa(digest_alg)
        }
        signing::DSA => return Err(invalid_data("unsupported v1 signature algorithm")),
        _ if digest_alg == &digest::SHA256 => Scheme::EcdsaSha256,
        _ if digest_alg == &digest::SHA384 => Scheme::EcdsaSha384,
        _ => return Err(invalid_data("unsupported v1 signature algorithm")),
    };
    let Some(attrs) = attrs else {
        signing::verify(spki, scheme, content, sig)?;
        return Ok(cert);
    };
    // Signed: the attributes as a SET (their [0] tag replaced), which must carry the
    // content's digest.
    let mut set = Der::new(attrs.data);
    let mut digest_ok = false;
    while !set.is_empty() {
        let mut attr = set.expect(SEQUENCE)?;
        if attr.expect_element(OID)?.data == MESSAGE_DIGEST {
            let value = attr.expect(SET)?.expect_element(OCTET_STRING)?.data;
            digest_ok = digest::digest(digest_alg, content).as_ref() == value;
        }
    }
    if !digest_ok {
        return Err(invalid_data("PKCS#7 message digest does not match"));
    }
    let mut message = attrs.whole.to_vec();
    message[0] = SET;
    signing::verify(spki, scheme, &message, sig)?;
    Ok(cert)
}

fn digest_algorithm(oid: &[u8]) -> io::Result<&'static digest::Algorithm> {
    const NIST: &[u8] = &[0x60, 0x86, 0x48, 0x01, 0x65, 0x03, 0x04, 0x02];
    match oid {
        [0x2b, 0x0e, 0x03, 0x02, 0x1a] => Ok(&digest::SHA1_FOR_LEGACY_USE_ONLY),
        [nist @ .., 1] if nist == NIST => Ok(&digest::SHA256),
        [nist @ .., 2] if nist == NIST => Ok(&digest::SHA384),
        [nist @ .., 3] if nist == NIST => Ok(&digest::SHA512),
        _ => Err(invalid_data("unsupported PKCS#7 digest algorithm")),
    }
}

/// Feeds what is written to a digest.
struct Hasher(digest::Context);

impl Write for Hasher {
    fn write(&mut self, buf: &[u8]) -> io::Result<usize> {
        self.0.update(buf);
        Ok(buf.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn manifest_sections_with_their_bytes() {
        let text = b"Manifest-Version: 1.0\r\nCreated-By: x\r\n\r\nName: a/b\r\n \
                     c.txt\r\nSHA-256-Digest: AAEC\r\n\r\nName: d\nSHA1-Digest: /w==\n";
        let s = sections(text);
        assert_eq!(s.len(), 3);
        assert_eq!(s[0].name, None);
        assert_eq!(
            &text[s[0].range.clone()],
            b"Manifest-Version: 1.0\r\nCreated-By: x\r\n\r\n"
        );
        assert_eq!(s[1].name.as_deref(), Some("a/bc.txt"));
        assert_eq!(
            &text[s[1].range.clone()],
            b"Name: a/b\r\n c.txt\r\nSHA-256-Digest: AAEC\r\n\r\n"
        );
        assert_eq!(
            strongest_digest(&s[1].attrs, "-Digest").unwrap().1,
            [0, 1, 2]
        );
        assert_eq!(strongest_digest(&s[2].attrs, "-Digest").unwrap().1, [0xff]);
        assert_eq!(&text[s[2].range.clone()], b"Name: d\nSHA1-Digest: /w==\n");
    }

    #[test]
    fn unsigned_and_malformed_jars() {
        let mut none = |_: &str, _: &mut dyn Write| Ok(());
        assert_eq!(signers(&["a.txt".into()], &mut none).unwrap(), None);
        let names = ["a".into(), "a".into()];
        assert!(signers(&names, &mut none).is_err());
        let names = ["META-INF/MANIFEST.MF".into(), "META-INF/X.RSA".into()];
        let mut junk = |_: &str, out: &mut dyn Write| out.write_all(b"\x30\x03junk");
        assert!(signers(&names, &mut junk).is_err());
        assert!(base64("a$").is_none());
    }
}
