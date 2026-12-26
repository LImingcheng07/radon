//! Linux x86-64 (glibc LP64) bindings for Horizon. Keep the generated Vec API
//! available for arbitrary inputs, including callers that need to distinguish
//! rejection, while guarding every entry point against pre-AVX2/BMI2 CPUs.
#[rustfmt::skip]
#[path = "export/rust/src/lib.rs"]
mod generated;

pub use generated::{ClassifiedSection, PackedBoth};

/// Returns `true` iff the current x86-64 CPU supports every ISA extension that
/// Rattle's `-O3` backend can emit (`avx`, `avx2`, `bmi1`, `bmi2`).
#[inline]
pub fn cpu_supported() -> bool {
    std::is_x86_feature_detected!("avx")
        && std::is_x86_feature_detected!("avx2")
        && std::is_x86_feature_detected!("bmi1")
        && std::is_x86_feature_detected!("bmi2")
}

#[inline]
fn assert_cpu_supported() {
    assert!(
        cpu_supported(),
        "horizon_rattle_nibble requires AVX, AVX2, BMI1, and BMI2"
    );
}

pub fn is_proved() -> bool {
    assert_cpu_supported();
    generated::is_proved()
}

pub fn pack_nibbles_from_u8_rows(light: &[u8], shift: u32) -> Option<Vec<u64>> {
    assert_cpu_supported();
    generated::pack_nibbles_from_u8_rows(light, shift)
}

pub fn pack_both_nibbles_from_u8_rows(light: &[u8]) -> Option<PackedBoth> {
    assert_cpu_supported();
    generated::pack_both_nibbles_from_u8_rows(light)
}

pub fn classify_and_pack_strided_section(
    light: &[u8],
    base: usize,
    y_stride: usize,
    z_stride: usize,
    valid_y: usize,
    fill_byte: u8,
) -> Option<ClassifiedSection> {
    assert_cpu_supported();
    generated::classify_and_pack_strided_section(
        light, base, y_stride, z_stride, valid_y, fill_byte,
    )
}

pub fn unpack_nibble_rows_to_u8(
    rows: &[u64],
    init: &[u8],
    shift: u32,
    rest: u8,
    or: bool,
) -> Option<Vec<u8>> {
    assert_cpu_supported();
    generated::unpack_nibble_rows_to_u8(rows, init, shift, rest, or)
}

pub fn merge_nibble_layers(sky: &[u8], block: &[u8]) -> Option<Vec<u8>> {
    assert_cpu_supported();
    generated::merge_nibble_layers(sky, block)
}

pub fn merge_nibble_rows(sky: &[u64], block: &[u64], out_len: usize) -> Option<Vec<u8>> {
    assert_cpu_supported();
    generated::merge_nibble_rows(sky, block, out_len)
}

/// Single-call bindings for callers that know the output lengths. The generated
/// Rust API keeps its loader private, so bind the same embedded object here.
/// The ABI is specified by export/manifest.json and export/wrapper/src/lib.rt.
/// Rattle proves the kernels and C wrappers. This Rust bridge is outside that proof.
pub mod into {
    use std::ffi::{c_char, c_int, c_uint, c_void, CStr};
    use std::fs::File;
    use std::io::Write;
    use std::os::fd::FromRawFd;
    use std::sync::OnceLock;

    #[link(name = "dl")]
    unsafe extern "C" {
        fn memfd_create(name: *const c_char, flags: c_uint) -> c_int;
        fn dlopen(path: *const c_char, flags: c_int) -> *mut c_void;
        fn dlsym(handle: *mut c_void, name: *const c_char) -> *mut c_void;
        fn dlerror() -> *const c_char;
    }

    #[repr(C)]
    struct Output {
        status: u32,
        value_len: usize,
    }

    impl Output {
        fn check(self, expected: usize) {
            assert_eq!(self.status, 0, "Rattle rejected validated input or output");
            assert_eq!(self.value_len, expected, "unexpected Rattle output length");
        }
    }

