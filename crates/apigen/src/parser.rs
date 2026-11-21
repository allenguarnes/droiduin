//! Recursive-descent parser for the metalava API signature format 2.0, as
//! used by AOSP `frameworks/base/core/api/current.txt`. Single pass over the
//! token stream; any syntax outside the subset AOSP emits is an error with
//! its line number.

use crate::lexer::{Lexer, ParseError, Tok, Token};
use crate::model::{
    Annotation, Api, Class, Field, Kind, Method, Mods, Package, Param, Type, TypeArg, TypeParam,
};

const HEADER: &str = "// Signature format: 2.0\n";

/// Parses one signature file. `file` labels its classes for diagnostics
/// and generated headers.
pub(crate) fn parse<'a>(src: &'a str, file: &'a str) -> Result<Api<'a>, ParseError> {
    if !src.starts_with(HEADER) {
        return Err(ParseError {
            line: 1,
            msg: format!("expected header {:?}", HEADER.trim_end()),
        });
    }
    let mut p = Parser::new(src, file)?;
    let mut api = Api::default();
    while p.tok.kind != Tok::Eof {
        p.keyword("package")?;
        let name = p.qname()?;
        p.expect(b'{')?;
        let mut classes = Vec::new();
        while !p.eat(b'}')? {
            classes.push(p.class()?);
        }
        api.packages.push(Package { name, classes });
    }
    Ok(api)
}

struct Parser<'a> {
    src: &'a str,
    file: &'a str,
    lex: Lexer<'a>,
    tok: Token,
}

impl<'a> Parser<'a> {
    fn new(src: &'a str, file: &'a str) -> Result<Self, ParseError> {
        let mut lex = Lexer::new(src);
        let tok = lex.next()?;
        Ok(Parser {
            src,
            file,
            lex,
            tok,
        })
    }

    fn bump(&mut self) -> Result<Token, ParseError> {
        let next = self.lex.next()?;
        Ok(std::mem::replace(&mut self.tok, next))
    }

