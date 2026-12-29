//! horizon_rattle_light_closest, a Rattle library. PROVED. Written by `rattle-litewait export`.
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
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_light_closest.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_light_closest\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_light_closest: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_light_closest: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_light_closest: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_light_closest: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    or_byte_slice: unsafe extern "C" fn(*const u8, usize, u8, *mut u8, usize) -> HorizonRattleLightClosestOrByteSliceResult,
    horizontal_sq_12_i32: unsafe extern "C" fn(*const u32, usize, *const u32, usize, u32, u32, *mut u32, usize) -> HorizonRattleLightClosestHorizontalSq12I32Result,
    closest4_12_i32: unsafe extern "C" fn(*const u32, usize, *const u32, usize, u32) -> HorizonRattleLightClosestClosest412I32Result,
    or_chunk_layers_16x16: unsafe extern "C" fn(*const u8, usize, usize, usize, usize, usize, usize, u8, *mut u8, usize) -> HorizonRattleLightClosestOrChunkLayers16x16Result,
    scatter_narrow_section_u32_to_u16: unsafe extern "C" fn(*const u32, usize, *const u16, usize, usize, usize, usize, usize, *mut u16, usize, *mut u16, usize) -> HorizonRattleLightClosestScatterNarrowSectionU32ToU16Result,
    scan_sky_chunk_16x16: unsafe extern "C" fn(*const u16, usize, *const u8, usize, usize, usize, usize, usize, usize, *const u8, usize, *const u8, usize, usize, u8, *mut u8, usize, *mut usize, usize) -> HorizonRattleLightClosestScanSkyChunk16x16Result,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_is_proved")),
                or_byte_slice: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_or_byte_slice")),
                horizontal_sq_12_i32: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_horizontal_sq_12_i32")),
                closest4_12_i32: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_closest4_12_i32")),
                or_chunk_layers_16x16: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_or_chunk_layers_16x16")),
                scatter_narrow_section_u32_to_u16: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_scatter_narrow_section_u32_to_u16")),
                scan_sky_chunk_16x16: std::mem::transmute(library::find(library, c"horizon_rattle_light_closest_scan_sky_chunk_16x16")),
            }
        }
    })
}

/// Whether Rattle proved the crate's source when this was made. The library itself says so.
pub fn is_proved() -> bool {
    // SAFETY: it takes nothing.
    unsafe { (rl_api().is_proved)() }
}

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Four {
    pub a: u64,
    pub b: u64,
    pub c: u64,
    pub d: u64,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Scatter {
    pub states: Vec<u16>,
    pub masks: Vec<u16>,
    pub any: bool,
}

#[derive(Clone, Debug, PartialEq)]
pub struct Sky {
    pub light: Vec<u8>,
    pub lowest: Vec<usize>,
    pub max_lowest: usize,
}

#[repr(C)]
struct HorizonRattleLightClosestOrByteSliceResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Rattle: pub fn or_byte_slice(xs: &[u8], mask: u8) -> Vec<u8>
///   ensures { (length result ≡ length xs.now) × (result ≡ specs.masked xs.now mask (length xs.now)) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn or_byte_slice(xs: &[u8], mask: u8) -> Vec<u8> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().or_byte_slice)(xs.as_ptr(), xs.len(), mask, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattleLightClosestHorizontalSq12I32Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// Rattle: pub fn horizontal_sq_12_i32(xs: &[u32], zs: &[u32], x: u32, z: u32) -> Option<Vec<u32>>
///   ensures { elim result [ | Some v ↦ (length xs.now ≡ 12) × (length zs.now ≡ 12) × (length v ≡ 12) × (v ≡ specs.horizontal xs.now zs.now x z 12) | None ↦ (length xs.now ≢ 12) ⊎ (length zs.now ≢ 12) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn horizontal_sq_12_i32(xs: &[u32], zs: &[u32], x: u32, z: u32) -> Option<Vec<u32>> {
    let mut rl_out_value = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().horizontal_sq_12_i32)(xs.as_ptr(), xs.len(), zs.as_ptr(), zs.len(), x, z, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleLightClosestClosest412I32Result {
    status: u32,
    value_a: u64,
    value_b: u64,
    value_c: u64,
    value_d: u64,
}

/// ```text
/// Inputs are i32 bit patterns. Ties use increasing input index. Horizon supplies
/// the slots in reverse order and maps the returned indices back to vanilla slots.
///
/// Rattle: pub fn closest4_12_i32(ys: &[u32], hs: &[u32], y: u32) -> Option<Four>
///   ensures { elim result [ | Some v ↦ (length ys.now ≡ 12) × (length hs.now ≡ 12) × ((v.a, (v.b, (v.c, v.d))) ≡ specs.top ys.now hs.now y 12) × (v.a < v.b) × (v.b < v.c) × (v.c < v.d) × (v.d < 68719476736) × (v.a % 16 < 12) × (v.b % 16 < 12) × (v.c % 16 < 12) × (v.d % 16 < 12) × (length [ v.a, v.b, v.c, v.d ] ≡ 4) | None ↦ (length ys.now ≢ 12) ⊎ (length hs.now ≢ 12) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn closest4_12_i32(ys: &[u32], hs: &[u32], y: u32) -> Option<Four> {
    // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
    let rl_it = unsafe { (rl_api().closest4_12_i32)(ys.as_ptr(), ys.len(), hs.as_ptr(), hs.len(), y) };
    if rl_it.status == 1 { None } else { Some(Four { a: rl_it.value_a, b: rl_it.value_b, c: rl_it.value_c, d: rl_it.value_d }) }
}

#[repr(C)]
struct HorizonRattleLightClosestOrChunkLayers16x16Result {
    status: u32,
    value_len: usize,
}

