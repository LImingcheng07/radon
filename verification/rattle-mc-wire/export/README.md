# horizon_rattle_mc_wire: PROVED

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
| `pub fn bswap_u64_slice(words: &[u64]) -> Vec<u64>` | ensures `(length result ≡ length words.now) × (result ≡ specs.bswap_words words.now)` | never |
| `pub fn pack_block_pos_batch(xs: &[i32], ys: &[i32], zs: &[i32]) -> Option<Vec<u64>>` | ensures `elim result [ \| Some out ↦ (length xs.now ≡ length ys.now) × (length xs.now ≡ length zs.now) × (length out ≡ length xs.now) × (out ≡ specs.packed xs.now ys.now zs.now (length xs.now)) \| None ↦ (length xs.now ≢ length ys.now) ⊎ (length xs.now ≢ length zs.now) ]` | never |
| `pub fn unpack_block_pos_batch(packed: &[u64]) -> UnpackedBlockPos` | ensures `(length result.xs ≡ length packed.now) × (length result.ys ≡ length packed.now) × (length result.zs ≡ length packed.now) × (result.xs ≡ specs.axis packed.now 274877906944 33554432 (length packed.now)) × (result.ys ≡ specs.axis packed.now 1 2048 (length packed.now)) × (result.zs ≡ specs.axis packed.now 4096 33554432 (length packed.now))` | never |
| `pub fn encode_varint_slice(values: &[u32]) -> Vec<u8>` | ensures `(result ≡ specs.encode_varints values.now) × (length result ≤ 5 * length values.now)` | never |
| `pub fn decode_varint_slice(bytes: &[u8], expected_count: usize) -> Option<DecodedVarInts>` | ensures `elim result [ \| Some out ↦ (length out.values ≡ expected_count) × (out.consumed ≤ length bytes.now) × (specs.decode_varints bytes.now expected_count ≡ Some (out.values, out.consumed)) \| None ↦ specs.decode_varints bytes.now expected_count ≡ None ]` | never |

## Rust

In Cargo.toml:

```toml
[dependencies]
horizon_rattle_mc_wire = { path = "path/to/rust" }
```
