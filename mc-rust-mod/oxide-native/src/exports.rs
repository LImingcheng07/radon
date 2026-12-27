mod v02;

use jni::{
    JNIEnv,
    objects::{JByteArray, JByteBuffer, JClass, JFloatArray},
    sys::{jboolean, jint, jlong},
};
use std::{
    collections::BTreeMap,
    mem::MaybeUninit,
    panic::{AssertUnwindSafe, catch_unwind},
    slice,
    sync::{Mutex, RwLock},
};
use zeroize::Zeroizing;

use crate::{
    buffers::{self, Array, Native},
    cfb8::Aes128Cfb8State,
    mipmap,
    zlib::{self, INVALID},
};

fn guard<T>(failure: T, f: impl FnOnce() -> Option<T>) -> T {
    catch_unwind(AssertUnwindSafe(f))
        .ok()
        .flatten()
        .unwrap_or(failure)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeCpuFeatures(
    _: JNIEnv,
    _: JClass,
) -> jint {
    guard(0, || {
        let fast = is_x86_feature_detected!("avx")
            && is_x86_feature_detected!("avx2")
            && is_x86_feature_detected!("bmi1")
            && is_x86_feature_detected!("bmi2");
        let aes = is_x86_feature_detected!("aes");
        let crc = is_x86_feature_detected!("pclmulqdq") && is_x86_feature_detected!("ssse3");
        Some(fast as i32 | ((aes as i32) << 1) | ((crc as i32) << 2))
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeZlibCompressBound(
    _: JNIEnv,
    _: JClass,
    len: jint,
) -> jint {
    guard(INVALID, || Some(zlib::compress_bound(len)))
}

fn direct_codec(
    src: Native,
    mut dst: Native,
    codec: impl FnOnce(&[u8], &mut [MaybeUninit<u8>]) -> jint,
) -> Option<jint> {
    let (input, output) = src.disjoint_uninit(&mut dst)?;
    Some(codec(input, output))
}

fn array_codec(
    env: &JNIEnv,
    src: Array,
    dst: Array,
    codec: impl FnOnce(&[u8], &mut [MaybeUninit<u8>]) -> jint,
) -> Option<jint> {
    let input = src.read(env)?;
    let mut output = buffers::allocate_uninit(dst.len)?;
    let n = codec(&input, &mut output);
    if n >= 0 {
        let count = usize::try_from(n).ok()?;
        if count > output.len() {
            return None;
        }
        // SAFETY: `codec` initialized the first `count` bytes of `output`.
        let initialized = unsafe { slice::from_raw_parts(output.as_ptr().cast::<u8>(), count) };
        dst.write(env, initialized)?;
    }
    Some(n)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeZlibInflateDirect(
    mut env: JNIEnv,
    _: JClass,
    src: JByteBuffer,
    src_off: jint,
    src_len: jint,
    dst: JByteBuffer,
    dst_off: jint,
    dst_cap: jint,
) -> jint {
    guard(INVALID, || {
        direct_codec(
            Native::direct(&env, &src, src_off, src_len)?,
            Native::writable(&mut env, &dst, dst_off, dst_cap)?,
            zlib::inflate,
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeZlibInflateArray(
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
            zlib::inflate,
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeZlibDeflateDirect(
    mut env: JNIEnv,
    _: JClass,
    src: JByteBuffer,
    src_off: jint,
    src_len: jint,
    dst: JByteBuffer,
    dst_off: jint,
    dst_cap: jint,
    level: jint,
) -> jint {
    guard(INVALID, || {
        direct_codec(
            Native::direct(&env, &src, src_off, src_len)?,
            Native::writable(&mut env, &dst, dst_off, dst_cap)?,
            |input, output| zlib::deflate(input, output, level),
        )
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeZlibDeflateArray(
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
            |input, output| zlib::deflate(input, output, level),
        )
    })
}

// Keep ownership in Rust. A read guard pins each boxed state against free
// during process, while independent streams can run concurrently. Never
// dereference a handle supplied by Java directly.
type Handles = BTreeMap<jlong, Box<Mutex<Aes128Cfb8State>>>;
static HANDLES: RwLock<Handles> = RwLock::new(BTreeMap::new());

fn with_cipher(handle: jlong, f: impl FnOnce(&mut Aes128Cfb8State) -> Option<()>) -> Option<jint> {
    let handles = HANDLES.read().ok()?;
    let mut state = handles.get(&handle)?.lock().ok()?;
    f(&mut state)?;
    Some(0)
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeAesCfb8Create(
    env: JNIEnv,
    _: JClass,
    key: JByteArray,
    encrypt: jboolean,
) -> jlong {
    guard(0, || {
        if env.get_array_length(&key).ok()? != 16 {
            return None;
        }
        let mut bytes = Zeroizing::new([0u8; 16]);
        buffers::read_bytes(&env, &key, 0, &mut bytes[..])?;
        let state = Box::new(Mutex::new(Aes128Cfb8State::new(&bytes, encrypt != 0)));
        let handle = std::ptr::from_ref(&*state) as jlong;
        HANDLES.write().ok()?.insert(handle, state);
        Some(handle)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeAesCfb8Free(
    _: JNIEnv,
    _: JClass,
    handle: jlong,
) {
    guard((), || {
        if handle != 0 {
            HANDLES.write().ok()?.remove(&handle);
        }
        Some(())
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeAesCfb8ProcessDirect(
    mut env: JNIEnv,
    _: JClass,
    handle: jlong,
    src: JByteBuffer,
    src_off: jint,
    dst: JByteBuffer,
    dst_off: jint,
    len: jint,
) -> jint {
    guard(INVALID, || {
        let input = Native::direct(&env, &src, src_off, len)?;
        let mut output = Native::writable(&mut env, &dst, dst_off, len)?;
        with_cipher(handle, |cipher| {
            cipher.process(input.copy_into(&mut output)?);
            Some(())
        })
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeAesCfb8ProcessArray(
    env: JNIEnv,
    _: JClass,
    handle: jlong,
    src: JByteArray,
    src_off: jint,
    dst: JByteArray,
    dst_off: jint,
    len: jint,
) -> jint {
    guard(INVALID, || {
        let input = Array::new(&env, src, src_off, len)?;
        let output = Array::new(&env, dst, dst_off, len)?;
        let mut bytes = input.read(&env)?;
        with_cipher(handle, |cipher| {
            cipher.process(&mut bytes);
            Some(())
        })?;
        output.write(&env, &bytes)?;
        Some(0)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeMipmapHasTransparent(
    _: JNIEnv,
    _: JClass,
    pixels: jlong,
    width: jint,
    height: jint,
) -> jint {
    guard(INVALID, || {
        let image = Native::image(pixels, width, height)?;
        Some(mipmap::has_transparent(image.read().as_chunks().0) as jint)
    })
}

#[unsafe(no_mangle)]
pub extern "system" fn Java_dev_oxidecore_OxideNative_nativeMipmapDownsample(
    env: JNIEnv,
    _: JClass,
    src: jlong,
    src_w: jint,
    src_h: jint,
    dst: jlong,
    dst_w: jint,
    dst_h: jint,
    alpha: jboolean,
    pow22: JFloatArray,
) -> jint {
    guard(INVALID, || {
        if src_w < 2 || src_h < 2 || dst_w != src_w >> 1 || dst_h != src_h >> 1 {
            return None;
        }
        let input = Native::image(src, src_w, src_h)?;
        let mut output = Native::image(dst, dst_w, dst_h)?;
        let mut supplied = [0.0; 256];
        let table = if !pow22.is_null() && env.get_array_length(&pow22).ok()? == 256 {
            env.get_float_array_region(&pow22, 0, &mut supplied).ok()?;
            &supplied
        } else {
            mipmap::default_pow22()
        };
        let (src, dst) = input.disjoint_uninit(&mut output)?;
        let pixels = src.as_chunks().0;
        // SAFETY: `Pixel = [u8; 4]` has alignment 1 and `dst.len() == dst_w * dst_h * 4`;
        // `MaybeUninit<Pixel>` safely wraps uninitialized `nmemAlloc` memory.
        let out = unsafe {
            slice::from_raw_parts_mut(
                dst.as_mut_ptr().cast::<MaybeUninit<mipmap::Pixel>>(),
                dst.len() / 4,
            )
        };
        if alpha != 0 {
            mipmap::downsample::<true>(pixels, src_w as usize, out, table);
        } else {
            mipmap::downsample::<false>(pixels, src_w as usize, out, table);
        }
        Some(0)
    })
}
