use super::*;
use std::collections::HashSet;

// Independent scalar loop: calculate direction on every ray, use signed
// coordinates and preserve insertion order with a set plus vector.
fn reference(
    grid: &Grid,
    resist: &[f32],
    center: Point,
    rays: &[f32],
    build: std::ops::Range<i32>,
) -> Result<Vec<i32>, i32> {
    let mut set = HashSet::new();
    let mut result = Vec::new();
    let mut strengths = rays.iter();
    for i in 0..16 {
        for j in 0..16 {
            for k in 0..16 {
                if i != 0 && i != 15 && j != 0 && j != 15 && k != 0 && k != 15 {
                    continue;
                }
                let axis = |v| f64::from(v as f32 / 15_f32 * 2_f32 - 1_f32);
                let (u, v, w) = (axis(i), axis(j), axis(k));
                let len = (u * u + v * v + w * w).sqrt();
                let [mut x, mut y, mut z] = center;
                let mut power = *strengths.next().unwrap();
                while power > 0.0 {
                    let by = y.floor() as i32;
                    if !build.contains(&by) {
                        break;
                    }
                    let a = x.floor() as i32 - grid.origin[0];
                    let b = by - grid.origin[1];
                    let c = z.floor() as i32 - grid.origin[2];
                    let [sx, sy, sz] = grid.side.map(|s| s as i32);
                    if a < 0 || a >= sx || b < 0 || b >= sy || c < 0 || c >= sz {
                        return Err(CORRUPT);
                    }
                    let r = resist[(a + sx * c + sx * sz * b) as usize];
                    if !r.is_nan() {
                        power -= (r + 0.3) * 0.3;
                    }
                    if power > 0.0 && set.insert((a, b, c)) {
                        result.push(a * 1048576 + b * 1024 + c);
                    }
                    x += u / len * 0.30000001192092896;
                    y += v / len * 0.30000001192092896;
                    z += w / len * 0.30000001192092896;
                    power -= 0.22500001;
                }
            }
        }
    }
    assert!(strengths.next().is_none());
    Ok(result)
}

#[test]
fn shell_order_materials_and_build_cutoff() {
    let grid = Grid::new([-12, -73, -14], [23, 21, 25]).unwrap();
    let rays: Vec<_> = (0..RAYS)
        .map(|i| 4.0 * (0.7 + ((i * 17 % 101) as f32 / 101.0) * 0.6))
        .collect();
    let center = [-0.25, -63.9, -1.5];
    let materials = [f32::NAN, 6., 100., 1200., 3600000.];
    for r in materials.into_iter().map(Some).chain([None]) {
        let resist: Vec<_> = (0..grid.volume())
            .map(|i| {
                r.unwrap_or_else(|| {
                    if i % 7 == 0 {
                        materials[i % 5]
                    } else {
                        f32::NAN
                    }
                })
            })
            .collect();
        for build in [-80..-50, -64..-60, -63..-50] {
            let expected = reference(&grid, &resist, center, &rays, build.clone()).unwrap();
            let mut out = vec![0; expected.len()];
            assert_eq!(
                grid.raycast(&resist, build, center, &rays, &mut out),
                expected.len() as i32
            );
            assert_eq!(out, expected);
        }
    }
}

#[test]
fn escaped_or_short_raycast() {
    let grid = Grid::new([0; 3], [1; 3]).unwrap();
    let air = [f32::NAN];
    let center = [0.5; 3];
    let rays = [4.; RAYS];
    assert_eq!(
        reference(&grid, &air, center, &rays, -64..320),
        Err(CORRUPT)
    );
    assert_eq!(
        grid.raycast(&air, -64..320, center, &rays, &mut [0]),
        CORRUPT
    );
    assert_eq!(
        grid.raycast(&air, -64..320, center, &rays, &mut []),
        TOO_SMALL
    );
    assert_eq!(
        grid.raycast(&air, -64..320, center, &rays[1..], &mut []),
        INVALID
    );
    assert_eq!(grid.raycast(&[], -64..320, center, &rays, &mut []), INVALID);
    assert!(Grid::new([0; 3], [0, 1, 1]).is_none());
    assert!(Grid::new([0; 3], [1, 97, 1]).is_none());
}

// Reference DDA: enumerate each axis's plane crossings independently and
// merge the sorted events, preferring Z over Y over X on ties.
fn reference_visible(grid: &Grid, kinds: &[u8], from: Point, to: Point) -> Option<bool> {
    if from == to {
        return Some(true);
    }
    let mut events = Vec::new();
    let mut cell = [0; 3];
    for axis in (0..3).rev() {
        let a = from[axis] - 1e-7 * (to[axis] - from[axis]);
        let b = to[axis] - 1e-7 * (from[axis] - to[axis]);
        cell[axis] = a.floor() as i32;
        if a == b {
            continue;
        }
        let sign = if a < b { 1 } else { -1 };
        let interval = 1.0 / (b - a).abs();
        let frac = a - a.floor();
        let mut t = interval * if sign == 1 { 1.0 - frac } else { frac };
        while t <= 1.0 {
            events.push((t, axis, sign));
            t += interval;
        }
    }
    events.sort_by(|a, b| a.0.total_cmp(&b.0));
    events.push((2., 0, 0));
    for (_, axis, step) in events {
        match kinds[grid.local(cell)?.1] {
            0 => cell[axis] += step,
            1 => {
                if voxel_block_clip(cell, from, to) {
                    return Some(false);
                }
                cell[axis] += step;
            }
            _ => return None,
        }
    }
    Some(true)
}

