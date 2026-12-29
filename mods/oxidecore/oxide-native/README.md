# OxideCore native engine 0.2.0

Build from this directory on x86-64 Linux with stable Rust, the
`x86_64-pc-windows-gnu` Rust target and the MinGW-w64 cross-linker installed.
The library uses runtime CPU dispatch. Keep the default baseline CPU settings
so a release can run on machines without AES-NI or AVX2. Keep the default
floating-point settings for Minecraft parity. Do not enable FMA or fast math.

```sh
export PATH="$HOME/.cargo/bin:$PATH"
flock /tmp/rattle-verify.lock nice -n 15 cargo test --release --locked -j 2
flock /tmp/rattle-verify.lock nice -n 15 cargo build --release --locked -j 2 --target x86_64-unknown-linux-gnu
flock /tmp/rattle-verify.lock nice -n 15 cargo build --release --locked -j 2 --target x86_64-pc-windows-gnu
flock /tmp/rattle-verify.lock nice -n 15 cargo run --release --locked -j 2 --example oxide_bench
flock /tmp/rattle-verify.lock nice -n 15 cargo run --release --locked -j 2 --example world_bench

so=target/x86_64-unknown-linux-gnu/release/liboxidecore_native.so
dll=target/x86_64-pc-windows-gnu/release/oxidecore_native.dll
nm -D "$so" | grep Java_dev_oxidecore_OxideNative_
x86_64-w64-mingw32-objdump -p "$dll" | grep -E 'DLL Name|Java_dev_oxidecore_OxideNative_'
```

Check for 22 matching JNI exports and only system DLL imports. Place the
two outputs under `../common/src/main/resources/natives/` in `linux-x86_64/`
and `windows-x86_64/`, respectively. Both examples measure Rust kernels
with synthetic inputs and exclude JNI overhead. `world_bench` runs 10,000
radius-four blasts in air, 1,000 half-block cubes with 27 exposure samples
each, 4,096-point noise batches and a gzip NBT round trip. Normal uses two
eight-octave states. Blended has 40 slots and skips limit octaves as vanilla
does. Gzip throughput uses the uncompressed byte count.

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
* Explosion snapshots use `(dy * sideZ + dz) * sideX + dx`. Supply 1,352
  strengths in vanilla shell order and use NaN for absent resistance.
  Raycasting accepts sides up to 64 and returns packed local coordinates
  `dx << 20 | dy << 10 | dz` in first-visit order. Retry in Java on -3
  when a ray escapes the snapshot. Exposure accepts sides up to 96 and
  six doubles per box (minimum XYZ followed by maximum XYZ). Use 0 for
  empty cells and 1 for full cubes. Any other cell kind or a missing cell
  encountered during traversal gives -1.0 for that entity only.
* Noise creation copies up to 64 slots with 256 permutation bytes each.
  Use NaN amplitudes for missing slots. Perlin and Normal take slots in
  `noiseLevels` order with each slot's input and value factors. Blended
  takes `getOctaveNoise` order, with 16 minimum, 16 maximum and 8 main
  slots. Free each handle once. Evaluations retain an immutable snapshot
  after the lookup lock is released. Regression vectors in
  `src/noise/tests.rs` came from the vanilla 1.21.1 classes on Java 21.
* Gzip reads one or more complete RFC 1952 members. It checks each trailer
  and probes one extra byte on exact fits. Deflate clamps levels to 0–9.
  A bound that would overflow a Java int returns -1. Check the return
  value before allocating or consuming the destination.
