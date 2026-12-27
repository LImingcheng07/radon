//! Linux x86-64 smoke tests of the generated Rust bindings and shared object.
//! Run from this crate with rustc --edition=2021 --test tests/export.rs -o /tmp/storage-test
//! and then run /tmp/storage-test.

#[path = "../export/rust/src/lib.rs"]
mod storage;
use storage::*;

#[test]
fn data_layer() {
    assert!(is_proved());
    assert!(bytes_all_zero(&[]));
    assert!(bytes_all_eq(&[], 255));
    for target in [0, 1, 127, 255] {
        let mut data = [target; 2048];
        assert!(bytes_all_eq(&data, target));
        assert_eq!(bytes_all_zero(&data), target == 0);
        for i in [0, 17, 1024, 2047] {
            data[i] ^= 1;
            assert!(!bytes_all_eq(&data, target));
            assert!(!bytes_all_zero(&data));
            data[i] ^= 1;
        }
    }
}

#[test]
fn histogram_prefixes() {
    let words = [0xfedc_ba98_7654_3210, 0x1122_3344_80ff_0000, u64::MAX];
    for (bits, histogram) in [
        (4, histogram_u4 as fn(&[u64], usize) -> Option<Vec<u32>>),
        (8, histogram_u8),
    ] {
        let mut expected = vec![0; 1 << bits];
        let vpl = 64 / bits;
        for n in 0..=words.len() * vpl {
            assert_eq!(histogram(&words, n).unwrap(), expected);
            if n < words.len() * vpl {
                let value = words[n / vpl] >> (n % vpl * bits);
                expected[(value as usize) & ((1 << bits) - 1)] += 1;
            }
        }
        assert_eq!(histogram(&words, words.len() * vpl + 1), None);
        assert_eq!(histogram(&words, u32::MAX as usize + 1), None);
    }
}

#[test]
fn all_widths_and_tails() {
    let src: Vec<u32> = (0..4096u32).map(|i| !i.wrapping_mul(0x9e37_79b9)).collect();
    for bits in 1..=16 {
        let vpl = 64 / bits as usize;
        let mask = (1u32 << bits) - 1;
        for n in (0..=2 * vpl).chain([4096]) {
            let expected: Vec<_> = src[..n].iter().map(|x| x & mask).collect();
            let mut words = vec![0; n.div_ceil(vpl)];
            for (i, &x) in expected.iter().enumerate() {
                words[i / vpl] |= (x as u64) << (i % vpl * bits as usize);
            }
            assert_eq!(pack_u32_to_bits(&src[..n], bits, vpl).unwrap(), words);
            // Fill all ignored bits and append an unrelated extra word.
            for (w, word) in words.iter_mut().enumerate() {
                let used = (n - w * vpl).min(vpl) * bits as usize;
                if used < 64 {
                    *word |= u64::MAX << used;
                }
            }
            words.push(u64::MAX);
            assert_eq!(unpack_bits_to_u32(&words, bits, vpl, n).unwrap(), expected);
        }
        assert_eq!(unpack_bits_to_u32(&[0], bits, vpl, vpl + 1), None);
        assert_eq!(unpack_bits_to_u32(&[], bits, vpl, usize::MAX), None);
    }
}

#[test]
fn invalid_layouts_even_when_empty() {
    for (bits, vpl) in [
        (0, 1),
        (17, 3),
        (u32::MAX, 1),
        (1, 0),
        (5, 13),
        (16, usize::MAX),
    ] {
        assert_eq!(pack_u32_to_bits(&[], bits, vpl), None);
        assert_eq!(unpack_bits_to_u32(&[], bits, vpl, 0), None);
    }
}
