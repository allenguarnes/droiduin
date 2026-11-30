//! ELF64 little-endian x86_64 structures read by the loader: the file header, program
//! headers, the dynamic section's tags, symbols, relocation entries and the GNU / SysV
//! symbol hash tables.
//!
//! Spec references: System V gABI (ELF header, program headers, dynamic section, symbol
//! table, hash table), the x86-64 psABI §4 (relocation types), the GNU hash format
//! (`DT_GNU_HASH`, as glibc and bionic read it) and the gABI `DT_RELR` proposal.

/// `e_ident`, `e_type`, `e_machine` and friends: the 64-byte ELF64 header.
#[repr(C)]
#[derive(Clone, Copy)]
pub(crate) struct Ehdr {
    pub ident: [u8; 16],
    pub kind: u16,
    pub machine: u16,
    pub version: u32,
    pub entry: u64,
    pub phoff: u64,
    pub shoff: u64,
    pub flags: u32,
    pub ehsize: u16,
    pub phentsize: u16,
    pub phnum: u16,
    pub shentsize: u16,
    pub shnum: u16,
    pub shstrndx: u16,
}

/// A program header.
#[repr(C)]
#[derive(Clone, Copy, Debug, PartialEq)]
pub(crate) struct Phdr {
    pub kind: u32,
    pub flags: u32,
    pub offset: u64,
    pub vaddr: u64,
    pub paddr: u64,
    pub filesz: u64,
    pub memsz: u64,
    pub align: u64,
}

/// A dynamic symbol.
#[repr(C)]
#[derive(Clone, Copy)]
pub(crate) struct Sym {
    pub name: u32,
    pub info: u8,
    pub other: u8,
    pub shndx: u16,
    pub value: u64,
    pub size: u64,
}

impl Sym {
    pub fn kind(&self) -> u8 {
        self.info & 0xf
    }
    pub fn bind(&self) -> u8 {
        self.info >> 4
    }
    /// Defined, global or weak, and not a TLS symbol: what other objects may bind to.
    pub fn is_export(&self) -> bool {
        self.is_defined_global() && self.kind() != STT_TLS
    }

    /// Defined, global or weak.
    pub fn is_defined_global(&self) -> bool {
        self.shndx != SHN_UNDEF && matches!(self.bind(), STB_GLOBAL | STB_WEAK)
    }
}

/// A `DT_RELA` / `DT_JMPREL` entry.
#[repr(C)]
#[derive(Clone, Copy)]
pub(crate) struct Rela {
    pub offset: u64,
    pub info: u64,
    pub addend: i64,
}

impl Rela {
    pub fn kind(&self) -> u32 {
        self.info as u32
    }
    pub fn sym(&self) -> u32 {
        (self.info >> 32) as u32
    }
}

pub(crate) const ET_DYN: u16 = 3;
/// The host's ELF machine: libraries for another one can't run here.
#[cfg(target_arch = "x86_64")]
const EM_HOST: u16 = 62; // EM_X86_64
#[cfg(target_arch = "aarch64")]
const EM_HOST: u16 = 183; // EM_AARCH64

pub(crate) const PT_LOAD: u32 = 1;
pub(crate) const PT_DYNAMIC: u32 = 2;
pub(crate) const PT_TLS: u32 = 7;
pub(crate) const PT_GNU_EH_FRAME: u32 = 0x6474_e550;
pub(crate) const PT_GNU_RELRO: u32 = 0x6474_e552;

pub(crate) const PF_X: u32 = 1;
pub(crate) const PF_W: u32 = 2;
pub(crate) const PF_R: u32 = 4;

