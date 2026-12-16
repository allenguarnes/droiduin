//! DSA signature verification (FIPS 186-4 §4.7), which `ring` lacks: Android still accepts
//! DSA signers (`DSA_WITH_SHA256`, 0x0301, in v2/v3 blocks and lineages; `SHA1withDSA` and
//! `SHA256withDSA` in v1 JAR signatures), and long-lived apps (WhatsApp) rotated away from
//! their original DSA key with a v3 lineage that a DSA signature proves.
//!
//! Verification only: no secrets, so variable time is fine. The arithmetic is unsigned
//! integers of 64-bit limbs with Montgomery multiplication modulo odd `p` and `q`; `s^-1`
//! is `s^(q-2) mod q`, `q` being prime. References: FIPS 186-4 §4.1, §4.7; RFC 3279 §2.3.2
//! (DSA SubjectPublicKeyInfo, `Dss-Parms`, `Dss-Sig-Value`).

use std::cmp::Ordering;
use std::io;

use crate::signing::{Der, INTEGER, SEQUENCE, invalid_data};

/// Bounds on the sizes of `p` and `q`, in bits: FIPS 186-4's (L, N) pairs, with room for
/// 4096-bit `p`.
const P_BITS: std::ops::RangeInclusive<usize> = 1024..=4096;
const Q_BITS: std::ops::RangeInclusive<usize> = 160..=256;

/// Verifies DSA signature `sig` (DER `Dss-Sig-Value`) of a message whose digest is `digest`,
/// with the public key whose SubjectPublicKeyInfo holds `params` (DER `Dss-Parms`) and `key`
/// (the bit string's contents: DER `INTEGER y`).
pub(crate) fn verify(params: &[u8], key: &[u8], digest: &[u8], sig: &[u8]) -> io::Result<()> {
    let bad_key = || invalid_data("malformed DSA public key");
    let ([p, q, g], [y]) = sequence(params)
        .and_then(integers)
        .zip(integers(key))
        .ok_or_else(bad_key)?;
    let (p_bits, q_bits) = (bits(&p), bits(&q));
    if !P_BITS.contains(&p_bits) || !Q_BITS.contains(&q_bits) {
        return Err(invalid_data("unsupported DSA key size"));
    }
    let (np, nq) = (p.len(), q.len());
    // 1 < g < p and 1 < y < p; p and q odd (primes), q below p.
    let one = [1];
    if cmp(&g, &one) != Ordering::Greater
        || cmp(&y, &one) != Ordering::Greater
        || cmp(&g, &p) != Ordering::Less
        || cmp(&y, &p) != Ordering::Less
        || p[0] & 1 == 0
        || q[0] & 1 == 0
        || q_bits >= p_bits
    {
        return Err(bad_key());
    }

    let [r, s] = sequence(sig)
        .and_then(integers)
        .ok_or_else(|| invalid_data("malformed DSA signature"))?;
    let in_range = |v: &[u64]| !v.is_empty() && cmp(v, &q) == Ordering::Less;
    if !in_range(&r) || !in_range(&s) {
        return Err(invalid_data("DSA signature out of range"));
    }

    // z: the leftmost min(N, outlen) bits of the digest; z < 2^N < 2q, so one subtraction
    // reduces it mod q.
    let take = digest.len().min(q_bits.div_ceil(8));
    let mut z = from_be(&digest[..take]);
    shr(&mut z, (take * 8).saturating_sub(q_bits));
    let mut z = widen(z, nq);
    if cmp(&z, &q) != Ordering::Less {
        sub(&mut z, &q);
    }

    let mq = Modulus::new(&q);
    let mut q_minus_2 = q.clone();
    sub(&mut q_minus_2, &[2]);
    let w = mq.to_normal(&mq.pow(&widen(s, nq), &q_minus_2));
    let u1 = mq.mul_mod(&z, &w);
    let u2 = mq.mul_mod(&widen(r.clone(), nq), &w);

    let mp = Modulus::new(&p);
    let gy = mp.mul(&mp.pow(&widen(g, np), &u1), &mp.pow(&widen(y, np), &u2));
    let v = rem(&mp.to_normal(&gy), &q);
    if cmp(&v, &r) != Ordering::Equal {
        return Err(invalid_data("signature does not verify"));
    }
    Ok(())
}

