#![cfg(all(
    feature = "rattle-unpack-verified",
    target_os = "linux",
    target_arch = "x86_64",
    target_env = "gnu",
    target_pointer_width = "64"
))]

use horizon_rattle_unpack as kernels;
use horizon_simd::{Avx2Token, Isa, unpack::*};
use std::{array, panic};

// The generated shared object has no CPUID dispatch of its own.
fn avx2() -> bool {
    Avx2Token::try_new().is_some()
}

fn panic_text(f: impl FnOnce()) -> String {
    let err = panic::catch_unwind(panic::AssertUnwindSafe(f)).expect_err("expected a panic");
    if let Some(s) = err.downcast_ref::<String>() {
        return s.clone();
    }
    err.downcast_ref::<&str>().unwrap().to_string()
}

fn word(i: usize) -> u64 {
    (i as u64).wrapping_mul(0x9e37_79b9_7f4a_7c15) ^ 0xfedc_ba98_7654_3210
}

#[test]
fn integer_lanes_and_tails() {
    let words: [u64; 514] = array::from_fn(word);
    macro_rules! compare {
        ($default:ident, $explicit:ident, $lanes:literal) => {
            for n in (0usize..=257).chain([4095, 4096, 4097]) {
                let len = n.div_ceil($lanes);
                for ws in [&words[..len], &words[..len + 1]] {
                    let mut out = vec![0xaaaa; n + 2];
                    $default(ws, &mut out[1..=n]);
                    assert_eq!((out[0], out[n + 1]), (0xaaaa, 0xaaaa));
                    for isa in [Isa::Scalar, Isa::detect()] {
                        let mut expected = vec![0; n];
                        $explicit(ws, &mut expected, isa);
                        assert_eq!(&out[1..=n], expected);
                    }
                    if avx2() {
                        assert_eq!(kernels::$default(ws, n).unwrap(), &out[1..=n]);
                    }
                }
            }
        };
    }
    compare!(unpack_u4_to_u16, unpack_u4_to_u16_with_isa, 16);
    compare!(unpack_u4_to_u32, unpack_u4_to_u32_with_isa, 16);
    compare!(unpack_u8_to_u16, unpack_u8_to_u16_with_isa, 8);
    compare!(unpack_u8_to_u32, unpack_u8_to_u32_with_isa, 8);
}

// Unused nibbles are all 15, including a whole additional word.
fn palette_words(n: usize, size: usize) -> Vec<u64> {
    let mut words = vec![u64::MAX; n.div_ceil(16) + 1];
    for i in 0..n {
        let shift = 4 * (i % 16);
        let idx = (i * 13 + i / 16) % size.min(16);
        words[i / 16] ^= (15 ^ idx as u64) << shift;
    }
    words
}

#[test]
fn palette_sizes_tails_and_signaling_nan_bits() {
    let map32: [u32; 24] = array::from_fn(|i| match i {
        0 => 0x7f80_0001,
        1 => 0xff80_0001,
        2 => 0x7fbf_ffff,
        3 => u32::MAX,
        _ => word(i) as u32,
    });
    let map16 = map32.map(|x| (x ^ (x >> 16)) as u16);
    for size in 0..=map32.len() {
        for n in (0..=130).chain([4095, 4096, 4097]) {
            if size == 0 && n > 0 {
                continue;
            }
            let words = palette_words(n, size);
            for ws in [&words[..n.div_ceil(16)], &words] {
                macro_rules! compare {
                    ($default:ident, $explicit:ident, $palette:ident) => {{
                        let map = &$palette[..size];
                        let mut out = vec![0xaaaa; n];
                        $default(ws, map, &mut out);
                        for isa in [Isa::Scalar, Isa::detect()] {
                            let mut expected = vec![0; n];
                            $explicit(ws, map, &mut expected, isa);
                            assert_eq!(out, expected);
                        }
                        if avx2() {
                            assert_eq!(kernels::$default(ws, map, n).unwrap(), out);
                        }
                    }};
                }
                compare!(unpack_u4_mapped_u16, unpack_u4_mapped_u16_with_isa, map16);
                compare!(unpack_u4_mapped_u32, unpack_u4_mapped_u32_with_isa, map32);
            }
        }
    }
}

