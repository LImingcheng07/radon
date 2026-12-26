//! Safe adapter for the Linux x86-64 release export. Only the default
//! functions enter here. Explicit ISA selection stays available as an oracle.

use crate::light::{self, ChunkOrigin, SectionOrigin, SkyScanRegion, SkyTables};
use crate::{Avx2Token, Isa};
use core::ops::Range;
use horizon_rattle_light_closest as kernels;

/// The generated shared library can use AVX2 without an internal CPU check.
pub(crate) struct Verified {
    _avx2: Avx2Token,
}

impl Verified {
    #[inline]
    pub(crate) fn detect() -> Option<Self> {
        if matches!(Isa::detect(), Isa::Avx2 | Isa::Avx512F) {
            Avx2Token::try_new().map(|token| Self { _avx2: token })
        } else {
            None
        }
    }

    pub(crate) fn horizontal_sq_12_i32(
        self,
        xs: &[i32; 12],
        zs: &[i32; 12],
        x: i32,
        z: i32,
        out: &mut [i32; 12],
    ) {
        let values = kernels::horizontal_sq_12_i32(
            &xs.map(i32::cast_unsigned),
            &zs.map(i32::cast_unsigned),
            x as u32,
            z as u32,
        )
        .expect("fixed twelve-cell inputs");
        for (dst, value) in out.iter_mut().zip(values) {
            *dst = value as i32;
        }
    }

    pub(crate) fn closest4_12_i32(
        self,
        ys: &[i32; 12],
        horiz: &[i32; 12],
        y: i32,
    ) -> ([i32; 4], [u8; 4]) {
        // The verified key orders slots from low to high. Vanilla inserts
        // ties ahead of older entries, so slot i is input position 11-i.
        let reversed = |v: &[i32; 12]| -> [u32; 12] { core::array::from_fn(|i| v[11 - i] as u32) };
        let result = kernels::closest4_12_i32(&reversed(ys), &reversed(horiz), y as u32)
            .expect("fixed twelve-cell inputs");
        let keys = [result.a, result.b, result.c, result.d];
        (
            keys.map(|k| ((k >> 4) as u32 ^ 0x8000_0000) as i32),
            keys.map(|k| 11 - (k & 15) as u8),
        )
    }

    pub(crate) fn or_byte_slice(self, dst: &mut [u8], mask: u8) {
        if !dst.is_empty() && mask != 0 {
            dst.copy_from_slice(&kernels::or_byte_slice(dst, mask));
        }
    }

    pub(crate) fn or_chunk_layers_16x16(
        self,
        dst: &mut [u8],
        origin: ChunkOrigin,
        y_range: Range<usize>,
        mask: u8,
    ) {
        if y_range.is_empty() || mask == 0 {
            return;
        }
        light::assert_chunk_layer_bounds(dst.len(), origin, &y_range);
        let result = kernels::or_chunk_layers_16x16(
            dst,
            origin.region_w,
            origin.x_base,
            origin.z_base,
            y_range.start,
            y_range.end,
            mask,
        )
        .expect("validated chunk bounds");
        dst.copy_from_slice(&result);
    }

    pub(crate) fn scatter_narrow_section_u32_to_u16(
        self,
        src: &[u32; 4096],
        states: &mut [u16],
        origin: SectionOrigin,
        emit_masks: &mut [u16; 256],
    ) -> bool {
        light::assert_section_bounds(states.len(), origin);
        let result = kernels::scatter_narrow_section_u32_to_u16(
            src,
            states,
            origin.region_w,
            origin.x_base,
            origin.z_base,
            origin.y_base,
        )
        .expect("validated section bounds");
        states.copy_from_slice(&result.states);
        emit_masks.copy_from_slice(&result.masks);
        result.any
    }

    pub(crate) fn scan_sky_chunk_16x16(
        self,
        states: &[u16],
        light: &mut [u8],
        lowest: &mut [i32],
        region: SkyScanRegion<'_>,
        tables: SkyTables<'_>,
    ) -> usize {
        light::assert_sky_scan_bounds(states.len(), light.len(), lowest.len(), region);
        let ChunkOrigin {
            region_w,
            x_base,
            z_base,
        } = region.origin;
        let Some(result) = kernels::scan_sky_chunk_16x16(
            states,
            light,
            lowest.len(),
            region_w,
            x_base,
            z_base,
            region.start_y,
            region.section_flags,
            tables.block_masks,
            tables.types,
            tables.down_bit,
        ) else {
            // For malformed shape tables reproduce the original backend's
            // lazy lookup, including any partial writes and panic message.
            return light::scan_sky_chunk_16x16_with_isa(
                states,
                light,
                lowest,
                region,
                tables,
                Isa::detect(),
            );
        };
        light.copy_from_slice(&result.light);
        for (dz, row) in result.lowest.chunks_exact(16).enumerate() {
            let base = (z_base + dz) * region_w + x_base;
            for (dst, &height) in lowest[base..base + 16].iter_mut().zip(row) {
                *dst = height as i32;
            }
        }
        result.max_lowest
    }
}
