//! Credentials blanked out of log lines before they reach a file (`app_log`): the secret
//! goes, its key or known prefix stays, so the line still reads (`Auth=‹redacted›`,
//! `ya29.‹redacted›`, `Authorization: ‹redacted›`).
//!
//! What counts as a credential:
//! - the values of the `Authorization`, `Proxy-Authorization`, `Cookie` and `Set-Cookie`
//!   headers (`Name: value`, `Name=value` in map dumps, `"Name": "value"`);
//! - the value of a field whose name says it is one (`name=value`, `name: value`,
//!   `"name": "value"`, case-insensitive): `Auth`, `Token`, `SID`, `LSID`, `HSID`, `SSID`,
//!   `APISID`, `SAPISID`, `sessionid`, `Passwd`, `EncryptedPasswd`, `password`, `pwd`,
//!   `secret`, `client_secret`, `api_key`, `apikey`, and any name ending in `token`, `password`,
//!   `passwd`, `secret` or `api_key` (`access_token`, `refresh_token`, `id_token`,
//!   `x-api-key`, ...); a value of `true`, `false`, `null` or `none` is not a secret;
//! - a token after `Bearer ` (8 characters or more);
//! - Google's token formats anywhere: OAuth access tokens `ya29.…`, refresh tokens `1//…`,
//!   master tokens `aas_et/…`, `oauth2_4/…` authorization codes, `g.a000…` session cookies
//!   and `AIza…` API keys;
//! - JSON Web Tokens (`eyJ…​.…`, 20 characters or more);
//! - the name part of email addresses (`‹redacted›@example.com`): personal data, not a
//!   credential, but sign-in logs (microG's) print the account's address, and the domain is
//!   all a bug report needs. `Class@1a2b` (Java's object strings) has no dotted domain and
//!   stays.
//!
//! Only these shapes go: ordinary lines (`D/Tag: message`, URLs, times, `key=value` fields
//! with other names) pass unchanged and without a copy. A line already redacted passes
//! unchanged, so redacting is idempotent. The scan is one pass over the bytes (no regular
//! expressions); lines need not be UTF-8.

use std::borrow::Cow;

/// What takes a secret's place.
pub(crate) const MARK: &[u8] = "‹redacted›".as_bytes();

/// Field names whose value is a secret (lowercase).
const SECRET_NAMES: [&[u8]; 13] = [
    b"auth",
    b"sid",
    b"lsid",
    b"hsid",
    b"ssid",
    b"apisid",
    b"sapisid",
    b"pwd",
    b"secret",
    b"apikey",
    b"api_key",
    b"api-key",
    b"sessionid",
];
/// Endings of field names whose value is a secret (lowercase).
const SECRET_ENDINGS: [&[u8]; 6] = [
    b"token",
    b"password",
    b"passwd",
    b"secret",
    b"api_key",
    b"api-key",
];
/// Headers whose whole value is a secret (lowercase).
const HEADERS: [&[u8]; 4] = [
    b"authorization",
    b"proxy-authorization",
    b"cookie",
    b"set-cookie",
];
/// Values that are not secrets, whatever their field's name (lowercase).
const NOT_SECRETS: [&[u8]; 4] = [b"true", b"false", b"null", b"none"];
/// Authorization schemes: the token after one belongs to the same value.
const SCHEMES: [&[u8]; 6] = [
    b"bearer",
    b"basic",
    b"digest",
    b"googlelogin",
    b"oauth",
    b"negotiate",
];
/// Google's token prefixes, each with the fewest token characters that must follow.
const PREFIXES: [(&[u8], usize); 6] = [
    (b"ya29.", 8),
    (b"1//", 16),
    (b"aas_et/", 8),
    (b"oauth2_4/", 8),
    (b"g.a000", 8),
    (b"AIza", 30),
];

/// `line` with its credentials replaced by [`MARK`]; borrowed when it has none.
pub(crate) fn redact(line: &[u8]) -> Cow<'_, [u8]> {
    let mut out: Option<Vec<u8>> = None;
    let mut copied = 0;
    let mut i = 0;
    while i < line.len() {
        let Some((start, end)) = secret_at(line, i, copied) else {
            i += 1;
            continue;
        };
        let out = out.get_or_insert_with(|| Vec::with_capacity(line.len() + MARK.len()));
        out.extend_from_slice(&line[copied..start]);
        out.extend_from_slice(MARK);
        copied = end;
        i = end.max(i + 1);
    }
    match out {
        None => Cow::Borrowed(line),
        Some(mut out) => {
            out.extend_from_slice(&line[copied..]);
            Cow::Owned(out)
        }
    }
}

