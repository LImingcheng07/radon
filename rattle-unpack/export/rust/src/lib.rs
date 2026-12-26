//! horizon_rattle_unpack, a Rattle library. PROVED. Written by `rattle-litewait export`.
//!
//! PROVED is about the crate's source. The compiled library, and this file, aren't proved.
//! Any thread may call these functions, and many at once.

#![allow(clippy::all, clippy::pedantic)]

use std::sync::OnceLock;

mod library {
    use std::ffi::{c_char, c_int, c_uint, c_void, CStr};

    extern "C" {
        fn memfd_create(name: *const c_char, flags: c_uint) -> c_int;
        fn write(file: c_int, data: *const c_void, size: usize) -> isize;
        fn dlopen(path: *const c_char, flags: c_int) -> *mut c_void;
        fn dlsym(library: *mut c_void, name: *const c_char) -> *mut c_void;
        fn dlerror() -> *const c_char;
    }

    /// The joined library, which `rattle-litewait export` made.
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_unpack.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_unpack\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_unpack: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_unpack: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_unpack: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_unpack: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    unpack_u4_to_u16: unsafe extern "C" fn(*const u64, usize, usize, *mut u16, usize) -> HorizonRattleUnpackUnpackU4ToU16Result,
    unpack_u4_to_u32: unsafe extern "C" fn(*const u64, usize, usize, *mut u32, usize) -> HorizonRattleUnpackUnpackU4ToU32Result,
    unpack_u8_to_u16: unsafe extern "C" fn(*const u64, usize, usize, *mut u16, usize) -> HorizonRattleUnpackUnpackU8ToU16Result,
    unpack_u8_to_u32: unsafe extern "C" fn(*const u64, usize, usize, *mut u32, usize) -> HorizonRattleUnpackUnpackU8ToU32Result,
    unpack_u4_mapped_u16: unsafe extern "C" fn(*const u64, usize, *const u16, usize, usize, *mut u16, usize) -> HorizonRattleUnpackUnpackU4MappedU16Result,
    unpack_u4_mapped_u32: unsafe extern "C" fn(*const u64, usize, *const u32, usize, usize, *mut u32, usize) -> HorizonRattleUnpackUnpackU4MappedU32Result,
    scan_u4_plane_hits: unsafe extern "C" fn(*const u64, usize, *const u8, usize, *const u8, usize, *mut u8, usize) -> HorizonRattleUnpackScanU4PlaneHitsResult,
    scan_u4_section_heights: unsafe extern "C" fn(*const u64, usize, *const u8, usize, u16, usize, *const u8, usize, *const u16, usize, *const u16, usize, *mut u8, usize, *mut u16, usize, *mut u16, usize) -> HorizonRattleUnpackScanU4SectionHeightsResult,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_is_proved")),
                unpack_u4_to_u16: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_unpack_u4_to_u16")),
                unpack_u4_to_u32: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_unpack_u4_to_u32")),
                unpack_u8_to_u16: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_unpack_u8_to_u16")),
                unpack_u8_to_u32: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_unpack_u8_to_u32")),
                unpack_u4_mapped_u16: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_unpack_u4_mapped_u16")),
                unpack_u4_mapped_u32: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_unpack_u4_mapped_u32")),
                scan_u4_plane_hits: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_scan_u4_plane_hits")),
                scan_u4_section_heights: std::mem::transmute(library::find(library, c"horizon_rattle_unpack_scan_u4_section_heights")),
            }
        }
    })
}

/// Whether Rattle proved the crate's source when this was made. The library itself says so.
pub fn is_proved() -> bool {
    // SAFETY: it takes nothing.
    unsafe { (rl_api().is_proved)() }
}

#[derive(Clone, Debug, PartialEq)]
pub struct PlaneHits {
    pub hits: Vec<u8>,
    pub bits0: u64,
    pub bits1: u64,
    pub bits2: u64,
    pub bits3: u64,
}

#[derive(Clone, Debug, PartialEq)]
pub struct SectionHeights {
    pub rem: Vec<u8>,
    pub heights: Vec<u16>,
    pub left: Vec<u16>,
}

