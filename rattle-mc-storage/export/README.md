# horizon_rattle_mc_storage: PROVED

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
| `pub fn bytes_all_eq(data: &[u8], target: u8) -> bool` | ensures `result ≡ specs.uniform data.now target (length data.now)` | never |
| `pub fn bytes_all_zero(data: &[u8]) -> bool` | ensures `result ≡ specs.uniform data.now 0 (length data.now)` | never |
| `pub fn histogram_u4(words: &[u64], count: usize) -> Option<Vec<u32>>` | ensures `elim result [ \| Some bins ↦ (count ≤ 4294967295) × ((count + 15) / 16 ≤ length words.now) × (length bins ≡ 16) × (bins ≡ specs.hist words.now 4 count) \| None ↦ (4294967295 < count) ⊎ (length words.now < (count + 15) / 16) ]` | never |
| `pub fn histogram_u8(words: &[u64], count: usize) -> Option<Vec<u32>>` | ensures `elim result [ \| Some bins ↦ (count ≤ 4294967295) × ((count + 7) / 8 ≤ length words.now) × (length bins ≡ 256) × (bins ≡ specs.hist words.now 8 count) \| None ↦ (4294967295 < count) ⊎ (length words.now < (count + 7) / 8) ]` | never |
| `pub fn unpack_bits_to_u32(words: &[u64], bits: u32, vpl: usize, out_len: usize) -> Option<Vec<u32>>` | ensures `elim result [ \| Some out ↦ (0 < bits) × (bits ≤ 16) × (0 < vpl) × (vpl ≡ 64 / bits) × (specs.needed out_len vpl ≤ length words.now) × (length out ≡ out_len) × (out ≡ specs.unpacked words.now bits out_len) \| None ↦ (bits ≡ 0) ⊎ (16 < bits) ⊎ (vpl ≡ 0) ⊎ (vpl ≢ 64 / bits) ⊎ (length words.now < specs.needed out_len vpl) ]` | never |
| `pub fn pack_u32_to_bits(src: &[u32], bits: u32, vpl: usize) -> Option<Vec<u64>>` | ensures `elim result [ \| Some words ↦ (0 < bits) × (bits ≤ 16) × (0 < vpl) × (vpl ≡ 64 / bits) × (length words ≡ specs.needed (length src.now) vpl) × (words ≡ specs.packed src.now bits vpl (length words)) \| None ↦ (bits ≡ 0) ⊎ (16 < bits) ⊎ (vpl ≡ 0) ⊎ (vpl ≢ 64 / bits) ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_mc_storage = { path = "path/to/rust" }
```