pub(crate) const DT_NULL: u64 = 0;
pub(crate) const DT_NEEDED: u64 = 1;
pub(crate) const DT_PLTRELSZ: u64 = 2;
pub(crate) const DT_HASH: u64 = 4;
pub(crate) const DT_STRTAB: u64 = 5;
pub(crate) const DT_SYMTAB: u64 = 6;
pub(crate) const DT_RELA: u64 = 7;
pub(crate) const DT_RELASZ: u64 = 8;
pub(crate) const DT_STRSZ: u64 = 10;
pub(crate) const DT_INIT: u64 = 12;
pub(crate) const DT_SONAME: u64 = 14;
pub(crate) const DT_REL: u64 = 17;
pub(crate) const DT_TEXTREL: u64 = 22;
pub(crate) const DT_JMPREL: u64 = 23;
pub(crate) const DT_INIT_ARRAY: u64 = 25;
pub(crate) const DT_INIT_ARRAYSZ: u64 = 27;
pub(crate) const DT_FLAGS: u64 = 30;
pub(crate) const DT_RELRSZ: u64 = 35;
pub(crate) const DT_RELR: u64 = 36;
pub(crate) const DT_ANDROID_REL: u64 = 0x6000_000f;
pub(crate) const DT_ANDROID_RELA: u64 = 0x6000_0011;
pub(crate) const DT_ANDROID_RELASZ: u64 = 0x6000_0012;
pub(crate) const DT_ANDROID_RELR: u64 = 0x6fff_e000;
pub(crate) const DT_ANDROID_RELRSZ: u64 = 0x6fff_e001;
pub(crate) const DT_GNU_HASH: u64 = 0x6fff_fef5;

pub(crate) const DF_TEXTREL: u64 = 4;

pub(crate) const SHN_UNDEF: u16 = 0;
pub(crate) const STB_GLOBAL: u8 = 1;
pub(crate) const STB_WEAK: u8 = 2;
pub(crate) const STT_TLS: u8 = 6;
pub(crate) const STT_GNU_IFUNC: u8 = 10;

// The relocations bionic's linker applies, by their generic names (`R_GENERIC_*` in bionic
// `linker/linker_relocs.h`). COPY is not among them: it is refused.
#[cfg(target_arch = "x86_64")]
mod relocs {
    pub(crate) const R_NONE: u32 = 0;
    pub(crate) const R_ABSOLUTE: u32 = 1; // R_X86_64_64
    pub(crate) const R_GLOB_DAT: u32 = 6;
    pub(crate) const R_JUMP_SLOT: u32 = 7;
    pub(crate) const R_RELATIVE: u32 = 8;
    pub(crate) const R_TLS_DTPMOD: u32 = 16; // R_X86_64_DTPMOD64
    pub(crate) const R_TLS_DTPREL: u32 = 17; // R_X86_64_DTPOFF64
    pub(crate) const R_TLS_TPREL: u32 = 18; // R_X86_64_TPOFF64
    pub(crate) const R_TLSDESC: u32 = 36;
    pub(crate) const R_IRELATIVE: u32 = 37;
}
#[cfg(target_arch = "aarch64")]
mod relocs {
    pub(crate) const R_NONE: u32 = 0;
    pub(crate) const R_ABSOLUTE: u32 = 257; // R_AARCH64_ABS64
    pub(crate) const R_GLOB_DAT: u32 = 1025;
    pub(crate) const R_JUMP_SLOT: u32 = 1026;
    pub(crate) const R_RELATIVE: u32 = 1027;
    pub(crate) const R_TLS_DTPMOD: u32 = 1028;
    pub(crate) const R_TLS_DTPREL: u32 = 1029;
    pub(crate) const R_TLS_TPREL: u32 = 1030;
    pub(crate) const R_TLSDESC: u32 = 1031;
    pub(crate) const R_IRELATIVE: u32 = 1032;
}
pub(crate) use relocs::*;

/// Reads `T` at byte offset `at` of `bytes`, if it fits.
pub(crate) fn read<T: Copy>(bytes: &[u8], at: usize) -> Option<T> {
    let end = at.checked_add(size_of::<T>())?;
    let src = bytes.get(at..end)?;
    // SAFETY: `src` is exactly `size_of::<T>()` readable bytes and `T` is a plain-data
    // `repr(C)` struct or integer for which every bit pattern is valid; read_unaligned
    // has no alignment requirement.
    Some(unsafe { src.as_ptr().cast::<T>().read_unaligned() })
}

