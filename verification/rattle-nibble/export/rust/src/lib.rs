//! horizon_rattle_nibble, a Rattle library. PROVED. Written by `rattle-litewait export`.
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
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_nibble.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_nibble\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_nibble: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_nibble: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_nibble: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_nibble: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    pack_nibbles_from_u8_rows: unsafe extern "C" fn(*const u8, usize, u32, *mut u64, usize) -> HorizonRattleNibblePackNibblesFromU8RowsResult,
    pack_both_nibbles_from_u8_rows: unsafe extern "C" fn(*const u8, usize, *mut u64, usize, *mut u64, usize) -> HorizonRattleNibblePackBothNibblesFromU8RowsResult,
    classify_and_pack_strided_section: unsafe extern "C" fn(*const u8, usize, usize, usize, usize, usize, u8, *mut u64, usize, *mut u64, usize) -> HorizonRattleNibbleClassifyAndPackStridedSectionResult,
    unpack_nibble_rows_to_u8: unsafe extern "C" fn(*const u64, usize, *const u8, usize, u32, u8, bool, *mut u8, usize) -> HorizonRattleNibbleUnpackNibbleRowsToU8Result,
    merge_nibble_layers: unsafe extern "C" fn(*const u8, usize, *const u8, usize, *mut u8, usize) -> HorizonRattleNibbleMergeNibbleLayersResult,
    merge_nibble_rows: unsafe extern "C" fn(*const u64, usize, *const u64, usize, usize, *mut u8, usize) -> HorizonRattleNibbleMergeNibbleRowsResult,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_is_proved")),
                pack_nibbles_from_u8_rows: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_pack_nibbles_from_u8_rows")),
                pack_both_nibbles_from_u8_rows: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_pack_both_nibbles_from_u8_rows")),
                classify_and_pack_strided_section: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_classify_and_pack_strided_section")),
                unpack_nibble_rows_to_u8: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_unpack_nibble_rows_to_u8")),
                merge_nibble_layers: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_merge_nibble_layers")),
                merge_nibble_rows: std::mem::transmute(library::find(library, c"horizon_rattle_nibble_merge_nibble_rows")),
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
pub struct PackedBoth {
    pub sky_rows: Vec<u64>,
    pub block_rows: Vec<u64>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct ClassifiedSection {
    pub first: u8,
    pub sky_varies: bool,
    pub block_varies: bool,
    pub sky_rows: Vec<u64>,
    pub block_rows: Vec<u64>,
}

#[repr(C)]
struct HorizonRattleNibblePackNibblesFromU8RowsResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Packs one 4-bit nibble `(light[i] >> shift) & 15` from a 4,096-byte light section into 256 `u64` rows.
/// Returns `None` iff `light.len() != 4096 || shift >= 8`.
///
/// Rattle: pub fn pack_nibbles_from_u8_rows(light: &[u8], shift: u32) -> Option<Vec<u64>>
///   ensures { elim result [ | Some rows ↦ (length light.now ≡ 4096) × (shift < 8) × (length rows ≡ 256) × (rows ≡ specs.pack_rows light.now shift 256) | None ↦ (length light.now ≢ 4096) ⊎ (8 ≤ shift) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_nibbles_from_u8_rows(light: &[u8], shift: u32) -> Option<Vec<u64>> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_nibbles_from_u8_rows)(light.as_ptr(), light.len(), shift, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleNibblePackBothNibblesFromU8RowsResult {
    status: u32,
    value_sky_rows_len: usize,
    value_block_rows_len: usize,
}

/// ```text
/// Fused single-pass packing of both high (`>> 4`, sky) and low (`& 15`, block) nibbles from 4,096 bytes.
/// Returns `None` iff `light.len() != 4096`.
///
/// Rattle: pub fn pack_both_nibbles_from_u8_rows(light: &[u8]) -> Option<PackedBoth>
///   ensures { elim result [ | Some out ↦ (length light.now ≡ 4096) × (length out.sky_rows ≡ 256) × (length out.block_rows ≡ 256) × (out.sky_rows ≡ specs.pack_rows light.now 4 256) × (out.block_rows ≡ specs.pack_rows light.now 0 256) | None ↦ length light.now ≢ 4096 ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_both_nibbles_from_u8_rows(light: &[u8]) -> Option<PackedBoth> {
    let mut rl_out_value_sky_rows = vec![0u64; 256];
    let mut rl_out_value_block_rows = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_both_nibbles_from_u8_rows)(light.as_ptr(), light.len(), rl_out_value_sky_rows.as_mut_ptr(), rl_out_value_sky_rows.len(), rl_out_value_block_rows.as_mut_ptr(), rl_out_value_block_rows.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_sky_rows.resize(rl_out_value_sky_rows.len().max(rl_it.value_sky_rows_len), 0);
        rl_out_value_block_rows.resize(rl_out_value_block_rows.len().max(rl_it.value_block_rows_len), 0);
    };
    rl_out_value_sky_rows.truncate(rl_it.value_sky_rows_len);
    rl_out_value_block_rows.truncate(rl_it.value_block_rows_len);
    if rl_it.status == 1 { None } else { Some(PackedBoth { sky_rows: rl_out_value_sky_rows, block_rows: rl_out_value_block_rows }) }
}

#[repr(C)]
struct HorizonRattleNibbleClassifyAndPackStridedSectionResult {
    status: u32,
    value_first: u8,
    value_sky_varies: bool,
    value_block_varies: bool,
    value_sky_rows_len: usize,
    value_block_rows_len: usize,
}

