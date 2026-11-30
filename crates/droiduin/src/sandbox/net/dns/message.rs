//! DNS messages: what the resolver reads of an app's query and an upstream answer, and the
//! answers it makes itself (blocked names, failures, truncation to what a UDP client
//! takes).
//!
//! Specs: RFC 1035 section 4 (format, name compression), RFC 6891 (EDNS: the UDP payload
//! size a client takes), RFC 3596 (AAAA).

use std::net::IpAddr;

/// The header's length.
const HEADER: usize = 12;
/// The UDP payload a client takes without EDNS.
pub(super) const UDP_DEFAULT: usize = 512;
/// The most a UDP answer carries whatever a client's EDNS says (RFC 9715's advice is
/// 1232; a client asking more gets up to this).
const UDP_MAX: usize = 4096;
/// How long apps may keep a blocked name's answer: short, so unblocking applies soon
/// (Pi-hole's default).
const BLOCKED_TTL: u32 = 2;

pub(super) const TYPE_A: u16 = 1;
pub(super) const TYPE_AAAA: u16 = 28;
const TYPE_OPT: u16 = 41;
const TYPE_CNAME: u16 = 5;
const CLASS_IN: u16 = 1;

pub(super) const NOERROR: u8 = 0;
pub(super) const SERVFAIL: u8 = 2;
pub(super) const NXDOMAIN: u8 = 3;
pub(super) const NOTIMP: u8 = 4;
pub(super) const REFUSED: u8 = 5;

/// A message's single question.
#[derive(Debug, Clone, PartialEq, Eq)]
pub(super) struct Question {
    /// Lower case, without a final dot (empty for the root).
    pub name: String,
    pub qtype: u16,
    pub qclass: u16,
    /// Where the question ends.
    end: usize,
}

fn u16_at(msg: &[u8], at: usize) -> Option<u16> {
    Some(u16::from_be_bytes(msg.get(at..at + 2)?.try_into().ok()?))
}

pub(super) fn id(msg: &[u8]) -> Option<u16> {
    u16_at(msg, 0)
}

pub(super) fn set_id(msg: &mut [u8], id: u16) {
    if let Some(head) = msg.get_mut(0..2) {
        head.copy_from_slice(&id.to_be_bytes());
    }
}

/// Whether the message is an answer (QR set).
pub(super) fn is_response(msg: &[u8]) -> bool {
    msg.get(2).is_some_and(|b| b & 0x80 != 0)
}

/// The opcode (0: a standard query).
pub(super) fn opcode(msg: &[u8]) -> u8 {
    msg.get(2).map_or(0, |b| (b >> 3) & 0xf)
}

pub(super) fn rcode(msg: &[u8]) -> u8 {
    msg.get(3).map_or(0, |b| b & 0xf)
}

/// Whether the answer is truncated (TC set).
pub(super) fn truncated(msg: &[u8]) -> bool {
    msg.get(2).is_some_and(|b| b & 0x02 != 0)
}

/// The message's one question; `None` when it has another number of them or is malformed.
pub(super) fn question(msg: &[u8]) -> Option<Question> {
    if u16_at(msg, 4)? != 1 {
        return None;
    }
    let (name, at) = read_name(msg, HEADER)?;
    Some(Question {
        name,
        qtype: u16_at(msg, at)?,
        qclass: u16_at(msg, at + 2)?,
        end: at + 4,
    })
}

/// The name at `at` (lower case, dotted, no final dot) and where its bytes end there,
/// following compression pointers (backwards only, so they can't loop).
fn read_name(msg: &[u8], mut at: usize) -> Option<(String, usize)> {
    let mut name = String::new();
    let mut end = None;
    loop {
        let len = *msg.get(at)? as usize;
        match len & 0xc0 {
            0xc0 => {
                let target = (u16_at(msg, at)? & 0x3fff) as usize;
                end.get_or_insert(at + 2);
                if target >= at {
                    return None;
                }
                at = target;
            }
            0 if len == 0 => return Some((name, end.unwrap_or(at + 1))),
            0 => {
                let label = msg.get(at + 1..at + 1 + len)?;
                if !name.is_empty() {
                    name.push('.');
                }
                name.extend(label.iter().map(|b| b.to_ascii_lowercase() as char));
                if name.len() > 255 {
                    return None;
                }
                at += 1 + len;
            }
            _ => return None,
        }
    }
}

