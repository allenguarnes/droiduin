//! One loaded shared object: mapping its `PT_LOAD` segments, reading its dynamic section,
//! looking up its exported symbols (GNU or SysV hash), applying its relocations and running
//! its initializers.
//!
//! A `PT_TLS` segment's template is registered with [`tls`] (dynamic TLS; see there).
//!
//! Segments are mapped from the file at their final protection, except writable ones
//! (data, GOT, RELRO), which are mapped read-write; after relocation the `PT_GNU_RELRO`
//! range becomes read-only. No mapping is ever writable and executable at once, and text
//! relocations (`DT_TEXTREL`) are refused, as bionic refuses them since API 23.
//!
//! Spec references: System V gABI ch. 5 (program loading, dynamic linking), x86-64 psABI
//! §4.4 / AArch64 ELF ABI §5.7 (relocations), bionic `linker_phdr.cpp` / `linker.cpp`
//! (Android's behavior: `DT_ANDROID_RELR`, init order, refusal of text relocations).

use std::{
    ffi::{CStr, CString},
    fs::File,
    os::{
        fd::AsRawFd,
        unix::fs::{FileExt, MetadataExt},
    },
    path::{Path, PathBuf},
    ptr,
    sync::OnceLock,
};

use super::elf::*;
use super::shim::SystemLib;
use super::tls::{self, TlsIndex};

/// Binds a named TLS symbol: the defining library's module id and the symbol's offset.
pub(crate) type TlsResolver<'a> = dyn FnMut(&[u8]) -> Option<(usize, u64)> + 'a;

