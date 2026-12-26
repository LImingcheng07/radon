//! Differential checks for the default feature route and independent explicit ISAs.
#![cfg(all(
    feature = "rattle-light-closest-verified",
    target_os = "linux",
    target_arch = "x86_64",
    target_env = "gnu",
    target_pointer_width = "64"
))]

use horizon_rattle_light_closest as raw;
use horizon_simd::{Avx2Token, Isa, closest::*, light::*};
use std::panic::{AssertUnwindSafe, catch_unwind};

fn references() -> [Isa; 2] {
    [Isa::Scalar, Isa::detect()]
}

fn origin(region_w: usize, x_base: usize, z_base: usize) -> ChunkOrigin {
    ChunkOrigin {
        region_w,
        x_base,
        z_base,
    }
}

fn section(c: ChunkOrigin, y_base: usize) -> SectionOrigin {
    SectionOrigin {
        region_w: c.region_w,
        x_base: c.x_base,
        z_base: c.z_base,
        y_base,
    }
}

fn rng() -> impl FnMut() -> i32 {
    let mut s = 0x4f123467d3aab3c5u64;
    move || {
        s ^= s << 13;
        s ^= s >> 7;
        s ^= s << 17;
        (s >> 32) as i32
    }
}

#[test]
fn raw_fixed_lengths_and_both_tie_orders() {
    assert_eq!(
        closest4_12_i32(&[0; 12], &[7; 12], 0),
        ([7; 4], [11, 10, 9, 8])
    );
    if Avx2Token::try_new().is_none() {
        return;
    }
    assert!(raw::is_proved());
    let p = raw::closest4_12_i32(&[0; 12], &[7; 12], 0).unwrap();
    assert_eq!([p.a, p.b, p.c, p.d].map(|k| k % 16), [0, 1, 2, 3]);
    for n in [0, 1, 11, 13, 16] {
        let short = vec![0; n];
        let valid = [0; 12];
        for (a, b) in [(&short[..], &valid[..]), (&valid[..], &short[..])] {
            assert!(raw::closest4_12_i32(a, b, 0).is_none());
            assert!(raw::horizontal_sq_12_i32(a, b, 0, 0).is_none());
        }
    }
}

#[test]
fn all_two_distance_tie_patterns() {
    for mask in 0..4096 {
        for (lo, hi) in [(1, 2), (i32::MIN, i32::MAX), (0x07ff_ffff, 0x0800_0000)] {
            let hs = core::array::from_fn(|j| if mask & (1 << j) == 0 { lo } else { hi });
            let got = closest4_12_i32(&[0; 12], &hs, 0);
            for isa in references() {
                assert_eq!(got, closest4_12_i32_with_isa(&[0; 12], &hs, 0, isa));
            }
        }
    }
}

#[test]
fn wrapping_coordinates_and_full_signed_distances() {
    let mut random = rng();
    let special = [i32::MIN, i32::MAX, -65536, -46341, -1, 0, 1, 46341, 65536];
    for t in 0..4096 {
        let mut next = || {
            if t < 128 {
                special[random() as usize % special.len()]
            } else {
                random()
            }
        };
        let (x, z, y) = (next(), next(), next());
        let xs = core::array::from_fn(|_| next());
        let zs = core::array::from_fn(|_| next());
        let ys = core::array::from_fn(|_| next());
        let mut out = [42; 12];
        horizontal_sq_12_i32(&xs, &zs, x, z, &mut out);
        let hs = if t % 2 == 0 {
            out
        } else {
            core::array::from_fn(|_| next())
        };
        let (d, slots) = closest4_12_i32(&ys, &hs, y);
        assert!(slots.iter().all(|&i| i < 12));
        for j in 1..4 {
            assert!(d[j - 1] < d[j] || (d[j - 1] == d[j] && slots[j - 1] > slots[j]));
        }
        for isa in references() {
            let mut want = [0; 12];
            horizontal_sq_12_i32_with_isa(&xs, &zs, x, z, &mut want, isa);
            assert_eq!(out, want);
            assert_eq!((d, slots), closest4_12_i32_with_isa(&ys, &hs, y, isa));
        }
    }
}

