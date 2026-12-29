#ifndef RATTLECORE_KERNELS_H
#define RATTLECORE_KERNELS_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Backend identity flags */
#define RATTLECORE_BACKEND_WIN64_AVX2   1
#define RATTLECORE_BACKEND_WIN64_SCALAR 2
#define RATTLECORE_BACKEND_LINUX_RATTLE 3
#define RATTLECORE_BACKEND_LINUX_AVX2   4
#define RATTLECORE_BACKEND_LINUX_SCALAR 5

/* Returns 1 if AVX/AVX2/BMI1/BMI2 and XMM/YMM OS state are available. */
int32_t rc_cpu_has_avx2(void);

/* Returns the active backend constant. */
int32_t rc_backend_id(void);

/* ---- SimpleBitStorage / PalettedContainer kernels (rattle-pack & rattle-unpack specs) ---- */

/* Unpacks 4-bit values (16 per uint64 word) into int32_t[out_len]. Returns 0 on success, -1 on invalid args. */
int32_t rc_unpack_u4_to_i32(const uint64_t *words, size_t word_len, int32_t *out, size_t out_len);

/* Unpacks 8-bit values (8 per uint64 word) into int32_t[out_len]. Returns 0 on success, -1 on invalid args. */
int32_t rc_unpack_u8_to_i32(const uint64_t *words, size_t word_len, int32_t *out, size_t out_len);

/* Unpacks arbitrary bit-width (1..32) Minecraft SimpleBitStorage words into int32_t[out_len]. */
int32_t rc_unpack_generic_to_i32(const uint64_t *words, size_t word_len, int32_t bits,
                                 int32_t values_per_long, int32_t *out, size_t out_len);

/* Packs int32_t[src_len] low 4 bits into uint64_t[word_len] (16 per word). Matches rattle-pack::pack_u32_to_u4. */
int32_t rc_pack_i32_to_u4(const int32_t *src, size_t src_len, uint64_t *words, size_t word_len);

/* Packs int32_t[src_len] low 8 bits into uint64_t[word_len] (8 per word). Matches rattle-pack::pack_u32_to_u8. */
int32_t rc_pack_i32_to_u8(const int32_t *src, size_t src_len, uint64_t *words, size_t word_len);

/* Packs int32_t[src_len] low `bits` (1..32) into Minecraft SimpleBitStorage words[word_len]. */
int32_t rc_pack_generic_from_i32(const int32_t *src, size_t src_len, int32_t bits,
                                 int32_t values_per_long, uint64_t *words, size_t word_len);

/* Remaps every 4-bit nibble in words[0..word_len) using 16-entry LUT remap[0..16). Matches rattle-pack::remap_u4_words. */
int32_t rc_remap_u4_words(const uint64_t *words, size_t word_len, const uint8_t remap16[16], uint64_t *out);

/* Counts 4-bit nibbles whose mask16[nib] != 0 (saturating u32). Matches rattle-pack::count_u4_mask. */
uint32_t rc_count_u4_mask(const uint64_t *words, size_t word_len, const uint8_t mask16[16]);

/* Computes an exact palette-ID frequency histogram for Minecraft SimpleBitStorage (bits in 1..8). */
int32_t rc_histogram_bits(const uint64_t *words, size_t word_len, int32_t bits,
                          int32_t values_per_long, size_t count, int32_t *bins, size_t bins_len);

/* ---- Lighting / DataLayer / Nibble kernels (rattle-nibble & rattle-light-closest specs) ---- */

/* Merges 2048-byte sky and block DataLayer arrays into 4096-byte (sky<<4)|block array. */
int32_t rc_merge_nibble_layers(const uint8_t *sky, size_t sky_len,
                               const uint8_t *block, size_t block_len,
                               uint8_t *out, size_t out_len);

/* Packs one shifted 4-bit nibble from 4096 bytes into 256 uint64 rows. Matches rattle-nibble::pack_nibbles_from_u8_rows. */
int32_t rc_pack_nibbles_from_u8_rows(const uint8_t *light, size_t light_len,
                                     uint32_t shift, uint64_t *out_rows, size_t out_rows_len);