/// The secret a rule finds at byte `i` of `line`, as a byte range that starts at or after `i`
/// (an email address's name, before its `@`, at or after `from`: bytes not yet copied).
fn secret_at(line: &[u8], i: usize, from: usize) -> Option<(usize, usize)> {
    match line[i] {
        b'@' => email_name(line, i, from),
        b'=' | b':' => field_value(line, i),
        b'b' | b'B' => bearer(line, i),
        b'e' => jwt(line, i),
        b'y' | b'1' | b'a' | b'o' | b'g' | b'A' => prefixed(line, i),
        _ => None,
    }
}

/// The value after separator `sep` (`=` or `:`) when the name before it is a secret's.
fn field_value(line: &[u8], sep: usize) -> Option<(usize, usize)> {
    // `"name": "value"`: the name's closing quote.
    let mut name_end = sep;
    if name_end > 0 && matches!(line[name_end - 1], b'"' | b'\'') {
        name_end -= 1;
    }
    let mut name_start = name_end;
    while name_start > 0 && is_name_byte(line[name_start - 1]) {
        name_start -= 1;
    }
    let name = &line[name_start..name_end];
    if name.is_empty() || name.len() > 40 || is_log_tag(line, name_start) {
        return None;
    }
    let header = HEADERS.iter().any(|h| name.eq_ignore_ascii_case(h));
    if !header && !is_secret_name(name) {
        return None;
    }
    let rest = &line[sep + 1..];
    if line[sep] == b':' && rest.starts_with(b"//") {
        return None;
    }
    let mut start = sep + 1;
    while start < line.len() && line[start] == b' ' {
        start += 1;
    }
    let quote = match line.get(start) {
        Some(&q @ (b'"' | b'\'')) => {
            start += 1;
            Some(q)
        }
        _ => None,
    };
    let end = match quote {
        Some(q) => {
            start
                + line[start..]
                    .iter()
                    .position(|&b| b == q)
                    .unwrap_or(line.len() - start)
        }
        // A header's value runs to the end of the line, or of its entry in a map dump.
        None if header => {
            start
                + line[start..]
                    .iter()
                    .position(|b| matches!(b, b',' | b'}' | b']'))
                    .unwrap_or(line.len() - start)
        }
        None => {
            let mut end = token_end(line, start, is_value_byte);
            // `Bearer <token>`: the scheme and its token are the value.
            if SCHEMES
                .iter()
                .any(|s| line[start..end].eq_ignore_ascii_case(s))
                && line.get(end) == Some(&b' ')
            {
                end = token_end(line, end + 1, is_value_byte);
            }
            end
        }
    };
    let mut value = &line[start..end];
    while let [rest @ .., b' ' | b'\t' | b'\r'] = value {
        value = rest;
    }
    let end = start + value.len();
    if value.is_empty()
        || value.starts_with(MARK)
        || NOT_SECRETS.iter().any(|n| value.eq_ignore_ascii_case(n))
    {
        return None;
    }
    Some((start, end))
}

/// The name part of an email address whose `@` is at `at`: name bytes back to `from` at
/// most, then a domain of dot-separated labels ending in an alphabetic label of 2 or more.
fn email_name(line: &[u8], at: usize, from: usize) -> Option<(usize, usize)> {
    let is_name =
        |b: u8| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'_' | b'%' | b'+' | b'-');
    let start = line[from..at]
        .iter()
        .rposition(|&b| !is_name(b))
        .map_or(from, |p| from + p + 1);
    if start == at {
        return None;
    }
    let is_domain = |b: u8| b.is_ascii_alphanumeric() || matches!(b, b'.' | b'-');
    let end = token_end(line, at + 1, is_domain);
    let domain = line[at + 1..end]
        .strip_suffix(b".")
        .unwrap_or(&line[at + 1..end]);
    let tld = domain.rsplit(|&b| b == b'.').next()?;
    (domain.contains(&b'.') && tld.len() >= 2 && tld.iter().all(u8::is_ascii_alphabetic))
        .then_some((start, at))
}

/// The token after `Bearer ` at `i`.
fn bearer(line: &[u8], i: usize) -> Option<(usize, usize)> {
    const BEARER: &[u8] = b"bearer ";
    let word = line.get(i..i + BEARER.len())?;
    if !word.eq_ignore_ascii_case(BEARER) || !boundary(line, i) {
        return None;
    }
    let start = i + BEARER.len();
    let end = token_end(line, start, is_token_byte);
    (end - start >= 8).then_some((start, end))
}

/// A JSON Web Token at `i`: `eyJ`, then base64url segments joined by dots. `eyJ` stays.
fn jwt(line: &[u8], i: usize) -> Option<(usize, usize)> {
    if !line[i..].starts_with(b"eyJ") || !boundary(line, i) {
        return None;
    }
    let start = i + 3;
    let end = token_end(line, start, |b| {
        b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'=')
    });
    let token = &line[start..end];
    (token.len() >= 17 && token.contains(&b'.')).then_some((start, end))
}