#[test]
fn short_words_take_precedence_over_bad_palette() {
    macro_rules! reject {
        ($default:ident, $explicit:ident, $n:literal $(, $map:expr)?) => {{
            let words = [0xffff_ffff_ffff_ffff];
            let mut out = [77; $n];
            let actual = panic_text(|| $default(&words, $($map,)? &mut out));
            assert_eq!(out, [77; $n]);
            for isa in [Isa::Scalar, Isa::detect()] {
                assert_eq!(actual, panic_text(|| $explicit(&words, $($map,)? &mut out, isa)));
            }
            if avx2() {
                for n in [$n, usize::MAX] {
                    assert!(kernels::$default(&words, $($map,)? n).is_none());
                }
            }
        }}
    }
    reject!(unpack_u4_to_u16, unpack_u4_to_u16_with_isa, 17);
    reject!(unpack_u4_to_u32, unpack_u4_to_u32_with_isa, 17);
    reject!(unpack_u8_to_u16, unpack_u8_to_u16_with_isa, 9);
    reject!(unpack_u8_to_u32, unpack_u8_to_u32_with_isa, 9);
    reject!(unpack_u4_mapped_u16, unpack_u4_mapped_u16_with_isa, 17, &[]);
    reject!(unpack_u4_mapped_u32, unpack_u4_mapped_u32_with_isa, 17, &[]);
}

#[test]
fn first_bad_palette_index_in_body_and_tail() {
    for size in 0..16 {
        for pos in [0, 1, 15, 16, 31, 32, 63, 64, 65, 126, 128, 129] {
            let mut words = [0u64; 9];
            words[pos / 16] |= (size as u64) << (4 * (pos % 16));
            // A larger invalid nibble must not replace the first one in the panic.
            words[8] |= 15 << 8;
            macro_rules! reject {
                ($default:ident, $explicit:ident) => {{
                    let map = vec![0; size];
                    let mut out = [1; 131];
                    let actual = panic_text(|| $default(&words, &map, &mut out));
                    for isa in [Isa::Scalar, Isa::detect()] {
                        assert_eq!(
                            actual,
                            panic_text(|| $explicit(&words, &map, &mut out, isa))
                        );
                    }
                    if avx2() {
                        assert!(kernels::$default(&words, &map, 131).is_none());
                    }
                }};
            }
            reject!(unpack_u4_mapped_u16, unpack_u4_mapped_u16_with_isa);
            reject!(unpack_u4_mapped_u32, unpack_u4_mapped_u32_with_isa);
        }
    }
}

fn check_plane(words: &[u64; 16], lut: &[u8; 16], rem: &[u8; 256]) {
    let mut hits = [0xcc; 256];
    let bits = scan_u4_plane_hits(words, lut, rem, &mut hits);
    for isa in [Isa::Scalar, Isa::detect()] {
        let mut expected = [0xaa; 256];
        let masks = scan_u4_plane_hits_with_isa(words, lut, rem, &mut expected, isa);
        assert_eq!(bits, masks);
        assert_eq!(hits, expected);
    }
    if avx2() {
        let out = kernels::scan_u4_plane_hits(words, lut, rem).unwrap();
        assert_eq!(out.hits, hits);
        assert_eq!([out.bits0, out.bits1, out.bits2, out.bits3], bits);
    }
}

#[test]
fn every_plane_column_and_palette_index() {
    let lut = array::from_fn(|i| (i as u8).wrapping_mul(37) ^ 0x80);
    for col in 0..256 {
        let mut rem = [0; 256];
        rem[col] = 255;
        for id in 0..16 {
            let mut words = [0; 16];
            words[col / 16] = id << (4 * (col % 16));
            check_plane(&words, &lut, &rem);
        }
    }
    for rem in [[0; 256], [255; 256], array::from_fn(|i| word(i) as u8)] {
        check_plane(&array::from_fn(word), &lut, &rem);
    }
}

#[test]
fn plane_rejects_wrong_dimensions() {
    if !avx2() {
        return;
    }
    let (ws, lut, rem) = ([0; 17], [0; 17], [0; 257]);
    for (w, l, r) in [
        (15, 16, 256),
        (17, 16, 256),
        (16, 15, 256),
        (16, 17, 256),
        (16, 16, 255),
        (16, 16, 257),
    ] {
        assert!(kernels::scan_u4_plane_hits(&ws[..w], &lut[..l], &rem[..r]).is_none());
    }
}

