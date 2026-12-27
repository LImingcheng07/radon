//! Minecraft 1.21.1 noise kernels. Keep the Java grouping of every product,
//! sum and lerp. In particular do not contract operations into FMAs.
//!
//! Includes a runtime-dispatched AVX2 4-wide f64 SIMD batch backend (no FMA)
//! that evaluates 4 points simultaneously with 0-ULP IEEE-754 bit-exact parity
//! against vanilla Java `ImprovedNoise` / `PerlinNoise` / `NormalNoise` / `BlendedNoise`.
use crate::mth::{floor, lerp, lfloor};

const GRADIENT: [[f64; 3]; 16] = [
    [1., 1., 0.],
    [-1., 1., 0.],
    [1., -1., 0.],
    [-1., -1., 0.],
    [1., 0., 1.],
    [-1., 0., 1.],
    [1., 0., -1.],
    [-1., 0., -1.],
    [0., 1., 1.],
    [0., -1., 1.],
    [0., 1., -1.],
    [0., -1., -1.],
    [1., 1., 0.],
    [0., -1., 1.],
    [-1., 1., 0.],
    [0., -1., -1.],
];

const GX: [f64; 16] = [
    1., -1., 1., -1., 1., -1., 1., -1., 0., 0., 0., 0., 1., 0., -1., 0.,
];
const GY: [f64; 16] = [
    1., 1., -1., -1., 0., 0., 0., 0., 1., -1., 1., -1., 1., -1., 1., -1.,
];
const GZ: [f64; 16] = [
    0., 0., 0., 0., 1., 1., -1., -1., 1., 1., -1., -1., 0., 1., 0., -1.,
];

const INPUT_FACTOR: f64 = 1.0181268882175227;
const PERIOD: f64 = 33554432.0;

#[inline]
fn smooth(t: f64) -> f64 {
    t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
}

#[inline]
fn wrap(value: f64) -> f64 {
    value - lfloor(value / PERIOD + 0.5) as f64 * PERIOD
}

pub struct Octave {
    pub p: [u8; 256],
    pub offset: [f64; 3],
    pub amp: f64,
    pub freq: f64,
    pub value_factor: f64,
}

impl Octave {
    #[inline]
    fn perm(&self, i: i32) -> i32 {
        self.p[i as u8 as usize] as i32
    }

    #[inline]
    fn dot(&self, index: i32, x: f64, y: f64, z: f64) -> f64 {
        let [a, b, c] = GRADIENT[self.perm(index) as usize & 15];
        a * x + b * y + c * z
    }

    #[inline]
    fn is_avx2_safe(&self) -> bool {
        self.offset
            .iter()
            .all(|v| v.is_finite() && v.abs() <= 1.0e6)
            && self.freq.is_finite()
            && self.freq.abs() <= 1.0e6
    }

    fn noise(&self, [x, y, z]: [f64; 3], y_scale: f64, y_max: f64) -> f64 {
        let x = x + self.offset[0];
        let y = y + self.offset[1];
        let z = z + self.offset[2];
        let [i, j, k] = [x, y, z].map(floor);
        let x = x - i as f64;
        let y = y - j as f64;
        let z = z - k as f64;
        let shift = if y_scale != 0.0 {
            let limit = if y_max >= 0.0 && y_max < y { y_max } else { y };
            floor(limit / y_scale + 1.0e-7_f32 as f64) as f64 * y_scale
        } else {
            0.0
        };
        // Shift only the dot products. Smoothstep uses the original y fraction.
        let dy = y - shift;
        let [u, v, w] = [x, y, z].map(smooth);
        // Only the low permutation byte matters. Mask before adding to avoid
        // overflowing a signed grid index at the Java integer limits.
        let a = self.perm(i) + (j & 255);
        let b = self.perm(i.wrapping_add(1)) + (j & 255);
        let [aa, ba, ab, bb] = [a, b, a + 1, b + 1].map(|p| self.perm(p) + (k & 255));
        let plane = |dk: i32| {
            let dz = z - dk as f64;
            let low = lerp(
                u,
                self.dot(aa + dk, x, dy, dz),
                self.dot(ba + dk, x - 1., dy, dz),
            );
            let high = lerp(
                u,
                self.dot(ab + dk, x, dy - 1., dz),
                self.dot(bb + dk, x - 1., dy - 1., dz),
            );
            lerp(v, low, high)
        };
        lerp(w, plane(0), plane(1))
    }
}

