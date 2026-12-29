# horizon_rattle_nibble: PROVED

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
| `pub fn pack_nibbles_from_u8_rows(light: &[u8], shift: u32) -> Option<Vec<u64>>` | ensures `elim result [ \| Some rows ↦ (length light.now ≡ 4096) × (shift < 8) × (length rows ≡ 256) × (rows ≡ specs.pack_rows light.now shift 256) \| None ↦ (length light.now ≢ 4096) ⊎ (8 ≤ shift) ]` | never |
| `pub fn pack_both_nibbles_from_u8_rows(light: &[u8]) -> Option<PackedBoth>` | ensures `elim result [ \| Some out ↦ (length light.now ≡ 4096) × (length out.sky_rows ≡ 256) × (length out.block_rows ≡ 256) × (out.sky_rows ≡ specs.pack_rows light.now 4 256) × (out.block_rows ≡ specs.pack_rows light.now 0 256) \| None ↦ length light.now ≢ 4096 ]` | never |
| `pub fn classify_and_pack_strided_section( light: &[u8], base: usize, y_stride: usize, z_stride: usize, valid_y: usize, fill_byte: u8, ) -> Option<ClassifiedSection>` | ensures `elim result [ \| Some out ↦ (valid_y ≤ 16) × (0 < valid_y → base + (valid_y - 1) * y_stride + 15 * z_stride + 16 ≤ length light.now) × (length out.sky_rows ≡ 256) × (length out.block_rows ≡ 256) × (out.first ≡ specs.section_first light.now base valid_y fill_byte) × (out.sky_varies ≡ specs.section_sky_varies light.now base y_stride z_stride valid_y fill_byte) × (out.block_varies ≡ specs.section_block_varies light.now base y_stride z_stride valid_y fill_byte) × (out.sky_rows ≡ specs.strided_rows light.now base y_stride z_stride valid_y fill_byte 4 256) × (out.block_rows ≡ specs.strided_rows light.now base y_stride z_stride valid_y fill_byte 0 256) \| None ↦ (16 < valid_y) ⊎ ((0 < valid_y) × (length light.now < base + (valid_y - 1) * y_stride + 15 * z_stride + 16)) ]` | never |
| `pub fn unpack_nibble_rows_to_u8( rows: &[u64], init: &[u8], shift: u32, rest: u8, or: bool, ) -> Option<Vec<u8>>` | ensures `elim result [ \| Some out ↦ (shift < 8) × (specs.rows_needed (length init.now) ≤ length rows.now) × (length out ≡ length init.now) × (out ≡ specs.unpack_rows rows.now init.now shift rest or (length init.now)) \| None ↦ (8 ≤ shift) ⊎ (length rows.now < specs.rows_needed (length init.now)) ]` | never |
| `pub fn merge_nibble_layers(sky: &[u8], block: &[u8]) -> Option<Vec<u8>>` | ensures `elim result [ \| Some out ↦ (length sky.now ≡ 2048) × (length block.now ≡ 2048) × (length out ≡ 4096) × (out ≡ specs.merge_layers sky.now block.now 2048) \| None ↦ (length sky.now ≢ 2048) ⊎ (length block.now ≢ 2048) ]` | never |
| `pub fn merge_nibble_rows(sky: &[u64], block: &[u64], out_len: usize) -> Option<Vec<u8>>` | ensures `elim result [ \| Some out ↦ (specs.rows_needed out_len ≤ length sky.now) × (specs.rows_needed out_len ≤ length block.now) × (length out ≡ out_len) × (out ≡ specs.merge_rows sky.now block.now out_len) \| None ↦ (length sky.now < specs.rows_needed out_len) ⊎ (length block.now < specs.rows_needed out_len) ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_nibble = { path = "path/to/rust" }
```
