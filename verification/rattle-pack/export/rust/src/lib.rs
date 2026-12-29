//! horizon_rattle_pack, a Rattle library. PROVED. Written by `rattle-litewait export`.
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
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_pack.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_pack\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_pack: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_pack: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_pack: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_pack: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    pack_u32_to_u4: unsafe extern "C" fn(*const u32, usize, *mut u64, usize) -> HorizonRattlePackPackU32ToU4Result,
    pack_u32_to_u8: unsafe extern "C" fn(*const u32, usize, *mut u64, usize) -> HorizonRattlePackPackU32ToU8Result,
    pack_u16_to_u4: unsafe extern "C" fn(*const u16, usize, *mut u64, usize) -> HorizonRattlePackPackU16ToU4Result,
    pack_u16_to_u8: unsafe extern "C" fn(*const u16, usize, *mut u64, usize) -> HorizonRattlePackPackU16ToU8Result,
    remap_u4_words: unsafe extern "C" fn(*const u64, usize, *const u8, usize, *mut u64, usize) -> HorizonRattlePackRemapU4WordsResult,
    count_u4_mask: unsafe extern "C" fn(*const u64, usize, *const u8, usize) -> HorizonRattlePackCountU4MaskResult,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_pack_is_proved")),
                pack_u32_to_u4: std::mem::transmute(library::find(library, c"horizon_rattle_pack_pack_u32_to_u4")),
                pack_u32_to_u8: std::mem::transmute(library::find(library, c"horizon_rattle_pack_pack_u32_to_u8")),
                pack_u16_to_u4: std::mem::transmute(library::find(library, c"horizon_rattle_pack_pack_u16_to_u4")),
                pack_u16_to_u8: std::mem::transmute(library::find(library, c"horizon_rattle_pack_pack_u16_to_u8")),
                remap_u4_words: std::mem::transmute(library::find(library, c"horizon_rattle_pack_remap_u4_words")),
                count_u4_mask: std::mem::transmute(library::find(library, c"horizon_rattle_pack_count_u4_mask")),
            }
        }
    })
}

/// Whether Rattle proved the crate's source when this was made. The library itself says so.
pub fn is_proved() -> bool {
    // SAFETY: it takes nothing.
    unsafe { (rl_api().is_proved)() }
}

#[repr(C)]
struct HorizonRattlePackPackU32ToU4Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Packs `u32` values into 4-bit nibbles (16 entries per `u64`, low nibble first, truncating
/// each input with `& 0xF` and zeroing unused upper bits of a partial final word).
///
/// Rattle: pub fn pack_u32_to_u4(src: &[u32]) -> Vec<u64>
///   ensures { (length result ≡ specs.words_needed_u4 (length src.now)) × (result ≡ specs.pack_u4_words src.now (specs.words_needed_u4 (length src.now))) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_u32_to_u4(src: &[u32]) -> Vec<u64> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_u32_to_u4)(src.as_ptr(), src.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattlePackPackU32ToU8Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Packs `u32` values into 8-bit bytes (8 entries per `u64`, low byte first, truncating
/// each input with `& 0xFF` and zeroing unused upper bits of a partial final word).
///
/// Rattle: pub fn pack_u32_to_u8(src: &[u32]) -> Vec<u64>
///   ensures { (length result ≡ specs.words_needed_u8 (length src.now)) × (result ≡ specs.pack_u8_words src.now (specs.words_needed_u8 (length src.now))) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_u32_to_u8(src: &[u32]) -> Vec<u64> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_u32_to_u8)(src.as_ptr(), src.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattlePackPackU16ToU4Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Packs `u16` values into 4-bit nibbles (16 entries per `u64`, low nibble first, truncating
/// each input with `& 0xF` and zeroing unused upper bits of a partial final word).
///
/// Rattle: pub fn pack_u16_to_u4(src: &[u16]) -> Vec<u64>
///   ensures { (length result ≡ specs.words_needed_u4 (length src.now)) × (result ≡ specs.pack_u4_words src.now (specs.words_needed_u4 (length src.now))) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_u16_to_u4(src: &[u16]) -> Vec<u64> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_u16_to_u4)(src.as_ptr(), src.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattlePackPackU16ToU8Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Packs `u16` values into 8-bit bytes (8 entries per `u64`, low byte first, truncating
/// each input with `& 0xFF` and zeroing unused upper bits of a partial final word).
///
/// Rattle: pub fn pack_u16_to_u8(src: &[u16]) -> Vec<u64>
///   ensures { (length result ≡ specs.words_needed_u8 (length src.now)) × (result ≡ specs.pack_u8_words src.now (specs.words_needed_u8 (length src.now))) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_u16_to_u8(src: &[u16]) -> Vec<u64> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_u16_to_u8)(src.as_ptr(), src.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattlePackRemapU4WordsResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Remaps every 4-bit nibble `n` in `words` to `remap[n] & 0xF` in a single pass.
/// Returns `None` iff `remap.len() != 16`.
///
/// Rattle: pub fn remap_u4_words(words: &[u64], remap: &[u8]) -> Option<Vec<u64>>
///   ensures { elim result [ | Some out ↦ (length remap.now ≡ 16) × (length out ≡ length words.now) × (out ≡ specs.remap_words words.now remap.now (length words.now)) | None ↦ length remap.now ≢ 16 ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn remap_u4_words(words: &[u64], remap: &[u8]) -> Option<Vec<u64>> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().remap_u4_words)(words.as_ptr(), words.len(), remap.as_ptr(), remap.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattlePackCountU4MaskResult {
    status: u32,
    value: u32,
}

/// ```text
/// Counts how many 4-bit nibbles across `words` satisfy `mask16[nibble] != 0`, saturating at
/// `u32::MAX` if the exact count exceeds `u32::MAX`.
/// Returns `None` iff `mask16.len() != 16`.
///
/// Rattle: pub fn count_u4_mask(words: &[u64], mask16: &[u8]) -> Option<u32>
///   ensures { elim result [ | Some total ↦ (length mask16.now ≡ 16) × (total ≡ specs.sat_u32 (specs.count_words_mask words.now mask16.now (length words.now))) | None ↦ length mask16.now ≢ 16 ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn count_u4_mask(words: &[u64], mask16: &[u8]) -> Option<u32> {
    // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
    let rl_it = unsafe { (rl_api().count_u4_mask)(words.as_ptr(), words.len(), mask16.as_ptr(), mask16.len()) };
    if rl_it.status == 1 { None } else { Some(rl_it.value) }
}