pub struct PerlinState {
    pub octaves: Vec<Option<Octave>>,
}

impl PerlinState {
    fn avx2_safe(&self) -> bool {
        self.octaves.iter().flatten().all(Octave::is_avx2_safe)
    }

    pub fn eval(&self, point: [f64; 3]) -> f64 {
        let mut sum = 0.0;
        for oct in self.octaves.iter().flatten() {
            let input = point.map(|x| wrap(x * oct.freq));
            sum += oct.amp * oct.noise(input, 0.0, 0.0) * oct.value_factor;
        }
        sum
    }

    pub fn normal(&self, second: &Self, value_factor: f64, point: [f64; 3]) -> f64 {
        (self.eval(point) + second.eval(point.map(|x| x * INPUT_FACTOR))) * value_factor
    }

    pub fn eval_batch(&self, xs: &[f64], ys: &[f64], zs: &[f64], out: &mut [f64]) {
        assert!(
            xs.len() >= out.len() && ys.len() >= out.len() && zs.len() >= out.len(),
            "coordinate slice shorter than output"
        );
        #[cfg(target_arch = "x86_64")]
        if is_x86_feature_detected!("avx2") && self.avx2_safe() && out.len() >= 4 {
            // SAFETY: AVX2 availability verified via CPUID and slice lengths asserted above.
            unsafe {
                avx2::eval_perlin_batch(self, xs, ys, zs, out);
            }
            return;
        }
        for i in 0..out.len() {
            out[i] = self.eval([xs[i], ys[i], zs[i]]);
        }
    }

    pub fn normal_batch(
        &self,
        second: &Self,
        value_factor: f64,
        xs: &[f64],
        ys: &[f64],
        zs: &[f64],
        out: &mut [f64],
    ) {
        assert!(
            xs.len() >= out.len() && ys.len() >= out.len() && zs.len() >= out.len(),
            "coordinate slice shorter than output"
        );
        #[cfg(target_arch = "x86_64")]
        if is_x86_feature_detected!("avx2")
            && self.avx2_safe()
            && second.avx2_safe()
            && out.len() >= 4
        {
            // SAFETY: AVX2 availability verified via CPUID and slice lengths asserted above.
            unsafe {
                avx2::eval_normal_batch(self, second, value_factor, xs, ys, zs, out);
            }
            return;
        }
        for i in 0..out.len() {
            out[i] = self.normal(second, value_factor, [xs[i], ys[i], zs[i]]);
        }
    }
}

/// Slots are in getOctaveNoise order, the reverse of Perlin's noiseLevels.
pub struct Blended<'a> {
    min: &'a PerlinState,
    max: &'a PerlinState,
    main: &'a PerlinState,
    xz_multiplier: f64,
    y_multiplier: f64,
    xz_factor: f64,
    y_factor: f64,
    smear: f64,
}

impl<'a> Blended<'a> {
    pub fn new(
        min: &'a PerlinState,
        max: &'a PerlinState,
        main: &'a PerlinState,
        [
            xz_multiplier,
            y_multiplier,
            xz_factor,
            y_factor,
            smear_scale_multiplier,
        ]: [f64; 5],
    ) -> Option<Self> {
        if min.octaves.len() != 16 || max.octaves.len() != 16 || main.octaves.len() != 8 {
            return None;
        }
        Some(Self {
            min,
            max,
            main,
            xz_multiplier,
            y_multiplier,
            xz_factor,
            y_factor,
            smear: y_multiplier * smear_scale_multiplier,
        })
    }

