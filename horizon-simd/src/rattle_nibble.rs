//! Horizon slice adapters for the generated Rust kernels.
//!
//! Note: Rattle's `-O3` backend emits AVX2 vector instructions (e.g. inside `merge_nibble_layers`)
//! without an internal CPUID guard, so we gate FFI calls behind Horizon's `Avx2Token` and fall
//! back to Horizon's detected ISA on pre-AVX2 x86-64 CPUs.
use super::SectionLightKind;
use crate::{Avx2Token, Isa};
use horizon_rattle_nibble as kernels;

#[inline]
fn rattle_avx2_ready() -> bool {
    Avx2Token::try_new().is_some()
}

pub fn pack_nibbles_from_u8_rows(light: &[u8; 4096], shift: u32, rows_out: &mut [u64; 256]) {
    assert!(shift < 8, "pack_nibbles_from_u8_rows: shift ({shift}) >= 8");
    if !rattle_avx2_ready() {
        super::pack_nibbles_from_u8_rows_with_isa(light, shift, rows_out, Isa::detect());
        return;
    }
    let result =
        kernels::pack_nibbles_from_u8_rows(light, shift).expect("Rattle rejected validated input");
    rows_out.copy_from_slice(&result);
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
    let result =
        kernels::pack_both_nibbles_from_u8_rows(light).expect("Rattle rejected validated input");
    sky_out.copy_from_slice(&result.sky_rows);
    block_out.copy_from_slice(&result.block_rows);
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
    let result = kernels::classify_and_pack_strided_section(
        light, base, y_stride, z_stride, valid_y, fill_byte,
    )
    .expect("Rattle rejected validated input");
    sky_out.copy_from_slice(&result.sky_rows);
    block_out.copy_from_slice(&result.block_rows);
    SectionLightKind {
        first: result.first,
        sky_varies: result.sky_varies,
        block_varies: result.block_varies,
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
    let result = kernels::unpack_nibble_rows_to_u8(rows, out, shift, rest, or)
        .expect("Rattle rejected validated input");
    out.copy_from_slice(&result);
}

pub fn merge_nibble_layers(sky: &[u8; 2048], block: &[u8; 2048], out: &mut [u8; 4096]) {
    if !rattle_avx2_ready() {
        super::merge_nibble_layers_with_isa(sky, block, out, Isa::detect());
        return;
    }
    let result = kernels::merge_nibble_layers(sky, block).expect("Rattle rejected validated input");
    out.copy_from_slice(&result);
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
    let result =
        kernels::merge_nibble_rows(sky, block, out.len()).expect("Rattle rejected validated input");
    out.copy_from_slice(&result);
}
