use oxidecore_native::{
    cfb8::Aes128Cfb8State,
    mipmap::{self, Pixel},
    zlib,
};
use std::{
    hint::black_box,
    mem::MaybeUninit,
    time::{Duration, Instant},
};

fn measure(label: &str, units: usize, unit: &str, mut f: impl FnMut()) {
    f(); // warm caches and initialize runtime dispatch
    let start = Instant::now();
    let mut n = 0;
    while start.elapsed() < Duration::from_millis(400) {
        f();
        n += 1;
    }
    let rate = (n * units) as f64 / start.elapsed().as_secs_f64();
    let scale = if unit == "MiB" { 1048576.0 } else { 1e6 };
    println!("{label:28} {:9.2} {unit}/s", rate / scale);
}

fn main() {
    println!(
        "AES-NI={} AVX2={}",
        is_x86_feature_detected!("aes"),
        is_x86_feature_detected!("avx2")
    );
    let mut x = 123456u32;
    let mut random = || {
        x ^= x << 13;
        x ^= x >> 17;
        x ^= x << 5;
        x
    };
    // Synthetic packet with repeated runs mixed with high-entropy bytes.
    let data: Vec<u8> = (0..262144)
        .map(|i| {
            if i % 64 < 48 {
                (i >> 8) as u8
            } else {
                random() as u8
            }
        })
        .collect();
    let len = data.len();
    let mut compressed = vec![MaybeUninit::<u8>::uninit(); zlib::compress_bound(len as i32) as usize];
    let size = zlib::deflate(&data, &mut compressed, 6);
    assert!(size > 0);
    println!("Zlib level 6, {len} -> {size} bytes, throughput in uncompressed bytes");
    measure("Deflate", len, "MiB", || {
        assert_eq!(zlib::deflate(black_box(&data), &mut compressed, 6), size);
    });
    let compressed_init: Vec<u8> = compressed[..size as usize]
        .iter()
        .map(|b| unsafe { b.assume_init() })
        .collect();
    let mut output_uninit = vec![MaybeUninit::<u8>::uninit(); len];
    measure("Inflate", len, "MiB", || {
        assert_eq!(
            zlib::inflate(&compressed_init, black_box(&mut output_uninit)),
            len as i32
        );
    });
    let mut output: Vec<u8> = output_uninit
        .iter()
        .map(|b| unsafe { b.assume_init() })
        .collect();
    assert_eq!(output, data);

    for encrypt in [true, false] {
        let mut state = Aes128Cfb8State::new(&[42; 16], encrypt);
        let label = if encrypt {
            "AES-128 CFB8 encrypt"
        } else {
            "AES-128 CFB8 decrypt"
        };
        measure(label, len, "MiB", || state.process(black_box(&mut output)));
    }

    let width = 1024;
    let mut src: Vec<Pixel> = (0..width * width).map(|_| random().to_le_bytes()).collect();
    let mut dst = vec![[0; 4]; src.len() / 4];
    for p in &mut src {
        p[3] = 255;
    }
    measure("Alpha scan (opaque)", src.len(), "Mpixel", || {
        black_box(mipmap::has_transparent(black_box(&src)));
    });

    let pow = mipmap::default_pow22();
    measure("gammaBlend (powf)", dst.len(), "Moutput", || {
        for (rows, out) in src
            .chunks_exact(2 * width)
            .zip(dst.chunks_exact_mut(width / 2))
        {
            for (x, pixel) in out.iter_mut().enumerate() {
                let i = 2 * x;
                *pixel = std::array::from_fn(|c| {
                    let get = |j: usize| pow[rows[j][c] as usize];
                    let sum = get(i) + get(i + 1) + get(i + width) + get(i + width + 1);
                    let f = (sum as f64 * 0.25).powf(1.0 / 2.2) as f32;
                    (f as f64 * 255.0) as u8
                });
            }
        }
        black_box(&dst);
    });
    let reference = dst.clone();
    let mut dst_uninit = vec![MaybeUninit::<Pixel>::uninit(); dst.len()];
    measure("gammaBlend (LUT)", dst.len(), "Moutput", || {
        mipmap::downsample::<false>(&src, width, black_box(&mut dst_uninit), pow);
    });
    let dst_got: Vec<Pixel> = dst_uninit
        .iter()
        .map(|p| unsafe { p.assume_init() })
        .collect();
    assert_eq!(reference, dst_got);
    for p in src.iter_mut().step_by(7) {
        p[3] = 0;
    }
    measure("alphaBlend (LUT)", dst.len(), "Moutput", || {
        mipmap::downsample::<true>(&src, width, black_box(&mut dst_uninit), pow);
    });
}
