//! What the launcher reads of an arm64 library file itself: whether it is one, its exported
//! `Java_*` functions' names and the libraries it needs (and of a library of the device's ABI
//! at install: what it needs, for `crate::native_libs::plan`). The guest linker maps and links the
//! file; this only lists names, read as the linker reads them: through the program headers
//! (`PT_DYNAMIC`, its `DT_NEEDED`, `DT_STRTAB`, `DT_SYMTAB` and hash table, at file offsets
//! found through the `PT_LOAD` segments), never the section headers, which a linker ignores
//! and packed libraries garble. Nothing is mapped or trusted beyond bounds-checked reads.
//!
//! Spec: ELF-64 object file format (header, program headers, dynamic section, `Elf64_Sym`,
//! SysV hash table) and the GNU hash format (`DT_GNU_HASH`).

use std::{
    fs::File,
    io::{self, Read as _},
    path::Path,
};

use crate::ndk::elf::{
    DT_GNU_HASH, DT_HASH, DT_NEEDED, DT_NULL, DT_STRSZ, DT_STRTAB, DT_SYMTAB, Ehdr, PT_DYNAMIC,
    PT_LOAD, Phdr, Sym, read as at,
};

const EM_AARCH64: u16 = 183;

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
    (data.get(..6)? == [0x7f, b'E', b'L', b'F', 2, 1]).then_some(())?;
    let eh: Ehdr = at(data, 0)?;
    (eh.phentsize as usize == size_of::<Phdr>()).then_some(())?;
    let phdrs = (0..eh.phnum as usize)
        .map(|i| {
            at::<Phdr>(
                data,
                (eh.phoff as usize).checked_add(i * size_of::<Phdr>())?,
            )
        })
        .collect::<Option<Vec<_>>>()?;
    // The file offset of `len` bytes at address `vaddr`, in the file part of a segment.
    let offset = |vaddr: u64, len: u64| {
        let load = phdrs.iter().find(|p| {
            p.kind == PT_LOAD
                && vaddr >= p.vaddr
                && vaddr
                    .checked_add(len)
                    .is_some_and(|end| end <= p.vaddr + p.filesz)
        })?;
        usize::try_from(load.offset.checked_add(vaddr - load.vaddr)?).ok()
    };
    let dynamic = phdrs.iter().find(|p| p.kind == PT_DYNAMIC)?;
    let (mut needed, mut strtab, mut strsz, mut symtab, mut hash, mut gnu_hash) =
        (Vec::new(), None, 0, None, None, None);
    for i in 0..(dynamic.filesz / 16) as usize {
        let entry = (dynamic.offset as usize).checked_add(i * 16)?;
        let (tag, value): (u64, u64) = (at(data, entry)?, at(data, entry + 8)?);
        match tag {
            DT_NULL => break,
            DT_NEEDED => needed.push(value),
            DT_STRTAB => strtab = Some(value),
            DT_STRSZ => strsz = value,
            DT_SYMTAB => symtab = Some(value),
            DT_HASH => hash = Some(value),
            DT_GNU_HASH => gnu_hash = Some(value),
            _ => {}
        }
    }
    let table = data.get(offset(strtab?, strsz)?..)?.get(..strsz as usize)?;
    // The NUL-terminated string at `name` of the string table.
    let string = |name: u64| {
        let rest = table.get(usize::try_from(name).ok()?..)?;
        let end = rest.iter().position(|&b| b == 0)?;
        std::str::from_utf8(&rest[..end]).ok()
    };
    let mut symbols = Symbols {
        jni: Vec::new(),
        on_load: false,
        needed: needed
            .into_iter()
            .map(|n| string(n).map(str::to_owned))
            .collect::<Option<_>>()?,
    };
    let symtab = symtab?;
    let count = match (gnu_hash, hash) {
        (Some(h), _) => gnu_symbol_count(data, offset(h, 16)?)?,
        (None, Some(h)) => at::<u32>(data, offset(h, 8)? + 4)? as usize,
        (None, None) => return None,
    };
    let syms = offset(symtab, (count * size_of::<Sym>()) as u64)?;
    for i in 0..count {
        let sym: Sym = at(data, syms + i * size_of::<Sym>())?;
        if sym.is_defined_global()
            && let Some(name) = string(sym.name.into())
        {
            symbols.on_load |= name == "JNI_OnLoad";
            if name.starts_with("Java_") {
                symbols.jni.push(name.to_owned());
            }
        }
    }
    Some(symbols)
}