    fn avx2_safe(&self) -> bool {
        self.min.avx2_safe()
            && self.max.avx2_safe()
            && self.main.avx2_safe()
            && self.xz_multiplier.is_finite()
            && self.y_multiplier.is_finite()
            && self.xz_factor.is_finite()
            && self.y_factor.is_finite()
            && self.smear.is_finite()
            && self.xz_factor != 0.0
            && self.y_factor != 0.0
            && (self.smear == 0.0 || self.smear.abs() >= 1.0e-3)
            && (self.smear == 0.0 || (self.smear / self.y_factor).abs() >= 1.0e-3)
    }

    pub fn eval(&self, [bx, by, bz]: [i32; 3]) -> f64 {
        let x = bx as f64 * self.xz_multiplier;
        let y = by as f64 * self.y_multiplier;
        let z = bz as f64 * self.xz_multiplier;
        let main = [x / self.xz_factor, y / self.y_factor, z / self.xz_factor];
        let main_smear = self.smear / self.y_factor;
        let mut sum = 0.0;
        let mut scale = 1.0;
        for slot in &self.main.octaves {
            if let Some(oct) = slot {
                sum += oct.noise(
                    main.map(|d| wrap(d * scale)),
                    main_smear * scale,
                    main[1] * scale,
                ) / scale;
            }
            scale /= 2.0;
        }
        let t = (sum / 10.0 + 1.0) / 2.0;
        let skip_min = t >= 1.0;
        let skip_max = t <= 0.0;
        let (mut low, mut high) = (0.0, 0.0);
        scale = 1.0;
        for (min, max) in self.min.octaves.iter().zip(&self.max.octaves) {
            let p = [x, y, z].map(|d| wrap(d * scale));
            let sample = |o: &Octave| o.noise(p, self.smear * scale, y * scale) / scale;
            if !skip_min && let Some(o) = min {
                low += sample(o);
            }
            if !skip_max && let Some(o) = max {
                high += sample(o);
            }
            scale /= 2.0;
        }
        let (a, b) = (low / 512., high / 512.);
        let result = if t < 0.0 {
            a
        } else if t > 1.0 {
            b
        } else {
            lerp(t, a, b)
        };
        result / 128.0
    }

    pub fn eval_batch(&self, xs: &[i32], ys: &[i32], zs: &[i32], out: &mut [f64]) {
        assert!(
            xs.len() >= out.len() && ys.len() >= out.len() && zs.len() >= out.len(),
            "coordinate slice shorter than output"
        );
        #[cfg(target_arch = "x86_64")]
        if is_x86_feature_detected!("avx2") && self.avx2_safe() && out.len() >= 4 {
            // SAFETY: AVX2 availability verified via CPUID and slice lengths asserted above.
            unsafe {
                avx2::eval_blended_batch(self, xs, ys, zs, out);
            }
            return;
        }
        for i in 0..out.len() {
            out[i] = self.eval([xs[i], ys[i], zs[i]]);
        }
    }
}

#[cfg(target_arch = "x86_64")]
mod avx2 {
    use super::*;
    use std::arch::x86_64::*;

    #[inline(always)]
    unsafe fn lerp4(t: __m256d, a: __m256d, b: __m256d) -> __m256d {
        unsafe { _mm256_add_pd(a, _mm256_mul_pd(t, _mm256_sub_pd(b, a))) }
    }

    #[inline(always)]
    unsafe fn smooth4(t: __m256d) -> __m256d {
        unsafe {
            let six = _mm256_set1_pd(6.0);
            let fifteen = _mm256_set1_pd(15.0);
            let ten = _mm256_set1_pd(10.0);
            let t2 = _mm256_mul_pd(t, t);
            let t3 = _mm256_mul_pd(t2, t);
            let inner = _mm256_add_pd(
                _mm256_mul_pd(t, _mm256_sub_pd(_mm256_mul_pd(t, six), fifteen)),
                ten,
            );
            _mm256_mul_pd(t3, inner)
        }
    }