/* Unpacks nibble rows into u8 bytes. Matches rattle-nibble::unpack_nibble_rows_to_u8. */
int32_t rc_unpack_nibble_rows_to_u8(const uint64_t *rows, size_t rows_len,
                                    const uint8_t *init, size_t len,
                                    uint32_t shift, uint8_t rest, int32_t use_or,
                                    uint8_t *out);

/* Returns 1 if all bytes in data[0..len) are zero, else 0. */
int32_t rc_bytes_all_zero(const uint8_t *data, size_t len);

/* Empty slices match any target. */
int32_t rc_bytes_all_eq(const uint8_t *data, size_t len, uint8_t target);

/* ORs every byte in xs[0..len) with mask into out[0..len). Matches rattle-light-closest::or_byte_slice. */
int32_t rc_or_byte_slice(const uint8_t *xs, size_t len, uint8_t mask, uint8_t *out);

/* ---- Biome Closest-4 kernels (rattle-light-closest spec) ---- */

/* Computes 12 horizontal squared distances (dx*dx + dz*dz) in wrapping u32 arithmetic. */
int32_t rc_horizontal_sq_12_i32(const uint32_t *xs, const uint32_t *zs, uint32_t x, uint32_t z, uint32_t *out12);

/* Computes top 4 closest keys ((dist << 4) | idx) among 12 candidates. */
int32_t rc_closest4_12_i32(const uint32_t *ys, const uint32_t *hs, uint32_t y, uint64_t *out4);

/* ---- Heightmap priming kernels (rattle-unpack::scan_u4_section_heights spec) ---- */

/* Scans a 4-bit 16x16x16 chunk section top-down (Y=15..0) across up to 7 heightmaps.
 * Matches rattle-unpack::scan_u4_section_heights bit-for-bit. Never modifies caller
 * buffers on error/underflow (returns -1). */
int32_t rc_scan_u4_section_heights(
        const uint64_t *words, size_t words_len,
        const uint8_t *lut, size_t lut_len,
        uint16_t base, size_t count,
        uint8_t *rem, size_t rem_len,
        uint16_t *heights, size_t heights_len,
        uint16_t *left, size_t left_len);

/* Scans a 1..8-bit SimpleBitStorage 16x16x16 chunk section top-down (Y=15..0). */
int32_t rc_scan_bits_section_heights(
        const uint64_t *words, size_t words_len,
        int32_t bits, int32_t values_per_long,
        const uint8_t *lut, size_t lut_len,
        uint16_t base, size_t count,
        uint8_t *rem, size_t rem_len,
        uint16_t *heights, size_t heights_len,
        uint16_t *left, size_t left_len);

/* ---- Bulk Minecraft Wire Codec kernels (FriendlyByteBuf long[] and VarInt[]) ---- */

/* Byte-swaps count host u64 words into count*8 big-endian wire bytes. Returns 0 on success. */
int32_t rc_bswap_longs_to_bytes(const uint64_t *src, size_t count, uint8_t *dst);

/* Byte-swaps count*8 big-endian wire bytes into count host u64 words. Returns 0 on success. */
int32_t rc_bswap_bytes_to_longs(const uint8_t *src, size_t count, uint64_t *dst);

/* Encodes count 32-bit ints as Minecraft VarInts into dst[0..dst_cap).
 * Returns total bytes written (>= 0) on success, or -1 on invalid args / insufficient dst_cap. */
int64_t rc_encode_varint_slice(const int32_t *src, size_t count, uint8_t *dst, size_t dst_cap);

/* Decodes count Minecraft VarInts from src[0..src_len) into dst[0..count).
 * Returns total bytes consumed (>= 0) on success, or -1 on truncated input / >5-byte overflow. */
int64_t rc_decode_varint_slice(const uint8_t *src, size_t src_len, int32_t *dst, size_t count);

#ifdef __cplusplus
}
#endif

#endif /* RATTLECORE_KERNELS_H */
