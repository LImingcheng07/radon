//! Synthetic single-thread kernel benchmarks, excluding JNI copies.
use oxidecore_native::{
    explosion::{Grid, RAYS},
    gzip,
    noise::{Blended, Octave, PerlinState},
};
use std::{
    hint::black_box,
    mem::MaybeUninit,
    time::{Duration, Instant},
};

fn timed(mut f: impl FnMut()) -> f64 {
    f();
    let start = Instant::now();
    let mut n = 0;
    while start.elapsed() < Duration::from_millis(500) {
        f();
        n += 1;
    }
    start.elapsed().as_secs_f64() / n as f64
}

fn explosion(random: &mut impl FnMut() -> u32) {
    let grid = Grid::new([-10; 3], [20; 3]).unwrap();
    let air = vec![f32::NAN; grid.volume()];
    let mut result = vec![0; grid.volume()];
    let rays: Vec<[f32; RAYS]> = (0..32)
        .map(|_| std::array::from_fn(|_| 4.0 * (0.7 + (random() >> 8) as f32 / 16777216.0 * 0.6)))
        .collect();
    let mut cast = |i: usize| {
        let n = grid.raycast(
            &air,
            -64..320,
            [0.5; 3],
            black_box(&rays[i % 32]),
            &mut result,
        );
        assert!(n > 0);
        black_box(&result[..n as usize]);
    };
    cast(0);
    let start = Instant::now();
    for i in 0..10000 {
        cast(i);
    }
    let ms = start.elapsed().as_secs_f64() * 1000.0;
    println!(
        "10,000 air TNT (1,352 rays each): {ms:.2} ms, {:.2} us/TNT",
        ms / 10.0
    );

    let grid = Grid::new([-16; 3], [32; 3]).unwrap();
    let cells = vec![0; grid.volume()];
    let boxes: Vec<_> = (0..1000)
        .map(|_| {
            let [x, y, z] = std::array::from_fn(|_| (random() % 27) as f64 - 13.0);
            [x, y, z, x + 0.5, y + 0.5, z + 0.5]
        })
        .collect();
    let mut out = [0.; 1000];
    let seconds = timed(|| {
        assert_eq!(
            grid.exposures(&cells, [0.25; 3], black_box(&boxes), &mut out),
            1000
        );
        black_box(&out);
    });
    println!(
        "1,000 air exposures x 27 rays: {:.2} us/batch",
        seconds * 1e6
    );
}

fn noise(random: &mut impl FnMut() -> u32) {
    let mut state = |n: usize| PerlinState {
        octaves: (0..n)
            .map(|i| {
                let mut p = std::array::from_fn(|i| i as u8);
                for j in 0..256 {
                    p.swap(j, j + random() as usize % (256 - j));
                }
                Some(Octave {
                    p,
                    offset: std::array::from_fn(|_| random() as f64 / 16777216.0),
                    amp: 1.,
                    freq: 2f64.powi(i as i32 - 7),
                    value_factor: 128. / 255. / (1u64 << i) as f64,
                })
            })
            .collect(),
    };
    let (first, second, min, max, main) = (state(8), state(8), state(16), state(16), state(8));
    let blended = Blended::new(
        &min,
        &max,
        &main,
        [684.412 * 0.25, 684.412 * 0.125, 80., 160., 8.],
    )
    .unwrap();
    let blocks: Vec<_> = (0..4096)
        .map(|i| [i % 16 - 1024, i / 256 + 32, i / 16 % 16 + 127])
        .collect();
    let points: Vec<_> = blocks.iter().map(|p| p.map(f64::from)).collect();
    let mut out = vec![0.; 4096];
    let mut bench = |label: &str, f: &mut dyn FnMut(&mut [f64])| {
        let seconds = timed(|| {
            f(&mut out);
            black_box(&out);
        });
        println!("4,096 points {label}: {:.2} us/chunk-slice", seconds * 1e6);
    };
    bench("Perlin (8)", &mut |dst| {
        for (v, &p) in dst.iter_mut().zip(black_box(&points)) {
            *v = first.eval(p);
        }
    });
    bench("Normal (8 + 8)", &mut |dst| {
        for (v, &p) in dst.iter_mut().zip(black_box(&points)) {
            *v = first.normal(&second, 1.48, p);
        }
    });
    bench("Blended (40 slots, vanilla skips)", &mut |dst| {
        for (v, &p) in dst.iter_mut().zip(black_box(&blocks)) {
            *v = blended.eval(p);
        }
    });
}

fn nbt(random: &mut impl FnMut() -> u32) {
    // Unnamed root TAG_Compound with one TAG_Byte_Array named "data".
    let mut data = vec![10, 0, 0, 7, 0, 4, b'd', b'a', b't', b'a'];
    let n = 262144u32;
    data.extend(n.to_be_bytes());
    data.extend((0..n).map(|i| {
        if i % 64 < 48 {
            (i >> 8) as u8
        } else {
            random() as u8
        }
    }));
    data.push(0);
    let mut compressed =
        vec![MaybeUninit::uninit(); gzip::compress_bound(data.len() as i32) as usize];
    let size = gzip::deflate(&data, &mut compressed, 6);
    assert!(size > 0);
    let deflate = timed(|| {
        assert_eq!(gzip::deflate(black_box(&data), &mut compressed, 6), size);
    });
    // SAFETY: successful deflate initialized this prefix.
    let bytes = unsafe { compressed[..size as usize].assume_init_ref() };
    let mut output = vec![MaybeUninit::uninit(); data.len()];
    let inflate = timed(|| {
        assert_eq!(
            gzip::inflate(black_box(bytes), &mut output),
            data.len() as i32
        );
    });
    let mib = data.len() as f64 / 1048576.;
    println!(
        "Gzip NBT level 6 ({} -> {size} bytes): deflate {:.2} MiB/s, inflate {:.2} MiB/s",
        data.len(),
        mib / deflate,
        mib / inflate
    );
}

fn main() {
    let mut seed = 123456u32;
    let mut random = || {
        seed ^= seed << 13;
        seed ^= seed >> 17;
        seed ^= seed << 5;
        seed
    };
    explosion(&mut random);
    noise(&mut random);
    nbt(&mut random);
}
