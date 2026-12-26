# Verified PalettedContainer kernels

The six unpackers take an output length and return an owned vector. Entries
start at the least significant bits of each word. The mapped operations check
exactly the requested prefix, including when the palette is empty. The two
scans take slices with the same lengths as Horizon's fixed arrays.

* `scan_u4_plane_hits` returns 256 hit bytes and four little-endian nonzero masks.
* `scan_u4_section_heights` takes 256 words, a 16-byte LUT, a base height,
  the number of active maps, 256 remaining masks, 1,792 heights in map-major
  order, and seven counters. The returned `rem`, `heights` and `left` include
  unchanged entries. A hit clears all matching bits. Only active maps get a
  height and a counter decrement. After a hit plane exhausts all active maps,
  lower planes leave the state unchanged.

The direct exports return `None` for short word inputs, a missing palette entry,
incorrect scan dimensions, more than seven maps, or arithmetic that would
overflow or underflow. Zero active maps bypass height arithmetic. Horizon's
`rattle-unpack-verified` feature retries rejections using the original dispatch
with unmodified inputs. This preserves the first out-of-range palette panic,
short-input messages and the build profile's arithmetic behavior.

## Reproducing the checks

From this directory, run the following on a Linux x86-64 machine with the
Rattle Litewait proof bundle.

```sh
rattle-litewait verify
rattle-litewait export --lang rust --release
rattle-litewait doubt --function unpack_u4_mapped_u32 --timeout 180
rattle-litewait report --out ../reports/rattle-unpack-report.html
cd ../horizon-simd
cargo test -j 2
cargo test -j 2 --features rattle-unpack-verified
cargo test -j 2 --release --features rattle-unpack-verified --test rattle_unpack_parity
cargo run -j 2 --release --features rattle-unpack-verified --example rattle_unpack_bench
```

The proof covers the Rattle source against the AnTT definitions in `specs/`.
The export also checks the generated Rattle ABI wrapper. The standard library
proof cache, compiler, machine code, Rust loader and adapters remain trusted.
The adapters guard entry to the release library with `Avx2Token::try_new()`
and honor a lower ISA selected by `HORIZON_SIMD`. The export targets Linux
x86-64 with glibc 2.34 or later. Direct calls to the generated Rust crate
require callers to check CPU support themselves.

## RackNerd results

All eight exports and the generated Rattle ABI wrapper passed with
`Axioms: none`. The baseline passed 45 tests. The feature build passed 55,
including 10 parity tests that also passed in release mode. Both full builds
skip one existing doctest.

The [proof report](../reports/rattle-unpack-report.html) includes the
`unpack_u4_mapped_u32` mutation audit. All 18 changes were rejected. Nine
produced concrete contract or safety violations on sampled inputs. For the
other nine, the checker failed to find a proof. Three rejections involved
only safety goals.

The table gives median nanoseconds per call across five batches of 1,000
calls on the shared x86-64 AVX2 VM. Each call processes 4,096 entries, except
for the 256-entry plane scan. Section timings include resetting all three
mutable inputs. Verified timings include the Rust adapter, allocation,
FFI and copying results. The generated wrapper initially reserves 256 entries
per output vector and retries when a larger output is needed.

| Kernel | Horizon scalar | Horizon AVX2 | Verified -O3 |
| --- | ---: | ---: | ---: |
| `unpack_u4_to_u16` | 5308.6 | 464.6 | 19721.0 |
| `unpack_u4_to_u32` | 3016.1 | 684.5 | 16576.9 |
| `unpack_u8_to_u16` | 4627.3 | 305.9 | 12531.6 |
| `unpack_u8_to_u32` | 2631.7 | 543.4 | 13560.6 |
| `unpack_u4_mapped_u16` | 5064.0 | 524.5 | 23321.8 |
| `unpack_u4_mapped_u32` | 5573.5 | 1452.8 | 34664.2 |
| `scan_u4_plane_hits` | 633.5 | 33.1 | 1103.3 |
| `scan_u4_section_heights` | 16905.0 | 7116.1 | 115683.6 |
