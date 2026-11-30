//! What the launcher reads of an arm64 library file itself: whether it is one, its exported
//! `Java_*` functions' names and the libraries it needs (and of a library of the device's ABI
//! at install: what it needs, for `crate::native_libs::plan`). The guest linker maps and links the
//! file; this only lists names, from the section headers (`.dynsym`, `.dynamic` and their
//! string table), so nothing is mapped or trusted beyond bounds-checked reads.
//!
//! Spec: ELF-64 object file format (header, section headers, `Elf64_Sym`, `Elf64_Dyn`).

use std::{
    fs::File,
    io::{self, Read as _},
    path::Path,
};

const EM_AARCH64: u16 = 183;
const SHT_DYNAMIC: u32 = 6;
const SHT_DYNSYM: u32 = 11;
const DT_NEEDED: u64 = 1;
const SHN_UNDEF: u16 = 0;

/// The 64-bit little-endian ELF header's start, through `e_machine`.
fn arm64_header(head: &[u8]) -> bool {
    head.len() >= 20
        && head[..6] == [0x7f, b'E', b'L', b'F', 2, 1]
        && u16::from_le_bytes([head[18], head[19]]) == EM_AARCH64
}

/// Whether the file at `path` is a 64-bit little-endian arm64 ELF object.
pub(super) fn is_arm64(path: &Path) -> bool {
    let mut head = [0u8; 20];
    File::open(path).is_ok_and(|mut f| f.read_exact(&mut head).is_ok() && arm64_header(&head))
}

pub(super) struct Symbols {
    /// Defined symbols named `Java_*`.
    pub jni: Vec<String>,
    /// Whether it defines `JNI_OnLoad`.
    pub on_load: bool,
    /// `DT_NEEDED` names.
    pub needed: Vec<String>,
}

/// Reads the arm64 library at `path`.
pub(super) fn read(path: &Path) -> io::Result<Symbols> {
    let data = std::fs::read(path)?;
    (arm64_header(&data).then(|| parse(&data)).flatten())
        .ok_or_else(|| io::ErrorKind::InvalidData.into())
}

/// Reads a 64-bit little-endian ELF library of any machine.
pub(super) fn parse(data: &[u8]) -> Option<Symbols> {
    let get = |at: usize, len: usize| data.get(at..at.checked_add(len)?);
    let u16_at = |at| Some(u16::from_le_bytes(get(at, 2)?.try_into().ok()?));
    let u32_at = |at| Some(u32::from_le_bytes(get(at, 4)?.try_into().ok()?));
    let u64_at = |at| Some(u64::from_le_bytes(get(at, 8)?.try_into().ok()?));
    (data.get(..6)? == [0x7f, b'E', b'L', b'F', 2, 1]).then_some(())?;
    let (shoff, shentsize, shnum) = (u64_at(0x28)? as usize, u16_at(0x3a)?, u16_at(0x3c)?);
    (shentsize as usize >= 0x40).then_some(())?;
    // (type, offset, size, link) of section `i`.
    let section = |i: usize| {
        let at = shoff.checked_add(i.checked_mul(shentsize as usize)?)?;
        Some((
            u32_at(at + 4)?,
            u64_at(at + 0x18)? as usize,
            u64_at(at + 0x20)? as usize,
            u32_at(at + 0x28)? as usize,
        ))
    };
    // The NUL-terminated string at `name` of string table section `strtab`.
    let string = |strtab: usize, name: usize| {
        let (_, offset, size, _) = section(strtab)?;
        let table = get(offset, size)?;
        let rest = table.get(name..)?;
        let end = rest.iter().position(|&b| b == 0)?;
        std::str::from_utf8(&rest[..end]).ok()
    };
    let mut symbols = Symbols {
        jni: Vec::new(),
        on_load: false,
        needed: Vec::new(),
    };
    for i in 0..shnum as usize {
        let (kind, offset, size, link) = section(i)?;
        match kind {
            SHT_DYNSYM => {
                for sym in get(offset, size)?.as_chunks::<24>().0 {
                    let name = u32::from_le_bytes(sym[..4].try_into().ok()?) as usize;
                    let shndx = u16::from_le_bytes([sym[6], sym[7]]);
                    if shndx != SHN_UNDEF
                        && let Some(name) = string(link, name)
                    {
                        symbols.on_load |= name == "JNI_OnLoad";
                        if name.starts_with("Java_") {
                            symbols.jni.push(name.to_owned());
                        }
                    }
                }
            }
            SHT_DYNAMIC => {
                for dynamic in get(offset, size)?.as_chunks::<16>().0 {
                    let tag = u64::from_le_bytes(dynamic[..8].try_into().ok()?);
                    let value = u64::from_le_bytes(dynamic[8..].try_into().ok()?) as usize;
                    if tag == DT_NEEDED {
                        symbols.needed.push(string(link, value)?.to_owned());
                    }
                }
            }
            _ => {}
        }
    }
    Some(symbols)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A minimal arm64 ELF: `.dynstr`, `.dynsym` (one undefined `Java_` import, one defined
    /// `Java_a_B_c`, one defined `other`) and `.dynamic` (needs `libc.so`).
    fn library() -> Vec<u8> {
        let strtab = b"\0Java_a_B_c\0other\0libc.so\0Java_x\0";
        let sym = |name: u32, shndx: u16| {
            let mut s = name.to_le_bytes().to_vec();
            s.extend([0x12, 0]);
            s.extend(shndx.to_le_bytes());
            s.extend([0u8; 16]);
            s
        };
        let dynsym = [sym(0, 0), sym(26, 0), sym(1, 1), sym(12, 1)].concat();
        let dynamic = [1u64, 18, 0, 0].map(u64::to_le_bytes).concat();
        let mut data = vec![0u8; 0x40];
        data[..6].copy_from_slice(&[0x7f, b'E', b'L', b'F', 2, 1]);
        data[18..20].copy_from_slice(&EM_AARCH64.to_le_bytes());
        let mut headers = vec![0u8; 0x40];
        for (kind, body, link) in [
            (3u32, &strtab[..], 0u32),
            (11, &dynsym, 1),
            (6, &dynamic, 1),
        ] {
            let mut h = vec![0u8; 0x40];
            h[4..8].copy_from_slice(&kind.to_le_bytes());
            h[0x18..0x20].copy_from_slice(&(data.len() as u64).to_le_bytes());
            h[0x20..0x28].copy_from_slice(&(body.len() as u64).to_le_bytes());
            h[0x28..0x2c].copy_from_slice(&link.to_le_bytes());
            headers.extend(h);
            data.extend(body);
        }
        let shoff = data.len() as u64;
        data[0x28..0x30].copy_from_slice(&shoff.to_le_bytes());
        data[0x3a..0x3c].copy_from_slice(&0x40u16.to_le_bytes());
        data[0x3c..0x3e].copy_from_slice(&4u16.to_le_bytes());
        data.extend(headers);
        data
    }

    #[test]
    fn lists_defined_jni_functions_and_needed_libraries() {
        let data = library();
        let symbols = parse(&data).unwrap();
        assert_eq!(symbols.jni, ["Java_a_B_c"]);
        assert_eq!(symbols.needed, ["libc.so"]);
        assert!(!symbols.on_load);
        // Another machine's library is read, but is not arm64's; one cut short is refused.
        let mut x86 = data.clone();
        x86[18] = 62;
        assert_eq!(parse(&x86).unwrap().needed, ["libc.so"]);
        assert!(!arm64_header(&x86));
        assert!(parse(&data[..data.len() - 0x41]).is_none());
    }
}