    #[inline(always)]
    unsafe fn wrap4(v: __m256d) -> __m256d {
        unsafe {
            let period = _mm256_set1_pd(PERIOD);
            let half = _mm256_set1_pd(0.5);
            let q = _mm256_add_pd(_mm256_div_pd(v, period), half);
            let f = _mm256_floor_pd(q);
            _mm256_sub_pd(v, _mm256_mul_pd(f, period))
        }
    }

    #[inline(always)]
    unsafe fn all_finite_bounded(x: __m256d, y: __m256d, z: __m256d, limit: f64) -> bool {
        unsafe {
            let abs_mask = _mm256_castsi256_pd(_mm256_set1_epi64x(0x7fff_ffff_ffff_ffffu64 as i64));
            let lim = _mm256_set1_pd(limit);
            let mx = _mm256_cmp_pd::<_CMP_LT_OQ>(_mm256_and_pd(x, abs_mask), lim);
            let my = _mm256_cmp_pd::<_CMP_LT_OQ>(_mm256_and_pd(y, abs_mask), lim);
            let mz = _mm256_cmp_pd::<_CMP_LT_OQ>(_mm256_and_pd(z, abs_mask), lim);
            let all = _mm256_and_pd(_mm256_and_pd(mx, my), mz);
            _mm256_movemask_pd(all) == 0xF
        }
    }

    #[inline(always)]
    unsafe fn dot4(p: &[u8; 256], idx: [i32; 4], x: __m256d, y: __m256d, z: __m256d) -> __m256d {
        unsafe {
            let g0 = (p[(idx[0] & 255) as usize] & 15) as usize;
            let g1 = (p[(idx[1] & 255) as usize] & 15) as usize;
            let g2 = (p[(idx[2] & 255) as usize] & 15) as usize;
            let g3 = (p[(idx[3] & 255) as usize] & 15) as usize;
            let ax = _mm256_set_pd(GX[g3], GX[g2], GX[g1], GX[g0]);
            let by = _mm256_set_pd(GY[g3], GY[g2], GY[g1], GY[g0]);
            let cz = _mm256_set_pd(GZ[g3], GZ[g2], GZ[g1], GZ[g0]);
            _mm256_add_pd(
                _mm256_add_pd(_mm256_mul_pd(ax, x), _mm256_mul_pd(by, y)),
                _mm256_mul_pd(cz, z),
            )
        }
    }

