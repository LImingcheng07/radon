use super::*;

// Recreate LegacyRandomSource only in tests so the fixtures need no saved
// permutation tables, Minecraft classes or extra crate dependencies.
struct Legacy(u64);

impl Legacy {
    fn new(seed: i64) -> Self {
        Self(seed as u64 ^ 0x5deece66d)
    }

    fn next(&mut self, bits: u32) -> u32 {
        self.0 = self.0.wrapping_mul(0x5deece66d).wrapping_add(11) & ((1 << 48) - 1);
        (self.0 >> (48 - bits)) as u32
    }

    fn bounded(&mut self, n: u32) -> usize {
        if n.is_power_of_two() {
            return ((self.next(31) as u64 * n as u64) >> 31) as usize;
        }
        loop {
            let v = self.next(31);
            if v - v % n + n - 1 <= i32::MAX as u32 {
                return (v % n) as usize;
            }
        }
    }

    fn state(&mut self, count: usize, blended: bool) -> PerlinState {
        let mut octaves = Vec::new();
        for i in 0..count {
            let offset = std::array::from_fn(|_| {
                let n = ((self.next(26) as u64) << 27) + self.next(27) as u64;
                n as f64 / (1u64 << 45) as f64
            });
            let mut p = std::array::from_fn(|i| i as u8);
            for k in 0..256 {
                p.swap(k, k + self.bounded((256 - k) as u32));
            }
            octaves.push(Some(Octave {
                p,
                offset,
                amp: if i == 6 { 0.25 } else { 1.0 },
                freq: 1.0 / (1u64 << i) as f64,
                value_factor: (1u64 << i) as f64 / ((1u64 << count) - 1) as f64,
            }));
        }
        if !blended {
            octaves.reverse();
        }
        PerlinState { octaves }
    }
}

// Double.doubleToRawLongBits from vanilla-1.21.1-20240808.144430.jar, JDK 21.
// NormalNoise.createLegacyNetherBiome with parameters (-7,1,.25,1,1,1,1,1,1).
// Columns: first.getOctaveNoise(0).noise(x,y,z,.125,y), first.getValue,
// NormalNoise.getValue, BlendedNoise(seed,.25,.125,80,160,8).compute.
#[rustfmt::skip]
const VECTORS:[[u64;4];12]=[
[0xbfb87d67ea2e10e4,0xbfca091b996f98d0,0x3fa6153dfcf01ef7,0x3fd414d18dbb5492],
[0xbfbd69a70f74a583,0xbfd28c6f28a4ba8f,0xbfe415178a36b91e,0xbfcf96a6e501f879],
[0xbfe1077a36c9b62a,0x3fae5750cfbdfef3,0xbfabaf2d0a9ee899,0xbfbb94c538480786],
[0xbfcc40b6dae86b24,0x3fb8350f606d4f1a,0x3fd850ba982ce843,0xbfd4e93ba34cc7df],
[0x3faf6a3c0573b000,0xbfc1b945a0421dc2,0xbfb61844db229ff9,0x3fb088cb530a2fec],
[0x3fd7997e17636f6e,0x3fa3a7c0e00f9eca,0xbfc9e0605c96d8ae,0xbfa3f12d7ba2dcb2],
[0x3fb9bc59beec81c2,0x3f9a78cc8eb63ac9,0xbfb364fad02d8566,0x3fd358f993f808c3],
[0x3fe2423120feffb8,0xbfbbb0bc83cb4cea,0xbfcbaef0f5648cd8,0x3fd679e653de90da],
[0xbfc233d6d955d32f,0xbfd38ef21388c8d5,0xbfd2886a50e34062,0xbfc84bd59cb79d70],
[0xbfc9962e504c8dc8,0x3fae29d9f89626d8,0x3fb3d360d7165e91,0x3fb026143fd52e96],
[0x3fc80dcf5fc64b98,0xbfcff76993144e5c,0xbfd67a6055f91639,0x3fd3249a7e7ea275],
[0xbfe487d7a247cb0b,0xbfc0a6fcb70335ff,0xbfbb112718dabb09,0x3fe239aa22a5c414],
];

