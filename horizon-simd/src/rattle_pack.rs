//! Horizon slice adapters for the generated verified Rust `pack` kernels.
//!
//! Note: Rattle's `-O3` backend may emit AVX2 vector instructions without an internal CPUID guard,
//! so we gate FFI calls behind Horizon's `Avx2Token` and fall back to Horizon's detected ISA on
//! pre-AVX2 x86-64 CPUs.
use crate::{Avx2Token, Isa};
use horizon_rattle_pack as kernels;

#[inline]
fn rattle_avx2_ready() -> bool {
    matches!(Isa::detect(), Isa::Avx2 | Isa::Avx512F) && Avx2Token::try_new().is_some()
}

pub fn pack_u32_to_u4(src: &[u32], words: &mut [u64]) {
    let needed = src.len().div_ceil(16);
    assert!(
        words.len() >= needed,
        "pack_u32_to_u4: words.len() ({}) < required ({needed})",
        words.len()
    );
    if src.is_empty() {
        return;
    }
    if !rattle_avx2_ready() {
        super::pack_u32_to_u4_with_isa(src, words, Isa::detect());
        return;
    }
    let result = kernels::pack_u32_to_u4(src);
    words[..needed].copy_from_slice(&result);
}

pub fn pack_u32_to_u8(src: &[u32], words: &mut [u64]) {
    let needed = src.len().div_ceil(8);
    assert!(
        words.len() >= needed,
        "pack_u32_to_u8: words.len() ({}) < required ({needed})",
        words.len()
    );
    if src.is_empty() {
        return;
    }
    if !rattle_avx2_ready() {
        super::pack_u32_to_u8_with_isa(src, words, Isa::detect());
        return;
    }
    let result = kernels::pack_u32_to_u8(src);
    words[..needed].copy_from_slice(&result);
}

pub fn pack_u16_to_u4(src: &[u16], words: &mut [u64]) {
    let needed = src.len().div_ceil(16);
    assert!(
        words.len() >= needed,
        "pack_u16_to_u4: words.len() ({}) < required ({needed})",
        words.len()
    );
    if src.is_empty() {
        return;
    }
    if !rattle_avx2_ready() {
        super::pack_u16_to_u4_with_isa(src, words, Isa::detect());
        return;
    }
    let result = kernels::pack_u16_to_u4(src);
    words[..needed].copy_from_slice(&result);
}

pub fn pack_u16_to_u8(src: &[u16], words: &mut [u64]) {
    let needed = src.len().div_ceil(8);
    assert!(
        words.len() >= needed,
        "pack_u16_to_u8: words.len() ({}) < required ({needed})",
        words.len()
    );
    if src.is_empty() {
        return;
    }
    if !rattle_avx2_ready() {
        super::pack_u16_to_u8_with_isa(src, words, Isa::detect());
        return;
    }
    let result = kernels::pack_u16_to_u8(src);
    words[..needed].copy_from_slice(&result);
}

pub fn remap_u4_words(words: &[u64], remap: &[u8; 16], out: &mut [u64]) {
    assert!(
        out.len() >= words.len(),
        "remap_u4_words: out.len() ({}) < words.len() ({})",
        out.len(),
        words.len()
    );
    if words.is_empty() {
        return;
    }
    if !rattle_avx2_ready() {
        super::remap_u4_words_with_isa(words, remap, out, Isa::detect());
        return;
    }
    let result = kernels::remap_u4_words(words, remap).expect("Rattle rejected validated input");
    out[..words.len()].copy_from_slice(&result);
}

pub fn remap_u4_words_in_place(words: &mut [u64], remap: &[u8; 16]) {
    if words.is_empty() {
        return;
    }
    if !rattle_avx2_ready() {
        super::remap_u4_words_in_place_with_isa(words, remap, Isa::detect());
        return;
    }
    let result = kernels::remap_u4_words(words, remap).expect("Rattle rejected validated input");
    words.copy_from_slice(&result);
}

pub fn count_u4_mask(words: &[u64], mask16: &[u8; 16]) -> u32 {
    if words.is_empty() {
        return 0;
    }
    if !rattle_avx2_ready() {
        return super::count_u4_mask_with_isa(words, mask16, Isa::detect());
    }
    kernels::count_u4_mask(words, mask16).expect("Rattle rejected validated input")
}