    #[inline(always)]
    unsafe fn octave_noise4_no_yscale(
        oct: &Octave,
        wx: __m256d,
        wy: __m256d,
        wz: __m256d,
    ) -> __m256d {
        unsafe {
            let x = _mm256_add_pd(wx, _mm256_set1_pd(oct.offset[0]));
            let y = _mm256_add_pd(wy, _mm256_set1_pd(oct.offset[1]));
            let z = _mm256_add_pd(wz, _mm256_set1_pd(oct.offset[2]));

            let fl_x = _mm256_floor_pd(x);
            let fl_y = _mm256_floor_pd(y);
            let fl_z = _mm256_floor_pd(z);

            let mut ix = [0i32; 4];
            let mut iy = [0i32; 4];
            let mut iz = [0i32; 4];
            _mm_storeu_si128(ix.as_mut_ptr().cast(), _mm256_cvttpd_epi32(fl_x));
            _mm_storeu_si128(iy.as_mut_ptr().cast(), _mm256_cvttpd_epi32(fl_y));
            _mm_storeu_si128(iz.as_mut_ptr().cast(), _mm256_cvttpd_epi32(fl_z));

            let fx = _mm256_sub_pd(x, fl_x);
            let fy = _mm256_sub_pd(y, fl_y);
            let fz = _mm256_sub_pd(z, fl_z);

            let u = smooth4(fx);
            let v = smooth4(fy);
            let w = smooth4(fz);

            let one = _mm256_set1_pd(1.0);
            let fx1 = _mm256_sub_pd(fx, one);
            let fy1 = _mm256_sub_pd(fy, one);
            let fz1 = _mm256_sub_pd(fz, one);

            let p = &oct.p;
            let mut aa = [0i32; 4];
            let mut ba = [0i32; 4];
            let mut ab = [0i32; 4];
            let mut bb = [0i32; 4];
            for lane in 0..4 {
                let i = ix[lane];
                let j = iy[lane] & 255;
                let k = iz[lane] & 255;
                let a = p[i as u8 as usize] as i32 + j;
                let b = p[i.wrapping_add(1) as u8 as usize] as i32 + j;
                aa[lane] = p[(a & 255) as usize] as i32 + k;
                ba[lane] = p[(b & 255) as usize] as i32 + k;
                ab[lane] = p[((a + 1) & 255) as usize] as i32 + k;
                bb[lane] = p[((b + 1) & 255) as usize] as i32 + k;
            }

            let d000 = dot4(p, aa, fx, fy, fz);
            let d100 = dot4(p, ba, fx1, fy, fz);
            let d010 = dot4(p, ab, fx, fy1, fz);
            let d110 = dot4(p, bb, fx1, fy1, fz);
            let plane0 = lerp4(v, lerp4(u, d000, d100), lerp4(u, d010, d110));

            let aa1 = [aa[0] + 1, aa[1] + 1, aa[2] + 1, aa[3] + 1];
            let ba1 = [ba[0] + 1, ba[1] + 1, ba[2] + 1, ba[3] + 1];
            let ab1 = [ab[0] + 1, ab[1] + 1, ab[2] + 1, ab[3] + 1];
            let bb1 = [bb[0] + 1, bb[1] + 1, bb[2] + 1, bb[3] + 1];

            let d001 = dot4(p, aa1, fx, fy, fz1);
            let d101 = dot4(p, ba1, fx1, fy, fz1);
            let d011 = dot4(p, ab1, fx, fy1, fz1);
            let d111 = dot4(p, bb1, fx1, fy1, fz1);
            let plane1 = lerp4(v, lerp4(u, d001, d101), lerp4(u, d011, d111));

            lerp4(w, plane0, plane1)
        }
    }

