//! Minecraft 1.21.1 noise kernels. Keep the Java grouping of every product,
//! sum and lerp. In particular do not contract operations into FMAs.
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

#[inline]
fn smooth(t: f64) -> f64 {
    t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
}

#[inline]
fn wrap(value: f64) -> f64 {
    const PERIOD: f64 = 33554432.0;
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
    pub fn eval(&self, point: [f64; 3]) -> f64 {
        let mut sum = 0.0;
        for oct in self.octaves.iter().flatten() {
            let input = point.map(|x| wrap(x * oct.freq));
            sum += oct.amp * oct.noise(input, 0.0, 0.0) * oct.value_factor;
        }
        sum
    }

    pub fn normal(&self, second: &Self, value_factor: f64, point: [f64; 3]) -> f64 {
        const INPUT_FACTOR: f64 = 1.0181268882175227;
        (self.eval(point) + second.eval(point.map(|x| x * INPUT_FACTOR))) * value_factor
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
}

#[cfg(test)]
mod tests;