/// The number of symbols of the table a GNU hash table at file offset `h` indexes: one past
/// the last chain's end (the table has no count of its own).
fn gnu_symbol_count(data: &[u8], h: usize) -> Option<usize> {
    let (nbuckets, symoffset, bloom_size) = (
        at::<u32>(data, h)? as usize,
        at::<u32>(data, h + 4)? as usize,
        at::<u32>(data, h + 8)? as usize,
    );
    let buckets = h.checked_add(16)?.checked_add(bloom_size.checked_mul(8)?)?;
    let chain = buckets.checked_add(nbuckets.checked_mul(4)?)?;
    let mut last = 0;
    for b in 0..nbuckets {
        last = last.max(at::<u32>(data, buckets + b * 4)? as usize);
    }
    if last < symoffset {
        return Some(symoffset);
    }
    while at::<u32>(data, chain.checked_add((last - symoffset).checked_mul(4)?)?)? & 1 == 0 {
        last += 1;
    }
    Some(last + 1)
}

#[cfg(test)]
mod tests {
    use super::*;

    /// A minimal arm64 library as a linker sees it: one `PT_LOAD` of the whole file and a
    /// `PT_DYNAMIC` naming the string table, the symbol table (one undefined `Java_` import,
    /// one defined `Java_a_B_c`, one defined `other`), its hash table (`gnu`: a GNU one, else
    /// SysV) and a needed `libc.so`. Its section headers are garbage, as in packed libraries.
    fn library(gnu: bool) -> Vec<u8> {
        let strtab = b"\0Java_a_B_c\0other\0libc.so\0Java_x\0";
        let sym = |name: u32, shndx: u16| {
            let mut s = name.to_le_bytes().to_vec();
            s.extend([0x12, 0]);
            s.extend(shndx.to_le_bytes());
            s.extend([0u8; 16]);
            s
        };
        let words = |w: &[u32]| w.iter().flat_map(|w| w.to_le_bytes()).collect::<Vec<_>>();
        let dynsym = [sym(0, 0), sym(26, 0), sym(1, 1), sym(12, 1)].concat();
        // GNU: 1 bucket, symoffset 2, 1 bloom word (all set), bucket -> 2, chain 2, 3 (end).
        // SysV: nbucket 1, nchain 4, the bucket, the chains.
        let (hash_tag, hash) = if gnu {
            let mut h = words(&[1, 2, 1, 0]);
            h.extend(u64::MAX.to_le_bytes());
            h.extend(words(&[2, 0, 1]));
            (DT_GNU_HASH, h)
        } else {
            (DT_HASH, words(&[1, 4, 3, 0, 0, 2, 0]))
        };
        let base = 0x40 + 2 * 56;
        let at_strtab = base;
        let at_dynsym = at_strtab + strtab.len();
        let at_hash = at_dynsym + dynsym.len();
        let at_dynamic = at_hash + hash.len();
        let dynamic = [
            DT_NEEDED,
            18,
            DT_STRTAB,
            at_strtab as u64,
            DT_STRSZ,
            strtab.len() as u64,
            DT_SYMTAB,
            at_dynsym as u64,
            hash_tag,
            at_hash as u64,
            DT_NULL,
            0,
        ]
        .map(u64::to_le_bytes)
        .concat();
        let size = (at_dynamic + dynamic.len()) as u64;
        let phdr = |kind: u32, offset: u64, filesz: u64| {
            let mut p = kind.to_le_bytes().to_vec();
            p.extend(5u32.to_le_bytes());
            p.extend(
                [offset, offset, offset, filesz, filesz, 8]
                    .map(u64::to_le_bytes)
                    .concat(),
            );
            p
        };
        let mut data = vec![0u8; 0x40];
        data[..6].copy_from_slice(&[0x7f, b'E', b'L', b'F', 2, 1]);
        data[18..20].copy_from_slice(&EM_AARCH64.to_le_bytes());
        data[0x20..0x28].copy_from_slice(&0x40u64.to_le_bytes()); // e_phoff
        data[0x28..0x30].copy_from_slice(&u64::MAX.to_le_bytes()); // e_shoff: garbage
        data[0x36..0x38].copy_from_slice(&56u16.to_le_bytes());
        data[0x38..0x3a].copy_from_slice(&2u16.to_le_bytes());
        data.extend(phdr(PT_LOAD, 0, size));
        data.extend(phdr(PT_DYNAMIC, at_dynamic as u64, dynamic.len() as u64));
        data.extend(strtab);
        data.extend(dynsym);
        data.extend(hash);
        data.extend(dynamic);
        data
    }

    #[test]
    fn lists_defined_jni_functions_and_needed_libraries() {
        for gnu in [false, true] {
            let data = library(gnu);
            let symbols = parse(&data).unwrap();
            assert_eq!(symbols.jni, ["Java_a_B_c"], "gnu hash: {gnu}");
            assert_eq!(symbols.needed, ["libc.so"]);
            assert!(!symbols.on_load);
            // Another machine's library is read, but is not arm64's; one cut short is refused.
            let mut x86 = data.clone();
            x86[18] = 62;
            assert_eq!(parse(&x86).unwrap().needed, ["libc.so"]);
            assert!(!arm64_header(&x86));
            assert!(parse(&data[..data.len() - 8]).is_none());
        }
    }
}