    #[inline(always)]
    unsafe fn octave_noise4_with_yscale(
        oct: &Octave,
        wx: __m256d,
        wy: __m256d,
        wz: __m256d,
        y_scale: f64,
        y_max: __m256d,
    ) -> __m256d {
        unsafe {
            let x = _mm256_add_pd(wx, _mm256_set1_pd(oct.offset[0]));
            let y = _mm256_add_pd(wy, _mm256_set1_pd(oct.offset[1]));
            let z = _mm256_add_pd(wz, _mm256_set1_pd(oct.offset[2]));

            let fl_x = _mm256_floor_pd(x);
            let fl_y = _mm256_floor_pd(y);
            let fl_z = _mm256_floor_pd(z);

            let mut ix = [0i32; 4];
            let mut iy = [0i32; 4];
            let mut iz = [0i32; 4];
            _mm_storeu_si128(ix.as_mut_ptr().cast(), _mm256_cvttpd_epi32(fl_x));
            _mm_storeu_si128(iy.as_mut_ptr().cast(), _mm256_cvttpd_epi32(fl_y));
            _mm_storeu_si128(iz.as_mut_ptr().cast(), _mm256_cvttpd_epi32(fl_z));

            let fx = _mm256_sub_pd(x, fl_x);
            let fy = _mm256_sub_pd(y, fl_y);
            let fz = _mm256_sub_pd(z, fl_z);

            let dy = if y_scale != 0.0 {
                let zero = _mm256_setzero_pd();
                let ge0 = _mm256_cmp_pd::<_CMP_GE_OQ>(y_max, zero);
                let lty = _mm256_cmp_pd::<_CMP_LT_OQ>(y_max, fy);
                let use_max = _mm256_and_pd(ge0, lty);
                let limit = _mm256_blendv_pd(fy, y_max, use_max);
                let ys = _mm256_set1_pd(y_scale);
                let eps = _mm256_set1_pd(1.0e-7_f32 as f64);
                let shift = _mm256_mul_pd(_mm256_floor_pd(_mm256_add_pd(_mm256_div_pd(limit, ys), eps)), ys);
                _mm256_sub_pd(fy, shift)
            } else {
                fy
            };

            let u = smooth4(fx);
            let v = smooth4(fy);
            let w = smooth4(fz);

            let one = _mm256_set1_pd(1.0);
            let fx1 = _mm256_sub_pd(fx, one);
            let dy1 = _mm256_sub_pd(dy, one);
            let fz1 = _mm256_sub_pd(fz, one);

            let p = &oct.p;
            let mut aa = [0i32; 4];
            let mut ba = [0i32; 4];
            let mut ab = [0i32; 4];
            let mut bb = [0i32; 4];
            for lane in 0..4 {
                let i = ix[lane];
                let j = iy[lane] & 255;
                let k = iz[lane] & 255;
                let a = p[i as u8 as usize] as i32 + j;
                let b = p[i.wrapping_add(1) as u8 as usize] as i32 + j;
                aa[lane] = p[(a & 255) as usize] as i32 + k;
                ba[lane] = p[(b & 255) as usize] as i32 + k;
                ab[lane] = p[((a + 1) & 255) as usize] as i32 + k;
                bb[lane] = p[((b + 1) & 255) as usize] as i32 + k;
            }

            let d000 = dot4(p, aa, fx, dy, fz);
            let d100 = dot4(p, ba, fx1, dy, fz);
            let d010 = dot4(p, ab, fx, dy1, fz);
            let d110 = dot4(p, bb, fx1, dy1, fz);
            let plane0 = lerp4(v, lerp4(u, d000, d100), lerp4(u, d010, d110));

            let aa1 = [aa[0] + 1, aa[1] + 1, aa[2] + 1, aa[3] + 1];
            let ba1 = [ba[0] + 1, ba[1] + 1, ba[2] + 1, ba[3] + 1];
            let ab1 = [ab[0] + 1, ab[1] + 1, ab[2] + 1, ab[3] + 1];
            let bb1 = [bb[0] + 1, bb[1] + 1, bb[2] + 1, bb[3] + 1];

            let d001 = dot4(p, aa1, fx, dy, fz1);
            let d101 = dot4(p, ba1, fx1, dy, fz1);
            let d011 = dot4(p, ab1, fx, dy1, fz1);
            let d111 = dot4(p, bb1, fx1, dy1, fz1);
            let plane1 = lerp4(v, lerp4(u, d001, d101), lerp4(u, d011, d111));

            lerp4(w, plane0, plane1)
        }
    }

    #[inline(always)]
    unsafe fn eval_perlin4(state: &PerlinState, x: __m256d, y: __m256d, z: __m256d) -> __m256d {
        unsafe {
            let mut sum = _mm256_setzero_pd();
            for oct in state.octaves.iter().flatten() {
                let freq = _mm256_set1_pd(oct.freq);
                let wx = wrap4(_mm256_mul_pd(x, freq));
                let wy = wrap4(_mm256_mul_pd(y, freq));
                let wz = wrap4(_mm256_mul_pd(z, freq));
                let n = octave_noise4_no_yscale(oct, wx, wy, wz);
                let amp = _mm256_set1_pd(oct.amp);
                let vf = _mm256_set1_pd(oct.value_factor);
                // Keep exact Java grouping: (amp * noise) * value_factor
                let term = _mm256_mul_pd(_mm256_mul_pd(amp, n), vf);
                sum = _mm256_add_pd(sum, term);
            }
            sum
        }
    }