/// Checks the header of a shared object for the host's machine and returns it with its
/// program headers.
pub(crate) fn parse_headers(bytes: &[u8]) -> Result<(Ehdr, Vec<Phdr>), String> {
    let eh: Ehdr = read(bytes, 0).ok_or("too short for an ELF header")?;
    if &eh.ident[..4] != b"\x7fELF" {
        return Err("not an ELF file".into());
    }
    if eh.ident[4] != 2 || eh.ident[5] != 1 {
        return Err("not a 64-bit little-endian ELF file".into());
    }
    if eh.machine != EM_HOST {
        return Err(format!(
            "built for machine {} (not {}: {})",
            eh.machine,
            crate::device::ABI,
            if cfg!(target_arch = "x86_64") {
                "an ARM-only library?"
            } else {
                "an x86-only library?"
            }
        ));
    }
    if eh.kind != ET_DYN {
        return Err("not a shared object".into());
    }
    if eh.phentsize as usize != size_of::<Phdr>() {
        return Err("unexpected program header size".into());
    }
    let phdrs = (0..eh.phnum as usize)
        .map(|i| read::<Phdr>(bytes, eh.phoff as usize + i * size_of::<Phdr>()))
        .collect::<Option<Vec<_>>>()
        .ok_or("program headers past the end of the file")?;
    Ok((eh, phdrs))
}

/// The SysV ELF hash of a symbol name (`DT_HASH`).
pub(crate) fn sysv_hash(name: &[u8]) -> u32 {
    let mut h: u32 = 0;
    for &c in name {
        h = (h << 4).wrapping_add(c as u32);
        let g = h & 0xf000_0000;
        h ^= g >> 24;
        h &= !g;
    }
    h
}

/// The GNU hash (djb2) of a symbol name (`DT_GNU_HASH`).
pub(crate) fn gnu_hash(name: &[u8]) -> u32 {
    name.iter()
        .fold(5381u32, |h, &c| h.wrapping_mul(33).wrapping_add(c as u32))
}

/// Calls `f` with each address a `DT_RELR` table (`words`) relocates, relative to the
/// load bias: an even word is an address, an odd word a bitmap of the following 63 words.
pub(crate) fn relr_offsets(words: &[u64], mut f: impl FnMut(u64)) {
    let mut next = 0u64;
    for &w in words {
        if w & 1 == 0 {
            f(w);
            next = w + 8;
        } else {
            let mut bits = w >> 1;
            let mut at = next;
            while bits != 0 {
                if bits & 1 != 0 {
                    f(at);
                }
                bits >>= 1;
                at += 8;
            }
            next += 63 * 8;
        }
    }
}