    #[repr(C)]
    struct Planes {
        status: u32,
        sky_len: usize,
        block_len: usize,
    }

    #[repr(C)]
    struct Classification {
        status: u32,
        first: u8,
        sky_varies: bool,
        block_varies: bool,
        sky_len: usize,
        block_len: usize,
    }

    // Keep names and function-pointer types together. Each signature mirrors
    // the generated Api, including the by-value repr(C) return type.
    macro_rules! bind {
        ($($name:ident($($arg:ty),*) -> $result:ty;)+) => {
            struct Api {
                // Keep the fd for as long as the library is loaded. Reusing a
                // /proc/self/fd/N path can make dlopen return the wrong object.
                _file: File,
                $($name: unsafe extern "C" fn($($arg),*) -> $result,)+
            }

            // SAFETY: handle must refer to the embedded release export and
            // stay loaded for all uses of the returned function pointers.
            unsafe fn bind(file: File, handle: *mut c_void) -> Api {
                Api {
                    _file: file,
                    $($name: {
                        let name = concat!("horizon_rattle_nibble_", stringify!($name), "\0");
                        // SAFETY: live dlopen handle and a static NUL-terminated name.
                        let p = unsafe { dlsym(handle, name.as_ptr().cast()) };
                        assert!(!p.is_null(), "missing Rattle symbol {}", stringify!($name));
                        // SAFETY: the named export has the declared signature
                        // and we never unload this object.
                        unsafe { std::mem::transmute::<*mut c_void,
                            unsafe extern "C" fn($($arg),*) -> $result>(p) }
                    },)+
                }
            }
        };
    }

    bind! {
        is_proved() -> bool;
        pack_nibbles_from_u8_rows(*const u8, usize, u32, *mut u64, usize) -> Output;
        pack_both_nibbles_from_u8_rows(*const u8, usize, *mut u64, usize, *mut u64, usize) -> Planes;
        classify_and_pack_strided_section(*const u8, usize, usize, usize, usize, usize, u8,
            *mut u64, usize, *mut u64, usize) -> Classification;
        unpack_nibble_rows_to_u8(*const u64, usize, *const u8, usize, u32, u8, bool,
            *mut u8, usize) -> Output;
        merge_nibble_layers(*const u8, usize, *const u8, usize, *mut u8, usize) -> Output;
        merge_nibble_rows(*const u64, usize, *const u64, usize, usize, *mut u8, usize) -> Output;
    }