#[test]
fn vanilla_1211_java_vectors() {
    let mut vectors = VECTORS.into_iter();
    for seed in [0, 345891923, -41775113512008] {
        let mut random = Legacy::new(seed);
        let a = random.state(8, false);
        let b = random.state(8, false);
        let mut random = Legacy::new(seed);
        let min = random.state(16, true);
        let max = random.state(16, true);
        let main = random.state(8, true);
        let blended = Blended::new(
            &min,
            &max,
            &main,
            [684.412 * 0.25, 684.412 * 0.125, 80., 160., 8.],
        )
        .unwrap();
        for block in [
            [0, 0, 0],
            [-145, 73, -200],
            [29999999, -64, -29871004],
            [16777216, 320, -16777216],
        ] {
            let p = block.map(f64::from);
            let result = [
                a.octaves[7].as_ref().unwrap().noise(p, 0.125, p[1]),
                a.eval(p),
                a.normal(&b, 1.4814814814814814, p),
                blended.eval(block),
            ];
            assert_eq!(
                result.map(f64::to_bits),
                vectors.next().unwrap(),
                "seed={seed} block={block:?}"
            );
        }
    }
}

#[test]
fn null_slots_and_wrap_edges() {
    assert_eq!(wrap(16777216.), -16777216.);
    assert_eq!(wrap(-16777216.), -16777216.);
    let empty = |n| PerlinState {
        octaves: (0..n).map(|_| None).collect(),
    };
    let limit = empty(16);
    let main = empty(8);
    assert!(Blended::new(&main, &limit, &main, [1.; 5]).is_none());
    assert_eq!(
        Blended::new(&limit, &limit, &main, [1.; 5])
            .unwrap()
            .eval([1, 2, 3]),
        0.
    );
    assert_eq!(main.eval([1., 2., 3.]), 0.);
}

#[test]
fn avx2_batch_matches_scalar_zero_ulp() {
    let mut random = Legacy::new(0x5EED_CAFE);
    let a = random.state(8, false);
    let b = random.state(8, false);
    let mut random = Legacy::new(0x5EED_CAFE);
    let min = random.state(16, true);
    let max = random.state(16, true);
    let main = random.state(8, true);
    let blended = Blended::new(
        &min,
        &max,
        &main,
        [684.412 * 0.25, 684.412 * 0.125, 80., 160., 8.],
    )
    .unwrap();

    let n = 517; // non-multiple of 4 to test tail + edge coordinates
    let mut xs = Vec::with_capacity(n);
    let mut ys = Vec::with_capacity(n);
    let mut zs = Vec::with_capacity(n);
    let mut bxs = Vec::with_capacity(n);
    let mut bys = Vec::with_capacity(n);
    let mut bzs = Vec::with_capacity(n);
    for i in 0..n {
        let fi = i as f64;
        xs.push(if i == 3 { 16777216.0 } else if i == 7 { f64::NAN } else { fi * 13.75 - 5000.0 });
        ys.push(fi * 0.375 - 64.0);
        zs.push(if i == 3 { -16777216.0 } else { -fi * 7.125 + 2000.0 });
        bxs.push((i as i32) * 17 - 4096);
        bys.push((i as i32) - 64);
        bzs.push(-(i as i32) * 23 + 8192);
    }

    let mut perlin_out = vec![0.0; n];
    let mut normal_out = vec![0.0; n];
    let mut blended_out = vec![0.0; n];
    a.eval_batch(&xs, &ys, &zs, &mut perlin_out);
    a.normal_batch(&b, 1.4814814814814814, &xs, &ys, &zs, &mut normal_out);
    blended.eval_batch(&bxs, &bys, &bzs, &mut blended_out);

    for i in 0..n {
        let p_ref = a.eval([xs[i], ys[i], zs[i]]);
        let n_ref = a.normal(&b, 1.4814814814814814, [xs[i], ys[i], zs[i]]);
        let b_ref = blended.eval([bxs[i], bys[i], bzs[i]]);
        assert_eq!(perlin_out[i].to_bits(), p_ref.to_bits(), "perlin mismatch at {i}");
        assert_eq!(normal_out[i].to_bits(), n_ref.to_bits(), "normal mismatch at {i}");
        assert_eq!(blended_out[i].to_bits(), b_ref.to_bits(), "blended mismatch at {i}");
    }
}

