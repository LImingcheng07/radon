use flate2::{Compress, Compression, Decompress, FlushCompress, FlushDecompress, Status};
use std::mem::MaybeUninit;

pub const INVALID: i32 = -1;
pub const TOO_SMALL: i32 = -2;
pub const CORRUPT: i32 = -3;

pub fn compress_bound(n: i32) -> i32 {
    if n < 0 {
        return INVALID;
    }
    n.saturating_add((n >> 12) + (n >> 14) + (n >> 25) + 64)
}

pub fn deflate(src: &[u8], dst: &mut [MaybeUninit<u8>], level: i32) -> i32 {
    let level = level.clamp(0, 9) as u32;
    // zlib-rs's quick strategy can use 9 bits per literal. If that exceeds
    // our advertised bound, emit stored blocks instead (same RFC 1950 format).
    let limit = dst.len().min(compress_bound(src.len() as i32) as usize);
    let result = encode(src, &mut dst[..limit], level);
    if result == TOO_SMALL && level != 0 && limit >= src.len() + 11 {
        return encode(src, dst, 0);
    }
    result
}

fn encode(src: &[u8], dst: &mut [MaybeUninit<u8>], level: u32) -> i32 {
    let mut encoder = Compress::new(Compression::new(level), true);
    let result = encoder.compress_uninit(src, dst, FlushCompress::Finish);
    match result {
        Ok(Status::StreamEnd) => encoder.total_out() as i32,
        Ok(_) if encoder.total_out() as usize == dst.len() => {
            // With an exactly full destination the final status may arrive on
            // a second call even when the last trailer byte already fit.
            let rest = &src[encoder.total_in() as usize..];
            let mut probe = [MaybeUninit::uninit(); 1];
            match encoder.compress_uninit(rest, &mut probe, FlushCompress::Finish) {
                Ok(Status::StreamEnd) if encoder.total_out() as usize == dst.len() => {
                    dst.len() as i32
                }
                Ok(_) => TOO_SMALL,
                Err(_) => CORRUPT,
            }
        }
        _ => CORRUPT,
    }
}

pub fn inflate(src: &[u8], dst: &mut [MaybeUninit<u8>]) -> i32 {
    let mut decoder = Decompress::new(true);
    let mut result = decoder.decompress_uninit(src, dst, FlushDecompress::Finish);
    if matches!(result, Ok(Status::Ok | Status::BufError))
        && decoder.total_out() as usize == dst.len()
    {
        // Probe for one additional byte. This distinguishes insufficient space
        // from an empty stream or a truncated checksum after an exact fit.
        let rest = &src[decoder.total_in() as usize..];
        let mut probe = [MaybeUninit::uninit(); 1];
        result = decoder.decompress_uninit(rest, &mut probe, FlushDecompress::Finish);
        if decoder.total_out() as usize > dst.len() {
            return TOO_SMALL;
        }
    }
    // Match java.util.zip.Inflater: stop cleanly at valid RFC 1950 StreamEnd
    // (Adler-32 verified), allowing harmless trailing padding bytes from proxies.
    match result {
        Ok(Status::StreamEnd) => decoder.total_out() as i32,
        _ => CORRUPT,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn bound_saturates() {
        assert_eq!(compress_bound(-1), INVALID);
        assert_eq!(compress_bound(0), 64);
        assert_eq!(compress_bound(16384), 16384 + 5 + 64);
        assert_eq!(compress_bound(i32::MAX), i32::MAX);
    }

    fn deflate_vec(src: &[u8], cap: usize, level: i32) -> (i32, Vec<u8>) {
        let mut buf = vec![MaybeUninit::<u8>::uninit(); cap];
        let n = deflate(src, &mut buf, level);
        let out = if n >= 0 {
            // SAFETY: deflate initialized `n` bytes.
            buf[..n as usize]
                .iter()
                .map(|b| unsafe { b.assume_init() })
                .collect()
        } else {
            Vec::new()
        };
        (n, out)
    }

    fn inflate_vec(src: &[u8], cap: usize) -> (i32, Vec<u8>) {
        let mut buf = vec![MaybeUninit::<u8>::uninit(); cap];
        let n = inflate(src, &mut buf);
        let out = if n >= 0 {
            // SAFETY: inflate initialized `n` bytes.
            buf[..n as usize]
                .iter()
                .map(|b| unsafe { b.assume_init() })
                .collect()
        } else {
            Vec::new()
        };
        (n, out)
    }

    #[test]
    fn round_trip_and_exact_capacities() {
        let mut random = 123u32;
        let data: Vec<u8> = (0..131075)
            .map(|_| {
                random = random.wrapping_mul(1664525).wrapping_add(1013904223);
                (random >> 24) as u8
            })
            .collect();
        for n in [0, 1, 10, 4096, 65535, data.len()] {
            let input = &data[..n];
            for level in [-3, 0, 1, 6, 9, 10] {
                let (count, z) = deflate_vec(input, compress_bound(n as i32) as usize, level);
                assert!(count > 0, "n={n} level={level} count={count}");
                assert_eq!(deflate_vec(input, z.len(), level).0, count);
                // A shorter destination may still fit using stored blocks.
                let (retry, shorter) = deflate_vec(input, z.len() - 1, level);
                if retry != TOO_SMALL {
                    let (dec_n, decoded) = inflate_vec(&shorter, n);
                    assert_eq!(dec_n, n as i32);
                    assert_eq!(decoded, input);
                }
                assert_eq!(deflate_vec(input, 7, level).0, TOO_SMALL);
                assert_eq!(deflate_vec(input, 0, level).0, TOO_SMALL);
                let (out_n, output) = inflate_vec(&z, n);
                assert_eq!(out_n, n as i32);
                assert_eq!(output, input);
                if n > 0 {
                    assert_eq!(inflate_vec(&z, n - 1).0, TOO_SMALL);
                    assert_eq!(inflate_vec(&z, 0).0, TOO_SMALL);
                }
            }
        }
    }

    #[test]
    fn reject_truncation_corruption_and_allow_trailing_bytes() {
        let (n_i32, mut z) = deflate_vec(&[42; 256], 512, 6);
        let n = n_i32 as usize;
        for cut in 0..n {
            assert_eq!(inflate_vec(&z[..cut], 256).0, CORRUPT);
        }
        // Harmless trailing bytes after valid RFC 1950 StreamEnd match java.util.zip.Inflater.
        let mut with_trailing = z.clone();
        with_trailing.push(0xAA);
        let (trail_n, trail_out) = inflate_vec(&with_trailing, 256);
        assert_eq!(trail_n, 256);
        assert_eq!(trail_out, vec![42; 256]);
        z[n - 1] ^= 1;
        assert_eq!(inflate_vec(&z, 256).0, CORRUPT);
        assert_eq!(inflate_vec(b"not a stream", 256).0, CORRUPT);
    }
}