/// A Google token at `i` (one of [`PREFIXES`]); its prefix stays.
fn prefixed(line: &[u8], i: usize) -> Option<(usize, usize)> {
    let (prefix, min) = PREFIXES.iter().find(|(p, _)| line[i..].starts_with(p))?;
    if !boundary(line, i) {
        return None;
    }
    let start = i + prefix.len();
    let end = token_end(line, start, is_token_byte);
    (end - start >= *min).then_some((start, end))
}

/// Whether `name` is the name of a field holding a secret.
fn is_secret_name(name: &[u8]) -> bool {
    let mut lower = [0u8; 40];
    let lower = &mut lower[..name.len()];
    lower.copy_from_slice(name);
    lower.make_ascii_lowercase();
    SECRET_NAMES.contains(&&*lower) || SECRET_ENDINGS.iter().any(|e| lower.ends_with(e))
}

/// Whether the name at `start` is a log line's tag (`D/Tag: message`, after an optional
/// `[process] `): a tag named `Auth` is not a field.
fn is_log_tag(line: &[u8], start: usize) -> bool {
    start >= 2
        && line[start - 1] == b'/'
        && matches!(
            line[start - 2],
            b'V' | b'D' | b'I' | b'W' | b'E' | b'F' | b'A'
        )
        && (start == 2 || line[start - 3] == b' ')
}

/// Whether a token may start at `i`: not in the middle of a word.
fn boundary(line: &[u8], i: usize) -> bool {
    i == 0 || !(line[i - 1].is_ascii_alphanumeric() || matches!(line[i - 1], b'_' | b'/' | b'.'))
}

fn token_end(line: &[u8], start: usize, part: impl Fn(u8) -> bool) -> usize {
    start
        + line[start..]
            .iter()
            .position(|&b| !part(b))
            .unwrap_or(line.len() - start)
}

fn is_name_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'_' | b'-')
}

/// A character of a token (base64, base64url, Google's formats).
fn is_token_byte(b: u8) -> bool {
    b.is_ascii_alphanumeric() || matches!(b, b'-' | b'_' | b'.' | b'~' | b'+' | b'/' | b'=')
}

/// A character of an unquoted field value: anything up to a space or a separator.
fn is_value_byte(b: u8) -> bool {
    !(b.is_ascii_whitespace()
        || matches!(
            b,
            b'&' | b',' | b';' | b'}' | b']' | b')' | b'"' | b'\'' | b'<' | b'>'
        ))
}

#[cfg(test)]
mod tests {
    use super::*;

    fn r(line: &str) -> String {
        String::from_utf8(redact(line.as_bytes()).into_owned()).unwrap()
    }

    #[test]
    fn blanks_email_names_and_keeps_domains() {
        assert_eq!(
            r("D/GmsHttpFormClient: Email=someone.else+x@gmail.com"),
            "D/GmsHttpFormClient: Email=‹redacted›@gmail.com"
        );
        assert_eq!(
            r("I/A: to a@b.example.org."),
            "I/A: to ‹redacted›@b.example.org."
        );
        assert_eq!(r("I/A: ‹redacted›@gmail.com"), "I/A: ‹redacted›@gmail.com");
        for kept in [
            "D/X: android.view.View@5a46efa7",
            "D/X: @Override",
            "D/X: user@localhost",
            "D/X: a@b.c1",
        ] {
            assert_eq!(r(kept), kept);
        }
    }

