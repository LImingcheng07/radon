use flate2::{Compress, Compression, Decompress, FlushCompress, FlushDecompress, Status};

pub const INVALID: i32 = -1;
pub const TOO_SMALL: i32 = -2;
pub const CORRUPT: i32 = -3;

pub fn compress_bound(n: i32) -> i32 {
    if n < 0 {
        return INVALID;
    }
    n.saturating_add((n >> 12) + (n >> 14) + (n >> 25) + 64)
}

pub fn deflate(src: &[u8], dst: &mut [u8], level: i32) -> i32 {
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

fn encode(src: &[u8], dst: &mut [u8], level: u32) -> i32 {
    let mut encoder = Compress::new(Compression::new(level), true);
    let result = encoder.compress(src, dst, FlushCompress::Finish);
    match result {
        Ok(Status::StreamEnd) => encoder.total_out() as i32,
        Ok(_) if encoder.total_out() as usize == dst.len() => {
            // With an exactly full destination the final status may arrive on
            // a second call even when the last trailer byte already fit.
            let rest = &src[encoder.total_in() as usize..];
            match encoder.compress(rest, &mut [0], FlushCompress::Finish) {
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

pub fn inflate(src: &[u8], dst: &mut [u8]) -> i32 {
    let mut decoder = Decompress::new(true);
    let mut result = decoder.decompress(src, dst, FlushDecompress::Finish);
    if matches!(result, Ok(Status::Ok | Status::BufError))
        && decoder.total_out() as usize == dst.len()
    {
        // Probe for one additional byte. This distinguishes insufficient space
        // from an empty stream or a truncated checksum after an exact fit.
        let rest = &src[decoder.total_in() as usize..];
        result = decoder.decompress(rest, &mut [0], FlushDecompress::Finish);
        if decoder.total_out() as usize > dst.len() {
            return TOO_SMALL;
        }
    }
    match result {
        Ok(Status::StreamEnd) if decoder.total_in() as usize == src.len() => {
            decoder.total_out() as i32
        }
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
                let mut z = vec![0; compress_bound(n as i32) as usize];
                let count = deflate(input, &mut z, level);
                assert!(count > 0, "n={n} level={level} count={count}");
                z.truncate(count as usize);
                assert_eq!(deflate(input, &mut vec![0; z.len()], level), count);
                // A shorter destination may still fit using stored blocks.
                let mut shorter = vec![0; z.len() - 1];
                let retry = deflate(input, &mut shorter, level);
                if retry != TOO_SMALL {
                    let mut decoded = vec![0; n];
                    assert_eq!(inflate(&shorter[..retry as usize], &mut decoded), n as i32);
                    assert_eq!(decoded, input);
                }
                assert_eq!(deflate(input, &mut [0; 7], level), TOO_SMALL);
                assert_eq!(deflate(input, &mut [], level), TOO_SMALL);
                let mut output = vec![0; n];
                assert_eq!(inflate(&z, &mut output), n as i32);
                assert_eq!(output, input);
                if n > 0 {
                    assert_eq!(inflate(&z, &mut output[..n - 1]), TOO_SMALL);
                    assert_eq!(inflate(&z, &mut []), TOO_SMALL);
                }
            }
        }
    }

    #[test]
    fn reject_truncation_corruption_and_trailing_bytes() {
        let mut z = [0; 512];
        let n = deflate(&[42; 256], &mut z, 6) as usize;
        let mut out = [0; 256];
        for cut in 0..n {
            assert_eq!(inflate(&z[..cut], &mut out), CORRUPT);
        }
        assert_eq!(inflate(&z[..n + 1], &mut out), CORRUPT);
        z[n - 1] ^= 1;
        assert_eq!(inflate(&z[..n], &mut out), CORRUPT);
        assert_eq!(inflate(b"not a stream", &mut out), CORRUPT);
    }
}
