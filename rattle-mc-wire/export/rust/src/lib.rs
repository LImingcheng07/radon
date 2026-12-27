//! horizon_rattle_mc_wire, a Rattle library. PROVED. Written by `rattle-litewait export`.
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
    static BYTES: &[u8] = include_bytes!("../libhorizon_rattle_mc_wire.so");

    /// Loads it from memory, so that a program needs no other file beside it.
    pub fn load() -> *mut c_void {
        // SAFETY: each pointer is to memory that lives through its call, and the library's own start has no conditions.
        unsafe {
            let file = memfd_create(b"horizon_rattle_mc_wire\0".as_ptr().cast(), 1);
            assert!(file >= 0, "horizon_rattle_mc_wire: memfd_create failed: {}", std::io::Error::last_os_error());
            let mut rest = BYTES;
            while !rest.is_empty() {
                let count = write(file, rest.as_ptr().cast(), rest.len());
                assert!(count > 0, "horizon_rattle_mc_wire: write failed: {}", std::io::Error::last_os_error());
                rest = &rest[count as usize..];
            }
            let path = format!("/proc/self/fd/{file}\0");
            let library = dlopen(path.as_ptr().cast(), 2);
            if library.is_null() {
                panic!("horizon_rattle_mc_wire: dlopen failed: {}", CStr::from_ptr(dlerror()).to_string_lossy());
            }
            // The file stays open: dlopen knows a library by its path, so the next one to load can't have this number.
            library
        }
    }

    pub fn find(library: *mut c_void, name: &CStr) -> *mut c_void {
        // SAFETY: `library` came from `load`, which never closes it.
        let found = unsafe { dlsym(library, name.as_ptr()) };
        assert!(!found.is_null(), "horizon_rattle_mc_wire: the library has no {name:?}");
        found
    }
}

struct Api {
    is_proved: unsafe extern "C" fn() -> bool,
    bswap_u64_slice: unsafe extern "C" fn(*const u64, usize, *mut u64, usize) -> HorizonRattleMcWireBswapU64SliceResult,
    pack_block_pos_batch: unsafe extern "C" fn(*const i32, usize, *const i32, usize, *const i32, usize, *mut u64, usize) -> HorizonRattleMcWirePackBlockPosBatchResult,
    unpack_block_pos_batch: unsafe extern "C" fn(*const u64, usize, *mut i32, usize, *mut i32, usize, *mut i32, usize) -> HorizonRattleMcWireUnpackBlockPosBatchResult,
    encode_varint_slice: unsafe extern "C" fn(*const u32, usize, *mut u8, usize) -> HorizonRattleMcWireEncodeVarintSliceResult,
    decode_varint_slice: unsafe extern "C" fn(*const u8, usize, usize, *mut u32, usize) -> HorizonRattleMcWireDecodeVarintSliceResult,
}

