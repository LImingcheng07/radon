use jni::{
    JNIEnv,
    objects::{JByteArray, JByteBuffer},
};
use std::{mem::MaybeUninit, ptr, slice};

fn bounds(capacity: usize, offset: i32, len: i32) -> Option<usize> {
    let start = usize::try_from(offset).ok()?;
    let size = usize::try_from(len).ok()?;
    (start.checked_add(size)? <= capacity).then_some(size)
}

/// A validated region of Java-owned native memory. The caller must keep
/// the backing allocation live, with exclusive access for written regions.
pub(super) struct Native {
    start: *mut u8,
    len: usize,
}

impl Native {
    pub fn writable(env: &mut JNIEnv, buf: &JByteBuffer, off: i32, len: i32) -> Option<Self> {
        let region = Self::direct(env, buf, off, len)?;
        // A read-only mapped buffer may be backed by protected pages.
        if env
            .call_method(buf, "isReadOnly", "()Z", &[])
            .ok()?
            .z()
            .ok()?
        {
            return None;
        }
        Some(region)
    }

    pub fn direct(env: &JNIEnv, buf: &JByteBuffer, off: i32, len: i32) -> Option<Self> {
        let capacity = env.get_direct_buffer_capacity(buf).ok()?;
        let len = bounds(capacity, off, len)?;
        let base = env.get_direct_buffer_address(buf).ok()?;
        let start = base.wrapping_add(off as usize);
        Self::new(start, len)
    }

    pub fn image(address: i64, w: i32, h: i32) -> Option<Self> {
        let count = usize::try_from(w)
            .ok()?
            .checked_mul(usize::try_from(h).ok()?)?;
        if count == 0 {
            return None;
        }
        Self::new(address as *mut u8, count.checked_mul(4)?)
    }

    fn new(start: *mut u8, len: usize) -> Option<Self> {
        if start.is_null() || len > isize::MAX as usize {
            return None;
        }
        start.addr().checked_add(len)?;
        Some(Self { start, len })
    }

    pub fn read(&self) -> &[u8] {
        // SAFETY: sizes were checked and the backing buffer lives for the JNI call.
        unsafe { slice::from_raw_parts(self.start, self.len) }
    }

    fn write_uninit(&mut self) -> &mut [MaybeUninit<u8>] {
        // SAFETY: the caller grants writable access to this checked range;
        // MaybeUninit<u8> imposes no initialization requirement (safe for nmemAlloc/directBuffer).
        unsafe { slice::from_raw_parts_mut(self.start.cast(), self.len) }
    }

    pub fn disjoint_uninit<'a>(
        &'a self,
        dst: &'a mut Self,
    ) -> Option<(&'a [u8], &'a mut [MaybeUninit<u8>])> {
        // Distinct buffer objects (including slices) can alias in memory.
        if self.len != 0
            && dst.len != 0
            && self.start.addr() < dst.start.addr() + dst.len
            && dst.start.addr() < self.start.addr() + self.len
        {
            return None;
        }
        Some((self.read(), dst.write_uninit()))
    }

    pub fn copy_into<'a>(&self, dst: &'a mut Self) -> Option<&'a mut [u8]> {
        if self.len != dst.len {
            return None;
        }
        if self.start != dst.start {
            // SAFETY: both regions were validated. ptr::copy has memmove
            // semantics, including for partially overlapping buffer slices,
            // and initializes all `self.len` bytes of `dst`.
            unsafe {
                ptr::copy(self.start, dst.start, self.len);
            }
        }
        // SAFETY: `dst` is now fully initialized (either copied from `self` or identical to `self`).
        Some(unsafe { slice::from_raw_parts_mut(dst.start, dst.len) })
    }
}

pub(super) struct Array<'local> {
    array: JByteArray<'local>,
    off: i32,
    pub len: usize,
}

impl<'local> Array<'local> {
    pub fn new(env: &JNIEnv, array: JByteArray<'local>, off: i32, len: i32) -> Option<Self> {
        let len = bounds(env.get_array_length(&array).ok()? as usize, off, len)?;
        Some(Self { array, off, len })
    }

    pub fn read(&self, env: &JNIEnv) -> Option<Vec<u8>> {
        let mut bytes = allocate(self.len)?;
        read_bytes(env, &self.array, self.off, &mut bytes)?;
        Some(bytes)
    }

    pub fn write(&self, env: &JNIEnv, bytes: &[u8]) -> Option<()> {
        if bytes.len() > self.len {
            return None;
        }
        // SAFETY: JNI jbyte and u8 have identical layout and all bit patterns are valid.
        let signed = unsafe { slice::from_raw_parts(bytes.as_ptr().cast(), bytes.len()) };
        env.set_byte_array_region(&self.array, self.off, signed)
            .ok()
    }
}

pub(super) fn read_bytes(env: &JNIEnv, array: &JByteArray, off: i32, dst: &mut [u8]) -> Option<()> {
    // SAFETY: reinterpret as jbyte only during the region copy.
    let signed = unsafe { slice::from_raw_parts_mut(dst.as_mut_ptr().cast(), dst.len()) };
    env.get_byte_array_region(array, off, signed).ok()
}

pub(super) fn allocate_uninit(len: usize) -> Option<Vec<MaybeUninit<u8>>> {
    let mut v = Vec::new();
    v.try_reserve_exact(len).ok()?;
    // SAFETY: `MaybeUninit<u8>` requires no initialization and capacity >= len.
    unsafe {
        v.set_len(len);
    }
    Some(v)
}

pub(super) fn allocate(len: usize) -> Option<Vec<u8>> {
    let mut v = Vec::new();
    v.try_reserve_exact(len).ok()?;
    v.resize(len, 0);
    Some(v)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn reject_bad_ranges() {
        assert_eq!(bounds(5, 5, 0), Some(0));
        assert_eq!(bounds(5, -1, 1), None);
        assert_eq!(bounds(5, 0, -1), None);
        assert_eq!(bounds(i32::MAX as usize, i32::MAX, 1), None);
        assert!(Native::image(0, 1, 1).is_none());
        assert!(Native::image(-1, 1, 1).is_none());
        assert!(Native::image(1, 0, 1).is_none());
        assert!(Native::image(1, i32::MAX, i32::MAX).is_none());
    }

    #[test]
    fn overlapping_regions() {
        let mut data = [1, 2, 3, 4, 5, 6];
        let p = data.as_mut_ptr();
        let a = Native::new(p, 4).unwrap();
        let mut b = Native::new(p.wrapping_add(1), 4).unwrap();
        assert!(a.disjoint_uninit(&mut b).is_none());
        assert_eq!(a.copy_into(&mut b).unwrap(), &[1, 2, 3, 4]);
        assert_eq!(data, [1, 1, 2, 3, 4, 6]);
    }
}