#[repr(C)]
struct HorizonRattleUnpackUnpackU4ToU16Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode exactly n 4-bit entries.
///
/// Rattle: pub fn unpack_u4_to_u16(words: &[u64], n: usize) -> Option<Vec<u16>>
///   ensures { elim result [ | Some out ↦ (specs.words4 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.nibbles words.now n) | None ↦ length words.now < specs.words4 n ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_u4_to_u16(words: &[u64], n: usize) -> Option<Vec<u16>> {
    let mut rl_out_value = vec![0u16; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_u4_to_u16)(words.as_ptr(), words.len(), n, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleUnpackUnpackU4ToU32Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode exactly n 4-bit entries.
///
/// Rattle: pub fn unpack_u4_to_u32(words: &[u64], n: usize) -> Option<Vec<u32>>
///   ensures { elim result [ | Some out ↦ (specs.words4 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.nibbles words.now n) | None ↦ length words.now < specs.words4 n ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_u4_to_u32(words: &[u64], n: usize) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_u4_to_u32)(words.as_ptr(), words.len(), n, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleUnpackUnpackU8ToU16Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode exactly n 8-bit entries.
///
/// Rattle: pub fn unpack_u8_to_u16(words: &[u64], n: usize) -> Option<Vec<u16>>
///   ensures { elim result [ | Some out ↦ (specs.words8 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.bytes words.now n) | None ↦ length words.now < specs.words8 n ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_u8_to_u16(words: &[u64], n: usize) -> Option<Vec<u16>> {
    let mut rl_out_value = vec![0u16; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_u8_to_u16)(words.as_ptr(), words.len(), n, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleUnpackUnpackU8ToU32Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode exactly n 8-bit entries.
///
/// Rattle: pub fn unpack_u8_to_u32(words: &[u64], n: usize) -> Option<Vec<u32>>
///   ensures { elim result [ | Some out ↦ (specs.words8 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.bytes words.now n) | None ↦ length words.now < specs.words8 n ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_u8_to_u32(words: &[u64], n: usize) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_u8_to_u32)(words.as_ptr(), words.len(), n, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleUnpackUnpackU4MappedU16Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode exactly n 4-bit entries, rejecting any missing palette entry.
///
/// Rattle: pub fn unpack_u4_mapped_u16(words: &[u64], palette: &[u16], n: usize) -> Option<Vec<u16>>
///   ensures { elim result [ | Some out ↦ (specs.words4 n ≤ length words.now) × (specs.fits words.now (length palette.now) n ≡ true) × (length out ≡ n) × (out ≡ specs.mapped words.now palette.now n) | None ↦ (specs.words4 n ≤ length words.now → specs.fits words.now (length palette.now) n ≡ false) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_u4_mapped_u16(words: &[u64], palette: &[u16], n: usize) -> Option<Vec<u16>> {
    let mut rl_out_value = vec![0u16; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_u4_mapped_u16)(words.as_ptr(), words.len(), palette.as_ptr(), palette.len(), n, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleUnpackUnpackU4MappedU32Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode exactly n 4-bit entries, rejecting any missing palette entry.
///
/// Rattle: pub fn unpack_u4_mapped_u32(words: &[u64], palette: &[u32], n: usize) -> Option<Vec<u32>>
///   ensures { elim result [ | Some out ↦ (specs.words4 n ≤ length words.now) × (specs.fits words.now (length palette.now) n ≡ true) × (length out ≡ n) × (out ≡ specs.mapped words.now palette.now n) | None ↦ (specs.words4 n ≤ length words.now → specs.fits words.now (length palette.now) n ≡ false) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_u4_mapped_u32(words: &[u64], palette: &[u32], n: usize) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_u4_mapped_u32)(words.as_ptr(), words.len(), palette.as_ptr(), palette.len(), n, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleUnpackScanU4PlaneHitsResult {
    status: u32,
    value_hits_len: usize,
    value_bits0: u64,
    value_bits1: u64,
    value_bits2: u64,
    value_bits3: u64,
}

/// ```text
/// Return all 256 hit bytes and the four corresponding nonzero masks.
///
/// Rattle: pub fn scan_u4_plane_hits(words: &[u64], lut: &[u8], rem: &[u8]) -> Option<PlaneHits>
///   ensures { elim result [ | Some out ↦ (length words.now ≡ 16) × (length lut.now ≡ 16) × (length rem.now ≡ 256) × (length out.hits ≡ 256) × (out.hits ≡ specs.hits words.now lut.now rem.now 256) × (out.bits0 ≡ specs.mask out.hits 0 64) × (out.bits1 ≡ specs.mask out.hits 64 64) × (out.bits2 ≡ specs.mask out.hits 128 64) × (out.bits3 ≡ specs.mask out.hits 192 64) | None ↦ (length words.now ≢ 16) ⊎ (length lut.now ≢ 16) ⊎ (length rem.now ≢ 256) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn scan_u4_plane_hits(words: &[u64], lut: &[u8], rem: &[u8]) -> Option<PlaneHits> {
    let mut rl_out_value_hits = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().scan_u4_plane_hits)(words.as_ptr(), words.len(), lut.as_ptr(), lut.len(), rem.as_ptr(), rem.len(), rl_out_value_hits.as_mut_ptr(), rl_out_value_hits.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_hits.resize(rl_out_value_hits.len().max(rl_it.value_hits_len), 0);
    };
    rl_out_value_hits.truncate(rl_it.value_hits_len);
    if rl_it.status == 1 { None } else { Some(PlaneHits { hits: rl_out_value_hits, bits0: rl_it.value_bits0, bits1: rl_it.value_bits1, bits2: rl_it.value_bits2, bits3: rl_it.value_bits3 }) }
}