#[test]
fn dda_axis_edges_and_corner_ties() {
    let grid = Grid::new([-3; 3], [7; 3]).unwrap();
    let mut cells = vec![0; grid.volume()];
    for from in [[-1.; 3], [0.5; 3], [0., 1., 0.], [-1.5, -1., 1.]] {
        for to in [
            [1.; 3],
            [-1.; 3],
            [0.; 3],
            [0., -1., 0.],
            [1., 1., -1.],
            [3., 2., 1.],
        ] {
            for i in 0..cells.len() {
                cells[i] = 1;
                assert_eq!(
                    grid.visible(&cells, from, to),
                    reference_visible(&grid, &cells, from, to),
                    "{from:?} -> {to:?} solid {i}"
                );
                cells[i] = 0;
            }
        }
    }
}

#[test]
fn oversized_aabb_falls_back_before_sampling() {
    let grid = Grid::new([0; 3], [1; 3]).unwrap();
    let huge = [1e100, 0., 0., 2e100, 0., 0.];
    // For these coordinates the first many samples round to the explosion
    // itself, which bypasses the starting-cell check in traverseBlocks.
    assert_eq!(grid.exposure(&[0], [1e100, 0., 0.], &huge), None);
    assert_eq!(
        grid.exposure(&[0], [0.; 3], &[0., 0., 0., 3., 0., 0.]),
        None
    );
}

#[test]
fn exposures_inside_hit_partial_escape_and_mixed() {
    let grid = Grid::new([0; 3], [6; 3]).unwrap();
    let mut cells = vec![0; grid.volume()];
    let center = [1.5; 3];
    let boxes = [
        [1.0, 1.0, 1.0, 2.0, 2.0, 2.0],
        [4.5, 1.5, 1.5, 4.5, 1.5, 1.5],
        [6.5; 6],
        [1.5; 6],
    ];
    let mut out = [0.; 4];
    assert_eq!(grid.exposures(&cells, center, &boxes, &mut out), 4);
    assert_eq!(out, [1., 1., -1., 1.]);
    for (kind, value) in [(1, 0.), (2, -1.), (255, -1.)] {
        cells[grid.local([4, 1, 1]).unwrap().1] = kind;
        grid.exposures(&cells, center, &boxes, &mut out);
        assert_eq!(out, [1., value, -1., 1.]);
    }
    cells.fill(1);
    grid.exposures(&cells, center, &boxes, &mut out);
    assert_eq!(out, [0., 0., -1., 1.]);
    cells.fill(0);
    cells[grid.local([3, 1, 1]).unwrap().1] = 1;
    let mut seen = 0;
    for y in [1.5, 1.875, 2.25, 2.625, 3.] {
        for z in [1.5, 1.875, 2.25, 2.625, 3.] {
            seen += reference_visible(&grid, &cells, [4.5, y, z], center).unwrap() as i32;
        }
    }
    assert!((1..25).contains(&seen));
    grid.exposures(&cells, center, &[[4.5, 1.5, 1.5, 4.5, 3., 3.]], &mut out);
    assert_eq!(out[0].to_bits(), (seen as f32 / 25.).to_bits());
    assert_eq!(grid.exposures(&cells, center, &boxes, &mut []), INVALID);
    assert_eq!(grid.exposures(&cells, center, &[], &mut []), 0);
    assert_eq!(
        grid.exposure(&cells, center, &[0., 0., 0., f64::INFINITY, 0., 0.]),
        None
    );
}

#[test]
fn floor_standing_entity_and_short_ray_match_voxel_shape_clip() {
    // Entity standing on solid floor y = 63 (AABB minY = 64.0) with explosion at y = 64.5.
    // lerp(-1e-7, 64.0, 64.5) starts DDA in y = 63 (solid stone), which Shapes.block().clip
    // MUST treat as a MISS because the ray starts on the top face pointing upward.
    let grid = Grid::new([0, 62, 0], [8, 6, 8]).unwrap();
    let mut cells = vec![0u8; grid.volume()];
    for z in 0..8 {
        for x in 0..8 {
            cells[grid.local([x, 63, z]).unwrap().1] = 1;
        }
    }
    let center = [3.5, 64.5, 3.5];
    let floor_entity = [4.2, 64.0, 3.2, 4.8, 65.8, 3.8];
    assert_eq!(grid.exposure(&cells, center, &floor_entity), Some(1.0));

    // Ray shorter than sqrt(1e-7) inside a solid block MUST miss (VoxelShape.clip returns null).
    let solid = vec![1u8; grid.volume()];
    assert_eq!(
        grid.visible(&solid, [3.5, 63.5, 3.5], [3.5 + 1.0e-4, 63.5, 3.5]),
        Some(true)
    );
    // Ray longer than sqrt(1e-7) inside a solid block MUST hit.
    assert_eq!(
        grid.visible(&solid, [3.5, 63.5, 3.5], [3.5 + 1.0e-3, 63.5, 3.5]),
        Some(false)
    );
}