    #[test]
    fn blanks_known_credentials_and_keeps_their_keys() {
        let cases = [
            // microG's sign-in exchange (shapes as GmsHttpFormClient logs them).
            (
                "D/GmsHttpFormClient: Auth=ya29.a0AfB_byC1234567890abcdefXYZ",
                "D/GmsHttpFormClient: Auth=‹redacted›",
            ),
            (
                "D/GmsHttpFormClient: Token=aas_et/AKppINbXyz0123456789abcdefABCDEF==",
                "D/GmsHttpFormClient: Token=‹redacted›",
            ),
            (
                "D/GmsHttpFormClient: SID=BAQ1234abcd LSID=BAQ5678efgh",
                "D/GmsHttpFormClient: SID=‹redacted› LSID=‹redacted›",
            ),
            (
                "D/Auth: Email=someone@example.com&EncryptedPasswd=AFcb4K+abc/def==&service=ac2dm",
                "D/Auth: Email=‹redacted›@example.com&EncryptedPasswd=‹redacted›&service=ac2dm",
            ),
            ("D/X: Passwd=hunter2 next", "D/X: Passwd=‹redacted› next"),
            ("D/X: password: hunter2", "D/X: password: ‹redacted›"),
            // Tokens anywhere, their prefixes kept.
            (
                "D/Aurora: token ya29.a0AfB_byC1234567890abcdefXYZ used",
                "D/Aurora: token ya29.‹redacted› used",
            ),
            (
                "I/X: got 1//0gAbCdEfGhIjKlMnOpQrStUvWxYz-_ refresh",
                "I/X: got 1//‹redacted› refresh",
            ),
            (
                "D/X: master aas_et/AKppINbXyz0123456789",
                "D/X: master aas_et/‹redacted›",
            ),
            (
                "D/X: code oauth2_4/0AeaYSHAbcdefghijklmnop",
                "D/X: code oauth2_4/‹redacted›",
            ),
            (
                "D/X: cookie value g.a000abcdefghijKLMNOP0123456789",
                "D/X: cookie value g.a000‹redacted›",
            ),
            (
                "W/X: key AIzaSyA1234567890abcdefghijklmnopqrstu rejected",
                "W/X: key AIza‹redacted› rejected",
            ),
            // Headers.
            (
                "D/OkHttp: Authorization: Bearer abcdefghijklmnop",
                "D/OkHttp: Authorization: ‹redacted›",
            ),
            (
                "D/OkHttp: proxy-authorization: Basic dXNlcjpwYXNz",
                "D/OkHttp: proxy-authorization: ‹redacted›",
            ),
            (
                "D/OkHttp: Set-Cookie: SID=abc; Path=/; HttpOnly",
                "D/OkHttp: Set-Cookie: ‹redacted›",
            ),
            (
                "D/X: headers {Authorization=Bearer abcdefghijklmnop, Accept=*/*}",
                "D/X: headers {Authorization=‹redacted›, Accept=*/*}",
            ),
            (
                r#"D/X: {"Cookie": "a=1; b=2", "x": 1}"#,
                r#"D/X: {"Cookie": "‹redacted›", "x": 1}"#,
            ),
            (
                "D/X: sent Bearer abcdefghijklmnop",
                "D/X: sent Bearer ‹redacted›",
            ),
            // Fields named like secrets, in URLs and JSON.
            (
                "D/X: GET https://h/cb?access_token=abc123&state=xyz",
                "D/X: GET https://h/cb?access_token=‹redacted›&state=xyz",
            ),
            (
                r#"D/X: {"refresh_token":"1/abc","id_token": "x.y.z","expires_in":3599}"#,
                r#"D/X: {"refresh_token":"‹redacted›","id_token": "‹redacted›","expires_in":3599}"#,
            ),
            (
                "D/X: client_secret=s3cr3t api_key=k3y x-api-key: k4y",
                "D/X: client_secret=‹redacted› api_key=‹redacted› x-api-key: ‹redacted›",
            ),
            // JSON Web Tokens.
            (
                "D/X: jwt eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiIxIn0.c2lnbmF0dXJl end",
                "D/X: jwt eyJ‹redacted› end",
            ),
        ];
        for (line, want) in cases {
            assert_eq!(r(line), want, "{line}");
            assert_eq!(r(want), want, "redacting again changes {want}");
        }
    }

    #[test]
    fn ordinary_lines_pass_unchanged() {
        let lines = [
            "D/Auth: Starting the sign-in activity",
            "I/Token: refreshing in 30 s",
            "[com.x:crash] D/Auth: something",
            "I/droiduin: JVM start 180 ms (AOT cache), translate 3 ms (cached)",
            "W/droiduin: com.x not responding (main thread busy 5 s)",
            "E/AndroidRuntime: FATAL EXCEPTION: main",
            "E/AndroidRuntime: java.lang.IllegalStateException: token expired",
            "E/AndroidRuntime: \tat com.x.Main.onCreate(Main.java:12)",
            "D/OkHttp: --> GET https://example.com/api/v1/items?page=2&sort=new http/1.1",
            "D/X: at 12:30:45 the session started, size=1024x768 sid",
            "D/X: password: false, token=null, secret: none",
            "D/X: the bearer of bad news",
            "D/X: path /data/data/com.x/files/1//y",
            "D/X: version 1.2.3 build=4567 hash=abcdef0123",
            "I/Window: First frame on screen 320 ms after launch",
            "D/X: lowercase eyj and eyJ short.x",
            "D/X: tokens=5 tokenizer=bpe",
        ];
        for line in lines {
            assert!(
                matches!(redact(line.as_bytes()), Cow::Borrowed(_)),
                "{line} -> {}",
                r(line)
            );
        }
    }

    #[test]
    fn handles_bytes_that_are_not_utf8() {
        let line = b"D/X: \xff\xfe Auth=abc\xff def";
        assert_eq!(
            &*redact(line),
            b"D/X: \xff\xfe Auth=\xe2\x80\xb9redacted\xe2\x80\xba def"
        );
    }
}
