//! Tokenizer for the metalava API signature format 2.0 (`current.txt`).
//!
//! Tokens carry byte offsets into the source, so the parser can borrow names
//! and literal text without copying. `//` comments (the file header and the
//! hex comments after constants) are skipped.

use std::fmt;

#[derive(Clone, Copy, PartialEq, Eq, Debug)]
pub(crate) enum Tok {
    Ident,
    /// String literal, quotes included, escapes as written (already Java syntax).
    Str,
    /// Char literal, quotes included.
    Char,
    /// Numeric literal, suffixes included (`1.5f`, `1L`, `1.4E-45f`).
    Num,
    /// `...`
    Ellipsis,
    /// One of `{}()<>[],;=&?@-/.`
    Punct(u8),
    Eof,
}

#[derive(Clone, Copy, Debug)]
pub(crate) struct Token {
    pub kind: Tok,
    pub start: u32,
    pub end: u32,
    pub line: u32,
}

#[derive(Debug)]
pub struct ParseError {
    pub line: u32,
    pub msg: String,
}

impl fmt::Display for ParseError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        write!(f, "line {}: {}", self.line, self.msg)
    }
}

impl std::error::Error for ParseError {}

pub(crate) struct Lexer<'a> {
    src: &'a [u8],
    pos: usize,
    line: u32,
}

impl<'a> Lexer<'a> {
    pub fn new(src: &'a str) -> Self {
        Lexer {
            src: src.as_bytes(),
            pos: 0,
            line: 1,
        }
    }

    fn err(&self, msg: String) -> ParseError {
        ParseError {
            line: self.line,
            msg,
        }
    }

    fn peek_at(&self, off: usize) -> u8 {
        self.src.get(self.pos + off).copied().unwrap_or(0)
    }

    pub fn next(&mut self) -> Result<Token, ParseError> {
        // Skip whitespace and comments.
        loop {
            match self.peek_at(0) {
                b'\n' => {
                    self.line += 1;
                    self.pos += 1;
                }
                b' ' | b'\t' | b'\r' => self.pos += 1,
                b'/' if self.peek_at(1) == b'/' => {
                    while !matches!(self.peek_at(0), b'\n' | 0) {
                        self.pos += 1;
                    }
                }
                _ => break,
            }
        }
        let start = self.pos;
        let line = self.line;
        let c = self.peek_at(0);
        let kind = match c {
            0 if self.pos >= self.src.len() => Tok::Eof,
            b'"' | b'\'' => {
                self.quoted(c)?;
                if c == b'"' { Tok::Str } else { Tok::Char }
            }
            b'0'..=b'9' => {
                self.number();
                Tok::Num
            }
            b'.' if self.peek_at(1) == b'.' && self.peek_at(2) == b'.' => {
                self.pos += 3;
                Tok::Ellipsis
            }
            b'{' | b'}' | b'(' | b')' | b'<' | b'>' | b'[' | b']' | b',' | b';' | b'=' | b'&'
            | b'?' | b'@' | b'-' | b'/' | b'.' => {
                self.pos += 1;
                Tok::Punct(c)
            }
            c if is_ident_start(c) => {
                while is_ident_part(self.peek_at(0)) {
                    self.pos += 1;
                }
                Tok::Ident
            }
            _ => {
                return Err(self.err(format!("unexpected character {:?}", char::from(c))));
            }
        };
        Ok(Token {
            kind,
            start: start as u32,
            end: self.pos as u32,
            line,
        })
    }

    fn quoted(&mut self, quote: u8) -> Result<(), ParseError> {
        self.pos += 1;
        loop {
            match self.peek_at(0) {
                b'\\' => self.pos += 2,
                b'\n' | 0 => return Err(self.err("unterminated literal".into())),
                c => {
                    self.pos += 1;
                    if c == quote {
                        return Ok(());
                    }
                }
            }
        }
    }

    fn number(&mut self) {
        let hex = self.peek_at(0) == b'0' && matches!(self.peek_at(1), b'x' | b'X');
        loop {
            let c = self.peek_at(0);
            let exponent_sign =
                matches!(c, b'+' | b'-') && !hex && matches!(self.src[self.pos - 1], b'e' | b'E');
            if c.is_ascii_alphanumeric() || c == b'.' || c == b'_' || exponent_sign {
                self.pos += 1;
            } else {
                break;
            }
        }
    }
}

fn is_ident_start(c: u8) -> bool {
    c.is_ascii_alphabetic() || c == b'_' || c == b'$'
}

fn is_ident_part(c: u8) -> bool {
    c.is_ascii_alphanumeric() || c == b'_' || c == b'$'
}

#[cfg(test)]
mod tests {
    use super::*;

    fn kinds(src: &str) -> Vec<(Tok, &str)> {
        let mut lx = Lexer::new(src);
        let mut out = Vec::new();
        loop {
            let t = lx.next().unwrap();
            if t.kind == Tok::Eof {
                return out;
            }
            out.push((t.kind, &src[t.start as usize..t.end as usize]));
        }
    }

    #[test]
    fn literals_and_comments() {
        let toks = kinds("x = 1.4E-45f; // 0x1\n\"a\\\"b\" 'c' int...");
        assert_eq!(
            toks,
            vec![
                (Tok::Ident, "x"),
                (Tok::Punct(b'='), "="),
                (Tok::Num, "1.4E-45f"),
                (Tok::Punct(b';'), ";"),
                (Tok::Str, "\"a\\\"b\""),
                (Tok::Char, "'c'"),
                (Tok::Ident, "int"),
                (Tok::Ellipsis, "..."),
            ]
        );
    }
}
