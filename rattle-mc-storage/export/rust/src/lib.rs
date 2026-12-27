//! horizon_rattle_mc_storage, a Rattle library. PROVED. Written by `rattle-litewait export`.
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
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_mc_storage.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_mc_storage\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_mc_storage: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_mc_storage: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_mc_storage: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_mc_storage: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    bytes_all_eq: unsafe extern "C" fn(*const u8, usize, u8) -> bool,
    bytes_all_zero: unsafe extern "C" fn(*const u8, usize) -> bool,
    histogram_u4: unsafe extern "C" fn(*const u64, usize, usize, *mut u32, usize) -> HorizonRattleMcStorageHistogramU4Result,
    histogram_u8: unsafe extern "C" fn(*const u64, usize, usize, *mut u32, usize) -> HorizonRattleMcStorageHistogramU8Result,
    unpack_bits_to_u32: unsafe extern "C" fn(*const u64, usize, u32, usize, usize, *mut u32, usize) -> HorizonRattleMcStorageUnpackBitsToU32Result,
    pack_u32_to_bits: unsafe extern "C" fn(*const u32, usize, u32, usize, *mut u64, usize) -> HorizonRattleMcStoragePackU32ToBitsResult,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_is_proved")),
                bytes_all_eq: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_bytes_all_eq")),
                bytes_all_zero: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_bytes_all_zero")),
                histogram_u4: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_histogram_u4")),
                histogram_u8: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_histogram_u8")),
                unpack_bits_to_u32: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_unpack_bits_to_u32")),
                pack_u32_to_bits: std::mem::transmute(library::find(library, c"horizon_rattle_mc_storage_pack_u32_to_bits")),
            }
        }
    })
}

/// Whether Rattle proved the crate's source when this was made. The library itself says so.
pub fn is_proved() -> bool {
    // SAFETY: it takes nothing.
    unsafe { (rl_api().is_proved)() }
}

/// ```text
/// Check a DataLayer, stopping at the first mismatch.
///
/// Rattle: pub fn bytes_all_eq(data: &[u8], target: u8) -> bool
///   ensures { result ≡ specs.uniform data.now target (length data.now) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn bytes_all_eq(data: &[u8], target: u8) -> bool {
    // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
    unsafe { (rl_api().bytes_all_eq)(data.as_ptr(), data.len(), target) }
}

/// ```text
/// Rattle: pub fn bytes_all_zero(data: &[u8]) -> bool
///   ensures { result ≡ specs.uniform data.now 0 (length data.now) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn bytes_all_zero(data: &[u8]) -> bool {
    // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
    unsafe { (rl_api().bytes_all_zero)(data.as_ptr(), data.len()) }
}

#[repr(C)]
struct HorizonRattleMcStorageHistogramU4Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Count the requested prefix. Load each word once, ignoring padding.
///
/// Rattle: pub fn histogram_u4(words: &[u64], count: usize) -> Option<Vec<u32>>
///   ensures { elim result [ | Some bins ↦ (count ≤ 4294967295) × ((count + 15) / 16 ≤ length words.now) × (length bins ≡ 16) × (bins ≡ specs.hist words.now 4 count) | None ↦ (4294967295 < count) ⊎ (length words.now < (count + 15) / 16) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn histogram_u4(words: &[u64], count: usize) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().histogram_u4)(words.as_ptr(), words.len(), count, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleMcStorageHistogramU8Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Count the requested prefix. Load each word once, ignoring padding.
///
/// Rattle: pub fn histogram_u8(words: &[u64], count: usize) -> Option<Vec<u32>>
///   ensures { elim result [ | Some bins ↦ (count ≤ 4294967295) × ((count + 7) / 8 ≤ length words.now) × (length bins ≡ 256) × (bins ≡ specs.hist words.now 8 count) | None ↦ (4294967295 < count) ⊎ (length words.now < (count + 7) / 8) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn histogram_u8(words: &[u64], count: usize) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().histogram_u8)(words.as_ptr(), words.len(), count, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleMcStorageUnpackBitsToU32Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Decode only the requested lanes. A word's unused high bits never spill
/// into the next value, including when the width does not divide 64.
///
/// Rattle: pub fn unpack_bits_to_u32(words: &[u64], bits: u32, vpl: usize, out_len: usize) -> Option<Vec<u32>>
///   ensures { elim result [ | Some out ↦ (0 < bits) × (bits ≤ 16) × (0 < vpl) × (vpl ≡ 64 / bits) × (specs.needed out_len vpl ≤ length words.now) × (length out ≡ out_len) × (out ≡ specs.unpacked words.now bits out_len) | None ↦ (bits ≡ 0) ⊎ (16 < bits) ⊎ (vpl ≡ 0) ⊎ (vpl ≢ 64 / bits) ⊎ (length words.now < specs.needed out_len vpl) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_bits_to_u32(words: &[u64], bits: u32, vpl: usize, out_len: usize) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_bits_to_u32)(words.as_ptr(), words.len(), bits, vpl, out_len, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleMcStoragePackU32ToBitsResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Mask each source element before placing it. Starting each word at zero
/// clears both high remainder bits and missing lanes of a partial word.
///
/// Rattle: pub fn pack_u32_to_bits(src: &[u32], bits: u32, vpl: usize) -> Option<Vec<u64>>
///   ensures { elim result [ | Some words ↦ (0 < bits) × (bits ≤ 16) × (0 < vpl) × (vpl ≡ 64 / bits) × (length words ≡ specs.needed (length src.now) vpl) × (words ≡ specs.packed src.now bits vpl (length words)) | None ↦ (bits ≡ 0) ⊎ (16 < bits) ⊎ (vpl ≡ 0) ⊎ (vpl ≢ 64 / bits) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_u32_to_bits(src: &[u32], bits: u32, vpl: usize) -> Option<Vec<u64>> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_u32_to_bits)(src.as_ptr(), src.len(), bits, vpl, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}