#[test]
fn every_byte_mask_and_simd_tail() {
    for len in (0..=65).chain([127, 128, 129, 256, 4096]) {
        let bytes: Vec<u8> = (0..len).map(|i| (i * 37 + 11) as u8).collect();
        for mask in 0..=255 {
            let mut got = bytes.clone();
            or_byte_slice(&mut got, mask);
            for isa in references() {
                let mut want = bytes.clone();
                or_byte_slice_with_isa(&mut want, mask, isa);
                assert_eq!(got, want);
            }
        }
    }
}

#[test]
fn layers_preserve_padding_and_accept_minimal_last_plane() {
    for w in [16, 19, 32, 48] {
        for c in [
            origin(w, 0, 0),
            origin(w, w - 16, w - 16),
            origin(w, (w - 16) / 2, (w - 16) / 3),
        ] {
            for lo in 0..=4 {
                for end in 0usize..=4 {
                    let n = end.saturating_sub(1) * w * w + (c.z_base + 15) * w + c.x_base + 16;
                    let bytes: Vec<u8> = (0..n).map(|i| (i * 29) as u8).collect();
                    for mask in [0, 1, 0x5a, 0xf0, 255] {
                        let mut got = bytes.clone();
                        or_chunk_layers_16x16(&mut got, c, lo..end, mask);
                        for isa in references() {
                            let mut want = bytes.clone();
                            or_chunk_layers_16x16_with_isa(&mut want, c, lo..end, mask, isa);
                            assert_eq!(got, want);
                        }
                    }
                }
            }
        }
    }
}

#[test]
fn every_emitter_lane_and_high_bit() {
    for c in [origin(16, 0, 0), origin(23, 4, 7), origin(48, 32, 16)] {
        let w = c.region_w;
        let dst = vec![0xbeef; 17 * w * w + (c.z_base + 15) * w + c.x_base + 16];
        for pattern in 0..=17 {
            let src = core::array::from_fn(|i| {
                let v = [0, 0x7fff, 0x8000, 0xffff, (i as u32 * 97) & 65535][i % 5];
                let high = match pattern {
                    0 => 0,
                    17 => 0xffff_0000,
                    n if (i / 16 + n) % 16 == i % 16 => 1u32 << (15 + n),
                    _ => 0,
                };
                v | high
            });
            let mut got = dst.clone();
            let mut masks = [0xaaaa; 256];
            let any = scatter_narrow_section_u32_to_u16(&src, &mut got, section(c, 2), &mut masks);
            assert_eq!(any, pattern != 0);
            for isa in references() {
                let mut want = dst.clone();
                let mut expected = [0x5555; 256];
                let emitted = scatter_narrow_section_u32_to_u16_with_isa(
                    &src,
                    &mut want,
                    section(c, 2),
                    &mut expected,
                    isa,
                );
                assert_eq!(got, want);
                assert_eq!(masks, expected);
                assert_eq!(any, emitted);
            }
        }
    }
}

fn check_scan(states: &[u16], region: SkyScanRegion<'_>, tables: SkyTables<'_>) {
    let c = region.origin;
    let initial: Vec<u8> = (0..states.len()).map(|i| (37 * i + 3) as u8).collect();
    let mut got = initial.clone();
    let mut lows = vec![-11; (c.z_base + 15) * c.region_w + c.x_base + 16];
    let max = scan_sky_chunk_16x16(states, &mut got, &mut lows, region, tables);
    assert_eq!(max, *lows.iter().max().unwrap() as usize);
    for isa in references() {
        let mut want = initial.clone();
        let mut heights = vec![-11; lows.len()];
        let peak =
            scan_sky_chunk_16x16_with_isa(states, &mut want, &mut heights, region, tables, isa);
        assert_eq!(max, peak, "{region:?} {isa:?}");
        assert_eq!(lows, heights, "{region:?} {isa:?}");
        assert_eq!(got, want, "{region:?} {isa:?}");
    }
}