/// A dependency of a library, in its lookup scope.
#[derive(Clone, Copy)]
pub(crate) enum Scope {
    /// An app library we loaded.
    Lib(&'static Library),
    /// A bionic system library (`libc.so`, `liblog.so`, ...): the shim.
    System(&'static SystemLib),
}

/// Address space the caller reserved for a library (`android_dlopen_ext` with
/// `ANDROID_DLEXT_RESERVED_ADDRESS`): the library is mapped at its start, and fails to load
/// when it needs more; with `hint` (`ANDROID_DLEXT_RESERVED_ADDRESS_HINT`) it then goes
/// wherever the kernel maps it.
#[derive(Clone, Copy)]
pub(crate) struct Reservation {
    pub addr: usize,
    pub size: usize,
    pub hint: bool,
}

/// A shared object mapped into the process. Never unmapped (`dlclose` is a no-op, as for
/// most libraries on Android), so `&'static` references to it stay valid.
pub(crate) struct Library {
    pub path: PathBuf,
    /// `path` as a C string, for `dl_iterate_phdr` and `dladdr`.
    pub c_path: CString,
    /// `DT_SONAME`, else the file name: what other libraries' `DT_NEEDED` match.
    pub soname: String,
    pub file_name: String,
    /// Load bias: the run-time address of virtual address 0.
    pub bias: usize,
    /// Run-time address of the entry point (`e_entry`; `bias` when there is none).
    pub entry: usize,
    map_start: usize,
    map_len: usize,
    /// Mapped into a [`Reservation`] of the caller's, which stays the caller's.
    in_reservation: bool,
    pub phdrs: Box<[Phdr]>,
    symtab: usize,
    strtab: usize,
    strsz: usize,
    gnu_hash: usize,
    sysv_hash: usize,
    pub needed: Vec<String>,
    init: usize,
    init_array: (usize, usize),
    rela: (usize, usize),
    jmprel: (usize, usize),
    relr: (usize, usize),
    /// `DT_ANDROID_RELA`: packed relocations (address, size).
    android_rela: (usize, usize),
    /// The direct dependencies, resolved after mapping.
    pub deps: OnceLock<Vec<Scope>>,
    /// The `PT_TLS` module id ([`tls`]), 0 without one.
    pub tls_module: usize,
    /// The file's device and inode and the ELF's offset in it: what bionic recognizes a
    /// library loaded again by (`android_dlopen_ext` from a descriptor).
    pub file_id: (u64, u64, u64),
}

// SAFETY: the raw addresses point into this library's own mapping, which is immutable once
// relocation is done (before the library is shared) and is never unmapped.
unsafe impl Sync for Library {}
// SAFETY: as above; nothing in it is tied to the thread that loaded it.
unsafe impl Send for Library {}

const PAGE: usize = 4096;

fn page_down(a: usize) -> usize {
    a & !(PAGE - 1)
}

fn page_up(a: usize) -> usize {
    (a + PAGE - 1) & !(PAGE - 1)
}

fn prot(flags: u32) -> i32 {
    let mut p = 0;
    if flags & PF_R != 0 {
        p |= libc::PROT_READ;
    }
    if flags & PF_W != 0 {
        p |= libc::PROT_WRITE;
    }
    if flags & PF_X != 0 {
        p |= libc::PROT_EXEC;
    }
    p
}

impl Library {
    /// Maps `path` and reads its dynamic section. Relocation is a separate step
    /// ([`Library::relocate`]), once its dependencies are mapped.
    pub fn map(path: &Path) -> Result<Library, String> {
        Self::map_in(path, None)
    }

    /// [`Library::map`], into the caller's reservation `at` if any.
    pub fn map_in(path: &Path, at: Option<Reservation>) -> Result<Library, String> {
        let file = File::open(path).map_err(|e| e.to_string())?;
        let name = path.file_name().map(|n| n.to_string_lossy().into_owned());
        Self::map_file(&file, 0, path, name.unwrap_or_default(), at)
    }

    /// Maps the ELF file at page-aligned `offset` in `file` (straight from the file, no copy),
    /// known as `path` (for `dladdr`) and `file_name` (what `DT_NEEDED` entries match besides
    /// its `DT_SONAME`), into the caller's reservation `at` if any.
    pub fn map_file(
        file: &File,
        offset: u64,
        path: &Path,
        file_name: String,
        at: Option<Reservation>,
    ) -> Result<Library, String> {
        if !offset.is_multiple_of(PAGE as u64) {
            return Err(format!("file offset {offset} is not page-aligned"));
        }
        #[cfg(target_arch = "aarch64")]
        {
            static SLOTS: OnceLock<Result<(), String>> = OnceLock::new();
            SLOTS.get_or_init(super::tls::check_slots).clone()?;
        }
        let meta = file.metadata().map_err(|e| e.to_string())?;
        let mut head = vec![0u8; size_of::<Ehdr>()];
        file.read_exact_at(&mut head, offset)
            .map_err(|_| "too short for an ELF header")?;
        let eh: Ehdr = read(&head, 0).ok_or("too short for an ELF header")?;
        if eh.phoff > 1 << 20 {
            return Err("program headers too far into the file".into());
        }
        head.resize(eh.phoff as usize + eh.phnum as usize * size_of::<Phdr>(), 0);
        file.read_exact_at(&mut head, offset)
            .map_err(|_| "program headers past the end of the file")?;
        let (eh, phdrs) = parse_headers(&head)?;
        let loads: Vec<&Phdr> = phdrs.iter().filter(|p| p.kind == PT_LOAD).collect();
        if loads.is_empty() {
            return Err("no loadable segments".into());
        }
        if loads.iter().any(|p| p.flags & (PF_W | PF_X) == PF_W | PF_X) {
            return Err("has a writable and executable segment".into());
        }
        let lo = page_down(loads.iter().map(|p| p.vaddr as usize).min().unwrap());
        let hi = page_up(
            loads
                .iter()
                .map(|p| (p.vaddr + p.memsz) as usize)
                .max()
                .unwrap(),
        );
        let map_len = hi - lo;
        // As bionic's `ElfReader::ReserveAddressSpace`.
        let in_reservation = match at {
            Some(r) if map_len <= r.size => true,
            Some(r) if !r.hint => {
                return Err(format!(
                    "reserved address space {} smaller than {map_len} bytes needed",
                    r.size
                ));
            }
            _ => false,
        };
        let map_start = match at {
            Some(r) if in_reservation => r.addr,
            _ => {
                // SAFETY: a fresh anonymous PROT_NONE reservation; nothing else refers to it.
                let reserve = unsafe {
                    libc::mmap(
                        ptr::null_mut(),
                        map_len,
                        libc::PROT_NONE,
                        libc::MAP_PRIVATE | libc::MAP_ANONYMOUS,
                        -1,
                        0,
                    )
                };
                if reserve == libc::MAP_FAILED {
                    return Err(format!("reserving {map_len} bytes failed"));
                }
                reserve as usize
            }
        };
        let bias = map_start - lo;
        let unmap = || release(map_start, map_len, in_reservation);
        for p in &loads {
            if let Err(e) = map_segment(file, offset, p, bias) {
                unmap();
                return Err(e);
            }
        }
        let mut lib = Library {
            path: path.to_owned(),
            c_path: CString::new(path.as_os_str().as_encoded_bytes()).unwrap_or_default(),
            soname: file_name.clone(),
            file_name,
            bias,
            entry: bias + eh.entry as usize,
            map_start,
            map_len,
            in_reservation,
            phdrs: phdrs.into_boxed_slice(),
            symtab: 0,
            strtab: 0,
            strsz: 0,
            gnu_hash: 0,
            sysv_hash: 0,
            needed: Vec::new(),
            init: 0,
            init_array: (0, 0),
            rela: (0, 0),
            jmprel: (0, 0),
            relr: (0, 0),
            android_rela: (0, 0),
            deps: OnceLock::new(),
            tls_module: 0,
            file_id: (meta.dev(), meta.ino(), offset),
        };
        let tls = lib.phdrs.iter().find(|p| p.kind == PT_TLS).map(|p| {
            tls::register(
                bias + p.vaddr as usize,
                p.filesz as usize,
                p.memsz as usize,
                p.align as usize,
            )
        });
        match tls.transpose().and_then(|m| {
            lib.tls_module = m.unwrap_or(0);
            lib.read_dynamic()
        }) {
            Ok(()) => Ok(lib),
            Err(e) => {
                unmap();
                Err(e)
            }
        }
    }

    /// Fills the fields that come from `PT_DYNAMIC`.
    fn read_dynamic(&mut self) -> Result<(), String> {
        let dynamic = self
            .phdrs
            .iter()
            .find(|p| p.kind == PT_DYNAMIC)
            .ok_or("no dynamic section")?;
        let mut at = self.bias + dynamic.vaddr as usize;
        let mut needed = Vec::new();
        let mut soname = None;
        let (mut init_array_sz, mut rela_sz, mut jmprel_sz, mut relr_sz) = (0, 0, 0, 0);
        loop {
            // SAFETY: `at` walks the mapped PT_DYNAMIC array of (tag, value) pairs, which
            // ends with DT_NULL.
            let (tag, val) = unsafe { (*(at as *const u64), *((at + 8) as *const u64)) };
            at += 16;
            let addr = self.bias + val as usize;
            match tag {
                DT_NULL => break,
                DT_NEEDED => needed.push(val as usize),
                DT_SONAME => soname = Some(val as usize),
                DT_STRTAB => self.strtab = addr,
                DT_STRSZ => self.strsz = val as usize,
                DT_SYMTAB => self.symtab = addr,
                DT_GNU_HASH => self.gnu_hash = addr,
                DT_HASH => self.sysv_hash = addr,
                DT_INIT => self.init = addr,
                DT_INIT_ARRAY => self.init_array.0 = addr,
                DT_INIT_ARRAYSZ => init_array_sz = val as usize,
                DT_RELA => self.rela.0 = addr,
                DT_RELASZ => rela_sz = val as usize,
                DT_JMPREL => self.jmprel.0 = addr,
                DT_PLTRELSZ => jmprel_sz = val as usize,
                DT_RELR | DT_ANDROID_RELR => self.relr.0 = addr,
                DT_RELRSZ | DT_ANDROID_RELRSZ => relr_sz = val as usize,
                DT_TEXTREL => return Err("has text relocations".into()),
                DT_FLAGS if val & DF_TEXTREL != 0 => {
                    return Err("has text relocations".into());
                }
                DT_REL => return Err("has REL relocations (64-bit Android uses RELA)".into()),
                DT_ANDROID_RELA => self.android_rela.0 = addr,
                DT_ANDROID_RELASZ => self.android_rela.1 = val as usize,
                DT_ANDROID_REL => return Err("has packed REL relocations".into()),
                _ => {}
            }
        }
        if self.strtab == 0 || self.symtab == 0 || (self.gnu_hash == 0 && self.sysv_hash == 0) {
            return Err("dynamic section lacks a symbol table or hash table".into());
        }
        self.init_array.1 = init_array_sz / 8;
        self.rela.1 = rela_sz / size_of::<Rela>();
        self.jmprel.1 = jmprel_sz / size_of::<Rela>();
        self.relr.1 = relr_sz / 8;
        self.needed = needed
            .into_iter()
            .map(|o| self.str_at(o).to_string_lossy().into_owned())
            .collect();
        if let Some(o) = soname {
            self.soname = self.str_at(o).to_string_lossy().into_owned();
        }
        Ok(())
    }

    /// The string at `offset` in the dynamic string table.
    fn str_at(&self, offset: usize) -> &CStr {
        if offset >= self.strsz {
            return c"";
        }
        // SAFETY: the string table is mapped and its strings are NUL-terminated within it.
        unsafe { CStr::from_ptr((self.strtab + offset) as *const _) }
    }

    fn sym(&self, index: usize) -> &Sym {
        // SAFETY: `index` comes from this library's hash chains or relocations, which index
        // its mapped symbol table.
        unsafe { &*((self.symtab as *const Sym).add(index)) }
    }

    pub fn sym_name(&self, sym: &Sym) -> &[u8] {
        self.str_at(sym.name as usize).to_bytes()
    }

    /// The exported definition of `name` (hashes precomputed by the caller).
    pub fn find(&self, name: &[u8], gnu: u32, sysv: u32) -> Option<&Sym> {
        self.find_where(name, gnu, sysv, false)
    }

    /// The exported TLS definition of `name`.
    pub fn find_tls(&self, name: &[u8], gnu: u32, sysv: u32) -> Option<&Sym> {
        self.find_where(name, gnu, sysv, true)
    }

    fn find_where(&self, name: &[u8], gnu: u32, sysv: u32, tls: bool) -> Option<&Sym> {
        let wanted = |s: &Sym| s.is_defined_global() && (s.kind() == STT_TLS) == tls;
        if self.gnu_hash != 0 {
            return self.find_gnu(name, gnu, wanted);
        }
        // SAFETY: the SysV hash table is mapped: nbucket, nchain, buckets, chains (u32).
        unsafe {
            let h = self.sysv_hash as *const u32;
            let nbucket = *h as usize;
            let buckets = h.add(2);
            let chains = buckets.add(nbucket);
            let mut i = *buckets.add(sysv as usize % nbucket) as usize;
            while i != 0 {
                let s = self.sym(i);
                if wanted(s) && self.sym_name(s) == name {
                    return Some(s);
                }
                i = *chains.add(i) as usize;
            }
        }
        None
    }

    fn find_gnu(&self, name: &[u8], hash: u32, wanted: impl Fn(&Sym) -> bool) -> Option<&Sym> {
        // SAFETY: the GNU hash table is mapped: a 4-word header, the bloom filter (u64
        // words), the buckets and the hash chain (u32), as the static linker wrote them.
        unsafe {
            let h = self.gnu_hash as *const u32;
            let (nbuckets, symoffset, bloom_size, shift) =
                (*h as usize, *h.add(1), *h.add(2) as usize, *h.add(3));
            let bloom = h.add(4) as *const u64;
            let word = *bloom.add((hash as usize / 64) % bloom_size);
            let mask = (1u64 << (hash % 64)) | (1u64 << ((hash >> shift) % 64));
            if word & mask != mask {
                return None;
            }
            let buckets = bloom.add(bloom_size) as *const u32;
            let chain = buckets.add(nbuckets);
            let mut i = *buckets.add(hash as usize % nbuckets);
            if i == 0 {
                return None;
            }
            loop {
                let h2 = *chain.add((i - symoffset) as usize);
                if (h2 | 1) == (hash | 1) {
                    let s = self.sym(i as usize);
                    if wanted(s) && self.sym_name(s) == name {
                        return Some(s);
                    }
                }
                if h2 & 1 != 0 {
                    return None;
                }
                i += 1;
            }
        }
    }

    /// The number of dynamic symbols.
    fn sym_count(&self) -> usize {
        // SAFETY: as in `find` / `find_gnu`: the hash tables are mapped.
        unsafe {
            if self.sysv_hash != 0 {
                return *(self.sysv_hash as *const u32).add(1) as usize;
            }
            let h = self.gnu_hash as *const u32;
            let (nbuckets, symoffset, bloom_size) = (*h as usize, *h.add(1), *h.add(2) as usize);
            let buckets = (h.add(4) as *const u64).add(bloom_size) as *const u32;
            let chain = buckets.add(nbuckets);
            let last = (0..nbuckets).map(|b| *buckets.add(b)).max().unwrap_or(0);
            if last < symoffset {
                return symoffset as usize;
            }
            let mut i = last;
            while *chain.add((i - symoffset) as usize) & 1 == 0 {
                i += 1;
            }
            i as usize + 1
        }
    }

    /// Every exported symbol, as (name, address).
    pub fn exports(&self) -> impl Iterator<Item = (&[u8], usize)> {
        (1..self.sym_count()).filter_map(move |i| {
            let s = self.sym(i);
            s.is_export()
                .then(|| (self.sym_name(s), self.bias + s.value as usize))
        })
    }

    /// Every undefined non-weak symbol this library imports by name (the scan's input).
    #[cfg(test)]
    pub fn imports(&self) -> impl Iterator<Item = &[u8]> {
        (1..self.sym_count()).filter_map(move |i| {
            let s = self.sym(i);
            (s.shndx == SHN_UNDEF && s.bind() == STB_GLOBAL).then(|| self.sym_name(s))
        })
    }

    /// The symbol whose range holds `addr` (or the nearest one below it), for `dladdr`.
    pub fn symbol_at(&self, addr: usize) -> Option<(&CStr, usize)> {
        let mut best: Option<(&Sym, usize)> = None;
        for i in 1..self.sym_count() {
            let s = self.sym(i);
            if s.shndx == SHN_UNDEF || s.value == 0 {
                continue;
            }
            let start = self.bias + s.value as usize;
            if start <= addr && best.is_none_or(|(_, b)| start > b) {
                best = Some((s, start));
            }
        }
        best.map(|(s, start)| (self.str_at(s.name as usize), start))
    }

    pub fn contains(&self, addr: usize) -> bool {
        (self.map_start..self.map_start + self.map_len).contains(&addr)
    }

    /// The address of an exported symbol's value, calling the resolver of an IFUNC.
    pub fn sym_addr(&self, s: &Sym) -> usize {
        let a = self.bias + s.value as usize;
        if s.kind() == STT_GNU_IFUNC {
            // SAFETY: an IFUNC symbol's value is its resolver, a function with no
            // arguments returning the implementation's address.
            unsafe { std::mem::transmute::<usize, extern "C" fn() -> usize>(a)() }
        } else {
            a
        }
    }

    /// Applies the relocations, binding named symbols with `resolve` (TLS ones with
    /// `resolve_tls`), then makes RELRO read-only. Returns every symbol that could not be
    /// bound.
    pub fn relocate(
        &self,
        resolve: &mut dyn FnMut(&[u8]) -> Option<usize>,
        resolve_tls: &mut TlsResolver,
    ) -> Result<(), String> {
        let b = self.bias;
        let mut missing: Vec<String> = Vec::new();
        if self.relr.0 != 0 {
            // SAFETY: DT_RELR..DT_RELRSZ is a mapped array of u64 words.
            let words =
                unsafe { std::slice::from_raw_parts(self.relr.0 as *const u64, self.relr.1) };
            relr_offsets(words, |off| {
                let slot = (b + off as usize) as *mut usize;
                // SAFETY: RELR entries name word-sized slots in this library's writable
                // (or not yet protected RELRO) data; not always word-aligned (Google Maps'
                // libgoogle3.so has 4-aligned ones), which x86-64 and AArch64 allow.
                unsafe { slot.write_unaligned(slot.read_unaligned().wrapping_add(b)) };
            });
        }
        let packed = if self.android_rela.0 != 0 {
            // SAFETY: DT_ANDROID_RELA..DT_ANDROID_RELASZ is mapped.
            let bytes = unsafe {
                std::slice::from_raw_parts(self.android_rela.0 as *const u8, self.android_rela.1)
            };
            unpack_aps2(bytes)?
        } else {
            Vec::new()
        };
        let table = |(start, count): (usize, usize)| -> &[Rela] {
            if start == 0 {
                return &[];
            }
            // SAFETY: DT_RELA / DT_JMPREL with their sizes are mapped arrays of Rela.
            unsafe { std::slice::from_raw_parts(start as *const Rela, count) }
        };
        for r in table(self.rela)
            .iter()
            .chain(&packed)
            .chain(table(self.jmprel))
        {
            self.apply(r, resolve, resolve_tls, &mut missing)?;
        }
        if !missing.is_empty() {
            return Err(format!("undefined symbols: {}", missing.join(", ")));
        }
        for p in self.phdrs.iter().filter(|p| p.kind == PT_GNU_RELRO) {
            let start = page_down(b + p.vaddr as usize);
            let end = page_down(b + (p.vaddr + p.memsz) as usize);
            if end > start {
                // SAFETY: the RELRO range lies inside this library's mapping.
                unsafe { libc::mprotect(start as *mut _, end - start, libc::PROT_READ) };
            }
        }
        Ok(())
    }

    /// Applies one relocation; an unbindable symbol goes to `missing` (first 20).
    fn apply(
        &self,
        r: &Rela,
        resolve: &mut dyn FnMut(&[u8]) -> Option<usize>,
        resolve_tls: &mut TlsResolver,
        missing: &mut Vec<String>,
    ) -> Result<(), String> {
        let b = self.bias;
        if matches!(
            r.kind(),
            R_TLS_DTPMOD | R_TLS_DTPREL | R_TLSDESC | R_TLS_TPREL
        ) {
            return self.apply_tls(r, resolve_tls, missing);
        }
        let value = match r.kind() {
            R_NONE => return Ok(()),
            R_RELATIVE => b.wrapping_add_signed(r.addend as isize),
            R_IRELATIVE => {
                let resolver = b.wrapping_add_signed(r.addend as isize);
                // SAFETY: an IRELATIVE addend is this library's resolver function.
                unsafe { std::mem::transmute::<usize, extern "C" fn() -> usize>(resolver)() }
            }
            R_ABSOLUTE | R_GLOB_DAT | R_JUMP_SLOT => {
                let s = self.sym(r.sym() as usize);
                let addr = if r.sym() == 0 {
                    0
                } else if s.bind() == 0 && s.shndx != SHN_UNDEF {
                    // A local symbol: always this library's.
                    self.sym_addr(s)
                } else if let Some(a) = resolve(self.sym_name(s)) {
                    a
                } else if s.shndx != SHN_UNDEF {
                    self.sym_addr(s)
                } else if s.bind() == STB_WEAK {
                    0
                } else {
                    if missing.len() < 20 {
                        missing.push(String::from_utf8_lossy(self.sym_name(s)).into());
                    }
                    return Ok(());
                };
                // Bionic adds the RELA addend to GLOB_DAT and JUMP_SLOT too (linkers write 0).
                addr.wrapping_add_signed(r.addend as isize)
            }
            kind => {
                return Err(format!(
                    "unsupported relocation type {kind} (COPY relocations are not supported)"
                ));
            }
        };
        let slot = (b + r.offset as usize) as *mut usize;
        // SAFETY: relocation targets are word-sized slots in this library's writable
        // segments (text relocations were refused when mapping).
        unsafe { slot.write_unaligned(value) };
        Ok(())
    }

    /// Applies a TLS relocation: the module id and offset of the variable for
    /// `__tls_get_addr`, or a TLSDESC descriptor. Initial exec (`TPOFF64`) is refused as
    /// bionic refuses it in a `dlopen`ed library.
    fn apply_tls(
        &self,
        r: &Rela,
        resolve_tls: &mut TlsResolver,
        missing: &mut Vec<String>,
    ) -> Result<(), String> {
        let s = self.sym(r.sym() as usize);
        let own = (self.tls_module, s.value);
        let target = if r.sym() == 0 || (s.bind() == 0 && s.shndx != SHN_UNDEF) {
            Some(own)
        } else if let Some(t) = resolve_tls(self.sym_name(s)) {
            Some(t)
        } else if s.shndx != SHN_UNDEF {
            Some(own)
        } else if s.bind() == STB_WEAK {
            None
        } else {
            if missing.len() < 20 {
                missing.push(String::from_utf8_lossy(self.sym_name(s)).into());
            }
            return Ok(());
        };
        let name = || String::from_utf8_lossy(self.sym_name(s)).into_owned();
        let Some((module, value)) = target else {
            return Err(format!("unresolved weak TLS symbol \"{}\"", name()));
        };
        if module == 0 {
            return Err(format!(
                "TLS symbol \"{}\" in a library without PT_TLS",
                name()
            ));
        }
        let offset = value.wrapping_add_signed(r.addend) as usize;
        let slot = (self.bias + r.offset as usize) as *mut usize;
        // SAFETY: TLS relocation targets are GOT slots (two words for TLSDESC) in this
        // library's writable data.
        unsafe {
            match r.kind() {
                R_TLS_DTPMOD => slot.write_unaligned(module),
                R_TLS_DTPREL => slot.write_unaligned(offset),
                R_TLSDESC => {
                    // ponytail: one leaked 16-byte argument per TLSDESC relocation; libraries
                    // are never unloaded, so it lives as long as its descriptor.
                    let arg = Box::leak(Box::new(TlsIndex { module, offset }));
                    slot.write_unaligned(tls::tlsdesc());
                    slot.add(1).write_unaligned(ptr::from_mut(arg) as usize);
                }
                _ => {
                    return Err(format!(
                        "TLS symbol \"{}\" uses the initial-exec model, which a dlopened \
                         library cannot (as on Android)",
                        name()
                    ));
                }
            }
        }
        Ok(())
    }

    /// Runs `DT_INIT` then `DT_INIT_ARRAY`, with bionic's (argc, argv, envp) arguments.
    pub fn run_init(&self) {
        type Init = extern "C" fn(i32, *const *const i8, *const *const i8);
        unsafe extern "C" {
            static environ: *const *const i8;
        }
        static ARGV: [usize; 1] = [0];
        let argv = ARGV.as_ptr() as *const *const i8;
        // SAFETY: reading glibc's `environ` pointer.
        let envp = unsafe { environ };
        let call = |f: usize| {
            if f != 0 && f != usize::MAX {
                // SAFETY: DT_INIT and DT_INIT_ARRAY entries are initializer functions of
                // this (relocated) library, with this signature on bionic.
                unsafe { std::mem::transmute::<usize, Init>(f)(0, argv, envp) };
            }
        };
        call(self.init);
        for i in 0..self.init_array.1 {
            // SAFETY: the relocated DT_INIT_ARRAY holds init_array.1 function addresses.
            call(unsafe { *((self.init_array.0 as *const usize).add(i)) });
        }
    }

    /// Unmaps a library that failed to load before anything could refer to it.
    pub fn unmap(&self) {
        release(self.map_start, self.map_len, self.in_reservation);
    }
}

/// Unmaps a library's mapping not yet published to the registry; one inside the caller's
/// reservation goes back to the inaccessible reserved space it was.
fn release(start: usize, len: usize, in_reservation: bool) {
    if in_reservation {
        // SAFETY: MAP_FIXED over the library's own mapping, inside the caller's reservation.
        unsafe {
            libc::mmap(
                start as *mut _,
                len,
                libc::PROT_NONE,
                libc::MAP_PRIVATE | libc::MAP_ANONYMOUS | libc::MAP_FIXED | libc::MAP_NORESERVE,
                -1,
                0,
            )
        };
    } else {
        // SAFETY: this library's own mapping, not yet published to the registry.
        unsafe { libc::munmap(start as *mut _, len) };
    }
}

/// Maps one `PT_LOAD` segment of the ELF at `base` in `file` at `bias + vaddr`: the file
/// part, then zeroed memory up to `memsz`.
fn map_segment(file: &File, base: u64, p: &Phdr, bias: usize) -> Result<(), String> {
    let start = bias + p.vaddr as usize;
    let page = page_down(start);
    let file_end = start + p.filesz as usize;
    let mem_end = page_up(start + p.memsz as usize);
    let writable = p.flags & PF_W != 0;
    let prot = prot(p.flags);
    if p.filesz > 0 {
        let off = page_down(p.offset as usize);
        if p.offset as usize - off != start - page {
            return Err("misaligned segment".into());
        }
        // SAFETY: MAP_FIXED inside the library's PROT_NONE reservation, ours or the caller's
        // (the segment lies within [lo, hi) by construction).
        let m = unsafe {
            libc::mmap(
                page as *mut _,
                file_end - page,
                prot,
                libc::MAP_PRIVATE | libc::MAP_FIXED,
                file.as_raw_fd(),
                (base + off as u64) as libc::off_t,
            )
        };
        if m == libc::MAP_FAILED {
            return Err(format!(
                "mapping a segment failed: {}",
                std::io::Error::last_os_error()
            ));
        }
    }
    if p.memsz > p.filesz {
        // As bionic (`ElfReader::LoadSegments`): the rest of the last file page is zeroed
        // only in a writable segment (a read-only one keeps what the file has there), and the
        // pages after it are fresh anonymous ones with the segment's protection. Packers
        // ship a read-only segment larger than its file part and unpack into it later.
        let file_page_end = page_up(file_end);
        if writable && p.filesz > 0 && file_page_end > file_end {
            // SAFETY: the tail of a writable page we just mapped.
            unsafe { ptr::write_bytes(file_end as *mut u8, 0, file_page_end - file_end) };
        }
        let anon = if p.filesz > 0 { file_page_end } else { page };
        if mem_end > anon {
            // SAFETY: MAP_FIXED anonymous memory inside our reservation.
            let m = unsafe {
                libc::mmap(
                    anon as *mut _,
                    mem_end - anon,
                    prot,
                    libc::MAP_PRIVATE | libc::MAP_FIXED | libc::MAP_ANONYMOUS,
                    -1,
                    0,
                )
            };
            if m == libc::MAP_FAILED {
                return Err("mapping zero-fill failed".into());
            }
        }
    }
    Ok(())
}
