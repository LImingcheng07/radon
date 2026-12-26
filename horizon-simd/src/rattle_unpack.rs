//! Linux x86-64 adapters for the Rattle release library. All results are owned,
//! so a rejection can safely retry the original Horizon path. That path reproduces
//! the first bad palette index, length assertions and debug/release arithmetic.

use crate::{Avx2Token, Isa};
use horizon_rattle_unpack as kernels;

#[inline]
pub(super) fn available() -> bool {
    matches!(Isa::detect(), Isa::Avx2 | Isa::Avx512F) && Avx2Token::try_new().is_some()
}

pub(super) fn unpack_u4_to_u16(words: &[u64], out: &mut [u16]) -> Option<()> {
    let values = kernels::unpack_u4_to_u16(words, out.len())?;
    out.copy_from_slice(&values);
    Some(())
}

pub(super) fn unpack_u4_to_u32(words: &[u64], out: &mut [u32]) -> Option<()> {
    let values = kernels::unpack_u4_to_u32(words, out.len())?;
    out.copy_from_slice(&values);
    Some(())
}

pub(super) fn unpack_u8_to_u16(words: &[u64], out: &mut [u16]) -> Option<()> {
    let values = kernels::unpack_u8_to_u16(words, out.len())?;
    out.copy_from_slice(&values);
    Some(())
}

pub(super) fn unpack_u8_to_u32(words: &[u64], out: &mut [u32]) -> Option<()> {
    let values = kernels::unpack_u8_to_u32(words, out.len())?;
    out.copy_from_slice(&values);
    Some(())
}

pub(super) fn unpack_u4_mapped_u16(words: &[u64], map: &[u16], out: &mut [u16]) -> Option<()> {
    let values = kernels::unpack_u4_mapped_u16(words, map, out.len())?;
    out.copy_from_slice(&values);
    Some(())
}

pub(super) fn unpack_u4_mapped_u32(words: &[u64], map: &[u32], out: &mut [u32]) -> Option<()> {
    let values = kernels::unpack_u4_mapped_u32(words, map, out.len())?;
    out.copy_from_slice(&values);
    Some(())
}

pub(super) fn scan_u4_plane_hits(
    words: &[u64; 16],
    lut: &[u8; 16],
    rem: &[u8; 256],
    hits_out: &mut [u8; 256],
) -> Option<[u64; 4]> {
    let plane = kernels::scan_u4_plane_hits(words, lut, rem)?;
    hits_out.copy_from_slice(&plane.hits);
    Some([plane.bits0, plane.bits1, plane.bits2, plane.bits3])
}

pub(super) fn scan_u4_section_heights(
    words: &[u64; 256],
    lut: &[u8; 16],
    base_rel_height: u16,
    map_count: usize,
    rem: &mut [u8; 256],
    heights: &mut [[u16; 256]; 7],
    remaining_per_map: &mut [u16; 7],
) -> Option<()> {
    let section = kernels::scan_u4_section_heights(
        words,
        lut,
        base_rel_height,
        map_count,
        rem,
        heights.as_flattened(),
        remaining_per_map,
    )?;
    rem.copy_from_slice(&section.rem);
    heights.as_flattened_mut().copy_from_slice(&section.heights);
    remaining_per_map.copy_from_slice(&section.left);
    Some(())
}