#[test]
fn sky_all_three_section_combinations_and_start_heights() {
    let w = 19;
    let origin = origin(w, 3, 1);
    let table = core::array::from_fn::<_, 16, _>(|i| {
        if i / 4 == 1 || i % 4 == 2 || i == 15 {
            0x80
        } else {
            0x01
        }
    });
    let tables = SkyTables {
        block_masks: &table,
        types: 4,
        down_bit: 0x80,
    };
    for case in 0..27usize {
        let flags = core::array::from_fn::<_, 3, _>(|i| ((case / 3usize.pow(i as u32)) % 3) as u8);
        let mut states = vec![0; w * w * 48];
        for y in 0..48 {
            for dz in 0..16 {
                for dx in 0..16 {
                    let p = y * w * w + (dz + 1) * w + dx + 3;
                    states[p] = match flags[y / 16] {
                        SECTION_ALL_SKY_TRANSPARENT => 0,
                        SECTION_ANY_SHAPED if dx == 0 && y % 16 == 0 => 16,
                        SECTION_ANY_SHAPED if dx == 1 && y % 16 == 15 => 32,
                        SECTION_ANY_SHAPED if dx == 2 && (y % 16 == 0 || y % 16 == 15) => 48,
                        SECTION_ANY_SHAPED if dx == 3 && y % 16 == 7 => 0x25,
                        _ if dx > 3 && dx < 15 && (y + dz + dx) % 17 == 0 => (dx as u16) & 15,
                        _ => 0,
                    };
                }
            }
        }
        for start_y in 0..48 {
            check_scan(
                &states,
                SkyScanRegion {
                    origin,
                    start_y,
                    section_flags: &flags,
                },
                tables,
            );
        }
    }
}

#[test]
fn sky_empty_and_optional_ceiling_flag() {
    let origin = origin(16, 0, 0);
    let tables = SkyTables {
        block_masks: &[],
        types: usize::MAX,
        down_bit: 0xff,
    };
    for start_y in [0, 1, 16, 32] {
        let n = if start_y == 0 { 0 } else { (start_y + 1) * 256 };
        let flags = vec![SECTION_ALL_SKY_TRANSPARENT; (start_y + 15) / 16];
        check_scan(
            &vec![0; n],
            SkyScanRegion {
                origin,
                start_y,
                section_flags: &flags,
            },
            tables,
        );
    }
}

fn panic_text(f: impl FnOnce()) -> String {
    let e = catch_unwind(AssertUnwindSafe(f)).expect_err("expected rejection");
    if let Some(s) = e.downcast_ref::<&str>() {
        (*s).to_owned()
    } else {
        e.downcast_ref::<String>().unwrap().clone()
    }
}

#[test]
fn layer_rejections_and_noop_order() {
    let bad = origin(16, usize::MAX, usize::MAX);
    for (range, mask) in [(3..3, 0xff), (usize::MAX..0, 1), (0..usize::MAX, 0)] {
        let mut got = [23; 3];
        or_chunk_layers_16x16(&mut got, bad, range.clone(), mask);
        assert_eq!(got, [23; 3]);
        if Avx2Token::try_new().is_some() {
            assert_eq!(
                raw::or_chunk_layers_16x16(
                    &got,
                    16,
                    bad.x_base,
                    bad.z_base,
                    range.start,
                    range.end,
                    mask
                ),
                Some(got.to_vec())
            );
        }
    }
    for (c, end) in [
        (bad, 1),
        (origin(16, 0, usize::MAX - 15), 1),
        (origin(15, 0, 0), 1),
        (origin(16, 0, 1), 1),
        (origin(usize::MAX, 0, 0), 1),
        (origin(16, 0, 0), usize::MAX),
        (origin(16, 0, 0), 1),
    ] {
        let got = panic_text(|| or_chunk_layers_16x16(&mut [0; 255], c, 0..end, 0xf0));
        for isa in references() {
            let want =
                panic_text(|| or_chunk_layers_16x16_with_isa(&mut [0; 255], c, 0..end, 0xf0, isa));
            assert_eq!(got, want);
        }
        if Avx2Token::try_new().is_some() {
            assert!(
                raw::or_chunk_layers_16x16(&[0; 255], c.region_w, c.x_base, c.z_base, 0, end, 0xf0)
                    .is_none()
            );
        }
    }
}