/// Where the record at `at` ends, and its type, TTL and data.
fn record(msg: &[u8], at: usize) -> Option<(usize, u16, u32, &[u8])> {
    let (_, at) = read_name(msg, at)?;
    let kind = u16_at(msg, at)?;
    let ttl = u32::from_be_bytes(msg.get(at + 4..at + 8)?.try_into().ok()?);
    let len = u16_at(msg, at + 8)? as usize;
    let data = msg.get(at + 10..at + 10 + len)?;
    Some((at + 10 + len, kind, ttl, data))
}

/// The UDP payload size a query's client takes: its EDNS size (within 512 and
/// [`UDP_MAX`]), else 512.
pub(super) fn udp_limit(query: &[u8]) -> usize {
    let Some(q) = question(query) else {
        return UDP_DEFAULT;
    };
    let counts = (u16_at(query, 6), u16_at(query, 8), u16_at(query, 10));
    let (Some(an), Some(ns), Some(ar)) = counts else {
        return UDP_DEFAULT;
    };
    let mut at = q.end;
    let skip = an as usize + ns as usize;
    for i in 0..skip + ar as usize {
        let Some((_, p)) = read_name(query, at) else {
            break;
        };
        // An OPT record's class is the payload size.
        if i >= skip && u16_at(query, p) == Some(TYPE_OPT) {
            let size = u16_at(query, p + 2).map_or(UDP_DEFAULT, usize::from);
            return size.clamp(UDP_DEFAULT, UDP_MAX);
        }
        let Some((end, ..)) = record(query, at) else {
            break;
        };
        at = end;
    }
    UDP_DEFAULT
}

/// Whether `answer` answers `q` (the same question).
pub(super) fn answers(answer: &[u8], q: &Question) -> bool {
    is_response(answer) && question(answer).is_some_and(|a| a.name == q.name && a.qtype == q.qtype)
}

/// An answer to `query` (whose question is `q`) with `rcode` and `records` (each a type,
/// TTL and data, named as the question).
fn reply(query: &[u8], q: &Question, rcode: u8, records: &[(u16, u32, &[u8])]) -> Vec<u8> {
    let mut out = Vec::with_capacity(q.end + records.len() * 32);
    out.extend_from_slice(&query[..2]);
    // QR, the query's opcode and RD; RA, and the rcode.
    out.push(0x80 | (query[2] & 0x79));
    out.push(0x80 | (rcode & 0xf));
    out.extend_from_slice(&1u16.to_be_bytes());
    out.extend_from_slice(&(records.len() as u16).to_be_bytes());
    out.extend_from_slice(&[0, 0, 0, 0]);
    out.extend_from_slice(&query[HEADER..q.end]);
    for (kind, ttl, data) in records {
        // A pointer to the question's name.
        out.extend_from_slice(&[0xc0, HEADER as u8]);
        out.extend_from_slice(&kind.to_be_bytes());
        out.extend_from_slice(&CLASS_IN.to_be_bytes());
        out.extend_from_slice(&ttl.to_be_bytes());
        out.extend_from_slice(&(data.len() as u16).to_be_bytes());
        out.extend_from_slice(data);
    }
    out
}

/// A failure answer to `query` (`rcode`), or `None` when it has no question to echo.
pub(super) fn failure(query: &[u8], rcode: u8) -> Option<Vec<u8>> {
    let q = question(query)?;
    Some(reply(query, &q, rcode, &[]))
}

/// The answer to a query for a blocked name: `0.0.0.0` for A, `::` for AAAA (where apps
/// fail at once: nothing listens there for them), no records for other types.
pub(super) fn blocked(query: &[u8], q: &Question) -> Vec<u8> {
    let v4 = [0u8; 4];
    let v6 = [0u8; 16];
    let record: &[(u16, u32, &[u8])] = match (q.qclass, q.qtype) {
        (CLASS_IN, TYPE_A) => &[(TYPE_A, BLOCKED_TTL, &v4)],
        (CLASS_IN, TYPE_AAAA) => &[(TYPE_AAAA, BLOCKED_TTL, &v6)],
        _ => &[],
    };
    reply(query, q, NOERROR, record)
}