/// ```text
/// Classifies a 16x16x16 light section from a strided 3D light buffer and packs sky & block nibbles.
/// Returns `None` iff `valid_y > 16`, or `valid_y > 0` and the furthest accessed row overflows or exceeds `light.len()`.
///
/// Rattle: pub fn classify_and_pack_strided_section( light: &[u8], base: usize, y_stride: usize, z_stride: usize, valid_y: usize, fill_byte: u8, ) -> Option<ClassifiedSection>
///   ensures { elim result [ | Some out ↦ (valid_y ≤ 16) × (0 < valid_y → base + (valid_y - 1) * y_stride + 15 * z_stride + 16 ≤ length light.now) × (length out.sky_rows ≡ 256) × (length out.block_rows ≡ 256) × (out.first ≡ specs.section_first light.now base valid_y fill_byte) × (out.sky_varies ≡ specs.section_sky_varies light.now base y_stride z_stride valid_y fill_byte) × (out.block_varies ≡ specs.section_block_varies light.now base y_stride z_stride valid_y fill_byte) × (out.sky_rows ≡ specs.strided_rows light.now base y_stride z_stride valid_y fill_byte 4 256) × (out.block_rows ≡ specs.strided_rows light.now base y_stride z_stride valid_y fill_byte 0 256) | None ↦ (16 < valid_y) ⊎ ((0 < valid_y) × (length light.now < base + (valid_y - 1) * y_stride + 15 * z_stride + 16)) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn classify_and_pack_strided_section(light: &[u8], base: usize, y_stride: usize, z_stride: usize, valid_y: usize, fill_byte: u8) -> Option<ClassifiedSection> {
    let mut rl_out_value_sky_rows = vec![0u64; 256];
    let mut rl_out_value_block_rows = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().classify_and_pack_strided_section)(light.as_ptr(), light.len(), base, y_stride, z_stride, valid_y, fill_byte, rl_out_value_sky_rows.as_mut_ptr(), rl_out_value_sky_rows.len(), rl_out_value_block_rows.as_mut_ptr(), rl_out_value_block_rows.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_sky_rows.resize(rl_out_value_sky_rows.len().max(rl_it.value_sky_rows_len), 0);
        rl_out_value_block_rows.resize(rl_out_value_block_rows.len().max(rl_it.value_block_rows_len), 0);
    };
    rl_out_value_sky_rows.truncate(rl_it.value_sky_rows_len);
    rl_out_value_block_rows.truncate(rl_it.value_block_rows_len);
    if rl_it.status == 1 { None } else { Some(ClassifiedSection { first: rl_it.value_first, sky_varies: rl_it.value_sky_varies, block_varies: rl_it.value_block_varies, sky_rows: rl_out_value_sky_rows, block_rows: rl_out_value_block_rows }) }
}

#[repr(C)]
struct HorizonRattleNibbleUnpackNibbleRowsToU8Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Unpacks 4-bit nibble rows into a byte vector matching `init.len()`:
/// `v = ((nibble << shift) & 0xFF) | rest`, returning `init[i] | v` when `or`, else `v`.
/// Returns `None` iff `shift >= 8 || rows.len() < div_ceil(init.len(), 16)`.
///
/// Rattle: pub fn unpack_nibble_rows_to_u8( rows: &[u64], init: &[u8], shift: u32, rest: u8, or: bool, ) -> Option<Vec<u8>>
///   ensures { elim result [ | Some out ↦ (shift < 8) × (specs.rows_needed (length init.now) ≤ length rows.now) × (length out ≡ length init.now) × (out ≡ specs.unpack_rows rows.now init.now shift rest or (length init.now)) | None ↦ (8 ≤ shift) ⊎ (length rows.now < specs.rows_needed (length init.now)) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_nibble_rows_to_u8(rows: &[u64], init: &[u8], shift: u32, rest: u8, or: bool) -> Option<Vec<u8>> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_nibble_rows_to_u8)(rows.as_ptr(), rows.len(), init.as_ptr(), init.len(), shift, rest, or, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleNibbleMergeNibbleLayersResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Merges two 2,048-byte DataLayer arrays (`sky`, `block`) into 4,096 packed light bytes.
/// Returns `None` iff `sky.len() != 2048 || block.len() != 2048`.
///
/// Rattle: pub fn merge_nibble_layers(sky: &[u8], block: &[u8]) -> Option<Vec<u8>>
///   ensures { elim result [ | Some out ↦ (length sky.now ≡ 2048) × (length block.now ≡ 2048) × (length out ≡ 4096) × (out ≡ specs.merge_layers sky.now block.now 2048) | None ↦ (length sky.now ≢ 2048) ⊎ (length block.now ≢ 2048) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn merge_nibble_layers(sky: &[u8], block: &[u8]) -> Option<Vec<u8>> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().merge_nibble_layers)(sky.as_ptr(), sky.len(), block.as_ptr(), block.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleNibbleMergeNibbleRowsResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Merges paired 4-bit nibble `u64` rows into `out_len` packed light bytes `(sky << 4) | block`.
/// Returns `None` iff `sky.len() < div_ceil(out_len, 16) || block.len() < div_ceil(out_len, 16)`.
///
/// Rattle: pub fn merge_nibble_rows(sky: &[u64], block: &[u64], out_len: usize) -> Option<Vec<u8>>
///   ensures { elim result [ | Some out ↦ (specs.rows_needed out_len ≤ length sky.now) × (specs.rows_needed out_len ≤ length block.now) × (length out ≡ out_len) × (out ≡ specs.merge_rows sky.now block.now out_len) | None ↦ (length sky.now < specs.rows_needed out_len) ⊎ (length block.now < specs.rows_needed out_len) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn merge_nibble_rows(sky: &[u64], block: &[u64], out_len: usize) -> Option<Vec<u8>> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().merge_nibble_rows)(sky.as_ptr(), sky.len(), block.as_ptr(), block.len(), out_len, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}
