#![cfg(all(
    feature = "rattle-verified",
    target_os = "linux",
    target_arch = "x86_64",
    target_env = "gnu",
    target_pointer_width = "64"
))]
use horizon_simd::{Avx2Token, Isa, nibble::*};

#[test]
fn section_patterns() {
    for pattern in 0..5 {
        let light: [u8; 4096] = std::array::from_fn(|i| {
            let x = (i * 73 + i / 16) as u8;
            match pattern {
                0 => 0xab,
                1 => x & 0xf0 | 11,
                2 => 0xa0 | x & 15,
                3 => x,
                _ => {
                    if i == 4095 {
                        0x12
                    } else {
                        0xab
                    }
                }
            }
        });
        for isa in [Isa::Scalar, Isa::detect()] {
            let (mut a, mut b, mut c, mut d) = ([0; 256], [0; 256], [0; 256], [0; 256]);
            for shift in 0..8 {
                pack_nibbles_from_u8_rows(&light, shift, &mut a);
                pack_nibbles_from_u8_rows_with_isa(&light, shift, &mut c, isa);
                assert_eq!(a, c);
            }
            pack_both_nibbles_from_u8_rows(&light, &mut a, &mut b);
            pack_both_nibbles_from_u8_rows_with_isa(&light, &mut c, &mut d, isa);
            assert_eq!((a, b), (c, d));
            let (sky, block) = light.split_at(2048);
            let (sky, block) = (sky.try_into().unwrap(), block.try_into().unwrap());
            let (mut x, mut y) = ([0; 4096], [0; 4096]);
            merge_nibble_layers(sky, block, &mut x);
            merge_nibble_layers_with_isa(sky, block, &mut y, isa);
            assert_eq!(x, y);
            for h in 0..=16 {
                for (base, ys, zs) in [(0, 256, 16), (3, 321, 19)] {
                    let mut data = vec![
                        0xee;
                        if h == 0 {
                            0
                        } else {
                            base + (h - 1) * ys + 15 * zs + 16
                        }
                    ];
                    for i in 0..h * 16 {
                        let p = base + i / 16 * ys + i % 16 * zs;
                        data[p..p + 16].copy_from_slice(&light[i * 16..i * 16 + 16]);
                    }
                    for fill in [0xab, 0x31] {
                        let k = classify_and_pack_strided_section(
                            &data, base, ys, zs, h, fill, &mut a, &mut b,
                        );
                        let r = classify_and_pack_strided_section_with_isa(
                            &data, base, ys, zs, h, fill, &mut c, &mut d, isa,
                        );
                        assert_eq!((k, a, b), (r, c, d));
                    }
                }
            }
        }
    }
}

#[test]
fn tails() {
    let sky = [0xfedcba9876543210; 257];
    let block = [0x13579bdf2468ace0; 256];
    for n in [0usize, 1, 7, 15, 16, 17, 31, 32, 33, 63, 64, 65, 4096] {
        let count = n.div_ceil(16);
        for isa in [Isa::Scalar, Isa::detect()] {
            for s in [&sky[..count], &sky[..count + 1]] {
                let mut a = vec![0x51; n];
                let mut b = a.clone();
                merge_nibble_rows(s, &block[..count], &mut a);
                merge_nibble_rows_with_isa(s, &block[..count], &mut b, isa);
                assert_eq!(a, b);
                for shift in 0..8 {
                    for or in [false, true] {
                        for rest in [0, 0x25, 0xf0] {
                            a.fill(0x41);
                            b.fill(0x41);
                            unpack_nibble_rows_to_u8(s, &mut a, shift, rest, or);
                            unpack_nibble_rows_to_u8_with_isa(s, &mut b, shift, rest, or, isa);
                            assert_eq!(a, b);
                        }
                    }
                }
            }
        }
    }
}
#[test]
fn tails_over_4096() {
    let sky: Vec<u64> = (0..515usize)
        .map(|i| 0xfedcba9876543210u64.wrapping_add((i as u64).wrapping_mul(0x0123456789abcdef)))
        .collect();
    let block: Vec<u64> = (0..515usize)
        .map(|i| 0x13579bdf2468ace0u64.wrapping_add((i as u64).wrapping_mul(0x1111111111111111)))
        .collect();
    for n in [4097usize, 4111, 4112, 4113, 8192, 8209] {
        let count = n.div_ceil(16);
        for isa in [Isa::Scalar, Isa::detect()] {
            for s in [&sky[..count], &sky[..count + 1]] {
                let mut a: Vec<u8> = (0..n).map(|i| ((i * 37 + 13) & 0xff) as u8).collect();
                let mut b = a.clone();
                merge_nibble_rows(s, &block[..count], &mut a);
                merge_nibble_rows_with_isa(s, &block[..count], &mut b, isa);
                assert_eq!(a, b);
                for shift in [0, 1, 4, 7] {
                    for or in [false, true] {
                        for rest in [0, 0x25, 0xf0] {
                            for (i, dst) in a.iter_mut().enumerate() {
                                *dst = ((i * 53 + 7) & 0xff) as u8;
                            }
                            b.copy_from_slice(&a);
                            unpack_nibble_rows_to_u8(s, &mut a, shift, rest, or);
                            unpack_nibble_rows_to_u8_with_isa(s, &mut b, shift, rest, or, isa);
                            assert_eq!(a, b);
                        }
                    }
                }
            }
        }
    }
}