/// The contents of the DER SEQUENCE that `der` is.
fn sequence(der: &[u8]) -> Option<&[u8]> {
    let mut top = Der::new(der);
    let seq = top.expect_element(SEQUENCE).ok()?;
    top.is_empty().then_some(seq.data)
}

/// The `N` non-negative DER INTEGERs that `der` is, each as limbs without leading zero
/// limbs.
fn integers<const N: usize>(der: &[u8]) -> Option<[Vec<u64>; N]> {
    let mut der = Der::new(der);
    let mut out = [(); N].map(|()| Vec::new());
    for v in &mut out {
        let data = der.expect_element(INTEGER).ok()?.data;
        if data.first().is_none_or(|&b| b & 0x80 != 0) {
            return None;
        }
        *v = from_be(data);
    }
    der.is_empty().then_some(out)
}

/// Little-endian 64-bit limbs of big-endian `bytes`, without leading zero limbs.
fn from_be(bytes: &[u8]) -> Vec<u64> {
    let mut out: Vec<u64> = bytes
        .rchunks(8)
        .map(|c| c.iter().fold(0, |acc, &b| acc << 8 | b as u64))
        .collect();
    trim(&mut out);
    out
}

fn trim(v: &mut Vec<u64>) {
    while v.last() == Some(&0) {
        v.pop();
    }
}

/// `v` zero-extended to `n` limbs.
fn widen(mut v: Vec<u64>, n: usize) -> Vec<u64> {
    v.resize(n.max(v.len()), 0);
    v
}

fn bits(v: &[u64]) -> usize {
    let top = v.iter().rposition(|&l| l != 0);
    top.map_or(0, |i| i * 64 + 64 - v[i].leading_zeros() as usize)
}

/// Compares by value, whatever the limb counts.
fn cmp(a: &[u64], b: &[u64]) -> Ordering {
    let n = a.len().max(b.len());
    (0..n)
        .rev()
        .map(|i| a.get(i).unwrap_or(&0).cmp(b.get(i).unwrap_or(&0)))
        .find(|o| o.is_ne())
        .unwrap_or(Ordering::Equal)
}

/// `a -= b`, `b` no longer than `a`; returns the borrow out.
fn sub(a: &mut [u64], b: &[u64]) -> bool {
    let mut borrow = false;
    for (i, a) in a.iter_mut().enumerate() {
        let (d, b1) = a.overflowing_sub(*b.get(i).unwrap_or(&0));
        let (d, b2) = d.overflowing_sub(borrow as u64);
        *a = d;
        borrow = b1 || b2;
    }
    borrow
}

/// `v >>= n`, `n` below 64.
fn shr(v: &mut Vec<u64>, n: usize) {
    if n > 0 {
        for i in 0..v.len() {
            let hi = v.get(i + 1).map_or(0, |&h| h << (64 - n));
            v[i] = v[i] >> n | hi;
        }
        trim(v);
    }
}

/// `a mod m`, `m` nonzero, with `m.len()` limbs: by shifting in `a` a bit at a time.
fn rem(a: &[u64], m: &[u64]) -> Vec<u64> {
    let mut r = vec![0u64; m.len() + 1];
    for bit in (0..bits(a)).rev() {
        let mut carry = a[bit / 64] >> (bit % 64) & 1;
        for l in &mut r {
            let next = *l >> 63;
            *l = *l << 1 | carry;
            carry = next;
        }
        if cmp(&r, m) != Ordering::Less {
            sub(&mut r, m);
        }
    }
    r.truncate(m.len());
    r
}

/// An odd modulus `m` > 1 with what Montgomery multiplication needs: `R = 2^(64 n)` for its
/// `n` limbs.
struct Modulus {
    m: Vec<u64>,
    /// `-m^-1 mod 2^64`.
    m_inv: u64,
    /// `R^2 mod m`.
    r2: Vec<u64>,
}