/// Decodes Android's packed relocations (`DT_ANDROID_RELA`, "APS2" then SLEB128 groups of
/// relocations sharing an offset delta, info or addend), as bionic's
/// `packed_reloc_iterator` does.
pub(crate) fn unpack_aps2(bytes: &[u8]) -> Result<Vec<Rela>, String> {
    const BY_INFO: i64 = 1;
    const BY_OFFSET_DELTA: i64 = 2;
    const BY_ADDEND: i64 = 4;
    const HAS_ADDEND: i64 = 8;
    let mut data = bytes
        .strip_prefix(b"APS2")
        .ok_or("packed relocations without APS2 magic")?;
    let mut next = || -> Result<i64, String> {
        let (mut v, mut shift) = (0i64, 0);
        loop {
            let (&b, rest) = data.split_first().ok_or("truncated packed relocations")?;
            data = rest;
            v |= ((b & 0x7f) as i64) << shift;
            shift += 7;
            if b & 0x80 == 0 {
                if shift < 64 && b & 0x40 != 0 {
                    v |= -1i64 << shift;
                }
                return Ok(v);
            }
            if shift >= 64 {
                return Err("bad SLEB128 in packed relocations".into());
            }
        }
    };
    let count = next()?;
    let mut r = Rela {
        offset: next()? as u64,
        info: 0,
        addend: 0,
    };
    let mut out = Vec::with_capacity(count.clamp(0, 1 << 20) as usize);
    while (out.len() as i64) < count {
        let size = next()?;
        let flags = next()?;
        let delta = if flags & BY_OFFSET_DELTA != 0 {
            next()?
        } else {
            0
        };
        if flags & BY_INFO != 0 {
            r.info = next()? as u64;
        }
        if flags & HAS_ADDEND != 0 && flags & BY_ADDEND != 0 {
            r.addend = r.addend.wrapping_add(next()?);
        } else if flags & HAS_ADDEND == 0 {
            r.addend = 0;
        }
        for _ in 0..size {
            let d = if flags & BY_OFFSET_DELTA != 0 {
                delta
            } else {
                next()?
            };
            r.offset = r.offset.wrapping_add(d as u64);
            if flags & BY_INFO == 0 {
                r.info = next()? as u64;
            }
            if flags & HAS_ADDEND != 0 && flags & BY_ADDEND == 0 {
                r.addend = r.addend.wrapping_add(next()?);
            }
            out.push(r);
        }
    }
    Ok(out)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hashes_match_the_reference_values() {
        // Values from the gABI and the GNU hash write-ups.
        assert_eq!(sysv_hash(b""), 0);
        assert_eq!(sysv_hash(b"printf"), 0x077905a6);
        assert_eq!(gnu_hash(b""), 0x0000_1505);
        assert_eq!(gnu_hash(b"printf"), 0x156b_2bb8);
    }

    #[test]
    fn relr_decodes_addresses_and_bitmaps() {
        let mut got = Vec::new();
        // 0x1000, then bits 0 and 2 of the bitmap: 0x1008 and 0x1018; then 0x2000.
        relr_offsets(&[0x1000, (0b101 << 1) | 1, 0x2000], |a| got.push(a));
        assert_eq!(got, [0x1000, 0x1008, 0x1018, 0x2000]);
    }

    #[test]
    fn unpacks_aps2_groups() {
        // 3 relocations from offset 0x1000: a group of 2 RELATIVE (info 8) with offset
        // delta 8 and addends +0x10, +0x20 each; then 1 JUMP_SLOT (sym 1) at +0x100.
        let mut b = b"APS2".to_vec();
        b.extend_from_slice(&[3, 0x80, 0x20]); // count 3, offset 0x1000
        b.extend_from_slice(&[2, 1 | 2 | 8, 8, 8]); // size 2, by info+delta, has addend; delta 8, info 8
        b.extend_from_slice(&[0x10, 0x10]); // addend deltas
        b.extend_from_slice(&[1, 1]); // size 1, by info, no addend
        let info = (1u64 << 32) | 7;
        let mut enc = Vec::new();
        let mut v = info;
        loop {
            let byte = (v & 0x7f) as u8;
            v >>= 7;
            if v == 0 && byte & 0x40 == 0 {
                enc.push(byte);
                break;
            }
            enc.push(byte | 0x80);
        }
        b.extend_from_slice(&enc);
        b.extend_from_slice(&[0x80, 0x02]); // offset delta 0x100
        let r = unpack_aps2(&b).unwrap();
        let got: Vec<(u64, u64, i64)> = r.iter().map(|r| (r.offset, r.info, r.addend)).collect();
        assert_eq!(
            got,
            [(0x1008, 8, 0x10), (0x1010, 8, 0x20), (0x1110, info, 0)]
        );
    }

    #[test]
    fn rejects_other_machines_objects() {
        let mut eh = [0u8; 64];
        eh[..4].copy_from_slice(b"\x7fELF");
        eh[4] = 2;
        eh[5] = 1;
        eh[16] = ET_DYN as u8;
        if cfg!(target_arch = "x86_64") {
            eh[18] = 183; // EM_AARCH64
            assert!(parse_headers(&eh).err().unwrap().contains("ARM"));
        } else {
            eh[18] = 62; // EM_X86_64
            assert!(parse_headers(&eh).err().unwrap().contains("x86"));
        }
        assert_eq!(
            parse_headers(b"nope").err().unwrap(),
            "too short for an ELF header"
        );
    }
}
