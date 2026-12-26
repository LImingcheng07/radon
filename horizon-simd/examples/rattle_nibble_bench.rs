//! Run in release mode. Throughput counts 4096 logical cells per section.
use horizon_simd::{Isa, nibble::*};
use std::{hint::black_box, time::Instant};

fn measure<T>(name: &str, backend: &str, mut run: impl FnMut() -> T) {
    for _ in 0..32 {
        black_box(run());
    }
    let start = Instant::now();
    for _ in 0..10000 {
        black_box(run());
    }
    let ns = start.elapsed().as_secs_f64() * 1e9 / 10000.;
    println!(
        "{name:36} {backend:10} {ns:10.1} ns/iter {:10.1} MiB/s",
        1e9 / 256. / ns
    );
}

fn main() {
    let light: [u8; 4096] = std::array::from_fn(|i| (i * 37) as u8);
    let sky: [u8; 2048] = std::array::from_fn(|i| i as u8);
    let block = sky.map(|x| !x);
    let (mut a, mut b, mut out) = ([0; 256], [0; 256], [0; 4096]);
    pack_both_nibbles_from_u8_rows_with_isa(&light, &mut a, &mut b, Isa::Scalar);
    let (s, t) = (a, b);
    macro_rules! compare {
        ($name:ident, $explicit:ident, $($arg:expr),+) => {{
            for isa in [Isa::Scalar, Isa::Avx2] {
                if Isa::supported_list().contains(&isa) {
                    measure(stringify!($name), &format!("{isa:?}"), || {
                        $explicit($(black_box($arg)),+, isa)
                    });
                }
            }
            // Avoid reporting the native fallback as Rattle on older CPUs.
            #[cfg(all(feature = "rattle-verified", target_os = "linux", target_arch = "x86_64", target_env = "gnu", target_pointer_width = "64"))]
            if horizon_simd::Avx2Token::try_new().is_some() {
                measure(stringify!($name), "Rattle", || {
                    rattle_verified::$name($(black_box($arg)),+)
                });
            }
        }};
    }
    compare!(
        pack_nibbles_from_u8_rows,
        pack_nibbles_from_u8_rows_with_isa,
        &light,
        4,
        &mut a
    );
    compare!(
        pack_both_nibbles_from_u8_rows,
        pack_both_nibbles_from_u8_rows_with_isa,
        &light,
        &mut a,
        &mut b
    );
    compare!(
        classify_and_pack_strided_section,
        classify_and_pack_strided_section_with_isa,
        &light,
        0,
        256,
        16,
        16,
        0,
        &mut a,
        &mut b
    );
    compare!(
        unpack_nibble_rows_to_u8,
        unpack_nibble_rows_to_u8_with_isa,
        &s,
        &mut out,
        4,
        0,
        false
    );
    compare!(
        merge_nibble_layers,
        merge_nibble_layers_with_isa,
        &sky,
        &block,
        &mut out
    );
    compare!(
        merge_nibble_rows,
        merge_nibble_rows_with_isa,
        &s,
        &t,
        &mut out
    );
}

#[cfg(all(
    feature = "rattle-verified",
    target_os = "linux",
    target_arch = "x86_64",
    target_env = "gnu",
    target_pointer_width = "64"
))]
#[test]
fn unpack_across_sections() {
    // The in-place adapter supplies disjoint input and output one section at
    // a time. Exercise every tail after a section boundary with distinct rows.
    let rows: [u64; 514] = std::array::from_fn(|i| (i as u64).wrapping_mul(0x9e37_79b9_7f4a_7c15));
    for n in 8192..8208 {
        for shift in 0..8 {
            for or in [false, true] {
                let mut got: Vec<u8> = (0..n).map(|i| (i * 17 + i / 256) as u8).collect();
                let mut expected = got.clone();
                unpack_nibble_rows_to_u8_with_isa(
                    &rows,
                    &mut expected,
                    shift,
                    0x12,
                    or,
                    Isa::Scalar,
                );
                rattle_verified::unpack_nibble_rows_to_u8(&rows, &mut got, shift, 0x12, or);
                assert_eq!(got, expected, "out_len={n}, shift={shift}, or={or}");
            }
        }
    }
}