#[test]
#[should_panic(expected = "valid_y")]
fn bad_height() {
    classify_and_pack_strided_section(&[], 0, 256, 16, 17, 0, &mut [0; 256], &mut [0; 256]);
}
#[test]
#[should_panic(expected = "max_end")]
fn short_section() {
    classify_and_pack_strided_section(&[0; 255], 0, 256, 16, 1, 0, &mut [0; 256], &mut [0; 256]);
}
#[test]
#[should_panic(expected = "shift")]
fn bad_pack() {
    pack_nibbles_from_u8_rows(&[0; 4096], 8, &mut [0; 256]);
}
#[test]
#[should_panic(expected = "shift")]
fn bad_unpack() {
    unpack_nibble_rows_to_u8(&[], &mut [], 8, 0, false);
}
#[test]
#[should_panic(expected = "rows.len()")]
fn short_unpack() {
    unpack_nibble_rows_to_u8(&[], &mut [0], 0, 0, false);
}
#[test]
#[should_panic(expected = "row slices")]
fn short_merge() {
    merge_nibble_rows(&[0], &[], &mut [0]);
}

#[test]
fn exported_rejections() {
    if Avx2Token::try_new().is_none() {
        return;
    }
    use horizon_rattle_nibble as raw;
    assert!(raw::is_proved());
    for n in [0, 4095, 4097] {
        let light = vec![0; n];
        assert!(raw::pack_nibbles_from_u8_rows(&light, 4).is_none());
        assert!(raw::pack_both_nibbles_from_u8_rows(&light).is_none());
    }
    for shift in [8, u32::MAX] {
        assert!(raw::pack_nibbles_from_u8_rows(&[0; 4096], shift).is_none());
        assert!(raw::unpack_nibble_rows_to_u8(&[], &[], shift, 0, true).is_none());
    }
    assert!(raw::unpack_nibble_rows_to_u8(&[0], &[0; 17], 0, 0, false).is_none());
    for n in [2047, 2049] {
        let layer = vec![0; n];
        assert!(raw::merge_nibble_layers(&layer, &[0; 2048]).is_none());
        assert!(raw::merge_nibble_layers(&[0; 2048], &layer).is_none());
    }
    for n in [17, usize::MAX - 14, usize::MAX] {
        assert!(raw::merge_nibble_rows(&[0], &[0; 2], n).is_none());
        assert!(raw::merge_nibble_rows(&[0; 2], &[0], n).is_none());
    }
}

#[test]
fn exported_strided_bounds() {
    if Avx2Token::try_new().is_none() {
        return;
    }
    use horizon_rattle_nibble::classify_and_pack_strided_section as classify;
    let max = usize::MAX;
    for (base, ys, zs, h) in [
        (0, 0, 0, 17),
        (1, 0, 0, 1),
        (max - 15, 0, 0, 1),
        (1, max, 0, 2),
        (0, max, 0, 3),
        (0, 0, max, 1),
    ] {
        assert!(classify(&[0; 16], base, ys, zs, h, 0).is_none());
    }
    let empty = classify(&[], max, max, max, 0, 0xab).unwrap();
    assert_eq!(empty.first, 0xab);
    assert!(!empty.sky_varies && !empty.block_varies);
    assert_eq!(empty.sky_rows, [0xaaaaaaaaaaaaaaaa; 256]);
    assert_eq!(empty.block_rows, [0xbbbbbbbbbbbbbbbb; 256]);

    // One Y plane never advances Y. Zero Z stride aliases all sixteen rows.
    for fill in [0xab, 0xac, 0xcb] {
        let light = [0xab; 16];
        let got = classify(&light, 0, max, 0, 1, fill).unwrap();
        let (mut sky, mut block) = ([0; 256], [0; 256]);
        let kind = classify_and_pack_strided_section_with_isa(
            &light, 0, max, 0, 1, fill, &mut sky, &mut block, Isa::Scalar,
        );
        assert_eq!(got.first, kind.first);
        assert_eq!(got.sky_varies, kind.sky_varies);
        assert_eq!(got.block_varies, kind.block_varies);
        assert_eq!(got.sky_rows, sky);
        assert_eq!(got.block_rows, block);
    }
}

#[test]
#[should_panic(expected = "y_stride overflow")]
fn y_stride_overflow() {
    classify_and_pack_strided_section(&[], 0, usize::MAX, 0, 3, 0, &mut [0; 256], &mut [0; 256]);
}

#[test]
#[should_panic(expected = "offset overflow")]
fn z_stride_overflow() {
    classify_and_pack_strided_section(&[], 0, 0, usize::MAX, 1, 0, &mut [0; 256], &mut [0; 256]);
}