    fn api() -> &'static Api {
        static API: OnceLock<Api> = OnceLock::new();
        API.get_or_init(|| {
            // Horizon dispatches through Avx2Token. Also guard direct callers.
            super::assert_cpu_supported();
            const MFD_CLOEXEC: c_uint = 1;
            const RTLD_NOW: c_int = 2;
            // SAFETY: NUL-terminated name, valid flags.
            let fd = unsafe { memfd_create(c"horizon_rattle_nibble".as_ptr(), MFD_CLOEXEC) };
            assert!(fd >= 0, "memfd_create: {}", std::io::Error::last_os_error());
            // SAFETY: memfd_create returned a new, owned descriptor.
            let mut file = unsafe { File::from_raw_fd(fd) };
            file.write_all(include_bytes!("export/rust/libhorizon_rattle_nibble.so"))
                .expect("write Rattle library");
            let path = format!("/proc/self/fd/{fd}\0");
            // SAFETY: the path names our embedded object and lives through dlopen.
            let handle = unsafe { dlopen(path.as_ptr().cast(), RTLD_NOW) };
            if handle.is_null() {
                // SAFETY: dlerror returns null or a thread-local C string
                // valid through this diagnostic (before any further dl calls).
                unsafe {
                    let error = dlerror();
                    assert!(!error.is_null(), "dlopen failed");
                    panic!("dlopen: {}", CStr::from_ptr(error).to_string_lossy());
                }
            }
            // SAFETY: this is the handle for the embedded library above.
            // We never call dlclose and the API owns the descriptor.
            let api = unsafe { bind(file, handle) };
            // SAFETY: the export has no arguments or preconditions.
            assert!(unsafe { (api.is_proved)() }, "unproved Rattle library");
            api
        })
    }

    pub fn pack_nibbles_from_u8_rows(light: &[u8; 4096], shift: u32, out: &mut [u64; 256]) {
        // SAFETY: disjoint live slices, exact element counts, no retained pointers.
        let result = unsafe {
            (api().pack_nibbles_from_u8_rows)(
                light.as_ptr(),
                light.len(),
                shift,
                out.as_mut_ptr(),
                out.len(),
            )
        };
        result.check(out.len());
    }

    pub fn pack_both_nibbles_from_u8_rows(
        light: &[u8; 4096],
        sky: &mut [u64; 256],
        block: &mut [u64; 256],
    ) {
        // SAFETY: the two unique outputs cannot overlap each other or light.
        let result = unsafe {
            (api().pack_both_nibbles_from_u8_rows)(
                light.as_ptr(),
                light.len(),
                sky.as_mut_ptr(),
                sky.len(),
                block.as_mut_ptr(),
                block.len(),
            )
        };
        assert_eq!(
            result.status, 0,
            "Rattle pack_both rejected input or output"
        );
        assert_eq!((result.sky_len, result.block_len), (sky.len(), block.len()));
    }

    #[allow(clippy::too_many_arguments)]
    pub fn classify_and_pack_strided_section(
        light: &[u8],
        base: usize,
        y_stride: usize,
        z_stride: usize,
        valid_y: usize,
        fill_byte: u8,
        sky: &mut [u64; 256],
        block: &mut [u64; 256],
    ) -> (u8, bool, bool) {
        // SAFETY: disjoint live slices with exact lengths. The proved kernel
        // checks the strides and bounds before it accesses light.
        let result = unsafe {
            (api().classify_and_pack_strided_section)(
                light.as_ptr(),
                light.len(),
                base,
                y_stride,
                z_stride,
                valid_y,
                fill_byte,
                sky.as_mut_ptr(),
                sky.len(),
                block.as_mut_ptr(),
                block.len(),
            )
        };
        assert_eq!(
            result.status, 0,
            "Rattle classification rejected input or output"
        );
        assert_eq!((result.sky_len, result.block_len), (sky.len(), block.len()));
        (result.first, result.sky_varies, result.block_varies)
    }

    pub fn unpack_nibble_rows_to_u8(
        rows: &[u64],
        init: &[u8],
        shift: u32,
        rest: u8,
        or: bool,
        out: &mut [u8],
    ) {
        assert_eq!(init.len(), out.len());
        // SAFETY: the shared init and mutable output are separate borrows.
        // Both are valid for the entire call and have matching lengths.
        let result = unsafe {
            (api().unpack_nibble_rows_to_u8)(
                rows.as_ptr(),
                rows.len(),
                init.as_ptr(),
                init.len(),
                shift,
                rest,
                or,
                out.as_mut_ptr(),
                out.len(),
            )
        };
        result.check(out.len());
    }

    pub fn merge_nibble_layers(sky: &[u8; 2048], block: &[u8; 2048], out: &mut [u8; 4096]) {
        // SAFETY: the inputs can overlap each other but never the unique output.
        let result = unsafe {
            (api().merge_nibble_layers)(
                sky.as_ptr(),
                sky.len(),
                block.as_ptr(),
                block.len(),
                out.as_mut_ptr(),
                out.len(),
            )
        };
        result.check(out.len());
    }

    pub fn merge_nibble_rows(sky: &[u64], block: &[u64], out: &mut [u8]) {
        // SAFETY: exact slice lengths and a disjoint output sized to out_len.
        let result = unsafe {
            (api().merge_nibble_rows)(
                sky.as_ptr(),
                sky.len(),
                block.as_ptr(),
                block.len(),
                out.len(),
                out.as_mut_ptr(),
                out.len(),
            )
        };
        result.check(out.len());
    }
}
