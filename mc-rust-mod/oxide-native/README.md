# OxideCore native engine

Build from this directory on x86-64 Linux with stable Rust, the
`x86_64-pc-windows-gnu` Rust target and the MinGW-w64 cross-linker installed.
The library uses runtime CPU dispatch. Keep the default baseline CPU settings
so a release can run on machines without AES-NI or AVX2.

```sh
export PATH="$HOME/.cargo/bin:$PATH"
flock /tmp/rattle-verify.lock nice -n 15 cargo test --release --locked -j 2
flock /tmp/rattle-verify.lock nice -n 15 cargo build --release --locked -j 2
flock /tmp/rattle-verify.lock nice -n 15 cargo build --release --locked -j 2 --target x86_64-pc-windows-gnu
flock /tmp/rattle-verify.lock nice -n 15 cargo run --release --locked -j 2 --example oxide_bench

so=target/release/liboxidecore_native.so
dll=target/x86_64-pc-windows-gnu/release/oxidecore_native.dll
nm -D "$so" | grep Java_dev_oxidecore_OxideNative_
x86_64-w64-mingw32-objdump -p "$dll" | grep -E 'DLL Name|Java_dev_oxidecore_OxideNative_'
```

Check for 12 matching JNI exports and only system DLL imports. Place the
two outputs under `../common/src/main/resources/natives/` in `linux-x86_64/`
and `windows-x86_64/`, respectively. The benchmark measures Rust kernels
with synthetic inputs and excludes JNI overhead.

## Calling conventions

* Offsets are relative to the start of each buffer or array. Direct calls use
  capacity and leave position and limit unchanged. Keep native storage live
  and prevent concurrent writes during each call. Destinations must be writable.
* Supply one complete RFC 1950 stream per inflate call. Direct zlib ranges
  must be disjoint. Discard output on error. Return values of -1, -2 and -3
  indicate invalid arguments, insufficient space and codec errors respectively.
  If the requested compression strategy expands the input beyond available
  space, stored blocks can still satisfy the advertised bound.
* Use one CFB8 handle per stream direction, process packets in order and free
  once after the last call. Never reuse freed handles. Both array and direct
  processing allow overlapping ranges.
* NativeImage addresses must point to disjoint, live, tightly packed RGBA
  storage sized for the supplied dimensions. JNI can check arithmetic and
  null addresses but cannot verify the extent of a raw allocation.