fn check_section(
    words: &[u64; 256],
    lut: &[u8; 16],
    base: u16,
    count: usize,
    rem: [u8; 256],
    left: [u16; 7],
) {
    // Distinct initial values detect spurious writes in unresolved and inactive rows.
    let heights: [[u16; 256]; 7] =
        array::from_fn(|m| array::from_fn(|i| (m * 256 + i + 4096) as u16));
    let (mut r, mut h, mut l) = (rem, heights, left);
    scan_u4_section_heights(words, lut, base, count, &mut r, &mut h, &mut l);
    for isa in [Isa::Scalar, Isa::detect()] {
        let (mut a, mut b, mut c) = (rem, heights, left);
        scan_u4_section_heights_with_isa(words, lut, base, count, &mut a, &mut b, &mut c, isa);
        assert_eq!(r, a);
        assert_eq!(h, b);
        assert_eq!(l, c);
    }
    if avx2() {
        let out = kernels::scan_u4_section_heights(
            words,
            lut,
            base,
            count,
            &rem,
            heights.as_flattened(),
            &left,
        )
        .unwrap();
        assert_eq!(out.rem, r);
        assert_eq!(out.heights, h.as_flattened());
        assert_eq!(out.left, l);
    }
}

#[test]
fn section_all_map_counts_and_y_levels() {
    let lut = array::from_fn(|id| (id as u8).wrapping_mul(59));
    let words = array::from_fn(word);
    for count in 0..=7 {
        let rem = array::from_fn(|i| word(i) as u8);
        let left = array::from_fn(|m| rem.iter().filter(|&&x| x & (1 << m) != 0).count() as u16);
        for base in [0, 129, 65520] {
            check_section(&words, &lut, base, count, rem, left);
        }
        check_section(&words, &[0; 16], 0, count, [255; 256], [256; 7]);
        check_section(&words, &[255; 16], 0, count, [0; 256], [0; 7]);
        for y in 0..16 {
            let mut section = [0; 256];
            section[16 * y..16 * y + 16].fill(u64::MAX);
            let mut lut = [0; 16];
            lut[15] = 255;
            check_section(&section, &lut, 65520, count, [255; 256], [256; 7]);
        }
    }
    check_section(&words, &lut, u16::MAX, 0, [255; 256], [0; 7]);
}

#[test]
fn section_stops_only_after_a_hit_plane() {
    let mut words = [0; 256];
    words[14 * 16] = 1;
    words[13 * 16] = 2;
    let mut lut = [0; 16];
    lut[1] = 0x80;
    lut[2] = 0x40;
    // The top plane is empty, so an inactive bit still clears one plane below.
    // Zero outstanding active maps then prevent the next inactive hit.
    check_section(&words, &lut, 7, 1, [0xc0; 256], [0; 7]);
    lut[1] = 1;
    lut[2] = 2;
    check_section(&words, &lut, 7, 1, [3; 256], [1; 7]);
    check_section(&words, &lut, 7, 1, [3; 256], [2; 7]);
}

#[test]
fn section_rejects_wrong_dimensions() {
    if !avx2() {
        return;
    }
    let (ws, lut, rem, heights, left) = ([0; 257], [0; 17], [0; 257], [0; 1793], [0; 8]);
    for field in 0..5 {
        for delta in [-1, 1] {
            let mut lens: [usize; 5] = [256, 16, 256, 1792, 7];
            lens[field] = lens[field].checked_add_signed(delta).unwrap();
            let [w, l, r, h, c] = lens;
            assert!(
                kernels::scan_u4_section_heights(
                    &ws[..w],
                    &lut[..l],
                    0,
                    0,
                    &rem[..r],
                    &heights[..h],
                    &left[..c],
                )
                .is_none()
            );
        }
    }
}

#[test]
fn section_rejections_keep_native_arithmetic_and_panic_behavior() {
    let words = [0; 256];
    let lut = [1; 16];
    for (count, base, initial) in [
        (8, 0, 256),
        (usize::MAX, 0, 256),
        (1, 65521, 256),
        (1, 0, 255),
        (1, 0, 0),
    ] {
        if avx2() {
            assert!(
                kernels::scan_u4_section_heights(
                    &words,
                    &lut,
                    base,
                    count,
                    &[1; 256],
                    &[0; 1792],
                    &[initial; 7],
                )
                .is_none()
            );
        }
        let run = |isa| {
            let (mut r, mut h, mut l) = ([1; 256], [[0; 256]; 7], [initial; 7]);
            let mut scan = || match isa {
                None => scan_u4_section_heights(&words, &lut, base, count, &mut r, &mut h, &mut l),
                Some(isa) => scan_u4_section_heights_with_isa(
                    &words, &lut, base, count, &mut r, &mut h, &mut l, isa,
                ),
            };
            if count > 7 || cfg!(debug_assertions) {
                Err(panic_text(scan))
            } else {
                scan();
                Ok((r, h, l))
            }
        };
        assert_eq!(run(None), run(Some(Isa::Scalar)));
        assert_eq!(run(None), run(Some(Isa::detect())));
    }
}
