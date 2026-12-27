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
