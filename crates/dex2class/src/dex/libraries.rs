//! The native libraries a dex file's code loads by a constant name:
//! `System.loadLibrary("name")` and `Runtime.loadLibrary("name")` whose argument register
//! last got a `const-string` in the same method. A quick scan of the header tables, class
//! data and code units, without parsing the whole file ([`super::Dex::parse`]): an install
//! uses it to tell whether an app's native code for this device is complete.
//!
//! The scan is linear (it ignores branches), so a name another path stored in the register
//! may count too; a name built at run time never does.
//!
//! Format reference: <https://source.android.com/docs/core/runtime/dex-format> and
//! <https://source.android.com/docs/core/runtime/dalvik-bytecode>.

use super::{
    insn_units,
    parse::{Reader, err},
};
use crate::Result;

/// The names `data` (a dex file) passes to `loadLibrary` as constants, sorted and unique
/// (`yoga` for `libyoga.so`).
pub fn loaded_libraries(data: &[u8]) -> Result<Vec<String>> {
    if data.get(..4) != Some(b"dex\n") {
        return Err(err("bad dex magic"));
    }
    let r = Reader { data, pos: 0 };
    let hu = |off: usize| r.at(off)?.u32();
    let (strings, strings_off) = (hu(0x38)?, hu(0x3c)? as usize);
    let string = |i: u32| -> Result<&[u8]> {
        if i >= strings {
            return Err(err(format!("string index {i} out of range")));
        }
        let mut s = r.at(r.at(strings_off + i as usize * 4)?.u32()? as usize)?;
        s.uleb()?; // utf16_size
        let rest = &data[s.pos..];
        let len = (rest.iter().position(|&b| b == 0)).ok_or_else(|| err("unterminated string"))?;
        Ok(&rest[..len])
    };
    let Some(load) = (0..strings).find(|&i| string(i).is_ok_and(|s| s == b"loadLibrary")) else {
        return Ok(Vec::new());
    };
    let (types, types_off) = (hu(0x40)?, hu(0x44)? as usize);
    let type_desc = |i: u16| -> Result<&[u8]> {
        if u32::from(i) >= types {
            return Err(err(format!("type index {i} out of range")));
        }
        string(r.at(types_off + i as usize * 4)?.u32()?)
    };
    // `loadLibrary` method ids, and whether the name is their second argument (`Runtime`'s,
    // an instance method).
    let (methods, methods_off) = (hu(0x58)?, hu(0x5c)? as usize);
    let mut targets: Vec<(u16, bool)> = Vec::new();
    for m in 0..methods.min(0x1_0000) {
        let mut t = r.at(methods_off + m as usize * 8)?;
        let (class, _proto, name) = (t.u16()?, t.u16()?, t.u32()?);
        if name == load {
            match type_desc(class)? {
                b"Ljava/lang/System;" => targets.push((m as u16, false)),
                b"Ljava/lang/Runtime;" => targets.push((m as u16, true)),
                _ => {}
            }
        }
    }
    if targets.is_empty() {
        return Ok(Vec::new());
    }

    let (classes, classes_off) = (hu(0x60)?, hu(0x64)? as usize);
    let mut found = Vec::new();
    let mut units = Vec::new();
    let mut consts: Vec<(u16, u32)> = Vec::new();
    for c in 0..classes as usize {
        let class_data = r.at(classes_off + c * 32 + 24)?.u32()?;
        if class_data == 0 {
            continue;
        }
        let mut d = r.at(class_data as usize)?;
        let (statics, instances, direct, virtuals) = (d.uleb()?, d.uleb()?, d.uleb()?, d.uleb()?);
        for _ in 0..u64::from(statics) + u64::from(instances) {
            d.uleb()?;
            d.uleb()?;
        }
        for _ in 0..u64::from(direct) + u64::from(virtuals) {
            let (_idx_diff, _access, code) = (d.uleb()?, d.uleb()?, d.uleb()?);
            if code == 0 {
                continue;
            }
            let mut h = r.at(code as usize + 12)?;
            let n = h.u32()? as usize;
            let bytes = h.bytes(n.checked_mul(2).ok_or_else(|| err("insns_size overflow"))?)?;
            units.clear();
            units.extend(
                bytes
                    .as_chunks::<2>()
                    .0
                    .iter()
                    .map(|b| u16::from_le_bytes(*b)),
            );
            consts.clear();
            scan(&units, &targets, &mut consts, &mut found);
        }
    }
    found.sort_unstable();
    found.dedup();
    let mut names = Vec::with_capacity(found.len());
    for i in found {
        let name = string(i)?;
        // A file name's characters only: a message another path left in the register isn't.
        let valid = !name.is_empty()
            && (name.iter()).all(|b| b.is_ascii_alphanumeric() || b"._+-".contains(b));
        if valid {
            names.push(String::from_utf8_lossy(name).into_owned());
        }
    }
    Ok(names)
}