/// `answer` as it fits in `limit` bytes: whole, or (too long) only its header and question
/// with TC set, so the client asks again over TCP.
pub(super) fn fit(answer: Vec<u8>, limit: usize) -> Vec<u8> {
    if answer.len() <= limit {
        return answer;
    }
    let Some(q) = question(&answer) else {
        return answer[..HEADER.min(answer.len())].to_vec();
    };
    let mut out = answer[..q.end].to_vec();
    out[2] |= 0x02;
    out[6..12].fill(0);
    out
}

/// The A and AAAA addresses an answer gives (for any name: the provider's after CNAMEs),
/// and the least TTL among them.
pub(super) fn addresses(answer: &[u8]) -> (Vec<IpAddr>, u32) {
    let mut out = Vec::new();
    let mut ttl = u32::MAX;
    let (Some(q), Some(count)) = (question(answer), u16_at(answer, 6)) else {
        return (out, 0);
    };
    let mut at = q.end;
    for _ in 0..count {
        let Some((end, kind, t, data)) = record(answer, at) else {
            break;
        };
        let ip = match (kind, data.len()) {
            (TYPE_A, 4) => <[u8; 4]>::try_from(data).ok().map(IpAddr::from),
            (TYPE_AAAA, 16) => <[u8; 16]>::try_from(data).ok().map(IpAddr::from),
            _ => None,
        };
        if let Some(ip) = ip {
            out.push(ip);
            ttl = ttl.min(t);
        }
        at = end;
    }
    let ttl = if out.is_empty() { 0 } else { ttl };
    (out, ttl)
}

/// The names an answer's CNAME records point to (lower case): the aliases a lookup went
/// through, which a blocklist may name where the question's name it doesn't.
pub(super) fn cname_targets(answer: &[u8]) -> Vec<String> {
    let mut out = Vec::new();
    let (Some(q), Some(count)) = (question(answer), u16_at(answer, 6)) else {
        return out;
    };
    let mut at = q.end;
    for _ in 0..count {
        let Some((end, kind, _, data)) = record(answer, at) else {
            break;
        };
        if kind == TYPE_CNAME
            && let Some((name, _)) = read_name(answer, end - data.len())
        {
            out.push(name);
        }
        at = end;
    }
    out
}

/// A query for `name`'s records of `qtype`, recursion desired, with `id`.
pub(super) fn query(id: u16, name: &str, qtype: u16) -> Vec<u8> {
    let mut out = Vec::with_capacity(HEADER + name.len() + 6);
    out.extend_from_slice(&id.to_be_bytes());
    out.extend_from_slice(&[0x01, 0, 0, 1, 0, 0, 0, 0, 0, 0]);
    for label in name.split('.').filter(|l| !l.is_empty()) {
        out.push(label.len().min(63) as u8);
        out.extend_from_slice(&label.as_bytes()[..label.len().min(63)]);
    }
    out.push(0);
    out.extend_from_slice(&qtype.to_be_bytes());
    out.extend_from_slice(&CLASS_IN.to_be_bytes());
    out
}

#[cfg(test)]
pub(super) mod tests {
    use super::*;

    /// An answer to `query` with `ips` (A or AAAA by family), TTL 300.
    pub(in super::super) fn answer(query: &[u8], ips: &[IpAddr]) -> Vec<u8> {
        let q = question(query).unwrap();
        let data: Vec<(u16, Vec<u8>)> = ips
            .iter()
            .map(|ip| match ip {
                IpAddr::V4(v4) => (TYPE_A, v4.octets().to_vec()),
                IpAddr::V6(v6) => (TYPE_AAAA, v6.octets().to_vec()),
            })
            .collect();
        let records: Vec<(u16, u32, &[u8])> = data.iter().map(|(k, d)| (*k, 300, &d[..])).collect();
        reply(query, &q, NOERROR, &records)
    }

    #[test]
    fn questions_and_ids() {
        let mut q = query(0x1234, "Ads.Example.COM", TYPE_AAAA);
        let parsed = question(&q).unwrap();
        assert_eq!(parsed.name, "ads.example.com");
        assert_eq!((parsed.qtype, parsed.qclass), (TYPE_AAAA, CLASS_IN));
        assert_eq!(id(&q), Some(0x1234));
        set_id(&mut q, 7);
        assert_eq!(id(&q), Some(7));
        assert!(!is_response(&q));
        assert_eq!(opcode(&q), 0);
        // Truncated, two questions, a forward pointer.
        assert_eq!(question(&q[..q.len() - 1]), None);
        let mut two = q.clone();
        two[5] = 2;
        assert_eq!(question(&two), None);
        let mut fwd = q.clone();
        fwd.splice(HEADER..HEADER, [0xc0, 20]);
        assert_eq!(question(&fwd), None);
        assert_eq!(question(&[]), None);
    }

