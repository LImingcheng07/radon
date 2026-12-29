# horizon_rattle_pack: PROVED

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
| `pub fn pack_u32_to_u4(src: &[u32]) -> Vec<u64>` | ensures `(length result ≡ specs.words_needed_u4 (length src.now)) × (result ≡ specs.pack_u4_words src.now (specs.words_needed_u4 (length src.now)))` | never |
| `pub fn pack_u32_to_u8(src: &[u32]) -> Vec<u64>` | ensures `(length result ≡ specs.words_needed_u8 (length src.now)) × (result ≡ specs.pack_u8_words src.now (specs.words_needed_u8 (length src.now)))` | never |
| `pub fn pack_u16_to_u4(src: &[u16]) -> Vec<u64>` | ensures `(length result ≡ specs.words_needed_u4 (length src.now)) × (result ≡ specs.pack_u4_words src.now (specs.words_needed_u4 (length src.now)))` | never |
| `pub fn pack_u16_to_u8(src: &[u16]) -> Vec<u64>` | ensures `(length result ≡ specs.words_needed_u8 (length src.now)) × (result ≡ specs.pack_u8_words src.now (specs.words_needed_u8 (length src.now)))` | never |
| `pub fn remap_u4_words(words: &[u64], remap: &[u8]) -> Option<Vec<u64>>` | ensures `elim result [ \| Some out ↦ (length remap.now ≡ 16) × (length out ≡ length words.now) × (out ≡ specs.remap_words words.now remap.now (length words.now)) \| None ↦ length remap.now ≢ 16 ]` | never |
| `pub fn count_u4_mask(words: &[u64], mask16: &[u8]) -> Option<u32>` | ensures `elim result [ \| Some total ↦ (length mask16.now ≡ 16) × (total ≡ specs.sat_u32 (specs.count_words_mask words.now mask16.now (length words.now))) \| None ↦ length mask16.now ≢ 16 ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_pack = { path = "path/to/rust" }
```