    #[target_feature(enable = "avx2")]
    pub unsafe fn eval_perlin_batch(
        state: &PerlinState,
        xs: &[f64],
        ys: &[f64],
        zs: &[f64],
        out: &mut [f64],
    ) {
        let len = out.len();
        let mut i = 0;
        while i + 4 <= len {
            unsafe {
                let x = _mm256_loadu_pd(xs.as_ptr().add(i));
                let y = _mm256_loadu_pd(ys.as_ptr().add(i));
                let z = _mm256_loadu_pd(zs.as_ptr().add(i));
                if all_finite_bounded(x, y, z, 1.0e14) {
                    let sum = eval_perlin4(state, x, y, z);
                    _mm256_storeu_pd(out.as_mut_ptr().add(i), sum);
                } else {
                    for k in i..i + 4 {
                        out[k] = state.eval([xs[k], ys[k], zs[k]]);
                    }
                }
            }
            i += 4;
        }
        while i < len {
            out[i] = state.eval([xs[i], ys[i], zs[i]]);
            i += 1;
        }
    }

    #[target_feature(enable = "avx2")]
    pub unsafe fn eval_normal_batch(
        first: &PerlinState,
        second: &PerlinState,
        value_factor: f64,
        xs: &[f64],
        ys: &[f64],
        zs: &[f64],
        out: &mut [f64],
    ) {
        let len = out.len();
        let vf = _mm256_set1_pd(value_factor);
        let infac = _mm256_set1_pd(INPUT_FACTOR);
        let mut i = 0;
        while i + 4 <= len {
            unsafe {
                let x = _mm256_loadu_pd(xs.as_ptr().add(i));
                let y = _mm256_loadu_pd(ys.as_ptr().add(i));
                let z = _mm256_loadu_pd(zs.as_ptr().add(i));
                if all_finite_bounded(x, y, z, 1.0e14) {
                    let s1 = eval_perlin4(first, x, y, z);
                    let s2 = eval_perlin4(
                        second,
                        _mm256_mul_pd(x, infac),
                        _mm256_mul_pd(y, infac),
                        _mm256_mul_pd(z, infac),
                    );
                    let res = _mm256_mul_pd(_mm256_add_pd(s1, s2), vf);
                    _mm256_storeu_pd(out.as_mut_ptr().add(i), res);
                } else {
                    for k in i..i + 4 {
                        out[k] = first.normal(second, value_factor, [xs[k], ys[k], zs[k]]);
                    }
                }
            }
            i += 4;
        }
        while i < len {
            out[i] = first.normal(second, value_factor, [xs[i], ys[i], zs[i]]);
            i += 1;
        }
    }