impl Modulus {
    fn new(m: &[u64]) -> Self {
        let n = m.len();
        // Newton's iteration doubles the correct low bits of m[0]^-1: 1, 2, ..., 64.
        let mut inv = 1u64;
        for _ in 0..6 {
            inv = inv.wrapping_mul(2u64.wrapping_sub(m[0].wrapping_mul(inv)));
        }
        // R^2 mod m by doubling 1 (below m) 128 n times.
        let mut r2 = vec![0u64; n + 1];
        r2[0] = 1;
        for _ in 0..128 * n {
            let mut carry = 0;
            for l in &mut r2 {
                let next = *l >> 63;
                *l = *l << 1 | carry;
                carry = next;
            }
            if cmp(&r2, m) != Ordering::Less {
                sub(&mut r2, m);
            }
        }
        r2.truncate(n);
        Modulus {
            m: m.to_vec(),
            m_inv: inv.wrapping_neg(),
            r2,
        }
    }

    /// `a b R^-1 mod m`, for `a`, `b` below `m` (coarsely integrated operand scanning).
    fn mul(&self, a: &[u64], b: &[u64]) -> Vec<u64> {
        let (m, n) = (&self.m, self.m.len());
        let mut t = vec![0u64; n + 2];
        for &bi in b {
            let mut c = 0u64;
            for j in 0..n {
                let s = t[j] as u128 + a[j] as u128 * bi as u128 + c as u128;
                t[j] = s as u64;
                c = (s >> 64) as u64;
            }
            let s = t[n] as u128 + c as u128;
            t[n] = s as u64;
            t[n + 1] = (s >> 64) as u64;
            let k = t[0].wrapping_mul(self.m_inv);
            let mut c = ((t[0] as u128 + k as u128 * m[0] as u128) >> 64) as u64;
            for j in 1..n {
                let s = t[j] as u128 + k as u128 * m[j] as u128 + c as u128;
                t[j - 1] = s as u64;
                c = (s >> 64) as u64;
            }
            let s = t[n] as u128 + c as u128;
            t[n - 1] = s as u64;
            t[n] = t[n + 1] + (s >> 64) as u64;
        }
        t.truncate(n + 1);
        if cmp(&t, m) != Ordering::Less {
            sub(&mut t, m);
        }
        t.truncate(n);
        t
    }

    /// `a R^-1 mod m`: `a` out of Montgomery form.
    fn to_normal(&self, a: &[u64]) -> Vec<u64> {
        let mut one = vec![0; self.m.len()];
        one[0] = 1;
        self.mul(a, &one)
    }

    /// `a b mod m`, for `a`, `b` below `m`.
    fn mul_mod(&self, a: &[u64], b: &[u64]) -> Vec<u64> {
        self.mul(&self.mul(a, b), &self.r2)
    }

