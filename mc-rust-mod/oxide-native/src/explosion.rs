//! Explosion kernels for caller-supplied block snapshots, in Y/Z/X layout.
use crate::{
    mth::{floor, lerp, lfloor},
    zlib::{CORRUPT, INVALID, TOO_SMALL},
};
use std::sync::OnceLock;

pub const RAYS: usize = 1352;
type Point = [f64; 3];

fn steps() -> &'static [Point] {
    static STEPS: OnceLock<Vec<Point>> = OnceLock::new();
    STEPS.get_or_init(|| {
        let mut result = Vec::with_capacity(RAYS);
        for i in 0..16 {
            for j in 0..16 {
                for k in 0..16 {
                    if [i, j, k].iter().any(|&c| c == 0 || c == 15) {
                        let d = [i, j, k].map(|c| (c as f32 / 15.0 * 2.0 - 1.0) as f64);
                        let [x, y, z] = d;
                        let norm = (x * x + y * y + z * z).sqrt();
                        result.push(d.map(|v| v / norm * 0.3_f32 as f64));
                    }
                }
            }
        }
        assert_eq!(result.len(), RAYS);
        result
    })
}

#[inline]
fn clip_point(
    min_dist: &mut f64,
    hit: &mut bool,
    dist_side: f64,
    dist_a: f64,
    dist_b: f64,
    side_plane: f64,
    min_a: f64,
    max_a: f64,
    min_b: f64,
    max_b: f64,
    start_side: f64,
    start_a: f64,
    start_b: f64,
) {
    let t = (side_plane - start_side) / dist_side;
    let a = start_a + t * dist_a;
    let b = start_b + t * dist_b;
    if 0.0 < t
        && t < *min_dist
        && min_a - 1.0e-7 < a
        && a < max_a + 1.0e-7
        && min_b - 1.0e-7 < b
        && b < max_b + 1.0e-7
    {
        *min_dist = t;
        *hit = true;
    }
}

/// Exact parity with vanilla `Shapes.block().clip(from, to, cell)` (`VoxelShape.clip` +
/// `CubeVoxelShape.findIndex` + `AABB.clip`).
#[inline]
pub(crate) fn voxel_block_clip(cell: [i32; 3], from: Point, to: Point) -> bool {
    let dx = to[0] - from[0];
    let dy = to[1] - from[1];
    let dz = to[2] - from[2];
    if dx * dx + dy * dy + dz * dz < 1.0e-7 {
        return false;
    }
    let min_x = cell[0] as f64;
    let min_y = cell[1] as f64;
    let min_z = cell[2] as f64;
    // VoxelShape.clip inside check: startVec.add(vec3.scale(0.001)) relative to BlockPos
    let px = (from[0] + dx * 0.001) - min_x;
    let py = (from[1] + dy * 0.001) - min_y;
    let pz = (from[2] + dz * 0.001) - min_z;
    if (0.0..1.0).contains(&px) && (0.0..1.0).contains(&py) && (0.0..1.0).contains(&pz) {
        return true;
    }
    let max_x = min_x + 1.0;
    let max_y = min_y + 1.0;
    let max_z = min_z + 1.0;
    let mut min_dist = 1.0;
    let mut hit = false;
    if dx > 1.0e-7 {
        clip_point(&mut min_dist, &mut hit, dx, dy, dz, min_x, min_y, max_y, min_z, max_z, from[0], from[1], from[2]);
    } else if dx < -1.0e-7 {
        clip_point(&mut min_dist, &mut hit, dx, dy, dz, max_x, min_y, max_y, min_z, max_z, from[0], from[1], from[2]);
    }
    if dy > 1.0e-7 {
        clip_point(&mut min_dist, &mut hit, dy, dz, dx, min_y, min_z, max_z, min_x, max_x, from[1], from[2], from[0]);
    } else if dy < -1.0e-7 {
        clip_point(&mut min_dist, &mut hit, dy, dz, dx, max_y, min_z, max_z, min_x, max_x, from[1], from[2], from[0]);
    }
    if dz > 1.0e-7 {
        clip_point(&mut min_dist, &mut hit, dz, dx, dy, min_z, min_x, max_x, min_y, max_y, from[2], from[0], from[1]);
    } else if dz < -1.0e-7 {
        clip_point(&mut min_dist, &mut hit, dz, dx, dy, max_z, min_x, max_x, min_y, max_y, from[2], from[0], from[1]);
    }
    hit
}

pub struct Grid {
    origin: [i32; 3],
    side: [usize; 3],
}

impl Grid {
    pub fn new(origin: [i32; 3], side: [i32; 3]) -> Option<Self> {
        side.iter().all(|s| (1..=96).contains(s)).then(|| Self {
            origin,
            side: side.map(|s| s as usize),
        })
    }

    pub fn volume(&self) -> usize {
        self.side.iter().product()
    }

    #[inline]
    fn local(&self, cell: [i32; 3]) -> Option<([usize; 3], usize)> {
        let [x, y, z] = std::array::from_fn(|i| (cell[i] as i64 - self.origin[i] as i64) as usize);
        let [sx, sy, sz] = self.side;
        if x >= sx || y >= sy || z >= sz {
            return None;
        }
        Some(([x, y, z], (y * sz + z) * sx + x))
    }