#[test]
fn avx2_blended_mixed_lane_t_boundary_zero_ulp() {
    // Craft a BlendedNoise where main octaves can hit exact t == 1.0 (sum == 10.0)
    // and exact t == 0.0 (sum == -10.0) alongside 0 < t < 1 in the SAME 4-lane AVX2 vector,
    // while min/max octaves produce large non-zero low/high values of differing magnitudes.
    let mut random = Legacy::new(0xB1E4_DED0);
    let min = random.state(16, true);
    let mut max = random.state(16, true);
    // Keep only the coarsest octave in max so |a0| >> |b0|, guaranteeing that unmasked
    // lerp(1.0, a0, b0) = a0 + (b0 - a0) suffers multi-thousand-ULP catastrophic cancellation!
    for slot in max.octaves.iter_mut().skip(1) {
        *slot = None;
    }
    // Construct main with octave 7 (scale = 1/128, so n / scale = 128 * n) using a simple
    // constant gradient permutation: p[i] = 0 -> gradient (+1, +1, 0).
    // At fractional (x, y, z) = (0.5, 0.5, 0.5): dot(+1,+1,0) at all 8 corners averages to
    // smooth interpolation. Specifically:
    //   x=0.5 -> u=0.5, y=0.5 -> v=0.5, z=0.5 -> w=0.5;
    //   corners (x,y) = (0.5,0.5) -> +1.0, (-0.5,0.5) -> 0.0, (0.5,-0.5) -> 0.0, (-0.5,-0.5) -> -1.0 -> avg 0.
    // Instead, search small integer coords on a real Legacy main or craft exact sum == ±10.0:
    // With p[i] = 0 on corners? Even cleaner: with p[0]=0 (grad +1,+1,0) and p[1]=3 (grad -1,-1,0),
    // at fractional (0.5, 0.5, 0.0):
    //   dot(aa, 0.5, 0.5, 0) = +1.0, dot(ba, -0.5, 0.5, 0) = 0, dot(ab, 0.5, -0.5, 0) = 0, dot(bb, -0.5, -0.5, 0) = +1.0!
    // Wait: using a single octave at slot 7 (scale = 1/128):
    //   at x=0.5, y=0.5, z=0: if aa->grad(+1,+1,0), ba->grad(-1,+1,0), ab->grad(+1,-1,0), bb->grad(-1,-1,0),
    //   then all 4 corners give dot = +1.0, so noise = +1.0, and noise / (1/128) = 128.0!
    // Use slot 4 (scale = 1/16) + slot 2 (scale = 1/4)? Simpler: at x=0.25, y=0.25 -> dot = +0.5 at corner 00,
    // or directly set p so corners at (0.5, 0.5, 0) give exact dyadic value 10.0 / 16.0 = 0.625!
    // Even simpler: slot 3 has scale = 1/8 (n/scale = 8*n) and slot 1 has scale = 1/2 (n/scale = 2*n).
    // If both return exact +1.0 -> sum = 8 + 2 = 10.0 -> t = (10/10 + 1)/2 = 1.0 EXACTLY!
    // And at an adjacent x where all corners flip sign -> sum = -10.0 -> t = (-10/10 + 1)/2 = 0.0 EXACTLY!
    let mut p_main = [0u8; 256];
    // For i even: perm(i)=0; for i odd: perm(i)=16.
    // With j=0, k=0: a = p[i]+0, b = p[i+1]+0.
    // Better: make p[0]=0, p[1]=1, p[2]=2, p[3]=3, and test via exact grid offsets!
    // Set p[x] such that:
    //   At i=0, j=0, k=0: aa=0(g0=+1,+1,0), ba=1(g1=-1,+1,0), ab=2(g2=+1,-1,0), bb=3(g3=-1,-1,0) -> all dots = +1.0 at (0.5,0.5,0) => noise = +1.0!
    //   At i=4, j=0, k=0: aa=3(g3=-1,-1,0), ba=2(g2=+1,-1,0), ab=1(g1=-1,+1,0), bb=0(g0=+1,+1,0) -> all dots = -1.0 at (0.5,0.5,0) => noise = -1.0!
    //   At i=8, j=0, k=0: all dots = 0 (g8=0,+1,+1 at y=0.5,z=0 => +0.5) -> 0 < t < 1!
    p_main[0] = 10; // a = 10 -> p[10]=20 (aa=20 -> p[20]=0), p[11]=22 (ab=22 -> p[22]=2)
    p_main[1] = 12; // b = 12 -> p[12]=21 (ba=21 -> p[21]=1), p[13]=23 (bb=23 -> p[23]=3)
    p_main[10] = 20; p_main[20] = 0;
    p_main[11] = 22; p_main[22] = 2;
    p_main[12] = 21; p_main[21] = 1;
    p_main[13] = 23; p_main[23] = 3;

    p_main[4] = 30; // a = 30 -> p[30]=40 (aa=40 -> p[40]=3), p[31]=42 (ab=42 -> p[42]=1)
    p_main[5] = 32; // b = 32 -> p[32]=41 (ba=41 -> p[41]=2), p[33]=43 (bb=43 -> p[43]=0)
    p_main[30] = 40; p_main[40] = 3;
    p_main[31] = 42; p_main[42] = 1;
    p_main[32] = 41; p_main[41] = 2;
    p_main[33] = 43; p_main[43] = 0;

    p_main[8] = 50; // mixed mid value -> 0 < t < 1
    p_main[9] = 52;
    p_main[50] = 60; p_main[60] = 0;
    p_main[51] = 62; p_main[62] = 1;
    p_main[52] = 61; p_main[61] = 2;
    p_main[53] = 63; p_main[63] = 2;

    // Slot 1: scale = 1/2 -> contributes 2*n; Slot 3: scale = 1/8 -> contributes 8*n.
    // Use xz_multiplier = 8.0, xz_factor = 1.0, y_multiplier = 0.0, y_factor = 1.0, smear = 0.0
    // so mx = 8*bx:
    //   slot 1 sees mx*0.5 = 4*bx; slot 3 sees mx*0.125 = bx.
    //   At bx=0:  slot 1 sees i=0  (+1 -> +2), slot 3 sees i=0  (+1 -> +8) => sum = +10.0 => t == 1.0 EXACT!
    //   At bx=4:  slot 1 sees i=16 (-1 -> -2), slot 3 sees i=4  (-1 -> -8) => sum = -10.0 => t == 0.0 EXACT!
    //   At bx=64: slot 1 sees i=256≡0 (+1 -> +2), slot 3 sees i=64 (mid)  => 0.0 < t < 1.0!
    p_main[16] = 30;
    p_main[17] = 32;
    p_main[64] = 50;
    p_main[65] = 52;
    let mut main_octs: Vec<Option<Octave>> = (0..8).map(|_| None).collect();
    main_octs[1] = Some(Octave { p: p_main, offset: [0.5, 0.5, 0.0], amp: 1.0, freq: 1.0, value_factor: 1.0 });
    main_octs[3] = Some(Octave { p: p_main, offset: [0.5, 0.5, 0.0], amp: 1.0, freq: 1.0, value_factor: 1.0 });

    let main = PerlinState { octaves: main_octs };
    let blended = Blended::new(&min, &max, &main, [8.0, 0.0, 1.0, 1.0, 0.0]).unwrap();

    // Confirm the EXACT 3D coordinates passed to eval_batch hit t == 1.0, t == 0.0, and 0 < t < 1
    // in the same 4-lane AVX2 vector, AND that unmasked lerp(1.0, a, b) would have differed from b!
    let main_t = |block: [i32; 3]| {
        let x = block[0] as f64 * blended.xz_multiplier;
        let y = block[1] as f64 * blended.y_multiplier;
        let z = block[2] as f64 * blended.xz_multiplier;
        let main = [x / blended.xz_factor, y / blended.y_factor, z / blended.xz_factor];
        let mut sum = 0.0;
        let mut scale = 1.0;
        for slot in &blended.main.octaves {
            if let Some(oct) = slot {
                sum += oct.noise(main.map(|d| wrap(d * scale)), 0.0, main[1] * scale) / scale;
            }
            scale /= 2.0;
        }
        (sum / 10.0 + 1.0) / 2.0
    };

    let bxs = [0, 4, 64, 0, 64, 0, 4, 64];
    let bys = [10, 20, 30, 40, -10, -20, -30, -40];
    let bzs = [0, 0, 0, 0, 0, 0, 0, 0];
    assert_eq!(main_t([bxs[0], bys[0], bzs[0]]), 1.0, "lane 0 must hit exact t == 1.0");
    assert_eq!(main_t([bxs[1], bys[1], bzs[1]]), 0.0, "lane 1 must hit exact t == 0.0");
    let t_mid = main_t([bxs[2], bys[2], bzs[2]]);
    assert!(t_mid > 0.0 && t_mid < 1.0, "lane 2 must hit 0 < t < 1, got {t_mid}");

    // Verify lane 0 genuinely exercises the unmasked lerp(1.0, low/512, high/512) != high/512 rounding hazard
    let mut low0 = 0.0;
    let mut high0 = 0.0;
    let mut scale = 1.0;
    for (min_o, max_o) in blended.min.octaves.iter().zip(&blended.max.octaves) {
        let p = [bxs[0] as f64 * 8.0, 0.0, 0.0].map(|d| wrap(d * scale));
        if let Some(o) = min_o { low0 += o.noise(p, 0.0, 0.0) / scale; }
        if let Some(o) = max_o { high0 += o.noise(p, 0.0, 0.0) / scale; }
        scale /= 2.0;
    }
    let a0 = low0 / 512.0;
    let b0 = high0 / 512.0;
    assert_ne!(a0, 0.0);
    assert_ne!(lerp(1.0, a0, b0).to_bits(), b0.to_bits(), "fixture must trigger unmasked t==1 rounding hazard");

    let mut out = [0.0; 8];
    blended.eval_batch(&bxs, &bys, &bzs, &mut out);
    for i in 0..8 {
        let expected = blended.eval([bxs[i], bys[i], bzs[i]]);
        assert_eq!(
            out[i].to_bits(),
            expected.to_bits(),
            "mixed-lane boundary mismatch at lane {i}: got {} vs expected {}",
            out[i],
            expected
        );
    }
}

#[test]
#[should_panic(expected = "coordinate slice shorter than output")]
fn perlin_eval_batch_panics_on_short_slice() {
    let mut random = Legacy::new(1);
    let a = random.state(4, false);
    let mut out = [0.0; 8];
    a.eval_batch(&[0.0; 4], &[0.0; 8], &[0.0; 8], &mut out);
}

#[test]
#[should_panic(expected = "coordinate slice shorter than output")]
fn normal_batch_panics_on_short_slice() {
    let mut random = Legacy::new(2);
    let a = random.state(4, false);
    let b = random.state(4, false);
    let mut out = [0.0; 8];
    a.normal_batch(&b, 1.0, &[0.0; 8], &[0.0; 3], &[0.0; 8], &mut out);
}

#[test]
#[should_panic(expected = "coordinate slice shorter than output")]
fn blended_eval_batch_panics_on_short_slice() {
    let mut random = Legacy::new(3);
    let min = random.state(16, true);
    let max = random.state(16, true);
    let main = random.state(8, true);
    let blended = Blended::new(&min, &max, &main, [1.0; 5]).unwrap();
    let mut out = [0.0; 8];
    blended.eval_batch(&[0; 8], &[0; 8], &[0; 4], &mut out);
}