#[repr(C)]
struct HorizonRattleUnpackScanU4SectionHeightsResult {
    status: u32,
    value_rem_len: usize,
    value_heights_len: usize,
    value_left_len: usize,
}

/// ```text
/// Scan Y=15 through Y=0, freezing the result once a hit plane finishes all
/// active maps. Invalid dimensions, height overflow and counter underflow are
/// rejected before the Rust adapter writes anything to its caller.
///
/// Rattle: pub fn scan_u4_section_heights( words: &[u64], lut: &[u8], base: u16, count: usize, rem: &[u8], heights: &[u16], left: &[u16], ) -> Option<SectionHeights>
///   ensures { let valid = specs.valid_section words.now lut.now base count rem.now heights.now left.now in let expected = specs.section words.now lut.now base count rem.now heights.now left.now in elim result [ | Some out ↦ valid × (expected.failed ≡ false) × (length out.rem ≡ 256) × (length out.heights ≡ 1792) × (length out.left ≡ 7) × (out.rem ≡ expected.rem) × (out.heights ≡ expected.heights) × (out.left ≡ expected.left) | None ↦ (valid → expected.failed ≡ true) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn scan_u4_section_heights(words: &[u64], lut: &[u8], base: u16, count: usize, rem: &[u8], heights: &[u16], left: &[u16]) -> Option<SectionHeights> {
    let mut rl_out_value_rem = vec![0u8; 256];
    let mut rl_out_value_heights = vec![0u16; 256];
    let mut rl_out_value_left = vec![0u16; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().scan_u4_section_heights)(words.as_ptr(), words.len(), lut.as_ptr(), lut.len(), base, count, rem.as_ptr(), rem.len(), heights.as_ptr(), heights.len(), left.as_ptr(), left.len(), rl_out_value_rem.as_mut_ptr(), rl_out_value_rem.len(), rl_out_value_heights.as_mut_ptr(), rl_out_value_heights.len(), rl_out_value_left.as_mut_ptr(), rl_out_value_left.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_rem.resize(rl_out_value_rem.len().max(rl_it.value_rem_len), 0);
        rl_out_value_heights.resize(rl_out_value_heights.len().max(rl_it.value_heights_len), 0);
        rl_out_value_left.resize(rl_out_value_left.len().max(rl_it.value_left_len), 0);
    };
    rl_out_value_rem.truncate(rl_it.value_rem_len);
    rl_out_value_heights.truncate(rl_it.value_heights_len);
    rl_out_value_left.truncate(rl_it.value_left_len);
    if rl_it.status == 1 { None } else { Some(SectionHeights { rem: rl_out_value_rem, heights: rl_out_value_heights, left: rl_out_value_left }) }
}
