//! RFC 1952 array codec. Both paths only expose initialized output on success.
use crate::zlib::{self, CORRUPT, INVALID, TOO_SMALL};
use flate2::{Compression, read::MultiGzDecoder, write::GzEncoder};
use std::{
    io::{self, Read, Write},
    mem::MaybeUninit,
};

pub fn compress_bound(n: i32) -> i32 {
    if n < 0 {
        return INVALID;
    }
    zlib::compress_bound(n).checked_add(32).unwrap_or(INVALID)
}

pub fn inflate(src: &[u8], dst: &mut [MaybeUninit<u8>]) -> i32 {
    let mut decoder = MultiGzDecoder::new(src);
    // Read requires initialized memory. Initialize one chunk at a time, even
    // when a small NBT file was given a very large destination.
    let mut count = 0;
    for chunk in dst.chunks_mut(32768) {
        chunk.fill(MaybeUninit::new(0));
        // SAFETY: every byte in this chunk was just initialized.
        let mut remaining = unsafe { chunk.assume_init_mut() };
        while !remaining.is_empty() {
            match decoder.read(remaining) {
                Ok(0) => return count,
                Ok(n) => {
                    count += n as i32;
                    remaining = &mut remaining[n..];
                }
                Err(_) => return CORRUPT,
            }
        }
    }
    // An exact fit still needs to consume the CRC, ISIZE and any later members.
    match decoder.read(&mut [0]) {
        Ok(0) => count,
        Ok(_) => TOO_SMALL,
        Err(_) => CORRUPT,
    }
}

struct Output<'a> {
    dst: &'a mut [MaybeUninit<u8>],
    written: usize,
    limit: usize,
}

impl Write for Output<'_> {
    fn write(&mut self, data: &[u8]) -> io::Result<usize> {
        if data.len() > self.limit - self.written {
            return Err(io::ErrorKind::WriteZero.into());
        }
        let end = self.written + data.len();
        // Count past a short destination only to decide whether the encoder
        // would exceed the advertised bound. Never allocate the excess.
        if end <= self.dst.len() {
            self.dst[self.written..end].write_copy_of_slice(data);
        }
        self.written = end;
        Ok(data.len())
    }

    fn flush(&mut self) -> io::Result<()> {
        Ok(())
    }
}

fn encode(src: &[u8], dst: &mut [MaybeUninit<u8>], level: u32, limit: usize) -> io::Result<usize> {
    let mut encoder = GzEncoder::new(
        Output {
            dst,
            written: 0,
            limit,
        },
        Compression::new(level),
    );
    encoder.write_all(src)?;
    Ok(encoder.finish()?.written)
}

pub fn deflate(src: &[u8], dst: &mut [MaybeUninit<u8>], level: i32) -> i32 {
    let level = level.clamp(0, 9) as u32;
    let cap = dst.len();
    // Choose stored blocks only when zlib-rs exceeds the advertised bound.
    // A smaller caller buffer must not change which stream is produced.
    let retry = level != 0 && cap >= src.len() + 23;
    let limit = if retry {
        usize::try_from(compress_bound(src.len() as i32)).unwrap_or(cap)
    } else {
        cap
    };
    let mut result = encode(src, dst, level, limit);
    if retry && matches!(&result, Err(e) if e.kind() == io::ErrorKind::WriteZero) {
        result = encode(src, dst, 0, cap);
    }
    match result {
        Ok(n) if n <= cap => n as i32,
        Ok(_) => TOO_SMALL,
        Err(e) if e.kind() == io::ErrorKind::WriteZero => TOO_SMALL,
        Err(_) => CORRUPT,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn compressed(data: &[u8], level: i32) -> Vec<u8> {
        let mut buf = vec![MaybeUninit::uninit(); compress_bound(data.len() as i32) as usize];
        let n = deflate(data, &mut buf, level);
        assert!(n > 0);
        // SAFETY: deflate returned the initialized prefix length.
        buf[..n as usize]
            .iter()
            .map(|b| unsafe { b.assume_init() })
            .collect()
    }

    fn roundtrip(bytes: &[u8], expected: &[u8]) {
        let mut buf = vec![MaybeUninit::uninit(); expected.len()];
        assert_eq!(inflate(bytes, &mut buf), expected.len() as i32);
        // SAFETY: inflate filled the entire buffer.
        assert_eq!(unsafe { buf.assume_init_ref() }, expected);
        if !buf.is_empty() {
            buf.pop();
            assert_eq!(inflate(bytes, &mut buf), TOO_SMALL);
        }
    }

    #[test]
    fn bounds_and_roundtrips() {
        assert_eq!(compress_bound(-1), INVALID);
        assert_eq!(compress_bound(i32::MAX), INVALID);
        let mut seed = 123u32;
        let data: Vec<_> = (0..262145)
            .map(|_| {
                seed = seed.wrapping_mul(1664525).wrapping_add(1013904223);
                (seed >> 24) as u8
            })
            .collect();
        for input in [&[][..], b"NBT", &[7; 65536], &data[..16384], &data] {
            for level in [-1, 1, 6, 10] {
                let gzip = compressed(input, level);
                roundtrip(&gzip, input);
                let mut dst = vec![MaybeUninit::uninit(); gzip.len()];
                assert_eq!(deflate(input, &mut dst, level), gzip.len() as i32);
                dst.pop();
                assert_eq!(deflate(input, &mut dst, level), TOO_SMALL);
                assert_eq!(deflate(input, &mut dst[..8], level), TOO_SMALL);
            }
        }
    }

    #[test]
    fn concatenated_and_empty_members() {
        let mut bytes = compressed(b"first", 6);
        bytes.extend(compressed(b"", 6));
        bytes.extend(compressed(b"second", 1));
        bytes.extend(compressed(b"", 6));
        roundtrip(&bytes, b"firstsecond");
        bytes.pop();
        assert_eq!(inflate(&bytes, &mut [MaybeUninit::uninit(); 11]), CORRUPT);
    }

    #[test]
    fn reject_bad_header_crc_size_and_truncation() {
        let mut bytes = compressed(b"test", 6);
        let mut buf = [MaybeUninit::uninit(); 4];
        for n in 0..bytes.len() {
            assert_eq!(inflate(&bytes[..n], &mut buf), CORRUPT);
        }
        for i in [0, bytes.len() - 8, bytes.len() - 1] {
            bytes[i] ^= 1;
            assert_eq!(inflate(&bytes, &mut buf), CORRUPT);
            bytes[i] ^= 1;
        }
    }
}