    #[target_feature(enable = "avx2")]
    pub unsafe fn eval_blended_batch(
        blended: &Blended<'_>,
        xs: &[i32],
        ys: &[i32],
        zs: &[i32],
        out: &mut [f64],
    ) {
        let len = out.len();
        let xz_mul = _mm256_set1_pd(blended.xz_multiplier);
        let y_mul = _mm256_set1_pd(blended.y_multiplier);
        let xz_fac = _mm256_set1_pd(blended.xz_factor);
        let y_fac = _mm256_set1_pd(blended.y_factor);
        let main_smear = blended.smear / blended.y_factor;
        let zero = _mm256_setzero_pd();
        let one = _mm256_set1_pd(1.0);
        let two = _mm256_set1_pd(2.0);
        let ten = _mm256_set1_pd(10.0);
        let d512 = _mm256_set1_pd(512.0);
        let d128 = _mm256_set1_pd(128.0);

        let mut i = 0;
        while i + 4 <= len {
            unsafe {
                let bx = _mm256_cvtepi32_pd(_mm_loadu_si128(xs.as_ptr().add(i).cast()));
                let by = _mm256_cvtepi32_pd(_mm_loadu_si128(ys.as_ptr().add(i).cast()));
                let bz = _mm256_cvtepi32_pd(_mm_loadu_si128(zs.as_ptr().add(i).cast()));

                let x = _mm256_mul_pd(bx, xz_mul);
                let y = _mm256_mul_pd(by, y_mul);
                let z = _mm256_mul_pd(bz, xz_mul);

                let mx = _mm256_div_pd(x, xz_fac);
                let my = _mm256_div_pd(y, y_fac);
                let mz = _mm256_div_pd(z, xz_fac);

                if !all_finite_bounded(x, y, z, 1.0e14) || !all_finite_bounded(mx, my, mz, 1.0e14) {
                    for k in i..i + 4 {
                        out[k] = blended.eval([xs[k], ys[k], zs[k]]);
                    }
                    i += 4;
                    continue;
                }

                let mut sum = zero;
                let mut scale = 1.0;
                for slot in &blended.main.octaves {
                    if let Some(oct) = slot {
                        let sv = _mm256_set1_pd(scale);
                        let wx = wrap4(_mm256_mul_pd(mx, sv));
                        let wy = wrap4(_mm256_mul_pd(my, sv));
                        let wz = wrap4(_mm256_mul_pd(mz, sv));
                        let ym = _mm256_mul_pd(my, sv);
                        let n = octave_noise4_with_yscale(oct, wx, wy, wz, main_smear * scale, ym);
                        sum = _mm256_add_pd(sum, _mm256_div_pd(n, sv));
                    }
                    scale /= 2.0;
                }

                let t = _mm256_div_pd(_mm256_add_pd(_mm256_div_pd(sum, ten), one), two);
                let ge1 = _mm256_cmp_pd::<_CMP_GE_OQ>(t, one);
                let le0 = _mm256_cmp_pd::<_CMP_LE_OQ>(t, zero);
                let skip_min_all = _mm256_movemask_pd(ge1) == 0xF;
                let skip_max_all = _mm256_movemask_pd(le0) == 0xF;

                let mut low = zero;
                let mut high = zero;
                scale = 1.0;
                for (min_slot, max_slot) in blended.min.octaves.iter().zip(&blended.max.octaves) {
                    let need_min = !skip_min_all && min_slot.is_some();
                    let need_max = !skip_max_all && max_slot.is_some();
                    if need_min || need_max {
                        let sv = _mm256_set1_pd(scale);
                        let wx = wrap4(_mm256_mul_pd(x, sv));
                        let wy = wrap4(_mm256_mul_pd(y, sv));
                        let wz = wrap4(_mm256_mul_pd(z, sv));
                        let ym = _mm256_mul_pd(y, sv);
                        let ys_scaled = blended.smear * scale;
                        if need_min && let Some(o) = min_slot {
                            let n = octave_noise4_with_yscale(o, wx, wy, wz, ys_scaled, ym);
                            low = _mm256_add_pd(low, _mm256_div_pd(n, sv));
                        }
                        if need_max && let Some(o) = max_slot {
                            let n = octave_noise4_with_yscale(o, wx, wy, wz, ys_scaled, ym);
                            high = _mm256_add_pd(high, _mm256_div_pd(n, sv));
                        }
                    }
                    scale /= 2.0;
                }

                // Match scalar per-lane skip_min (t >= 1.0 => low = 0.0) and skip_max (t <= 0.0 => high = 0.0)
                // so mixed-lane vectors hitting t == 1.0 or t == 0.0 alongside 0 < t < 1 stay 0-ULP bit-exact.
                low = _mm256_andnot_pd(ge1, low);
                high = _mm256_andnot_pd(le0, high);

                let a = _mm256_div_pd(low, d512);
                let b = _mm256_div_pd(high, d512);
                let mid = lerp4(t, a, b);
                let lt0 = _mm256_cmp_pd::<_CMP_LT_OQ>(t, zero);
                let gt1 = _mm256_cmp_pd::<_CMP_GT_OQ>(t, one);
                let clamped = _mm256_blendv_pd(_mm256_blendv_pd(mid, b, gt1), a, lt0);
                let result = _mm256_div_pd(clamped, d128);
                _mm256_storeu_pd(out.as_mut_ptr().add(i), result);
            }
            i += 4;
        }
        while i < len {
            out[i] = blended.eval([xs[i], ys[i], zs[i]]);
            i += 1;
        }
    }
}

#[cfg(test)]
mod tests;