/// ```text
/// A zero mask or an empty range is a no-op even for an invalid origin.
///
/// Rattle: pub fn or_chunk_layers_16x16( dst: &[u8], w: usize, x: usize, z: usize, lo: usize, end: usize, mask: u8, ) -> Option<Vec<u8>>
///   ensures { elim result [ | Some v ↦ (length v ≡ length dst.now) × ((((end ≤ lo) ⊎ (mask ≡ 0)) × (v ≡ dst.now)) ⊎ ((lo < end) × (0 < mask) × specs.covered w x z (end - 1) (length dst.now) (2 ^ usize_bits) × (v ≡ specs.layers dst.now w x z lo (end - 1) mask (length dst.now)))) | None ↦ (lo < end) × (0 < mask) × specs.outside w x z (end - 1) (length dst.now) (2 ^ usize_bits) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn or_chunk_layers_16x16(dst: &[u8], w: usize, x: usize, z: usize, lo: usize, end: usize, mask: u8) -> Option<Vec<u8>> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().or_chunk_layers_16x16)(dst.as_ptr(), dst.len(), w, x, z, lo, end, mask, rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleLightClosestScatterNarrowSectionU32ToU16Result {
    status: u32,
    value_states_len: usize,
    value_masks_len: usize,
    value_any: bool,
}

/// ```text
/// Narrow into a strided region and summarize the high words of all 256 rows.
///
/// Rattle: pub fn scatter_narrow_section_u32_to_u16( src: &[u32], dst: &[u16], w: usize, x: usize, z: usize, y: usize, ) -> Option<Scatter>
///   ensures { elim result [ | Some v ↦ (length src.now ≡ 4096) × specs.covered w x z (y + 15) (length dst.now) (2 ^ usize_bits) × (length v.states ≡ length dst.now) × (v.states ≡ specs.scattered src.now dst.now w x z y (length dst.now)) × (length v.masks ≡ 256) × (v.masks ≡ specs.masks src.now 256) × (v.any ≡ not (eqb (specs.union src.now 256) 0)) | None ↦ (length src.now ≢ 4096) ⊎ (2 ^ usize_bits ≤ y + 15) ⊎ specs.outside w x z (y + 15) (length dst.now) (2 ^ usize_bits) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn scatter_narrow_section_u32_to_u16(src: &[u32], dst: &[u16], w: usize, x: usize, z: usize, y: usize) -> Option<Scatter> {
    let mut rl_out_value_states = vec![0u16; 256];
    let mut rl_out_value_masks = vec![0u16; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().scatter_narrow_section_u32_to_u16)(src.as_ptr(), src.len(), dst.as_ptr(), dst.len(), w, x, z, y, rl_out_value_states.as_mut_ptr(), rl_out_value_states.len(), rl_out_value_masks.as_mut_ptr(), rl_out_value_masks.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_states.resize(rl_out_value_states.len().max(rl_it.value_states_len), 0);
        rl_out_value_masks.resize(rl_out_value_masks.len().max(rl_it.value_masks_len), 0);
    };
    rl_out_value_states.truncate(rl_it.value_states_len);
    rl_out_value_masks.truncate(rl_it.value_masks_len);
    if rl_it.status == 1 { None } else { Some(Scatter { states: rl_out_value_states, masks: rl_out_value_masks, any: rl_it.value_any }) }
}

#[repr(C)]
struct HorizonRattleLightClosestScanSkyChunk16x16Result {
    status: u32,
    value_light_len: usize,
    value_lowest_len: usize,
    value_max_lowest: usize,
}

/// ```text
/// Returns the entire light image and exactly 256 lowest values in Z/X
/// order. The caller scatters these rows into the validated lowest plane.
///
/// Rattle: pub fn scan_sky_chunk_16x16( states: &[u16], light: &[u8], lowest_len: usize, w: usize, x: usize, z: usize, start: usize, flags: &[u8], table: &[u8], types: usize, down: u8, ) -> Option<Sky>
///   ensures { let f = specs.rays states.now flags.now table.now types down start w x z in elim result [ | Some v ↦ specs.sky_ok w x z start lowest_len (length states.now) (length light.now) (length flags.now) (2 ^ usize_bits) × specs.sky_image f light.now w x z start v.light v.lowest v.max_lowest | None ↦ specs.sky_bad w x z start lowest_len (length states.now) (length light.now) (length flags.now) (2 ^ usize_bits) ⊎ (specs.rejected f 256 ≡ true) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn scan_sky_chunk_16x16(states: &[u16], light: &[u8], lowest_len: usize, w: usize, x: usize, z: usize, start: usize, flags: &[u8], table: &[u8], types: usize, down: u8) -> Option<Sky> {
    let mut rl_out_value_light = vec![0u8; 256];
    let mut rl_out_value_lowest = vec![0usize; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().scan_sky_chunk_16x16)(states.as_ptr(), states.len(), light.as_ptr(), light.len(), lowest_len, w, x, z, start, flags.as_ptr(), flags.len(), table.as_ptr(), table.len(), types, down, rl_out_value_light.as_mut_ptr(), rl_out_value_light.len(), rl_out_value_lowest.as_mut_ptr(), rl_out_value_lowest.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_light.resize(rl_out_value_light.len().max(rl_it.value_light_len), 0);
        rl_out_value_lowest.resize(rl_out_value_lowest.len().max(rl_it.value_lowest_len), 0);
    };
    rl_out_value_light.truncate(rl_it.value_light_len);
    rl_out_value_lowest.truncate(rl_it.value_lowest_len);
    if rl_it.status == 1 { None } else { Some(Sky { light: rl_out_value_light, lowest: rl_out_value_lowest, max_lowest: rl_it.value_max_lowest }) }
}
