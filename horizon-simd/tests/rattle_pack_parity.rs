#![cfg(all(
    feature = "rattle-pack-verified",
    target_os = "linux",
    target_arch = "x86_64",
    target_env = "gnu",
    target_pointer_width = "64"
))]
use horizon_simd::{Avx2Token, Isa, pack::*};

fn make_u32_src(len: usize, seed: u64, with_high_bits: bool) -> Vec<u32> {
    let mut out = Vec::with_capacity(len);
    let mut s = seed;
    for _ in 0..len {
        s = s
            .wrapping_mul(6364136223846793005)
            .wrapping_add(1442695040888963407);
        let v = (s >> 32) as u32;
        out.push(if with_high_bits { v } else { v & 0xFF });
    }
    out
}

fn make_words(wlen: usize, seed: u64) -> Vec<u64> {
    let mut s = seed;
    (0..wlen)
        .map(|_| {
            s = s
                .wrapping_mul(6364136223846793005)
                .wrapping_add(1442695040888963407);
            s
        })
        .collect()
}

#[test]
fn pack_u32_to_u4_and_u8_parity() {
    let lengths = [
        0usize, 1, 2, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 127, 128, 129, 4096,
    ];
    for with_high_bits in [false, true] {
        for &len in &lengths {
            let src = make_u32_src(len, 0x1234_5678_9ABC_DEF0 ^ len as u64, with_high_bits);
            let w4 = len.div_ceil(16);
            let w8 = len.div_ceil(8);
            for isa in [Isa::Scalar, Isa::detect()] {
                let mut got4 = vec![u64::MAX; w4 + 1];
                let mut ref4 = vec![u64::MAX; w4 + 1];
                pack_u32_to_u4(&src, &mut got4);
                pack_u32_to_u4_with_isa(&src, &mut ref4, isa);
                assert_eq!(got4, ref4, "pack_u32_to_u4 mismatch len={len} isa={isa:?}");
                assert_eq!(got4[w4], u64::MAX);

                let mut got8 = vec![u64::MAX; w8 + 1];
                let mut ref8 = vec![u64::MAX; w8 + 1];
                pack_u32_to_u8(&src, &mut got8);
                pack_u32_to_u8_with_isa(&src, &mut ref8, isa);
                assert_eq!(got8, ref8, "pack_u32_to_u8 mismatch len={len} isa={isa:?}");
                assert_eq!(got8[w8], u64::MAX);
            }
        }
    }
}

#[test]
fn pack_u16_to_u4_and_u8_parity() {
    let lengths = [
        0usize, 1, 2, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 127, 128, 129, 4096,
    ];
    for with_high_bits in [false, true] {
        for &len in &lengths {
            let src: Vec<u16> =
                make_u32_src(len, 0xABCD_0123_4567_89EF ^ len as u64, with_high_bits)
                    .into_iter()
                    .map(|v| v as u16)
                    .collect();
            let w4 = len.div_ceil(16);
            let w8 = len.div_ceil(8);
            for isa in [Isa::Scalar, Isa::detect()] {
                let mut got4 = vec![u64::MAX; w4 + 1];
                let mut ref4 = vec![u64::MAX; w4 + 1];
                pack_u16_to_u4(&src, &mut got4);
                pack_u16_to_u4_with_isa(&src, &mut ref4, isa);
                assert_eq!(got4, ref4, "pack_u16_to_u4 mismatch len={len} isa={isa:?}");
                assert_eq!(got4[w4], u64::MAX);

                let mut got8 = vec![u64::MAX; w8 + 1];
                let mut ref8 = vec![u64::MAX; w8 + 1];
                pack_u16_to_u8(&src, &mut got8);
                pack_u16_to_u8_with_isa(&src, &mut ref8, isa);
                assert_eq!(got8, ref8, "pack_u16_to_u8 mismatch len={len} isa={isa:?}");
                assert_eq!(got8[w8], u64::MAX);
            }
        }
    }
}

