//! Horizon slice adapters for the verified Rattle kernels.
//!
//! Note: Rattle's `-O3` backend emits AVX2 vector instructions (e.g. inside `merge_nibble_layers`)
//! without an internal CPUID guard, so we gate FFI calls behind Horizon's `Avx2Token` and fall
//! back to Horizon's detected ISA on pre-AVX2 x86-64 CPUs.
use super::SectionLightKind;
use crate::{Avx2Token, Isa};
use horizon_rattle_nibble::into as kernels;

#[inline]
fn rattle_avx2_ready() -> bool {
    matches!(Isa::detect(), Isa::Avx2 | Isa::Avx512F) && Avx2Token::try_new().is_some()
}

pub fn pack_nibbles_from_u8_rows(light: &[u8; 4096], shift: u32, rows_out: &mut [u64; 256]) {
    assert!(shift < 8, "pack_nibbles_from_u8_rows: shift ({shift}) >= 8");
    if !rattle_avx2_ready() {
        super::pack_nibbles_from_u8_rows_with_isa(light, shift, rows_out, Isa::detect());
        return;
    }
    kernels::pack_nibbles_from_u8_rows(light, shift, rows_out);
}

pub fn pack_both_nibbles_from_u8_rows(
    light: &[u8; 4096],
    sky_out: &mut [u64; 256],
    block_out: &mut [u64; 256],
) {
    if !rattle_avx2_ready() {
        super::pack_both_nibbles_from_u8_rows_with_isa(light, sky_out, block_out, Isa::detect());
        return;
    }
    kernels::pack_both_nibbles_from_u8_rows(light, sky_out, block_out);
}

pub fn classify_and_pack_strided_section(
    light: &[u8],
    base: usize,
    y_stride: usize,
    z_stride: usize,
    valid_y: usize,
    fill_byte: u8,
    sky_out: &mut [u64; 256],
    block_out: &mut [u64; 256],
) -> SectionLightKind {
    assert!(
        valid_y <= 16,
        "classify_and_pack_strided_section: valid_y ({valid_y}) > 16"
    );
    if valid_y != 0 {
        let max_end = base
            .checked_add(
                (valid_y - 1)
                    .checked_mul(y_stride)
                    .expect("y_stride overflow"),
            )
            .and_then(|v| v.checked_add(15usize.checked_mul(z_stride)?))
            .and_then(|v| v.checked_add(16))
            .expect("classify_and_pack_strided_section: offset overflow");
        assert!(
            max_end <= light.len(),
            "classify_and_pack_strided_section: max_end ({max_end}) > light.len() ({})",
            light.len()
        );
    }
    if !rattle_avx2_ready() {
        return super::classify_and_pack_strided_section_with_isa(
            light,
            base,
            y_stride,
            z_stride,
            valid_y,
            fill_byte,
            sky_out,
            block_out,
            Isa::detect(),
        );
    }
    let (first, sky_varies, block_varies) = kernels::classify_and_pack_strided_section(
        light, base, y_stride, z_stride, valid_y, fill_byte, sky_out, block_out,
    );
    SectionLightKind {
        first,
        sky_varies,
        block_varies,
    }
}

pub fn unpack_nibble_rows_to_u8(rows: &[u64], out: &mut [u8], shift: u32, rest: u8, or: bool) {
    assert!(shift < 8, "unpack_nibble_rows_to_u8: shift ({shift}) >= 8");
    let needed = out.len().div_ceil(16);
    assert!(
        rows.len() >= needed,
        "unpack_nibble_rows_to_u8: rows.len() ({}) < required ({needed})",
        rows.len()
    );
    if !rattle_avx2_ready() {
        super::unpack_nibble_rows_to_u8_with_isa(rows, out, shift, rest, or, Isa::detect());
        return;
    }
    // The wrapper takes separate &[u8] and &mut [u8] arguments. Give it
    // read-only zeros for overwrite, or a stack snapshot for in-place OR.
    // Split on row boundaries so scratch space stays bounded for long slices.
    static ZERO: [u8; 4096] = [0; 4096];
    for (rows, out) in rows.chunks(256).zip(out.chunks_mut(4096)) {
        let mut snapshot;
        let init = if or {
            snapshot = [0u8; 4096];
            snapshot[..out.len()].copy_from_slice(out);
            &snapshot[..out.len()]
        } else {
            &ZERO[..out.len()]
        };
        kernels::unpack_nibble_rows_to_u8(rows, init, shift, rest, or, out);
    }
}

pub fn merge_nibble_layers(sky: &[u8; 2048], block: &[u8; 2048], out: &mut [u8; 4096]) {
    if !rattle_avx2_ready() {
        super::merge_nibble_layers_with_isa(sky, block, out, Isa::detect());
        return;
    }
    kernels::merge_nibble_layers(sky, block, out);
}

pub fn merge_nibble_rows(sky: &[u64], block: &[u64], out: &mut [u8]) {
    let needed = out.len().div_ceil(16);
    assert!(
        sky.len() >= needed && block.len() >= needed,
        "merge_nibble_rows: row slices ({}, {}) < required ({needed})",
        sky.len(),
        block.len()
    );
    if !rattle_avx2_ready() {
        super::merge_nibble_rows_with_isa(sky, block, out, Isa::detect());
        return;
    }
    kernels::merge_nibble_rows(sky, block, out);
}