    pub fn raycast(
        &self,
        resist: &[f32],
        build_y: std::ops::Range<i32>,
        center: Point,
        strengths: &[f32],
        out: &mut [i32],
    ) -> i32 {
        if self.side.iter().any(|&s| s > 64)
            || resist.len() < self.volume()
            || strengths.len() != RAYS
            || !center.into_iter().all(f64::is_finite)
        {
            return INVALID;
        }
        let mut seen = vec![0u64; self.volume().div_ceil(64)];
        let mut written = 0;
        for (&initial, &step) in strengths.iter().zip(steps()) {
            let mut strength = initial;
            let mut pos = center;
            // No legal line segment in a 64^3 grid spans 400 steps of 0.3.
            // Bound even malformed inputs where Java's floor would saturate.
            let mut remaining = 400;
            while strength > 0.0 {
                let block = pos.map(floor);
                if !build_y.contains(&block[1]) {
                    break;
                }
                let Some(([x, y, z], idx)) = self.local(block) else {
                    return CORRUPT;
                };
                if remaining == 0 {
                    return CORRUPT;
                }
                remaining -= 1;
                let r = resist[idx];
                if !r.is_nan() {
                    strength -= (r + 0.3) * 0.3;
                }
                if strength > 0.0 {
                    let word = &mut seen[idx / 64];
                    let mask = 1u64 << (idx % 64);
                    if *word & mask == 0 {
                        let Some(slot) = out.get_mut(written) else {
                            return TOO_SMALL;
                        };
                        *slot = ((x << 20) | (y << 10) | z) as i32;
                        written += 1;
                        *word |= mask;
                    }
                }
                for axis in 0..3 {
                    pos[axis] += step[axis];
                }
                strength -= 0.22500001;
            }
        }
        written as i32
    }

    // BlockGetter.traverseBlocks. None means the snapshot cannot answer.
    fn visible(&self, kinds: &[u8], from: Point, to: Point) -> Option<bool> {
        if from == to {
            return Some(true);
        }
        let mut cell = [0; 3];
        let mut step = [0; 3];
        let mut delta = [0.; 3];
        let mut next = [0.; 3];
        for axis in 0..3 {
            let end = lerp(-1.0e-7, to[axis], from[axis]);
            let start = lerp(-1.0e-7, from[axis], to[axis]);
            if !(i32::MIN as f64..i32::MAX as f64 + 1.0).contains(&start) {
                return None;
            }
            cell[axis] = floor(start);
            let d = end - start;
            if !d.is_finite() {
                return None;
            }
            let sign = if d > 0.0 {
                1
            } else if d < 0.0 {
                -1
            } else {
                0
            };
            step[axis] = sign;
            delta[axis] = if sign == 0 { f64::MAX } else { sign as f64 / d };
            let frac = start - lfloor(start) as f64;
            next[axis] = delta[axis] * if sign > 0 { 1.0 - frac } else { frac };
        }
        loop {
            match kinds[self.local(cell)?.1] {
                0 => {}
                1 => {
                    if voxel_block_clip(cell, from, to) {
                        return Some(false);
                    }
                }
                _ => return None,
            }
            let [x, y, z] = next;
            if !(x <= 1.0 || y <= 1.0 || z <= 1.0) {
                return Some(true);
            }
            // Strict comparisons give Z, then Y, then X precedence at ties.
            let axis = if x < y {
                if x < z { 0 } else { 2 }
            } else if y < z {
                1
            } else {
                2
            };
            if next[axis].is_nan() {
                return None;
            }
            cell[axis] = cell[axis].checked_add(step[axis])?;
            next[axis] += delta[axis];
        }
    }

    fn exposure(&self, kinds: &[u8], center: Point, bounds: &[f64; 6]) -> Option<f32> {
        let [dx, dy, dz] = std::array::from_fn(|i| 1.0 / ((bounds[i + 3] - bounds[i]) * 2.0 + 1.0));
        if dx < 0.0 || dy < 0.0 || dz < 0.0 {
            return Some(0.0);
        }
        // Samples are less than half a block apart. A span exceeding the
        // snapshot by a full block must escape it. Detect this up front so
        // huge finite AABBs cannot stall repeated floating-point addition.
        for (step, side) in [dx, dy, dz].into_iter().zip(self.side) {
            if !step.is_finite() || step < 1.0 / ((side as f64 + 1.0) * 2.0 + 1.0) {
                return None;
            }
        }
        let offset = |d: f64| (1.0 - (1.0 / d).floor() * d) / 2.0;
        let (ox, oz) = (offset(dx), offset(dz));
        let (mut seen, mut total) = (0, 0);
        let mut fx = 0.0;
        while fx <= 1.0 {
            let x = lerp(fx, bounds[0], bounds[3]) + ox;
            let mut fy = 0.0;
            while fy <= 1.0 {
                let y = lerp(fy, bounds[1], bounds[4]);
                let mut fz = 0.0;
                while fz <= 1.0 {
                    let z = lerp(fz, bounds[2], bounds[5]) + oz;
                    seen += self.visible(kinds, [x, y, z], center)? as i32;
                    total += 1;
                    fz += dz;
                }
                fy += dy;
            }
            fx += dx;
        }
        Some(seen as f32 / total as f32)
    }

    pub fn exposures(
        &self,
        kinds: &[u8],
        center: Point,
        boxes: &[[f64; 6]],
        out: &mut [f32],
    ) -> i32 {
        if kinds.len() < self.volume() || out.len() < boxes.len() || boxes.len() > i32::MAX as usize
        {
            return INVALID;
        }
        for (dst, bounds) in out.iter_mut().zip(boxes) {
            *dst = self.exposure(kinds, center, bounds).unwrap_or(-1.0);
        }
        boxes.len() as i32
    }
}

#[cfg(test)]
mod tests;