#[test]
fn remap_u4_words_and_in_place_parity() {
    let word_lens = [
        0usize, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 255, 256, 257, 4096,
    ];
    // High bits set on every entry to test `& 0xF` truncation parity.
    let remaps: [[u8; 16]; 3] = [
        [
            0xF3, 0x10, 0xA4, 0x0F, 0x89, 0x22, 0xC6, 0x55, 0xE0, 0x78, 0x97, 0x3B, 0x4E, 0xDA,
            0x6D, 0xBC,
        ],
        [
            0xFF, 0xFE, 0xFD, 0xFC, 0xFB, 0xFA, 0xF9, 0xF8, 0xF7, 0xF6, 0xF5, 0xF4, 0xF3, 0xF2,
            0xF1, 0xF0,
        ],
        [
            0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80, 0x80,
            0x80, 0x80,
        ],
    ];
    for &wlen in &word_lens {
        let words = make_words(wlen, 0x517C_C1B7_2722_0A95 ^ wlen as u64);
        for (ri, remap) in remaps.iter().enumerate() {
            for isa in [Isa::Scalar, Isa::detect()] {
                let mut got = vec![u64::MAX; wlen + 1];
                let mut expected = vec![u64::MAX; wlen + 1];
                remap_u4_words(&words, remap, &mut got);
                remap_u4_words_with_isa(&words, remap, &mut expected, isa);
                assert_eq!(
                    got, expected,
                    "remap_u4_words mismatch wlen={wlen} remap#{ri} isa={isa:?}"
                );
                assert_eq!(got[wlen], u64::MAX);

                let mut in_place_got = words.clone();
                let mut in_place_ref = words.clone();
                remap_u4_words_in_place(&mut in_place_got, remap);
                remap_u4_words_in_place_with_isa(&mut in_place_ref, remap, isa);
                assert_eq!(
                    in_place_got, in_place_ref,
                    "remap_u4_words_in_place mismatch wlen={wlen} remap#{ri} isa={isa:?}"
                );
            }
        }
    }
}

#[test]
fn count_u4_mask_parity_and_multi_block() {
    let word_lens = [
        0usize, 1, 7, 8, 9, 15, 16, 17, 31, 32, 33, 63, 64, 65, 256, 479, 480, 481, 600, 4096,
    ];
    let masks: [[u8; 16]; 7] = [
        [0; 16],
        [1; 16],
        [0xFF; 16],
        [1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
        [0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1],
        [0, 0xFF, 0, 0, 0, 7, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0],
        [0xFF, 0, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 0, 2],
    ];
    for &wlen in &word_lens {
        let words = make_words(wlen, 0x9E37_79B9_7F4A_7C15 ^ wlen as u64);
        for (mi, mask16) in masks.iter().enumerate() {
            for isa in [Isa::Scalar, Isa::detect()] {
                let got = count_u4_mask(&words, mask16);
                let expected = count_u4_mask_with_isa(&words, mask16, isa);
                assert_eq!(
                    got, expected,
                    "count_u4_mask mismatch wlen={wlen} mask#{mi} isa={isa:?}"
                );
            }
        }
    }
}

#[test]
fn exported_direct_and_none_paths() {
    if Avx2Token::try_new().is_none() {
        return;
    }
    use horizon_rattle_pack as raw;
    assert!(raw::is_proved());

    // Direct empty & partial-word zero-padding checks.
    assert!(raw::pack_u32_to_u4(&[]).is_empty());
    assert!(raw::pack_u32_to_u8(&[]).is_empty());
    assert!(raw::pack_u16_to_u4(&[]).is_empty());
    assert!(raw::pack_u16_to_u8(&[]).is_empty());
    assert_eq!(raw::pack_u32_to_u4(&[0xFFFF_FFF5]), vec![5u64]);
    assert_eq!(raw::pack_u32_to_u8(&[0xFFFF_FFAB]), vec![0xABu64]);
    assert_eq!(raw::pack_u16_to_u4(&[0xFFF5]), vec![5u64]);
    assert_eq!(raw::pack_u16_to_u8(&[0xFFAB]), vec![0xABu64]);

    // Invalid table lengths must return None without panicking.
    for bad_len in [0usize, 1, 15, 17, 32] {
        let bad_tbl = vec![0x5Au8; bad_len];
        assert!(raw::remap_u4_words(&[], &bad_tbl).is_none());
        assert!(raw::remap_u4_words(&[0x1234_5678_9ABC_DEF0], &bad_tbl).is_none());
        assert!(raw::count_u4_mask(&[], &bad_tbl).is_none());
        assert!(raw::count_u4_mask(&[0x1234_5678_9ABC_DEF0], &bad_tbl).is_none());
    }
}

#[test]
#[should_panic(expected = "pack_u32_to_u4: words.len()")]
fn panic_short_pack_u32_to_u4() {
    let mut w = [0u64; 1];
    pack_u32_to_u4(&[0u32; 17], &mut w);
}

#[test]
#[should_panic(expected = "pack_u32_to_u8: words.len()")]
fn panic_short_pack_u32_to_u8() {
    let mut w = [0u64; 1];
    pack_u32_to_u8(&[0u32; 9], &mut w);
}

#[test]
#[should_panic(expected = "pack_u16_to_u4: words.len()")]
fn panic_short_pack_u16_to_u4() {
    let mut w = [0u64; 1];
    pack_u16_to_u4(&[0u16; 17], &mut w);
}

#[test]
#[should_panic(expected = "pack_u16_to_u8: words.len()")]
fn panic_short_pack_u16_to_u8() {
    let mut w = [0u64; 1];
    pack_u16_to_u8(&[0u16; 9], &mut w);
}

#[test]
#[should_panic(expected = "remap_u4_words: out.len()")]
fn panic_short_remap_u4_words() {
    let mut out = [0u64; 1];
    remap_u4_words(&[0u64; 2], &[0u8; 16], &mut out);
}
