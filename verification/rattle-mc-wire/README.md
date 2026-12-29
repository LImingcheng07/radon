# Minecraft 1.21.1 wire payloads

`horizon_rattle_mc_wire` operates on array contents. The caller handles the
length prefix and the buffer cursor. The decoder reports exactly how many
payload bytes to advance and leaves subsequent fields unconsumed.

| Kernel | Contract |
| --- | --- |
| `bswap_u64_slice` | Reverse eight bytes independently in every word. |
| `encode_varint_slice` | Encode Java int bit patterns as one to five bytes each, without ZigZag. |
| `decode_varint_slice` | Decode exactly the requested count, or return `None` on truncation or a continuation in byte five. |
| `pack_block_pos_batch` | Mask and place signed X, Z, Y in bits 63–38, 37–12, 11–0. Reject unequal lengths. |
| `unpack_block_pos_batch` | Sign-extend the 26-bit X and Z fields and the 12-bit Y field into separate i32 vectors. |

A terminating fifth VarInt byte contributes only its low four bits, as in
Java's 32-bit shift by 28. For instance, both `ff ff ff ff 0f` and
`ff ff ff ff 7f` decode to the bit pattern of `-1`. A zero count consumes
zero bytes even when the remaining payload is malformed.

## Proofs and tests

The five `#[total]` contracts in [src/lib.rt](src/lib.rt) refer to the
[AnTT model](specs/Lib.antt). [Loop invariants](proofs/Invariants.antt)
relate each partial result to a prefix. [The proofs](proofs/Lib.antt) include
`involution` for all 64-bit words and `roundtrip` for every list of 32-bit
values. The stronger `prefix-roundtrip` allows arbitrary trailing bytes.

Use the Linux x86-64 bundle with proofs and glibc 2.34 or later. From this
directory on RackNerd, run the commands below. The Rust tests load the shared
object through the exported package. The C test calls the symbols directly.

```sh
export RL_THREADS=2
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait verify
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait export --lang rust --release
flock /tmp/rattle-verify.lock nice -n 15 cargo test -j 2 --manifest-path tests/Cargo.toml --locked
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait doubt --function encode_varint_slice --timeout 180
cp .rattle-litewait/doubt.json audit/encode_varint_slice.json
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait doubt --function bswap_u64_slice --timeout 180
cp .rattle-litewait/doubt.json audit/bswap_u64_slice.json
flock /tmp/rattle-verify.lock nice -n 15 rattle-litewait report
nm -D export/rust/libhorizon_rattle_mc_wire.so
gcc -std=c11 -Wall -Wextra -Werror tests/abi.c -Lexport/rust -lhorizon_rattle_mc_wire -o tests/target/abi
LD_LIBRARY_PATH=export/rust tests/target/abi
```

Each output room and length counts elements of the corresponding type.
Status 0 means success, 1 means `None`, and 3 reports insufficient space.
On status 3, use the returned lengths to resize the output buffers and retry.
The decoded value count and the number of input bytes consumed occupy separate
`size_t` fields. See [tests/abi.c](tests/abi.c) for the C layouts.

The [manifest](export/manifest.json) records the C prototypes and proof
coverage. The proof checks the Rattle source and the generated wrapper source.
It trusts the bundle's standard library proofs and does not cover machine
code, foreign callers, Rust bindings or resource exhaustion.

## Mutation audit

The [proof report](../reports/rattle-mc-wire-report.html) includes the byte-swap
audit. Both saved runs use the same source hashes. Rattle Litewait excludes
undecided mutations from its score.

| Function | Rejected | Survived | Undecided |
| --- | ---: | ---: | ---: |
| [`bswap_u64_slice`](audit/bswap_u64_slice.json) | 11 | 0 | 0 |
| [`encode_varint_slice`](audit/encode_varint_slice.json) | 1 | 0 | 9 |

The byte-swap proof rejected all 11 mutations for a score of 100%. For nine
encoder mutations, the hand-written loop proof no longer matched the changed
code. The auditor could not classify those changes.