/// Adds to `found` the string indices `insns` passes to a `targets` method from a register
/// a `const-string` set (`consts`: register and string, the latest per register). Other
/// writes that commonly put a name in a register (moves, results, field and array reads,
/// other constants) forget its string.
fn scan(
    insns: &[u16],
    targets: &[(u16, bool)],
    consts: &mut Vec<(u16, u32)>,
    found: &mut Vec<u32>,
) {
    for u in insn_units(insns) {
        let (op, aa, a) = (u[0] & 0xff, u[0] >> 8, u[0] >> 8 & 0xf);
        let (reg, string) = match (op, u) {
            // const-string vAA, string@BBBB; const-string/jumbo vAA, string@BBBBBBBB
            (0x1a, [_, s, ..]) => (aa, Some(u32::from(*s))),
            (0x1b, [_, lo, hi, ..]) => (aa, Some(u32::from(*lo) | u32::from(*hi) << 16)),
            // invoke-virtual, invoke-static {vC, vD, ...}, meth@BBBB; their /range forms
            // {vCCCC ..}.
            (0x6e | 0x71 | 0x74 | 0x77, [_, m, regs, ..]) => {
                if let Some(&(_, second)) = targets.iter().find(|t| t.0 == *m) {
                    let arg = match (op, second) {
                        (0x6e | 0x71, false) => regs & 0xf,
                        (0x6e | 0x71, true) => regs >> 4 & 0xf,
                        (_, second) => regs.wrapping_add(u16::from(second)),
                    };
                    if let Some(&(_, s)) = consts.iter().find(|c| c.0 == arg) {
                        found.push(s);
                    }
                }
                continue;
            }
            // move, move-wide, move-object vA; const/4 vA; iget* vA
            (0x01 | 0x04 | 0x07 | 0x12 | 0x52..=0x58, _) => (a, None),
            // their /from16 forms, move-result*, const*, const-class, aget*, sget* vAA
            (
                0x02 | 0x05 | 0x08 | 0x0a..=0x0c | 0x13..=0x19 | 0x1c | 0x44..=0x4a | 0x60..=0x66,
                _,
            ) => (aa, None),
            // move/16 forms vAAAA
            (0x03 | 0x06 | 0x09, [_, r, ..]) => (*r, None),
            _ => continue,
        };
        match (consts.iter().position(|c| c.0 == reg), string) {
            (Some(i), Some(s)) => consts[i].1 = s,
            (None, Some(s)) => consts.push((reg, s)),
            (Some(i), None) => {
                consts.swap_remove(i);
            }
            (None, None) => {}
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A dex file with these strings (sorted), types (string indices), method ids
    /// (class type, name string) and one class whose direct methods have `codes`.
    fn dex(strings: &[&str], types: &[u32], methods: &[(u16, u32)], codes: &[&[u16]]) -> Vec<u8> {
        let mut d = vec![0u8; 0x70];
        d[..8].copy_from_slice(b"dex\n035\0");
        let put =
            |d: &mut Vec<u8>, at: usize, v: u32| d[at..at + 4].copy_from_slice(&v.to_le_bytes());
        let align = |d: &mut Vec<u8>| d.resize(d.len().next_multiple_of(4), 0);
        let mut offs = Vec::new();
        for s in strings {
            offs.push(d.len() as u32);
            d.push(s.len() as u8);
            d.extend(s.as_bytes());
            d.push(0);
        }
        align(&mut d);
        let at = d.len() as u32;
        put(&mut d, 0x38, strings.len() as u32);
        put(&mut d, 0x3c, at);
        for o in offs {
            d.extend(o.to_le_bytes());
        }
        put(&mut d, 0x40, types.len() as u32);
        let here = d.len() as u32;
        put(&mut d, 0x44, here);
        for t in types {
            d.extend(t.to_le_bytes());
        }
        put(&mut d, 0x58, methods.len() as u32);
        let here = d.len() as u32;
        put(&mut d, 0x5c, here);
        for (class, name) in methods {
            d.extend(class.to_le_bytes());
            d.extend(0u16.to_le_bytes());
            d.extend(name.to_le_bytes());
        }
        let mut code_offs = Vec::new();
        for code in codes {
            align(&mut d);
            code_offs.push(d.len() as u32);
            d.extend([0u8; 12]);
            d.extend((code.len() as u32).to_le_bytes());
            d.extend(code.iter().flat_map(|u| u.to_le_bytes()));
        }
        let class_data = d.len() as u32;
        d.extend([0, 0, codes.len() as u8, 0]);
        for o in code_offs {
            d.extend([0, 0]); // method_idx_diff, access_flags
            let mut o = o;
            loop {
                let b = (o & 0x7f) as u8;
                o >>= 7;
                d.push(if o == 0 { b } else { b | 0x80 });
                if o == 0 {
                    break;
                }
            }
        }
        align(&mut d);
        put(&mut d, 0x60, 1);
        let here = d.len() as u32;
        put(&mut d, 0x64, here);
        let mut def = [0u8; 32];
        def[24..28].copy_from_slice(&class_data.to_le_bytes());
        d.extend(def);
        d
    }

    #[test]
    fn finds_constant_names() {
        let strings = [
            "Ljava/lang/Runtime;",
            "Ljava/lang/System;",
            "Lother/Loader;",
            "built",
            "loadLibrary",
            "rt",
            "yoga",
            "zzz",
            "ÿnot a name!",
        ];
        // Types: System, Runtime, other. Methods: System.loadLibrary, Runtime.loadLibrary,
        // other.loadLibrary.
        let data = dex(
            &strings,
            &[1, 0, 2],
            &[(0, 4), (1, 4), (2, 4)],
            &[
                // const-string v0 "yoga"; invoke-static {v0} System.loadLibrary
                &[0x001a, 6, 0x1071, 0, 0x0000],
                // const-string v1 "rt"; invoke-virtual {v0, v1} Runtime.loadLibrary
                &[0x011a, 5, 0x206e, 1, 0x0010],
                // const-string/jumbo v3 "zzz"; invoke-static/range {v3} System.loadLibrary
                &[0x031b, 7, 0, 0x0177, 0, 3],
                // const-string v0 "built" to another class's loadLibrary
                &[0x001a, 3, 0x1071, 2, 0x0000],
                // invoke-static {v2} with no constant in v2
                &[0x1071, 0, 0x0002],
                // const-string v0 "built"; move-result-object v0; invoke-static {v0}
                &[0x001a, 3, 0x000c, 0x1071, 0, 0x0000],
                // const-string v0 "not a name!"; invoke-static {v0}
                &[0x001a, 8, 0x1071, 0, 0x0000],
            ],
        );
        assert_eq!(loaded_libraries(&data).unwrap(), ["rt", "yoga", "zzz"]);
    }

    #[test]
    fn no_load_library_reads_nothing_more() {
        let data = dex(&["a", "b"], &[0], &[(0, 1)], &[&[0x001a, 0]]);
        assert!(loaded_libraries(&data).unwrap().is_empty());
        assert!(loaded_libraries(b"not a dex").is_err());
    }
}
