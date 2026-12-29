use std::arch::x86_64::*;
use std::mem::MaybeUninit;
use std::sync::OnceLock;

#[cfg(test)]
mod tests;

// Byte arrays allow unaligned native images. NativeImage stores RGBA in memory.
pub type Pixel = [u8; 4];

pub fn has_transparent(pixels: &[Pixel]) -> bool {
    if is_x86_feature_detected!("avx2") {
        // SAFETY: AVX2 availability includes operating system YMM support.
        unsafe { transparent_avx2(pixels) }
    } else {
        pixels.iter().any(|p| p[3] == 0)
    }
}

#[target_feature(enable = "avx2")]
unsafe fn transparent_avx2(pixels: &[Pixel]) -> bool {
    let mask = _mm256_set1_epi32(0xff000000u32 as i32);
    let (chunks, tail) = pixels.as_chunks::<8>();
    for chunk in chunks {
        // SAFETY: exactly 32 accessible bytes, no alignment required.
        let v = unsafe { _mm256_loadu_si256(chunk.as_ptr().cast()) };
        let clear = _mm256_cmpeq_epi32(_mm256_and_si256(v, mask), _mm256_setzero_si256());
        if _mm256_movemask_epi8(clear) != 0 {
            return true;
        }
    }
    tail.iter().any(|p| p[3] == 0)
}

pub fn default_pow22() -> &'static [f32; 256] {
    static TABLE: OnceLock<[f32; 256]> = OnceLock::new();
    TABLE.get_or_init(|| std::array::from_fn(|i| ((i as f32 / 255.0) as f64).powf(2.2) as f32))
}

const BINS: usize = 65536;
const EXACT: u8 = 255;
const EXPONENT: f64 = 1.0 / 2.2;

fn inverse_table() -> &'static [u8] {
    static LUT: OnceLock<Vec<u8>> = OnceLock::new();
    LUT.get_or_init(|| {
        // Gamma is monotone. Widen *both* endpoints by more than the largest
        // f32 rounding error after scaling (255 * 2^-24). Cache a value only
        // when the whole interval truncates to the same byte for both modes.
        let mut low = 0.0_f64;
        (1..=BINS)
            .map(|i| {
                let high = (i as f64 / BINS as f64).powf(EXPONENT) * 255.0;
                let min = (low - 0.0001) as u8;
                let max = (high + 0.0001) as u8;
                low = high;
                if min == max { min } else { EXACT }
            })
            .collect()
    })
}

#[inline]
fn channel<const ALPHA: bool>(sum: f32, lut: &[u8]) -> u8 {
    if sum == 4.0 {
        return 255;
    }
    // A signed conversion keeps this a single cvttss2si on baseline x86-64.
    let i = (sum * (BINS as f32 * 0.25)) as i32 as usize;
    if let Some(&c) = lut.get(i)
        && c != EXACT
    {
        return c;
    }
    exact_channel::<ALPHA>(sum)
}

#[cold]
fn exact_channel<const ALPHA: bool>(sum: f32) -> u8 {
    let value = if ALPHA {
        ((sum * 0.25) as f64).powf(EXPONENT)
    } else {
        // gammaBlend has a d2f instruction before the multiplication by 255.
        (sum as f64 * 0.25).powf(EXPONENT) as f32 as f64
    };
    (value * 255.0) as u8
}

#[inline]
fn blend<const ALPHA: bool>(pixels: [Pixel; 4], pow: &[f32; 256], lut: &[u8]) -> Pixel {
    let mut sums = [0.0_f32; 4];
    for p in pixels {
        if !ALPHA || p[3] != 0 {
            for c in 0..4 {
                sums[c] += pow[p[c] as usize];
            }
        }
    }
    let mut result = sums.map(|v| channel::<ALPHA>(v, lut));
    if ALPHA && result[3] < 96 {
        result[3] = 0;
    }
    result
}

/// Downsample complete 2x2 blocks into potentially uninitialized destination pixels,
/// ignoring any odd final row or column.
pub fn downsample<const ALPHA: bool>(
    src: &[Pixel],
    width: usize,
    dst: &mut [MaybeUninit<Pixel>],
    pow: &[f32; 256],
) {
    let lut = inverse_table();
    for (rows, output) in src
        .chunks_exact(width * 2)
        .zip(dst.chunks_exact_mut(width / 2))
    {
        let (top, bottom) = rows.split_at(width);
        for ((t, b), out) in top.chunks_exact(2).zip(bottom.chunks_exact(2)).zip(output) {
            out.write(blend::<ALPHA>([t[0], t[1], b[0], b[1]], pow, lut));
        }
    }
}