    fn text(&self, t: Token) -> &'a str {
        &self.src[t.start as usize..t.end as usize]
    }

    fn err<T>(&self, what: &str) -> Result<T, ParseError> {
        let found = match self.tok.kind {
            Tok::Eof => "end of file".to_string(),
            _ => format!("{:?}", self.text(self.tok)),
        };
        Err(ParseError {
            line: self.tok.line,
            msg: format!("expected {what}, found {found}"),
        })
    }

    fn is(&self, c: u8) -> bool {
        self.tok.kind == Tok::Punct(c)
    }

    fn is_ident(&self, s: &str) -> bool {
        self.tok.kind == Tok::Ident && self.text(self.tok) == s
    }

    fn eat(&mut self, c: u8) -> Result<bool, ParseError> {
        if self.is(c) {
            self.bump()?;
            return Ok(true);
        }
        Ok(false)
    }

    fn eat_ident(&mut self, s: &str) -> Result<bool, ParseError> {
        if self.is_ident(s) {
            self.bump()?;
            return Ok(true);
        }
        Ok(false)
    }

    fn expect(&mut self, c: u8) -> Result<(), ParseError> {
        if self.eat(c)? {
            return Ok(());
        }
        self.err(&format!("'{}'", char::from(c)))
    }

    fn keyword(&mut self, s: &str) -> Result<(), ParseError> {
        if self.eat_ident(s)? {
            return Ok(());
        }
        self.err(&format!("'{s}'"))
    }

    fn ident(&mut self) -> Result<&'a str, ParseError> {
        if self.tok.kind != Tok::Ident {
            return self.err("identifier");
        }
        let t = self.bump()?;
        Ok(self.text(t))
    }

    /// `a.b.C`, written without spaces, borrowed as one slice.
    fn qname(&mut self) -> Result<&'a str, ParseError> {
        if self.tok.kind != Tok::Ident {
            return self.err("name");
        }
        let first = self.bump()?;
        let mut end = first.end;
        while self.is(b'.') && self.tok.start == end {
            self.bump()?;
            if self.tok.kind != Tok::Ident || self.tok.start != end + 1 {
                return self.err("name after '.'");
            }
            end = self.bump()?.end;
        }
        Ok(&self.src[first.start as usize..end as usize])
    }

    /// `@Name` or `@Name(args)`. Arguments are skipped with paren balancing.
    fn annotation(&mut self) -> Result<Annotation<'a>, ParseError> {
        let start = self.bump()?.start; // '@'
        let name = self.qname()?;
        let mut end = start + 1 + name.len() as u32;
        if self.is(b'(') {
            let mut depth = 0u32;
            loop {
                match self.tok.kind {
                    Tok::Punct(b'(') => depth += 1,
                    Tok::Punct(b')') => depth -= 1,
                    Tok::Eof => return self.err("')'"),
                    _ => {}
                }
                end = self.bump()?.end;
                if depth == 0 {
                    break;
                }
            }
        }
        let text = &self.src[start as usize..end as usize];
        Ok(Annotation { name, text })
    }

    /// Annotations and modifiers in any order.
    fn annotations_and_mods(&mut self) -> Result<(Vec<Annotation<'a>>, Mods), ParseError> {
        let mut annotations = Vec::new();
        let mut mods = Mods::default();
        loop {
            if self.is(b'@') {
                if self.peek_is_interface() {
                    break;
                }
                annotations.push(self.annotation()?);
            } else if self.tok.kind == Tok::Ident {
                let text = self.text(self.tok);
                match Mods::KEYWORDS.iter().find(|(k, _)| *k == text) {
                    Some(&(_, bit)) => {
                        mods.0 |= bit;
                        self.bump()?;
                    }
                    None => break,
                }
            } else {
                break;
            }
        }
        Ok((annotations, mods))
    }

    /// Whether the current `@` starts `@interface`.
    fn peek_is_interface(&self) -> bool {
        self.src[self.tok.end as usize..].starts_with("interface")
    }

    fn class(&mut self) -> Result<Class<'a>, ParseError> {
        let line = self.tok.line;
        let (annotations, mods) = self.annotations_and_mods()?;
        let kind = if self.eat_ident("class")? {
            Kind::Class
        } else if self.eat_ident("interface")? {
            Kind::Interface
        } else if self.eat_ident("enum")? {
            Kind::Enum
        } else if self.is(b'@') {
            self.bump()?;
            self.keyword("interface")?;
            Kind::Annotation
        } else {
            return self.err("'class', 'interface', 'enum' or '@interface'");
        };
        let name = self.qname()?;
        let type_params = self.type_params()?;
        let mut extends = None;
        let mut interfaces = Vec::new();
        if self.eat_ident("extends")? {
            if kind == Kind::Interface {
                interfaces = self.type_list()?;
            } else {
                extends = Some(self.ty()?);
            }
        }
        if kind != Kind::Interface && self.eat_ident("implements")? {
            interfaces = self.type_list()?;
        }
        self.expect(b'{')?;
        let mut class = Class {
            file: self.file,
            line,
            annotations,
            mods,
            kind,
            name,
            type_params,
            extends,
            interfaces,
            ctors: Vec::new(),
            methods: Vec::new(),
            fields: Vec::new(),
            enum_constants: Vec::new(),
        };
        while !self.eat(b'}')? {
            self.member(&mut class)?;
        }
        Ok(class)
    }

    /// Space-separated types up to `{` or `implements`.
    fn type_list(&mut self) -> Result<Vec<Type<'a>>, ParseError> {
        let mut list = vec![self.ty()?];
        while !self.is(b'{') && !self.is_ident("implements") {
            list.push(self.ty()?);
        }
        Ok(list)
    }

    fn member(&mut self, class: &mut Class<'a>) -> Result<(), ParseError> {
        let line = self.tok.line;
        let what = self.ident()?;
        let (annotations, mods) = self.annotations_and_mods()?;
        match what {
            "ctor" | "method" => {
                let type_params = self.type_params()?;
                let ret = if what == "method" {
                    Some(self.ty()?)
                } else {
                    None
                };
                let name = if what == "ctor" {
                    self.qname()?
                } else {
                    self.ident()?
                };
                let params = self.params()?;
                let mut throws = Vec::new();
                if self.eat_ident("throws")? {
                    throws.push(self.ty()?);
                    while self.eat(b',')? {
                        throws.push(self.ty()?);
                    }
                }
                let default = if self.eat_ident("default")? {
                    Some(self.value()?)
                } else {
                    None
                };
                self.expect(b';')?;
                let m = Method {
                    annotations,
                    mods,
                    type_params,
                    ret,
                    name,
                    params,
                    throws,
                    default,
                };
                if what == "ctor" {
                    class.ctors.push(m);
                } else {
                    class.methods.push(m);
                }
            }
            "field" | "enum_constant" => {
                let ty = self.ty()?;
                let name = self.ident()?;
                let value = if self.eat(b'=')? {
                    Some(self.value()?)
                } else {
                    None
                };
                self.expect(b';')?;
                let f = Field {
                    annotations,
                    mods,
                    ty,
                    name,
                    value,
                };
                if what == "field" {
                    class.fields.push(f);
                } else {
                    class.enum_constants.push(f);
                }
            }
            _ => {
                return Err(ParseError {
                    line,
                    msg: format!("unknown member kind {what:?}"),
                });
            }
        }
        Ok(())
    }

    fn params(&mut self) -> Result<Vec<Param<'a>>, ParseError> {
        self.expect(b'(')?;
        let mut params = Vec::new();
        if self.eat(b')')? {
            return Ok(params);
        }
        loop {
            while self.is(b'@') {
                self.annotation()?;
            }
            let ty = self.ty()?;
            let varargs = self.tok.kind == Tok::Ellipsis;
            if varargs {
                self.bump()?;
            }
            params.push(Param { ty, varargs });
            if self.eat(b')')? {
                return Ok(params);
            }
            self.expect(b',')?;
        }
    }

    fn ty(&mut self) -> Result<Type<'a>, ParseError> {
        let name = self.qname()?;
        let mut args = Vec::new();
        if self.eat(b'<')? {
            loop {
                args.push(self.type_arg()?);
                if self.eat(b'>')? {
                    break;
                }
                self.expect(b',')?;
            }
        }
        let mut dims = 0u8;
        while self.eat(b'[')? {
            self.expect(b']')?;
            dims += 1;
        }
        Ok(Type { name, args, dims })
    }

    fn type_arg(&mut self) -> Result<TypeArg<'a>, ParseError> {
        if !self.eat(b'?')? {
            return Ok(TypeArg::Exact(self.ty()?));
        }
        if self.eat_ident("extends")? {
            Ok(TypeArg::Extends(self.ty()?))
        } else if self.eat_ident("super")? {
            Ok(TypeArg::Super(self.ty()?))
        } else {
            Ok(TypeArg::Wildcard)
        }
    }

    fn type_params(&mut self) -> Result<Vec<TypeParam<'a>>, ParseError> {
        let mut out = Vec::new();
        if !self.eat(b'<')? {
            return Ok(out);
        }
        loop {
            let name = self.ident()?;
            let mut bounds = Vec::new();
            if self.eat_ident("extends")? {
                bounds.push(self.ty()?);
                while self.eat(b'&')? {
                    bounds.push(self.ty()?);
                }
            }
            out.push(TypeParam { name, bounds });
            if self.eat(b'>')? {
                return Ok(out);
            }
            self.expect(b',')?;
        }
    }

    /// A constant value or annotation default, returned verbatim:
    /// literals, `-` literals, `true`/`false`, `(x/y)` NaN and infinity
    /// expressions, `{a, b}` arrays, and enum constant names.
    fn value(&mut self) -> Result<&'a str, ParseError> {
        let start = self.tok.start;
        let end = self.value_end()?;
        Ok(&self.src[start as usize..end as usize])
    }

    fn value_end(&mut self) -> Result<u32, ParseError> {
        match self.tok.kind {
            Tok::Str | Tok::Char | Tok::Num => Ok(self.bump()?.end),
            Tok::Punct(b'-') => {
                self.bump()?;
                self.number_end()
            }
            Tok::Ident => {
                if self.is_ident("true") || self.is_ident("false") {
                    return Ok(self.bump()?.end);
                }
                let start = self.tok.start;
                Ok(start + self.qname()?.len() as u32)
            }
            Tok::Punct(b'(') => {
                self.bump()?;
                self.eat(b'-')?;
                self.number_end()?;
                self.expect(b'/')?;
                self.number_end()?;
                if !self.is(b')') {
                    return self.err("')'");
                }
                Ok(self.bump()?.end)
            }
            Tok::Punct(b'{') => {
                self.bump()?;
                while !self.is(b'}') {
                    self.value_end()?;
                    if !self.is(b'}') {
                        self.expect(b',')?;
                    }
                }
                Ok(self.bump()?.end)
            }
            _ => self.err("constant value"),
        }
    }

    fn number_end(&mut self) -> Result<u32, ParseError> {
        if self.tok.kind != Tok::Num {
            return self.err("number");
        }
        Ok(self.bump()?.end)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn one_class(body: &str) -> Api<'_> {
        parse(body, "t.txt").unwrap()
    }

    fn src(classes: &str) -> String {
        format!("{HEADER}package a.b {{\n{classes}\n}}\n")
    }

    #[test]
    fn generics_and_supertypes() {
        let s = src(
            "  public abstract class Foo<K, V extends java.lang.Comparable<? super V>> \
                     extends a.b.Base<K> implements java.lang.Iterable<V> a.b.Marker {\n    \
                     method public static <T extends java.lang.Object & java.io.Serializable> \
                     java.util.Map<T,? extends V>[] pick(Class<T>, java.util.List<?>);\n  }",
        );
        let api = one_class(&s);
        let c = &api.packages[0].classes[0];
        assert_eq!(c.kind, Kind::Class);
        assert!(c.mods.has(Mods::ABSTRACT));
        assert_eq!(
            c.type_params[1].bounds[0].to_string(),
            "java.lang.Comparable<? super V>"
        );
        assert_eq!(c.extends.as_ref().unwrap().to_string(), "a.b.Base<K>");
        assert_eq!(c.interfaces.len(), 2);
        let m = &c.methods[0];
        assert_eq!(m.type_params[0].bounds.len(), 2);
        assert_eq!(
            m.ret.as_ref().unwrap().to_string(),
            "java.util.Map<T, ? extends V>[]"
        );
        assert_eq!(m.params[1].ty.to_string(), "java.util.List<?>");
    }

    #[test]
    fn nested_enum_annotation_interface() {
        let s = src(
            "  public static interface Foo.Listener extends a.b.A a.b.B {\n    \
                     method public default void on(@NonNull String);\n  }\n  \
                     public enum Foo.Mode {\n    \
                     enum_constant @Deprecated public static final a.b.Foo.Mode FAST;\n  }\n  \
                     @java.lang.annotation.Retention(java.lang.annotation.RetentionPolicy.RUNTIME) \
                     public static @interface Foo.Tag {\n    \
                     method public abstract String[] value() default {\"x\", \"y\"};\n  }",
        );
        let api = one_class(&s);
        let [i, e, a] = &api.packages[0].classes[..] else {
            panic!()
        };
        assert_eq!(
            (i.kind, i.name, i.interfaces.len()),
            (Kind::Interface, "Foo.Listener", 2)
        );
        assert!(i.methods[0].mods.has(Mods::DEFAULT));
        assert_eq!((e.kind, e.enum_constants[0].name), (Kind::Enum, "FAST"));
        assert_eq!(e.enum_constants[0].annotations[0].name, "Deprecated");
        assert_eq!(a.kind, Kind::Annotation);
        assert!(a.annotations[0].text.ends_with("RetentionPolicy.RUNTIME)"));
        assert_eq!(a.methods[0].default, Some("{\"x\", \"y\"}"));
    }

    #[test]
    fn constants_varargs_throws() {
        let s = src("  public class K {\n    \
                     ctor protected K(int...) throws java.io.IOException, a.b.E;\n    \
                     field public static final String S = \"a\\u00e9\\\"\";\n    \
                     field public static final long L = -5L; // 0xfffffffb\n    \
                     field public static final float N = (0.0f/0.0f);\n    \
                     field public static final double D = 1.4E-45;\n    \
                     field public static final char C = 115; // 0x0073 's'\n    \
                     field public static final boolean B = true;\n    \
                     field public int plain;\n  }");
        let api = one_class(&s);
        let c = &api.packages[0].classes[0];
        let ctor = &c.ctors[0];
        assert!(ctor.params[0].varargs && ctor.mods.has(Mods::PROTECTED));
        assert_eq!(ctor.throws.len(), 2);
        let values: Vec<_> = c.fields.iter().map(|f| f.value).collect();
        assert_eq!(
            values,
            [
                Some("\"a\\u00e9\\\"\""),
                Some("-5L"),
                Some("(0.0f/0.0f)"),
                Some("1.4E-45"),
                Some("115"),
                Some("true"),
                None
            ]
        );
    }

    #[test]
    fn malformed_input_reports_line() {
        let s = src("  public class K {\n    method public void f(int;\n  }");
        let e = parse(&s, "t.txt").unwrap_err();
        assert_eq!(e.line, 4);
        assert!(e.msg.contains("expected"), "{e}");

        let s = src("  public class K {\n    property public int x;\n  }");
        assert_eq!(parse(&s, "t.txt").unwrap_err().line, 4);
        assert!(parse("package a {}", "t.txt").is_err());
    }
}