fn rl_api() -> &'static Api {
    static API: OnceLock<Api> = OnceLock::new();
    API.get_or_init(|| {
        let library = library::load();
        // SAFETY: these are the types that the same export gave the library's functions.
        unsafe {
            Api {
                is_proved: std::mem::transmute(library::find(library, c"horizon_rattle_mc_wire_is_proved")),
                bswap_u64_slice: std::mem::transmute(library::find(library, c"horizon_rattle_mc_wire_bswap_u64_slice")),
                pack_block_pos_batch: std::mem::transmute(library::find(library, c"horizon_rattle_mc_wire_pack_block_pos_batch")),
                unpack_block_pos_batch: std::mem::transmute(library::find(library, c"horizon_rattle_mc_wire_unpack_block_pos_batch")),
                encode_varint_slice: std::mem::transmute(library::find(library, c"horizon_rattle_mc_wire_encode_varint_slice")),
                decode_varint_slice: std::mem::transmute(library::find(library, c"horizon_rattle_mc_wire_decode_varint_slice")),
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
pub struct UnpackedBlockPos {
    pub xs: Vec<i32>,
    pub ys: Vec<i32>,
    pub zs: Vec<i32>,
}

#[derive(Clone, Debug, PartialEq)]
pub struct DecodedVarInts {
    pub values: Vec<u32>,
    pub consumed: usize,
}

#[repr(C)]
struct HorizonRattleMcWireBswapU64SliceResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Reverse each word between native little-endian and network byte order.
///
/// Rattle: pub fn bswap_u64_slice(words: &[u64]) -> Vec<u64>
///   ensures { (length result ≡ length words.now) × (result ≡ specs.bswap_words words.now) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn bswap_u64_slice(words: &[u64]) -> Vec<u64> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().bswap_u64_slice)(words.as_ptr(), words.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattleMcWirePackBlockPosBatchResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Place X, Z, Y in bits 63..38, 37..12, 11..0. Reject unequal input lengths.
///
/// Rattle: pub fn pack_block_pos_batch(xs: &[i32], ys: &[i32], zs: &[i32]) -> Option<Vec<u64>>
///   ensures { elim result [ | Some out ↦ (length xs.now ≡ length ys.now) × (length xs.now ≡ length zs.now) × (length out ≡ length xs.now) × (out ≡ specs.packed xs.now ys.now zs.now (length xs.now)) | None ↦ (length xs.now ≢ length ys.now) ⊎ (length xs.now ≢ length zs.now) ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn pack_block_pos_batch(xs: &[i32], ys: &[i32], zs: &[i32]) -> Option<Vec<u64>> {
    let mut rl_out_value = vec![0u64; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().pack_block_pos_batch)(xs.as_ptr(), xs.len(), ys.as_ptr(), ys.len(), zs.as_ptr(), zs.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    if rl_it.status == 1 { None } else { Some(rl_out_value) }
}

#[repr(C)]
struct HorizonRattleMcWireUnpackBlockPosBatchResult {
    status: u32,
    value_xs_len: usize,
    value_ys_len: usize,
    value_zs_len: usize,
}

/// ```text
/// Extract all three coordinates with their own signed field widths.
///
/// Rattle: pub fn unpack_block_pos_batch(packed: &[u64]) -> UnpackedBlockPos
///   ensures { (length result.xs ≡ length packed.now) × (length result.ys ≡ length packed.now) × (length result.zs ≡ length packed.now) × (result.xs ≡ specs.axis packed.now 274877906944 33554432 (length packed.now)) × (result.ys ≡ specs.axis packed.now 1 2048 (length packed.now)) × (result.zs ≡ specs.axis packed.now 4096 33554432 (length packed.now)) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn unpack_block_pos_batch(packed: &[u64]) -> UnpackedBlockPos {
    let mut rl_out_value_xs = vec![0i32; 256];
    let mut rl_out_value_ys = vec![0i32; 256];
    let mut rl_out_value_zs = vec![0i32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().unpack_block_pos_batch)(packed.as_ptr(), packed.len(), rl_out_value_xs.as_mut_ptr(), rl_out_value_xs.len(), rl_out_value_ys.as_mut_ptr(), rl_out_value_ys.len(), rl_out_value_zs.as_mut_ptr(), rl_out_value_zs.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_xs.resize(rl_out_value_xs.len().max(rl_it.value_xs_len), 0);
        rl_out_value_ys.resize(rl_out_value_ys.len().max(rl_it.value_ys_len), 0);
        rl_out_value_zs.resize(rl_out_value_zs.len().max(rl_it.value_zs_len), 0);
    };
    rl_out_value_xs.truncate(rl_it.value_xs_len);
    rl_out_value_ys.truncate(rl_it.value_ys_len);
    rl_out_value_zs.truncate(rl_it.value_zs_len);
    UnpackedBlockPos { xs: rl_out_value_xs, ys: rl_out_value_ys, zs: rl_out_value_zs }
}

#[repr(C)]
struct HorizonRattleMcWireEncodeVarintSliceResult {
    status: u32,
    value_len: usize,
}

/// ```text
/// Encode the Java int bit patterns consecutively, without a count prefix.
///
/// Rattle: pub fn encode_varint_slice(values: &[u32]) -> Vec<u8>
///   ensures { (result ≡ specs.encode_varints values.now) × (length result ≤ 5 * length values.now) }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn encode_varint_slice(values: &[u32]) -> Vec<u8> {
    let mut rl_out_value = vec![0u8; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().encode_varint_slice)(values.as_ptr(), values.len(), rl_out_value.as_mut_ptr(), rl_out_value.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value.resize(rl_out_value.len().max(rl_it.value_len), 0);
    };
    rl_out_value.truncate(rl_it.value_len);
    rl_out_value
}

#[repr(C)]
struct HorizonRattleMcWireDecodeVarintSliceResult {
    status: u32,
    value_values_len: usize,
    value_consumed: usize,
}

/// ```text
/// Read exactly the requested count and report where the next field begins.
///
/// Rattle: pub fn decode_varint_slice(bytes: &[u8], expected_count: usize) -> Option<DecodedVarInts>
///   ensures { elim result [ | Some out ↦ (length out.values ≡ expected_count) × (out.consumed ≤ length bytes.now) × (specs.decode_varints bytes.now expected_count ≡ Some (out.values, out.consumed)) | None ↦ specs.decode_varints bytes.now expected_count ≡ None ] }
///
/// PROVED of the source, for all arguments: it has no undefined behaviour, never panics and always ends.
/// ```
pub fn decode_varint_slice(bytes: &[u8], expected_count: usize) -> Option<DecodedVarInts> {
    let mut rl_out_value_values = vec![0u32; 256];
    let rl_it = loop {
        // SAFETY: the pointers are to memory that the borrows keep, with its true length, and the library keeps none.
        let rl_it = unsafe { (rl_api().decode_varint_slice)(bytes.as_ptr(), bytes.len(), expected_count, rl_out_value_values.as_mut_ptr(), rl_out_value_values.len()) };
        if rl_it.status != 3 {
            break rl_it;
        }
        rl_out_value_values.resize(rl_out_value_values.len().max(rl_it.value_values_len), 0);
    };
    rl_out_value_values.truncate(rl_it.value_values_len);
    if rl_it.status == 1 { None } else { Some(DecodedVarInts { values: rl_out_value_values, consumed: rl_it.value_consumed }) }
}
