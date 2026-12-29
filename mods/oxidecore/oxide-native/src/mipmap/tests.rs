use super::*;

fn reference(p: [Pixel; 4], alpha: bool) -> Pixel {
    let table = default_pow22();
    std::array::from_fn(|c| {
        let sample = |i: usize| table[p[i][c] as usize];
        if alpha {
            let mut sum = 0f32;
            for i in 0..4 {
                if p[i][3] != 0 {
                    sum += sample(i);
                }
            }
            let value = (((sum / 4.0) as f64).powf(1.0 / 2.2) * 255.0) as i32;
            if c == 3 && value < 96 { 0 } else { value as u8 }
        } else {
            let sum = sample(0) + sample(1) + sample(2) + sample(3);
            let f = (sum as f64 * 0.25).powf(1.0 / 2.2) as f32;
            (f as f64 * 255.0) as i32 as u8
        }
    })
}

fn check(p: [Pixel; 4]) {
    let table = default_pow22();
    let lut = inverse_table();
    assert_eq!(blend::<false>(p, table, lut), reference(p, false), "{p:?}");
    assert_eq!(blend::<true>(p, table, lut), reference(p, true), "{p:?}");
}

#[test]
fn random_quadruples() {
    let mut x = 0xcafe1234_u32;
    for i in 0..200_000 {
        let mut p: [Pixel; 4] = std::array::from_fn(|_| {
            x ^= x << 13;
            x ^= x >> 17;
            x ^= x << 5;
            x.to_le_bytes()
        });
        if i % 2 == 0 {
            p[(i >> 1) % 4][3] = 0;
        }
        check(p);
    }
}

#[test]
fn flat_colors_and_alpha_edges() {
    for v in 0..=255u8 {
        for a in [0, 1, 94, 95, 96, 97, 127, 128, 254, 255] {
            for mask in 0..16 {
                check(std::array::from_fn(|i| {
                    [v, 255 - v, a, if mask & (1 << i) == 0 { a } else { 0 }]
                }));
            }
        }
    }
}

#[test]
fn inverse_bin_edges() {
    let lut = inverse_table();
    for i in 0..=BINS {
        let s = i as f32 / (BINS as f32 * 0.25);
        for sum in [s.next_down().max(0.0), s, s.next_up().min(4.0)] {
            let v = (sum as f64 * 0.25).powf(1.0 / 2.2);
            assert_eq!(channel::<true>(sum, lut), (v * 255.0) as u8);
            assert_eq!(channel::<false>(sum, lut), (v as f32 as f64 * 255.0) as u8);
        }
    }
}

#[test]
fn odd_dimensions_and_stride() {
    let pixels: [Pixel; 25] = std::array::from_fn(|i| [10 * i as u8; 4]);
    let mut dst = [MaybeUninit::<Pixel>::uninit(); 4];
    downsample::<true>(&pixels, 5, &mut dst, default_pow22());
    for (out, i) in dst.iter().zip([0, 2, 10, 12]) {
        // SAFETY: downsample initialized all 4 output pixels.
        let pixel = unsafe { out.assume_init() };
        assert_eq!(
            pixel,
            reference(
                [pixels[i], pixels[i + 1], pixels[i + 5], pixels[i + 6]],
                true
            )
        );
    }
}

#[test]
fn transparency_vector_and_tail() {
    let mut data = [[0, 0, 0, 1]; 37];
    assert!(!has_transparent(&data));
    for i in 0..data.len() {
        data[i] = [255, 255, 255, 0];
        assert!(has_transparent(&data));
        data[i][3] = 255;
    }
}
