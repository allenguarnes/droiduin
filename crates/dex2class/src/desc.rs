//! Type descriptors (JVMS §4.3.2-§4.3.3; dex `TypeDescriptor` and method
//! prototypes share the syntax): value kinds, slot counts, internal names.

use crate::class::JType;

/// Kind of the value field descriptor `desc` names, from its first byte; `None`
/// for `V` and malformed descriptors. The rest of `desc` is not checked.
pub(crate) fn kind(desc: &[u8]) -> Option<JType> {
    Some(match desc.first()? {
        b'Z' => JType::Boolean,
        b'B' => JType::Byte,
        b'C' => JType::Char,
        b'S' => JType::Short,
        b'I' => JType::Int,
        b'J' => JType::Long,
        b'F' => JType::Float,
        b'D' => JType::Double,
        b'L' | b'[' => JType::Ref,
        _ => return None,
    })
}

/// Parses one field type at `b[*i..]`, advancing `i` past it.
fn parse(b: &[u8], i: &mut usize) -> Option<JType> {
    let t = kind(b.get(*i..)?)?;
    *i += 1;
    match b[*i - 1] {
        b'L' => {
            let end = b[*i..].iter().position(|&x| x == b';')?;
            if end == 0 {
                return None;
            }
            *i += end + 1;
        }
        b'[' => {
            while b.get(*i) == Some(&b'[') {
                *i += 1;
            }
            parse(b, i)?;
        }
        _ => {}
    }
    Some(t)
}

/// JVM slots a value of field descriptor `desc` takes; `None` if malformed.
pub(crate) fn field_slots(desc: &str) -> Option<u16> {
    let b = desc.as_bytes();
    let mut i = 0;
    let t = parse(b, &mut i)?;
    (i == b.len()).then_some(t.slots())
}

/// `(argument slots, return slots)` of a method descriptor; `None` if malformed.
pub(crate) fn method_slots(desc: &str) -> Option<(u16, u16)> {
    let b = desc.as_bytes();
    if b.first() != Some(&b'(') {
        return None;
    }
    let mut i = 1;
    let mut args = 0u16;
    while *b.get(i)? != b')' {
        args = args.checked_add(parse(b, &mut i)?.slots())?;
    }
    i += 1;
    if b.get(i) == Some(&b'V') && i + 1 == b.len() {
        return Some((args, 0));
    }
    let ret = parse(b, &mut i)?;
    (i == b.len()).then_some((args, ret.slots()))
}

/// `Lcom/Foo;` to `com/Foo`; array descriptors stay as they are (JVM class refs use them).
pub(crate) fn internal(desc: &str) -> &str {
    desc.strip_prefix('L')
        .and_then(|d| d.strip_suffix(';'))
        .unwrap_or(desc)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slots() {
        assert_eq!(method_slots("()V"), Some((0, 0)));
        assert_eq!(method_slots("(IJ[DLjava/lang/String;)D"), Some((5, 2)));
        assert_eq!(method_slots("([[J)[J"), Some((1, 1)));
        assert_eq!(method_slots("(I"), None);
        assert_eq!(method_slots("(L;)V"), None);
        assert_eq!(method_slots("()VV"), None);
        assert_eq!(field_slots("J"), Some(2));
        assert_eq!(field_slots("V"), None);
    }
}
