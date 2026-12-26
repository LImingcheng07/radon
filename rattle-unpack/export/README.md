# horizon_rattle_unpack: PROVED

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
| `pub fn unpack_u4_to_u16(words: &[u64], n: usize) -> Option<Vec<u16>>` | ensures `elim result [ \| Some out ↦ (specs.words4 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.nibbles words.now n) \| None ↦ length words.now < specs.words4 n ]` | never |
| `pub fn unpack_u4_to_u32(words: &[u64], n: usize) -> Option<Vec<u32>>` | ensures `elim result [ \| Some out ↦ (specs.words4 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.nibbles words.now n) \| None ↦ length words.now < specs.words4 n ]` | never |
| `pub fn unpack_u8_to_u16(words: &[u64], n: usize) -> Option<Vec<u16>>` | ensures `elim result [ \| Some out ↦ (specs.words8 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.bytes words.now n) \| None ↦ length words.now < specs.words8 n ]` | never |
| `pub fn unpack_u8_to_u32(words: &[u64], n: usize) -> Option<Vec<u32>>` | ensures `elim result [ \| Some out ↦ (specs.words8 n ≤ length words.now) × (length out ≡ n) × (out ≡ specs.bytes words.now n) \| None ↦ length words.now < specs.words8 n ]` | never |
| `pub fn unpack_u4_mapped_u16(words: &[u64], palette: &[u16], n: usize) -> Option<Vec<u16>>` | ensures `elim result [ \| Some out ↦ (specs.words4 n ≤ length words.now) × (specs.fits words.now (length palette.now) n ≡ true) × (length out ≡ n) × (out ≡ specs.mapped words.now palette.now n) \| None ↦ (specs.words4 n ≤ length words.now → specs.fits words.now (length palette.now) n ≡ false) ]` | never |
| `pub fn unpack_u4_mapped_u32(words: &[u64], palette: &[u32], n: usize) -> Option<Vec<u32>>` | ensures `elim result [ \| Some out ↦ (specs.words4 n ≤ length words.now) × (specs.fits words.now (length palette.now) n ≡ true) × (length out ≡ n) × (out ≡ specs.mapped words.now palette.now n) \| None ↦ (specs.words4 n ≤ length words.now → specs.fits words.now (length palette.now) n ≡ false) ]` | never |
| `pub fn scan_u4_plane_hits(words: &[u64], lut: &[u8], rem: &[u8]) -> Option<PlaneHits>` | ensures `elim result [ \| Some out ↦ (length words.now ≡ 16) × (length lut.now ≡ 16) × (length rem.now ≡ 256) × (length out.hits ≡ 256) × (out.hits ≡ specs.hits words.now lut.now rem.now 256) × (out.bits0 ≡ specs.mask out.hits 0 64) × (out.bits1 ≡ specs.mask out.hits 64 64) × (out.bits2 ≡ specs.mask out.hits 128 64) × (out.bits3 ≡ specs.mask out.hits 192 64) \| None ↦ (length words.now ≢ 16) ⊎ (length lut.now ≢ 16) ⊎ (length rem.now ≢ 256) ]` | never |
| `pub fn scan_u4_section_heights( words: &[u64], lut: &[u8], base: u16, count: usize, rem: &[u8], heights: &[u16], left: &[u16], ) -> Option<SectionHeights>` | ensures `let valid = specs.valid_section words.now lut.now base count rem.now heights.now left.now in let expected = specs.section words.now lut.now base count rem.now heights.now left.now in elim result [ \| Some out ↦ valid × (expected.failed ≡ false) × (length out.rem ≡ 256) × (length out.heights ≡ 1792) × (length out.left ≡ 7) × (out.rem ≡ expected.rem) × (out.heights ≡ expected.heights) × (out.left ≡ expected.left) \| None ↦ (valid → expected.failed ≡ true) ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_unpack = { path = "path/to/rust" }
```
