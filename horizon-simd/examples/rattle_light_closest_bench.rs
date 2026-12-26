//! Warm, end-to-end calls including dispatch, FFI, allocation and copies.
//! All inputs and outputs are observed through black_box.
use horizon_simd::{Isa, closest::*, light::*};
use std::{hint::black_box, time::Instant};

fn measure<T>(name: &str, backend: &str, n: u32, mut run: impl FnMut() -> T) {
    for _ in 0..64 {
        black_box(run());
    }
    let mut samples = [0.0f64; 5];
    for ns in &mut samples {
        let start = Instant::now();
        for _ in 0..n {
            black_box(run());
        }
        *ns = start.elapsed().as_secs_f64() * 1e9 / f64::from(n);
    }
    samples.sort_by(f64::total_cmp);
    println!("{name:36} {backend:22} {:10.1} ns/call", samples[2]);
}

#[cfg(all(target_os = "linux", target_arch = "x86_64", target_env = "gnu", target_pointer_width = "64"))]
fn main() {
    assert!(Isa::Avx2.is_supported(), "benchmark requires AVX2");
    assert!(horizon_rattle_light_closest::is_proved());
    println!(
        "Detected {:?}. Median of five batches, 12 points or 4096 cells.",
        Isa::detect()
    );
    macro_rules! compare {
        ($n:expr, $call:ident, $explicit:ident, $($arg:expr),+ $(,)?) => {{
            for isa in [Isa::Scalar, Isa::Avx2] {
                measure(stringify!($call), isa.as_str(), $n, || {
                    $explicit($(black_box($arg)),+, black_box(isa))
                });
            }
            measure(stringify!($call), "Rattle -O3 Verified", $n, || {
                $call($(black_box($arg)),+)
            });
        }};
    }

    let xs = core::array::from_fn(|i| (7 * i % 23) as i32 - 11);
    let zs = core::array::from_fn(|i| (3 * i % 13) as i32 - 6);
    let mut horiz = [0; 12];
    compare!(
        100_000,
        horizontal_sq_12_i32,
        horizontal_sq_12_i32_with_isa,
        &xs,
        &zs,
        2,
        -3,
        &mut horiz
    );
    compare!(
        100_000,
        closest4_12_i32,
        closest4_12_i32_with_isa,
        &zs,
        &horiz,
        -1
    );

    let origin = ChunkOrigin {
        region_w: 16,
        x_base: 0,
        z_base: 0,
    };
    let section = SectionOrigin {
        region_w: 16,
        x_base: 0,
        z_base: 0,
        y_base: 0,
    };
    let mut light = core::array::from_fn::<_, 4096, _>(|i| (i % 16) as u8);
    compare!(
        2000,
        or_byte_slice,
        or_byte_slice_with_isa,
        &mut light,
        0xf0
    );
    compare!(
        500,
        or_chunk_layers_16x16,
        or_chunk_layers_16x16_with_isa,
        &mut light,
        origin,
        0..16,
        0xf0
    );

    let src = core::array::from_fn(|i| if i % 37 == 0 { 0x10010 } else { 0 });
    let mut states = [0u16; 4096];
    let mut masks = [0u16; 256];
    compare!(
        500,
        scatter_narrow_section_u32_to_u16,
        scatter_narrow_section_u32_to_u16_with_isa,
        &src,
        &mut states,
        section,
        &mut masks
    );
    let region = SkyScanRegion {
        origin,
        start_y: 15,
        section_flags: &[SECTION_ANY_SHAPED],
    };
    let tables = SkyTables {
        block_masks: &[0, 0, 1, 0],
        types: 2,
        down_bit: 1,
    };
    let mut lowest = [-1; 256];
    compare!(
        300,
        scan_sky_chunk_16x16,
        scan_sky_chunk_16x16_with_isa,
        &states,
        &mut light,
        &mut lowest,
        region,
        tables
    );
    black_box((light, lowest, states, masks));
}

#[cfg(not(all(target_os = "linux", target_arch = "x86_64", target_env = "gnu", target_pointer_width = "64")))]
fn main() {
    eprintln!("The release export requires Linux x86-64 GNU with AVX2");
}
