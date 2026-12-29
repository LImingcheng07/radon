# Verified light and closest-point kernels

Enable `rattle-light-closest-verified` in `horizon-simd` to route the six
default entry points through the Linux x86-64 GNU export. The adapter checks
`Avx2Token::try_new()` before entering the shared library. Other platforms
and CPUs retain the original dispatch. The explicit `*_with_isa` functions
and `ClosestDispatch` remain available for comparisons.

## Representation and proof boundary

- Coordinates and distances cross the ABI as unsigned 32-bit patterns.
  Subtraction, squaring and addition are modulo 2³². Adding 2³¹ modulo
  2³² before sorting orders these patterns as signed distances.
- The four keys in `Four` are sorted by biased distance and then increasing
  input position. The low four bits encode the position. Horizon's vanilla
  insertion rule gives larger original slots priority on a tie. The adapter
  reverses both 12-element inputs and maps each position back with
  `11 - position`. For twelve equal distances the raw order is 0, 1, 2, 3
  and the Horizon order is 11, 10, 9, 8.
- Light and scatter return complete destination images so the contracts also
  specify every untouched element, including padding. This costs a full
  destination traversal, allocation and copy. The sky result also includes
  the 256 lowest heights in local Z/X order and their maximum. The adapter
  writes those rows into the caller's lowest plane.
- The sky model follows the supplied section flags. An absent optional
  ceiling flag is zero. A dampened or stopped column skips further shape
  lookups. A required table address that overflows or lies outside the
  table causes the raw export to return `None`. The adapter replays the
  original backend on that error to retain its precise panic behavior.
- The proof covers the total Rattle source and the generated C wrapper
  against the AnTT specifications. It trusts the bundled standard library
  proof cache. Compilation, the generated Rust loader and Horizon's Rust
  adapter are outside the proof. The parity suite checks the complete
  adapter against the scalar and detected backends.

## Reproduce on RackNerd

Run from this directory with the Rattle Litewait and Cargo binaries on PATH.

```sh
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait verify
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait export --lang rust --release
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait doubt --function or_byte_slice --timeout 120
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait report --out ../reports/rattle-light-closest-report.html
cd ../horizon-simd
flock /tmp/rattle-verify.lock nice -n 15 cargo test -j 2
flock /tmp/rattle-verify.lock nice -n 15 cargo test -j 2 --features rattle-light-closest-verified
flock /tmp/rattle-verify.lock nice -n 15 cargo run -j 2 --release --features rattle-light-closest-verified --example rattle_light_closest_bench
```

The [HTML report](../reports/rattle-light-closest-report.html) lists the
contracts and proof assumptions. The benchmark reports the median of five
batches in nanoseconds per call, with the generated loader warmed up.