    /// `base^exp R mod m` (Montgomery form), for `base` below `m`.
    fn pow(&self, base: &[u64], exp: &[u64]) -> Vec<u64> {
        let base = self.mul(base, &self.r2);
        let mut one = vec![0; self.m.len()];
        one[0] = 1;
        let mut x = self.mul(&one, &self.r2);
        for bit in (0..bits(exp)).rev() {
            x = self.mul(&x, &x);
            if exp[bit / 64] >> (bit % 64) & 1 == 1 {
                x = self.mul(&x, &base);
            }
        }
        x
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn hex(s: &str) -> Vec<u8> {
        let s: String = s.split_whitespace().collect();
        (0..s.len())
            .step_by(2)
            .map(|i| u8::from_str_radix(&s[i..i + 2], 16).unwrap())
            .collect()
    }

    #[test]
    fn arithmetic() {
        // 2^127 - 1 (prime): 3^(p-1) = 1, 5 * 5^-1 = 1, and products agree with u128.
        let p = [u64::MAX, u64::MAX >> 1];
        let m = Modulus::new(&p);
        let mut e = p.to_vec();
        sub(&mut e, &[1]);
        assert_eq!(m.to_normal(&m.pow(&[3, 0], &e)), [1, 0]);
        sub(&mut e, &[1]);
        let inv5 = m.to_normal(&m.pow(&[5, 0], &e));
        assert_eq!(m.mul_mod(&[5, 0], &inv5), [1, 0]);
        let small = Modulus::new(&[1_000_003]);
        assert_eq!(
            small.mul_mod(&[999_999], &[777_777]),
            [999_999 * 777_777 % 1_000_003]
        );
        assert_eq!(
            rem(&[5, 7], &[1_000_003]),
            [((7u128 << 64 | 5) % 1_000_003) as u64]
        );
        let mut v = vec![0x8000_0000_0000_0001, 1];
        shr(&mut v, 1);
        assert_eq!(v, [0xc000_0000_0000_0000]);
        assert_eq!(from_be(&[0, 0, 1, 2]), [0x102]);
        assert_eq!(bits(&[0, 1]), 65);
    }

    /// `openssl genpkey` keys (1024-bit p with 160-bit q; 2048-bit p with 256-bit q) and
    /// their `openssl dgst -sha256 -sign` signatures of [`MESSAGE`], as DER.
    const MESSAGE: &[u8] = b"Droiduin DSA test message\n";
    const SPKI1024: &str = "
    308201b83082012c06072a8648ce3804013082011f02818100bc6089ace9d13b0477394d531606ece50c3f5c8583d563
    257e70df73ef67eef347a3be24238b0a083639adafe60aa5b1f83c35415a07a170694d8070cf2599fd0cc8c163d35685
    3005eef25aaf33a97c465a7f7434a71112055d6636a7d84d8cea99fbff14c6183fd7a8eb83a2ab4488b97c0c38b0d75b
    35d260220565e641af021500e4ca690e1b6f592aaba1fb90b8d8cda37649de8302818100a7ca921cb9e7fe7eb0ab37b6
    78b091fb34b6f5723cedff4f7a2dd1842c37fde0fcf550af43e2618d9213df217f7ce271e064d1d6b01dcb3a568c576f
    d7c7e07a8be6e0f4cd1af9ffe1eaa97bf9283a1b51360d3713cbdd706d84342f6525f210802d10ab243ed7eb9528c540
    4bf06a9a846d8bbb71867dd934a10bce2037f4580381850002818100b9a2980a8829cebbac1c5afc434465ff1df578fb
    e3eb97f70d2d41c95523e0eecbcf774ac7f84117af52e7abd8f4251676df27f3142fea6bc8b4eca1d3ed0294024e8b2e
    63afd40c2e2a5e7c0242b936a5502888140e7ec371091d36c9d97d700f285d7959f73ad4b27be0f4c4eab3b9d381f056
    f7215ef4fa132567c2d39f81
    ";
    const SIG1024: &str = "
    302d02150083d53164a10b7ed8c2301b5d25aad34d2ba4f86a021443781d3249a101c38f3f1641ab845a0ddcca1579
    ";
    /// `openssl dgst -sha1 -sign` with the 1024-bit key: SHA1withDSA, as old v1 JAR
    /// signatures are.
    const SIG1024_SHA1: &str = "302d021441038b72d775b4e5bb700d15e9deccc37bdb0786021500c98266cc3c06e0b138265460d5d19783921885ac";
    const SPKI2048: &str = "
    308203473082023906072a8648ce3804013082022c02820101009ae4f26e3401c1d94a62e9c3c7f617e97f347e689ae5
    9180a5765c0a13325b75589190b3df53f63a91cc0dac1f52d18e7f47854eb3ba4c20aad2b8e898a832370365662214f7
    9447ccdb62b9701ae55cb125bf8bf669cddf5176637ceac2c09e2517dfdf853469ad864f7c2ee9e236f5deb844fe022f
    7a36dacd702be424c2b598eb5f4a5e2e05f8fa07ba058aed0a1d4e9f2af2500c62df31d34a61c91196867bc8deb113a2
    d77852d54c4227b7dbe0df86f8378ef3403b5b4a18d8ab8039a8122434ba24eb82ecf2b73aca7d44e844b85f154fea65
    d3ab6c9ea56f7e8d534c551986a901a95c1902509f005d06066371fc2a9fcce4d68a941c38cb98141c0f022100b51132
    d321ebd5cd0cc0bdd72502b79a2b7bd682b72023d569c9e8064a0cf20f0282010010c501862381813ad9d49dc8c03637
    cab4ff0cb4def461a0dd938421e3818aaa542626d85a71b52007e4e13a173d6f6ba48bcc43051d83536978a5ad6418bf
    2a478060626f5803946f5e29d3e6fec40c3d8f35a2ebf458359222107226e5cfae0f60c18c926194f19f68afc8794a34
    ea3e1bdffae706d2c880c272969b932dab2f2dca76a6ab997718ddf1af4f05339c3edcf4301ac57cb54241ed4ae01950
    3dc38d24d887b7d8fc5c42a0d1f81d6fb7d530f73dd06d32ddbb29683988744ccbf8fc1d2369fd81d5d6106002164113
    f479b5c399df17e8089709b48a39d8097c056e4c34697a1cf227d17b38678dce827d6737aa2280ff75d2d61032d7b6b5
    ac0382010600028201010086d15462563c8fceb4decb8222619d615ed5a8e16959dcc567c81fa793ec31549e02580b8e
    7b7c2d16a36fed4f17b78a67630d1a52448c1c2dfbcef7e62f551284b52ca54607e6646f5d90b44c96123397006804b3
    e2513f868974c6fbb63759cedaedeebd9f3a2ceea83c401b8ee96d7e604ffd4b7fbbff41a5ab4541f96b0b827153ab01
    ad7956c66d1d918a300b4088e0b49b650f0585b374587899455cb13a88ad1193a3bdd72859a22db21f58927f379c9292
    d8dd9c9bee143d61a569958eb7333121148e77fa0af67bdedc9507eb193dc4249f152ee989b25fd5af685dc44c9f878a
    2e95ebc765a6260c440f5a2f7550bf7686cf04fd545709f62a1d33
    ";
    const SIG2048: &str = "
    3044022075006da24ed839772a1d9ea9342980531a519eece6a484af8c5972e6b83af92a02204e3ac17526dbdacafb72
    8db246514b8fb5814f32202285f27313aa91df435b91
    ";

    /// A SubjectPublicKeyInfo's parameters (whole) and key (the bit string's contents).
    fn split(spki: &[u8]) -> (&[u8], &[u8]) {
        let mut info = Der::new(spki).expect(SEQUENCE).unwrap();
        let mut alg = info.expect(SEQUENCE).unwrap();
        alg.next().unwrap();
        let params = alg.next().unwrap().whole;
        (params, &info.next().unwrap().data[1..])
    }

    fn q(params: &[u8]) -> Vec<u8> {
        let mut seq = Der::new(params).expect(SEQUENCE).unwrap();
        seq.next().unwrap();
        seq.next().unwrap().data.to_vec()
    }

    /// A signature's r and s contents.
    fn rs(sig: &[u8]) -> (Vec<u8>, Vec<u8>) {
        let mut seq = Der::new(sig).expect(SEQUENCE).unwrap();
        (
            seq.next().unwrap().data.to_vec(),
            seq.next().unwrap().data.to_vec(),
        )
    }

    /// DER `Dss-Sig-Value` of r and s contents (short lengths).
    fn dss(r: &[u8], s: &[u8]) -> Vec<u8> {
        let mut body = vec![INTEGER, r.len() as u8];
        body.extend_from_slice(r);
        body.extend([INTEGER, s.len() as u8]);
        body.extend_from_slice(s);
        let mut out = vec![SEQUENCE, body.len() as u8];
        out.extend(body);
        out
    }

    fn sha256(m: &[u8]) -> Vec<u8> {
        ring::digest::digest(&ring::digest::SHA256, m)
            .as_ref()
            .to_vec()
    }

    #[test]
    fn openssl_signatures_verify() {
        for (spki, sig) in [(SPKI1024, SIG1024), (SPKI2048, SIG2048)] {
            let (spki, sig) = (hex(spki), hex(sig));
            let (params, key) = split(&spki);
            verify(params, key, &sha256(MESSAGE), &sig).unwrap();
            // Wrong message.
            let e = verify(params, key, &sha256(b"another message"), &sig).unwrap_err();
            assert!(e.to_string().contains("does not verify"), "{e}");
        }
    }

    #[test]
    fn sha1_signature_verifies() {
        let spki = hex(SPKI1024);
        let (params, key) = split(&spki);
        let digest = ring::digest::digest(&ring::digest::SHA1_FOR_LEGACY_USE_ONLY, MESSAGE);
        verify(params, key, digest.as_ref(), &hex(SIG1024_SHA1)).unwrap();
        assert!(verify(params, key, &sha256(MESSAGE), &hex(SIG1024_SHA1)).is_err());
    }

    /// A 160-bit q takes the digest's leftmost 160 bits: a change past them is invisible,
    /// one within them is not.
    #[test]
    fn digest_truncated_to_q() {
        let (spki, sig) = (hex(SPKI1024), hex(SIG1024));
        let (params, key) = split(&spki);
        let mut digest = sha256(MESSAGE);
        digest[31] ^= 1;
        verify(params, key, &digest, &sig).unwrap();
        digest[19] ^= 1;
        assert!(verify(params, key, &digest, &sig).is_err());
        // The leftmost 20 bytes alone are the same z.
        let mut whole = sha256(MESSAGE);
        whole.truncate(20);
        verify(params, key, &whole, &sig).unwrap();
    }

    #[test]
    fn bad_signatures() {
        for (spki, sig) in [(SPKI1024, SIG1024), (SPKI2048, SIG2048)] {
            let (spki, sig) = (hex(spki), hex(sig));
            let (params, key) = split(&spki);
            let digest = sha256(MESSAGE);
            let (r, s) = rs(&sig);
            let q = q(params);
            let flip = |v: &[u8]| {
                let mut v = v.to_vec();
                *v.last_mut().unwrap() ^= 1;
                v
            };
            let mut q_plus = q.clone();
            *q_plus.last_mut().unwrap() += 1; // q is odd: no carry
            for (bad, what) in [
                (dss(&flip(&r), &s), "does not verify"),
                (dss(&r, &flip(&s)), "does not verify"),
                (dss(&[0], &s), "out of range"),
                (dss(&r, &[0]), "out of range"),
                (dss(&q, &s), "out of range"),
                (dss(&r, &q), "out of range"),
                (dss(&q_plus, &s), "out of range"),
                (dss(&r, &q_plus), "out of range"),
                (dss(&[0xff], &s), "malformed"),
                (dss(&r, &[]), "malformed"),
                (sig[..sig.len() - 1].to_vec(), "malformed"),
                ([sig.as_slice(), &[0]].concat(), "malformed"),
                (sig[2..].to_vec(), "malformed"),
                (Vec::new(), "malformed"),
            ] {
                let e = verify(params, key, &digest, &bad).unwrap_err().to_string();
                assert!(e.contains(what), "{what}: {e}");
            }
        }
    }

    #[test]
    fn bad_keys() {
        let (spki, sig) = (hex(SPKI1024), hex(SIG1024));
        let (params, key) = split(&spki);
        let digest = sha256(MESSAGE);
        let check = |params: &[u8], key: &[u8]| {
            let e = verify(params, key, &digest, &sig).unwrap_err().to_string();
            assert!(e.contains("DSA"), "{e}");
        };
        // y = 1, y = 0, y negative, trailing bytes after y, params cut short or empty.
        check(params, &[INTEGER, 1, 1]);
        check(params, &[INTEGER, 1, 0]);
        check(params, &[INTEGER, 1, 0x80]);
        check(params, &[key, &[0]].concat());
        check(&params[..params.len() - 1], key);
        check(&[SEQUENCE, 0], key);
        check(&[], key);
        // g = 1 in otherwise valid parameters.
        let mut seq = Der::new(params).expect(SEQUENCE).unwrap();
        let (p, q) = (seq.next().unwrap().whole, seq.next().unwrap().whole);
        let body = [p, q, &[INTEGER, 1, 1]].concat();
        let mut g1 = vec![SEQUENCE, 0x82, (body.len() >> 8) as u8, body.len() as u8];
        g1.extend(body);
        check(&g1, key);
        // p and q swapped: sizes out of range.
        let body = [q, p, &[INTEGER, 1, 2]].concat();
        let mut swapped = vec![SEQUENCE, 0x82, (body.len() >> 8) as u8, body.len() as u8];
        swapped.extend(body);
        check(&swapped, key);
    }
}
