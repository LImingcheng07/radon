//! Differential tests through the exported Rust package and its actual Linux .so.
use horizon_rattle_mc_wire::*;

fn samples() -> impl Iterator<Item = u64> {
    (1u64..=4096).map(|n| n.wrapping_mul(0x9e37_79b9_7f4a_7c15))
}

#[test]
fn long_array_payload() {
    assert!(is_proved());
    assert_eq!(bswap_u64_slice(&[]), Vec::<u64>::new());
    let words: Vec<_> = [0, u64::MAX, 0x0123_4567_89ab_cdef, 1 << 63]
        .into_iter()
        .chain(samples())
        .collect();
    let reversed = bswap_u64_slice(&words);
    assert_eq!(
        reversed,
        words.iter().map(|w| w.swap_bytes()).collect::<Vec<_>>()
    );
    assert_eq!(bswap_u64_slice(&reversed), words);
}

fn write(values: &[u32]) -> Vec<u8> {
    let mut out = vec![];
    for mut value in values.iter().copied() {
        while value & !0x7f != 0 {
            out.push((value as u8 & 0x7f) | 0x80);
            value >>= 7;
        }
        out.push(value as u8);
    }
    out
}

fn read(bytes: &[u8], count: usize) -> Option<(Vec<u32>, usize)> {
    let mut pos = 0;
    let mut out = vec![];
    for _ in 0..count {
        let mut value = 0u32;
        for shift in (0..=28).step_by(7) {
            let b = *bytes.get(pos)?;
            pos += 1;
            value |= u32::from(b & 0x7f) << shift;
            if b & 0x80 == 0 {
                break;
            }
            if shift == 28 {
                return None;
            }
        }
        out.push(value);
    }
    Some((out, pos))
}

fn check_decode(bytes: &[u8], count: usize) {
    let result = decode_varint_slice(bytes, count).map(|r| (r.values, r.consumed));
    assert_eq!(
        result,
        read(bytes, count),
        "input length {}, count {count}",
        bytes.len()
    );
}

#[test]
fn varint_vectors_and_boundaries() {
    let small = [0, 127, 128, u32::MAX];
    let wire = [0, 127, 128, 1, 255, 255, 255, 255, 15];
    assert_eq!(encode_varint_slice(&small), wire);
    assert!(encode_varint_slice(&[]).is_empty());
    for n in 0..=small.len() + 1 {
        for end in 0..=wire.len() {
            check_decode(&wire[..end], n);
        }
    }

    let mut values = vec![
        0,
        1,
        i32::MAX as u32,
        i32::MIN as u32,
        (-42i32) as u32,
        u32::MAX,
    ];
    for shift in [7, 14, 21, 28] {
        values.extend([(1 << shift) - 1, 1 << shift, (1 << shift) + 1]);
    }
    values.extend(samples().map(|x| x as u32));
    let mut bytes = encode_varint_slice(&values);
    assert_eq!(bytes, write(&values));
    assert!(bytes.len() <= 5 * values.len());
    let size = bytes.len();
    bytes.extend([0xfe, 0x01, 0x80]);
    let out = decode_varint_slice(&bytes, values.len()).unwrap();
    assert_eq!(out.values, values);
    assert_eq!(out.consumed, size);
    check_decode(&bytes, values.len() + 1);
    check_decode(&bytes, values.len() + 2);
}

#[test]
fn varint_noncanonical_and_invalid() {
    check_decode(&[], 0);
    check_decode(&[], usize::MAX);
    check_decode(&[0, 0x80], usize::MAX);
    check_decode(&[0x80, 0, 0x81, 0, 1], 2);
    for n in 1..=5 {
        assert!(decode_varint_slice(&[0x80; 5][..n], 1).is_none());
    }
    // Every possible fifth byte. A sixth terminator must never rescue an overflow.
    for b in 0..=u8::MAX {
        let data = [7, 0xff, 0xff, 0xff, 0xff, b, 0];
        for n in 1..=3 {
            check_decode(&data, n);
        }
    }
    for word in samples().take(256) {
        for count in 0..=5 {
            check_decode(&word.to_be_bytes(), count);
        }
    }
}

fn as_long(x: i32, y: i32, z: i32) -> u64 {
    ((x as u64 & 0x3ff_ffff) << 38) | ((z as u64 & 0x3ff_ffff) << 12) | (y as u64 & 0xfff)
}

fn check_positions(words: &[u64]) {
    let out = unpack_block_pos_batch(words);
    assert_eq!(
        (out.xs.len(), out.ys.len(), out.zs.len()),
        (words.len(), words.len(), words.len())
    );
    for (i, &p) in words.iter().enumerate() {
        let p = p as i64;
        assert_eq!(out.xs[i], (p >> 38) as i32);
        assert_eq!(out.ys[i], (p << 52 >> 52) as i32);
        assert_eq!(out.zs[i], (p << 26 >> 38) as i32);
    }
    assert_eq!(
        pack_block_pos_batch(&out.xs, &out.ys, &out.zs).unwrap(),
        words
    );
}

#[test]
fn block_pos_sign_extension_and_masking() {
    let xz = [
        i32::MIN,
        -33554433,
        -33554432,
        -1,
        0,
        1,
        33554431,
        33554432,
        i32::MAX,
    ];
    let mut xs = vec![];
    let mut ys = vec![];
    let mut zs = vec![];
    let mut words = vec![];
    for x in xz {
        for y in [i32::MIN, -2049, -2048, -1, 0, 1, 2047, 2048, i32::MAX] {
            for z in xz {
                xs.push(x);
                ys.push(y);
                zs.push(z);
                words.push(as_long(x, y, z));
            }
        }
    }
    assert_eq!(pack_block_pos_batch(&xs, &ys, &zs).unwrap(), words);
    check_positions(&words);
    check_positions(&samples().collect::<Vec<_>>());
}

#[test]
fn block_pos_lengths() {
    check_positions(&[]);
    assert!(pack_block_pos_batch(&[0], &[], &[]).is_none());
    assert!(pack_block_pos_batch(&[], &[0], &[]).is_none());
    assert!(pack_block_pos_batch(&[], &[], &[0]).is_none());
    assert!(pack_block_pos_batch(&[0], &[0, 0], &[0]).is_none());
    assert!(pack_block_pos_batch(&[0], &[0], &[0, 0]).is_none());
}