#[test]
fn scatter_rejections_and_messages() {
    let src = [0u32; 4096];
    let base = origin(16, 0, 0);
    for (c, y) in [
        (origin(16, usize::MAX - 15, 0), 0),
        (origin(16, 0, usize::MAX), 0),
        (origin(17, 2, 0), 0),
        (origin(17, 0, 2), 0),
        (origin(usize::MAX, 0, 0), 0),
        (base, usize::MAX),
        (base, usize::MAX - 15),
        (base, 0),
    ] {
        let s = section(c, y);
        let got = panic_text(|| {
            scatter_narrow_section_u32_to_u16(&src, &mut [0; 4095], s, &mut [0; 256]);
        });
        for isa in references() {
            let want = panic_text(|| {
                scatter_narrow_section_u32_to_u16_with_isa(
                    &src,
                    &mut [0; 4095],
                    s,
                    &mut [0; 256],
                    isa,
                );
            });
            assert_eq!(got, want);
        }
        if Avx2Token::try_new().is_some() {
            assert!(
                raw::scatter_narrow_section_u32_to_u16(
                    &src, &[0; 4095], c.region_w, c.x_base, c.z_base, y
                )
                .is_none()
            );
        }
    }
    if Avx2Token::try_new().is_some() {
        for n in [0, 4095, 4097] {
            assert!(
                raw::scatter_narrow_section_u32_to_u16(&vec![0; n], &[0; 4096], 16, 0, 0, 0)
                    .is_none()
            );
        }
    }
}

#[test]
fn sky_geometry_rejections_and_messages() {
    let base = origin(16, 0, 0);
    let tables = SkyTables {
        block_masks: &[],
        types: 0,
        down_bit: 1,
    };
    for (c, start_y, ns, nb, nl, nf) in [
        (origin(16, usize::MAX, 0), 1, 0, 0, 256, 1),
        (origin(16, 0, usize::MAX), 1, 0, 0, 256, 1),
        (origin(16, 1, 0), 0, 0, 0, 256, 0),
        (origin(16, 0, 1), 0, 0, 0, 256, 0),
        (origin(usize::MAX, 0, 0), 1, 0, 0, 256, 1),
        (base, 0, 0, 0, 255, 0),
        (base, usize::MAX, 512, 512, 256, 1),
        (base, 1, 511, 512, 256, 1),
        (base, 1, 512, 511, 256, 1),
        (base, 1, 512, 512, 256, 0),
        (base, 17, 4608, 4608, 256, 1),
    ] {
        let flags = vec![1; nf];
        let region = SkyScanRegion {
            origin: c,
            start_y,
            section_flags: &flags,
        };
        let states = vec![0; ns];
        let got = panic_text(|| {
            scan_sky_chunk_16x16(&states, &mut vec![0; nb], &mut vec![0; nl], region, tables);
        });
        for isa in references() {
            let want = panic_text(|| {
                scan_sky_chunk_16x16_with_isa(
                    &states,
                    &mut vec![0; nb],
                    &mut vec![0; nl],
                    region,
                    tables,
                    isa,
                );
            });
            assert_eq!(got, want);
        }
        if Avx2Token::try_new().is_some() {
            assert!(
                raw::scan_sky_chunk_16x16(
                    &states,
                    &vec![0; nb],
                    nl,
                    c.region_w,
                    c.x_base,
                    c.z_base,
                    start_y,
                    &flags,
                    &[],
                    0,
                    1
                )
                .is_none()
            );
        }
    }
}

#[test]
fn lazy_shape_table_rejections_and_previously_stopped_columns() {
    let mut states = [0; 768];
    states[512] = 0x20;
    let flags = [SECTION_ANY_SHAPED];
    let region = SkyScanRegion {
        origin: origin(16, 0, 0),
        start_y: 2,
        section_flags: &flags,
    };
    let tables = SkyTables {
        block_masks: &[0; 4],
        types: 2,
        down_bit: 1,
    };
    let got = panic_text(|| {
        scan_sky_chunk_16x16(&states, &mut [0; 768], &mut [0; 256], region, tables);
    });
    for isa in references() {
        let want = panic_text(|| {
            scan_sky_chunk_16x16_with_isa(
                &states,
                &mut [0; 768],
                &mut [0; 256],
                region,
                tables,
                isa,
            );
        });
        assert_eq!(got, want);
    }
    if Avx2Token::try_new().is_some() {
        for types in [2, usize::MAX] {
            assert!(
                raw::scan_sky_chunk_16x16(
                    &states,
                    &[0; 768],
                    256,
                    16,
                    0,
                    0,
                    2,
                    &flags,
                    tables.block_masks,
                    types,
                    1
                )
                .is_none()
            );
        }
    }
    states[256] = 0xfff1;
    states[0] = 0xfff0;
    check_scan(&states, region, tables);
}
