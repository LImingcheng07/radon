# horizon_rattle_light_closest: PROVED

Written by `rattle-litewait export`. Rattle checked the source of the crate and of the C wrapper around it: every contract that is listed here, of the very functions that the library has, and that they have no undefined behaviour for any argument of their types. An empty program that has the whole library also got a verdict, which it can't if anything in it calls foreign code.

The proof does **not** cover:

- the machine code: no theorem covers the compiler's output in a library
- the four lines that give the library the standard heap, which a program has by default
- the step that joins that code to a shared object, and the system's linker and C library
- the glue for Node.js and Java, and the package for each language
- that a caller in C passes pointers to memory of the length it says, and leaves it alone during the call
- running out of stack or memory, which ends the process

`manifest.json` has each function's contract, the hashes, and the version of Rattle. `wrapper/` has the C wrapper's source.

| Function | Contract | If it panics |
|---|---|---|
| `pub fn or_byte_slice(xs: &[u8], mask: u8) -> Vec<u8>` | ensures `(length result ≡ length xs.now) × (result ≡ specs.masked xs.now mask (length xs.now))` | never |
| `pub fn horizontal_sq_12_i32(xs: &[u32], zs: &[u32], x: u32, z: u32) -> Option<Vec<u32>>` | ensures `elim result [ \| Some v ↦ (length xs.now ≡ 12) × (length zs.now ≡ 12) × (length v ≡ 12) × (v ≡ specs.horizontal xs.now zs.now x z 12) \| None ↦ (length xs.now ≢ 12) ⊎ (length zs.now ≢ 12) ]` | never |
| `pub fn closest4_12_i32(ys: &[u32], hs: &[u32], y: u32) -> Option<Four>` | ensures `elim result [ \| Some v ↦ (length ys.now ≡ 12) × (length hs.now ≡ 12) × ((v.a, (v.b, (v.c, v.d))) ≡ specs.top ys.now hs.now y 12) × (v.a < v.b) × (v.b < v.c) × (v.c < v.d) × (v.d < 68719476736) × (v.a % 16 < 12) × (v.b % 16 < 12) × (v.c % 16 < 12) × (v.d % 16 < 12) × (length [ v.a, v.b, v.c, v.d ] ≡ 4) \| None ↦ (length ys.now ≢ 12) ⊎ (length hs.now ≢ 12) ]` | never |
| `pub fn or_chunk_layers_16x16( dst: &[u8], w: usize, x: usize, z: usize, lo: usize, end: usize, mask: u8, ) -> Option<Vec<u8>>` | ensures `elim result [ \| Some v ↦ (length v ≡ length dst.now) × ((((end ≤ lo) ⊎ (mask ≡ 0)) × (v ≡ dst.now)) ⊎ ((lo < end) × (0 < mask) × specs.covered w x z (end - 1) (length dst.now) (2 ^ usize_bits) × (v ≡ specs.layers dst.now w x z lo (end - 1) mask (length dst.now)))) \| None ↦ (lo < end) × (0 < mask) × specs.outside w x z (end - 1) (length dst.now) (2 ^ usize_bits) ]` | never |
| `pub fn scatter_narrow_section_u32_to_u16( src: &[u32], dst: &[u16], w: usize, x: usize, z: usize, y: usize, ) -> Option<Scatter>` | ensures `elim result [ \| Some v ↦ (length src.now ≡ 4096) × specs.covered w x z (y + 15) (length dst.now) (2 ^ usize_bits) × (length v.states ≡ length dst.now) × (v.states ≡ specs.scattered src.now dst.now w x z y (length dst.now)) × (length v.masks ≡ 256) × (v.masks ≡ specs.masks src.now 256) × (v.any ≡ not (eqb (specs.union src.now 256) 0)) \| None ↦ (length src.now ≢ 4096) ⊎ (2 ^ usize_bits ≤ y + 15) ⊎ specs.outside w x z (y + 15) (length dst.now) (2 ^ usize_bits) ]` | never |
| `pub fn scan_sky_chunk_16x16( states: &[u16], light: &[u8], lowest_len: usize, w: usize, x: usize, z: usize, start: usize, flags: &[u8], table: &[u8], types: usize, down: u8, ) -> Option<Sky>` | ensures `let f = specs.rays states.now flags.now table.now types down start w x z in elim result [ \| Some v ↦ specs.sky_ok w x z start lowest_len (length states.now) (length light.now) (length flags.now) (2 ^ usize_bits) × specs.sky_image f light.now w x z start v.light v.lowest v.max_lowest \| None ↦ specs.sky_bad w x z start lowest_len (length states.now) (length light.now) (length flags.now) (2 ^ usize_bits) ⊎ (specs.rejected f 256 ≡ true) ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_light_closest = { path = "path/to/rust" }
```
