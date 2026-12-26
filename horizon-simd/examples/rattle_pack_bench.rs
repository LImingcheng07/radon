//! Run in release mode. Benchmarks 4,096-entry PalettedContainer section kernels
//! across Horizon Scalar, AVX2, and Rattle `-O3` Verified backends.
use horizon_simd::{Isa, pack::*};
use std::{hint::black_box, time::Instant};

fn measure<T>(name: &str, backend: &str, bytes_per_iter: f64, mut run: impl FnMut() -> T) {
    for _ in 0..32 {
        black_box(run());
    }
    let iters = 10_000u32;
    let start = Instant::now();
    for _ in 0..iters {
        black_box(run());
    }
    let ns = start.elapsed().as_secs_f64() * 1e9 / f64::from(iters);
    let mib_s = (bytes_per_iter / (1024.0 * 1024.0)) / (ns * 1e-9);
    println!("{name:28} {backend:10} {ns:10.1} ns/iter {mib_s:10.1} MiB/s");
}

fn main() {
    let src32: [u32; 4096] = std::array::from_fn(|i| ((i * 37 + 13) & 0xFF) as u32);
    let src16: [u16; 4096] = std::array::from_fn(|i| ((i * 37 + 13) & 0xFF) as u16);
    let mut words4 = [0u64; 256];
    let mut words8 = [0u64; 512];
    pack_u32_to_u4_with_isa(&src32, &mut words4, Isa::Scalar);
    let words4_in = words4;
    let mut words4_out = [0u64; 256];
    let remap: [u8; 16] = [
        0xF3, 0x10, 0xA4, 0x0F, 0x89, 0x22, 0xC6, 0x55, 0xE0, 0x78, 0x97, 0x3B, 0x4E, 0xDA, 0x6D,
        0xBC,
    ];
    let mask16: [u8; 16] = [0, 1, 0, 1, 1, 0, 1, 0, 0, 1, 0, 1, 1, 0, 0, 1];

    macro_rules! compare {
        ($name:ident, $explicit:ident, $bytes:expr, $($arg:expr),+) => {{
            for isa in [Isa::Scalar, Isa::Avx2] {
                if Isa::supported_list().contains(&isa) {
                    measure(
                        stringify!($name),
                        &format!("{isa:?}"),
                        $bytes,
                        || $explicit($(black_box($arg)),+, isa),
                    );
                }
            }
            #[cfg(all(
                feature = "rattle-pack-verified",
                target_os = "linux",
                target_arch = "x86_64",
                target_env = "gnu",
                target_pointer_width = "64"
            ))]
            measure(
                stringify!($name),
                "Rattle",
                $bytes,
                || rattle_verified::$name($(black_box($arg)),+),
            );
        }};
    }

    compare!(
        pack_u32_to_u4,
        pack_u32_to_u4_with_isa,
        (4096 * 4) as f64,
        &src32,
        &mut words4
    );
    compare!(
        pack_u32_to_u8,
        pack_u32_to_u8_with_isa,
        (4096 * 4) as f64,
        &src32,
        &mut words8
    );
    compare!(
        pack_u16_to_u4,
        pack_u16_to_u4_with_isa,
        (4096 * 2) as f64,
        &src16,
        &mut words4
    );
    compare!(
        pack_u16_to_u8,
        pack_u16_to_u8_with_isa,
        (4096 * 2) as f64,
        &src16,
        &mut words8
    );
    compare!(
        remap_u4_words,
        remap_u4_words_with_isa,
        (256 * 8) as f64,
        &words4_in,
        &remap,
        &mut words4_out
    );
    compare!(
        remap_u4_words_in_place,
        remap_u4_words_in_place_with_isa,
        (256 * 8) as f64,
        &mut words4,
        &remap
    );
    compare!(
        count_u4_mask,
        count_u4_mask_with_isa,
        (256 * 8) as f64,
        &words4_in,
        &mask16
    );
}
