use super::{Array, INVALID, array_codec, guard};
use crate::{
    explosion::{Grid, RAYS},
    gzip,
    noise::{Blended, Octave, PerlinState},
};
use jni::{
    JNIEnv,
    objects::{
        JByteArray, JClass, JDoubleArray, JFloatArray, JIntArray, JPrimitiveArray, TypeArray,
    },
    sys::{jdouble, jint, jlong},
};
use std::{
    collections::BTreeMap,
    sync::{
        Arc, RwLock,
        atomic::{AtomicI64, Ordering},
    },
};

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeExplosionRaycast(
    env: JNIEnv,
    _: JClass,
    resist: JFloatArray,
    ox: jint,
    oy: jint,
    oz: jint,
    sx: jint,
    sy: jint,
    sz: jint,
    min_y: jint,
    max_y: jint,
    x: jdouble,
    y: jdouble,
    z: jdouble,
    strengths: JFloatArray,
    out: JIntArray,
) -> jint {
    guard(INVALID, || {
        let grid = Grid::new([ox, oy, oz], [sx, sy, sz])?;
        let cap = env.get_array_length(&out).ok()? as usize;
        if sx > 64
            || sy > 64
            || sz > 64
            || env.get_array_length(&resist).ok()? < grid.volume() as jint
            || env.get_array_length(&strengths).ok()? != RAYS as jint
        {
            return None;
        }
        let mut rays = [0.; RAYS];
        let mut cells = vec![0.; grid.volume()];
        let mut offsets = vec![0; cap.min(grid.volume())];
        env.get_float_array_region(&strengths, 0, &mut rays).ok()?;
        env.get_float_array_region(&resist, 0, &mut cells).ok()?;
        let n = grid.raycast(&cells, min_y..max_y, [x, y, z], &rays, &mut offsets);
        if n > 0 {
            env.set_int_array_region(&out, 0, &offsets[..n as usize])
                .ok()?;
        }
        Some(n)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeExplosionEntityExposureBatch(
    env: JNIEnv,
    _: JClass,
    kinds: JByteArray,
    ox: jint,
    oy: jint,
    oz: jint,
    sx: jint,
    sy: jint,
    sz: jint,
    x: jdouble,
    y: jdouble,
    z: jdouble,
    boxes: JDoubleArray,
    count: jint,
    out: JFloatArray,
) -> jint {
    guard(INVALID, || {
        let grid = Grid::new([ox, oy, oz], [sx, sy, sz])?;
        let cells = Array::new(&env, kinds, 0, grid.volume() as jint)?;
        if count < 0
            || env.get_array_length(&boxes).ok()? < count.checked_mul(6)?
            || env.get_array_length(&out).ok()? < count
        {
            return None;
        }
        if count == 0 {
            return Some(0);
        }
        let data = cells.read(&env)?;
        let mut aabbs = [[0.; 6]; 128];
        let mut values = [0.; 128];
        for start in (0..count).step_by(128) {
            let n = ((count - start) as usize).min(aabbs.len());
            env.get_double_array_region(&boxes, start * 6, aabbs[..n].as_flattened_mut())
                .ok()?;
            let result = grid.exposures(&data, [x, y, z], &aabbs[..n], &mut values[..n]);
            if result < 0 {
                return Some(result);
            }
            env.set_float_array_region(&out, start, &values[..n]).ok()?;
        }
        Some(count)
    })
}

static NOISE_HANDLES: RwLock<BTreeMap<jlong, Arc<PerlinState>>> = RwLock::new(BTreeMap::new());
static NEXT_ID: AtomicI64 = AtomicI64::new(1);

fn register(state: PerlinState) -> Option<jlong> {
    let id = NEXT_ID
        .try_update(Ordering::Relaxed, Ordering::Relaxed, |v| v.checked_add(1))
        .ok()?;
    NOISE_HANDLES.write().ok()?.insert(id, Arc::new(state));
    Some(id)
}

fn lookup(id: jlong) -> Option<Arc<PerlinState>> {
    // Retain the state through concurrent free, never the map lock.
    NOISE_HANDLES.read().ok()?.get(&id).cloned()
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeNoiseCreatePerlin(
    env: JNIEnv,
    _: JClass,
    perms: JByteArray,
    xos: JDoubleArray,
    yos: JDoubleArray,
    zos: JDoubleArray,
    amps: JDoubleArray,
    freqs: JDoubleArray,
    values: JDoubleArray,
    count: jint,
) -> jlong {
    guard(0, || {
        if !(0..=64).contains(&count) || env.get_array_length(&perms).ok()? != count * 256 {
            return None;
        }
        let tables = Array::new(&env, perms, 0, count * 256)?.read(&env)?;
        let mut data = [[0.; 64]; 6];
        for (a, dst) in [xos, yos, zos, amps, freqs, values].iter().zip(&mut data) {
            if env.get_array_length(a).ok()? < count {
                return None;
            }
            env.get_double_array_region(a, 0, &mut dst[..count as usize])
                .ok()?;
        }
        let octaves = tables
            .as_chunks::<256>()
            .0
            .iter()
            .enumerate()
            .map(|(i, p)| {
                let amp = data[3][i];
                (!amp.is_nan()).then(|| Octave {
                    p: *p,
                    offset: [data[0][i], data[1][i], data[2][i]],
                    amp,
                    freq: data[4][i],
                    value_factor: data[5][i],
                })
            })
            .collect();
        register(PerlinState { octaves })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeNoiseFree(
    _: JNIEnv,
    _: JClass,
    id: jlong,
) {
    guard((), || {
        if id != 0 {
            NOISE_HANDLES.write().ok()?.remove(&id);
        }
        Some(())
    })
}

// Bounded scratch even for huge Java arrays. Reading all three regions before
// writing the corresponding output region also permits in-place double batches.
fn batch<T: TypeArray + Copy + Default>(
    env: &JNIEnv,
    coords: [JPrimitiveArray<T>; 3],
    count: jint,
    out: JDoubleArray,
    read: impl Fn(&JPrimitiveArray<T>, jint, &mut [T]) -> jni::errors::Result<()>,
    eval_slice: impl Fn(&[T], &[T], &[T], &mut [f64]),
) -> Option<jint> {
    if count < 0 || env.get_array_length(&out).ok()? < count {
        return None;
    }
    for a in &coords {
        if env.get_array_length(a).ok()? < count {
            return None;
        }
    }
    const N: usize = 256;
    let mut data = [[T::default(); N]; 3];
    let mut results = [0.; N];
    for start in (0..count).step_by(N) {
        let n = ((count - start) as usize).min(N);
        for (a, dst) in coords.iter().zip(&mut data) {
            read(a, start, &mut dst[..n]).ok()?;
        }
        eval_slice(&data[0][..n], &data[1][..n], &data[2][..n], &mut results[..n]);
        env.set_double_array_region(&out, start, &results[..n])
            .ok()?;
    }
    Some(count)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeNoiseEvalPerlinBatch(
    env: JNIEnv,
    _: JClass,
    id: jlong,
    xs: JDoubleArray,
    ys: JDoubleArray,
    zs: JDoubleArray,
    count: jint,
    out: JDoubleArray,
) -> jint {
    guard(INVALID, || {
        let state = lookup(id)?;
        batch(
            &env,
            [xs, ys, zs],
            count,
            out,
            |a, i, d| env.get_double_array_region(a, i, d),
            |x, y, z, dst| state.eval_batch(x, y, z, dst),
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeNoiseEvalNormalBatch(
    env: JNIEnv,
    _: JClass,
    first: jlong,
    second: jlong,
    value_factor: jdouble,
    xs: JDoubleArray,
    ys: JDoubleArray,
    zs: JDoubleArray,
    count: jint,
    out: JDoubleArray,
) -> jint {
    guard(INVALID, || {
        let first = lookup(first)?;
        let second = lookup(second)?;
        batch(
            &env,
            [xs, ys, zs],
            count,
            out,
            |a, i, d| env.get_double_array_region(a, i, d),
            |x, y, z, dst| first.normal_batch(&second, value_factor, x, y, z, dst),
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeNoiseEvalBlendedBatch(
    env: JNIEnv,
    _: JClass,
    min: jlong,
    max: jlong,
    main: jlong,
    xz_mul: jdouble,
    y_mul: jdouble,
    xz_factor: jdouble,
    y_factor: jdouble,
    smear: jdouble,
    xs: JIntArray,
    ys: JIntArray,
    zs: JIntArray,
    count: jint,
    out: JDoubleArray,
) -> jint {
    guard(INVALID, || {
        let min = lookup(min)?;
        let max = lookup(max)?;
        let main = lookup(main)?;
        let blended = Blended::new(
            &min,
            &max,
            &main,
            [xz_mul, y_mul, xz_factor, y_factor, smear],
        )?;
        batch(
            &env,
            [xs, ys, zs],
            count,
            out,
            |a, i, d| env.get_int_array_region(a, i, d),
            |x, y, z, dst| blended.eval_batch(x, y, z, dst),
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeGzipCompressBound(
    _: JNIEnv,
    _: JClass,
    len: jint,
) -> jint {
    guard(INVALID, || Some(gzip::compress_bound(len)))
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeGzipInflateArray(
    env: JNIEnv,
    _: JClass,
    src: JByteArray,
    src_off: jint,
    src_len: jint,
    dst: JByteArray,
    dst_off: jint,
    dst_cap: jint,
) -> jint {
    guard(INVALID, || {
        array_codec(
            &env,
            Array::new(&env, src, src_off, src_len)?,
            Array::new(&env, dst, dst_off, dst_cap)?,
            gzip::inflate,
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeGzipDeflateArray(
    env: JNIEnv,
    _: JClass,
    src: JByteArray,
    src_off: jint,
    src_len: jint,
    dst: JByteArray,
    dst_off: jint,
    dst_cap: jint,
    level: jint,
) -> jint {
    guard(INVALID, || {
        array_codec(
            &env,
            Array::new(&env, src, src_off, src_len)?,
            Array::new(&env, dst, dst_off, dst_cap)?,
            |s, d| gzip::deflate(s, d, level),
        )
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn snapshot_survives_concurrent_free_without_holding_lock() {
        let id = register(PerlinState { octaves: vec![] }).unwrap();
        let snapshot = lookup(id).unwrap();
        std::thread::spawn(move || NOISE_HANDLES.write().unwrap().remove(&id))
            .join()
            .unwrap();
        assert!(lookup(id).is_none());
        assert_eq!(snapshot.eval([1., 2., 3.]), 0.);
        let next = register(PerlinState { octaves: vec![] }).unwrap();
        assert!(next > id);
        NOISE_HANDLES.write().unwrap().remove(&next);
    }
}
