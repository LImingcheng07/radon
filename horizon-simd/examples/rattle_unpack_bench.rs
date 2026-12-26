//! End-to-end time in ns per call, including Rattle's FFI and output copies.
//! The section workload resets all mutable inputs before each backend call.
use horizon_simd::{Isa, unpack::*};
use std::{array, hint::black_box, time::Instant};

fn measure<T>(mut f: impl FnMut() -> T) -> f64 {
    for _ in 0..32 {
        black_box(f());
    }
    let mut samples = [0.0; 5];
    for sample in &mut samples {
        let start = Instant::now();
        for _ in 0..1000 {
            black_box(f());
        }
        *sample = start.elapsed().as_secs_f64() * 1e6;
    }
    samples.sort_by(f64::total_cmp);
    samples[2]
}

fn main() {
    assert!(
        cfg!(all(
            feature = "rattle-unpack-verified",
            target_os = "linux",
            target_arch = "x86_64",
            target_env = "gnu",
            target_pointer_width = "64"
        )) && Isa::Avx2.is_supported()
            && matches!(Isa::detect(), Isa::Avx2 | Isa::Avx512F),
        "enable rattle-unpack-verified on AVX2 Linux x86-64 and allow AVX2 dispatch"
    );
    let words: [u64; 512] =
        array::from_fn(|i| (i as u64).wrapping_mul(0x9e37_79b9_7f4a_7c15) ^ 0xfedc_ba98_7654_3210);
    let words4: &[u64; 256] = words[..256].try_into().unwrap();
    let plane: &[u64; 16] = words[..16].try_into().unwrap();
    let palette16: [u16; 16] = array::from_fn(|i| words[i] as u16);
    let palette32: [u32; 16] = array::from_fn(|i| words[i] as u32);
    let lut: [u8; 16] = array::from_fn(|i| if i < 7 { 1 << i } else { 0 });
    let (mut out16, mut out32, mut hits) = ([0; 4096], [0; 4096], [0; 256]);

    println!("Median ns/call for 4096 entries (256 for plane hits)");
    println!(
        "{:28} {:>12} {:>12} {:>15}",
        "Kernel", "Scalar", "AVX2", "Verified -O3"
    );
    macro_rules! compare {
        ($default:ident, $explicit:ident, $($arg:expr),+ $(,)?) => {{
            let scalar = measure(|| $explicit($(black_box($arg)),+, Isa::Scalar));
            let avx2 = measure(|| $explicit($(black_box($arg)),+, Isa::Avx2));
            let verified = measure(|| $default($(black_box($arg)),+));
            println!("{:28} {scalar:12.1} {avx2:12.1} {verified:15.1}", stringify!($default));
        }};
    }
    compare!(
        unpack_u4_to_u16,
        unpack_u4_to_u16_with_isa,
        words4,
        &mut out16
    );
    compare!(
        unpack_u4_to_u32,
        unpack_u4_to_u32_with_isa,
        words4,
        &mut out32
    );
    compare!(
        unpack_u8_to_u16,
        unpack_u8_to_u16_with_isa,
        &words,
        &mut out16
    );
    compare!(
        unpack_u8_to_u32,
        unpack_u8_to_u32_with_isa,
        &words,
        &mut out32
    );
    compare!(
        unpack_u4_mapped_u16,
        unpack_u4_mapped_u16_with_isa,
        words4,
        &palette16,
        &mut out16
    );
    compare!(
        unpack_u4_mapped_u32,
        unpack_u4_mapped_u32_with_isa,
        words4,
        &palette32,
        &mut out32
    );
    compare!(
        scan_u4_plane_hits,
        scan_u4_plane_hits_with_isa,
        plane,
        &lut,
        &[0x7f; 256],
        &mut hits
    );
    compare!(
        scan_u4_section_heights,
        scan_u4_section_heights_with_isa,
        words4,
        &lut,
        129,
        7,
        &mut [0x7f; 256],
        &mut [[0; 256]; 7],
        &mut [256; 7],
    );
}