    #[test]
    fn blocked_answers() {
        for (qtype, data) in [(TYPE_A, &[0u8; 4][..]), (TYPE_AAAA, &[0u8; 16][..])] {
            let q = query(9, "ads.test", qtype);
            let a = blocked(&q, &question(&q).unwrap());
            assert!(answers(&a, &question(&q).unwrap()));
            assert_eq!((id(&a), rcode(&a)), (Some(9), NOERROR));
            let (ips, ttl) = addresses(&a);
            assert_eq!(ips.len(), 1, "{qtype}");
            assert_eq!(ttl, BLOCKED_TTL);
            assert!(a.ends_with(data));
        }
        let txt = query(9, "ads.test", 16);
        let a = blocked(&txt, &question(&txt).unwrap());
        assert_eq!(addresses(&a).0, Vec::<IpAddr>::new());
        assert_eq!(u16_at(&a, 6), Some(0));
        let f = failure(&txt, SERVFAIL).unwrap();
        assert_eq!(rcode(&f), SERVFAIL);
        assert!(is_response(&f));
    }

    #[test]
    fn addresses_through_compression() {
        let q = query(1, "dns.example", TYPE_A);
        let ips: Vec<IpAddr> = vec!["192.0.2.1".parse().unwrap(), "2001:db8::1".parse().unwrap()];
        let a = answer(&q, &ips);
        assert_eq!(addresses(&a), (ips, 300));
        assert!(answers(&a, &question(&q).unwrap()));
        assert!(!answers(
            &a,
            &question(&query(1, "other.example", TYPE_A)).unwrap()
        ));
    }

    #[test]
    fn cname_chains() {
        let q = query(3, "www.site.test", TYPE_A);
        // www.site.test CNAME tracker.ads.test (its labels after a pointer to "test"),
        // tracker.ads.test A 192.0.2.9.
        let tail = HEADER + 1 + 3 + 1 + 4; // "test" in the question
        let mut target = vec![7];
        target.extend(b"tracker");
        target.push(3);
        target.extend(b"ads");
        target.extend([0xc0, tail as u8]);
        let mut a = reply(
            &q,
            &question(&q).unwrap(),
            NOERROR,
            &[(TYPE_CNAME, 60, &target)],
        );
        let target_at = a.len() - target.len();
        a.extend([0xc0, target_at as u8]);
        a.extend(TYPE_A.to_be_bytes());
        a.extend(CLASS_IN.to_be_bytes());
        a.extend(60u32.to_be_bytes());
        a.extend(4u16.to_be_bytes());
        a.extend([192, 0, 2, 9]);
        a[7] = 2;
        assert_eq!(cname_targets(&a), ["tracker.ads.test"]);
        assert_eq!(addresses(&a).0, ["192.0.2.9".parse::<IpAddr>().unwrap()]);
        assert!(cname_targets(&answer(&q, &[])).is_empty());
    }

    #[test]
    fn edns_sizes_and_truncation() {
        let mut q = query(1, "big.test", TYPE_A);
        assert_eq!(udp_limit(&q), UDP_DEFAULT);
        // An OPT record: root name, type 41, class = payload size 1232, TTL 0, no data.
        q[11] = 1;
        q.extend_from_slice(&[0, 0, 41, 0x04, 0xd0, 0, 0, 0, 0, 0, 0]);
        assert_eq!(udp_limit(&q), 1232);
        let class = q.len() - 8;
        q[class] = 0xff;
        assert_eq!(udp_limit(&q), UDP_MAX);
        let ips: Vec<IpAddr> = (0..60).map(|i| IpAddr::from([192, 0, 2, i])).collect();
        let big = answer(&query(5, "big.test", TYPE_A), &ips);
        assert!(big.len() > UDP_DEFAULT);
        assert_eq!(fit(big.clone(), 4096), big);
        let cut = fit(big, UDP_DEFAULT);
        assert!(truncated(&cut));
        assert_eq!(question(&cut).unwrap().name, "big.test");
        assert_eq!(addresses(&cut).0, Vec::<IpAddr>::new());
    }
}
