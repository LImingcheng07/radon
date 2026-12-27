#ifndef RATTLECORE_SIMD_H
#define RATTLECORE_SIMD_H

#include <immintrin.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

/* Shared by the Windows backend and the Linux shim when a Rattle symbol is absent. */
static inline int32_t bytes_all_eq_scalar(const uint8_t *data, size_t len, uint8_t target) {
    for (size_t i = 0; i < len; i++) {
        if (data[i] != target) return 0;
    }
    return 1;
}

__attribute__((target("avx2")))
static int32_t bytes_all_eq_avx2(const uint8_t *data, size_t len, uint8_t target) {
    const __m256i expected = _mm256_set1_epi8((char)target);
    while (len >= 32) {
        __m256i v = _mm256_loadu_si256((const __m256i *)data);
        if (_mm256_movemask_epi8(_mm256_cmpeq_epi8(v, expected)) != -1) return 0;
        data += 32;
        len -= 32;
    }
    return bytes_all_eq_scalar(data, len, target);
}

/* Four adjacent IDs fit in 32 bits for all narrow widths, even when 64 % bits
 * is nonzero. Restart at each word so padding never becomes a palette ID. */
__attribute__((target("avx2"), always_inline))
static inline void unpack_narrow_words(const uint64_t *words, size_t full_words, int bits,
                                       size_t vpl, int32_t *out) {
    const __m128i shifts = _mm_setr_epi32(0, bits, bits * 2, bits * 3);
    const int mask = (1 << bits) - 1;
    const __m128i masks = _mm_set1_epi32(mask);
    for (size_t i = 0; i < full_words; i++, out += vpl) {
        uint64_t w = words[i];
        size_t k = 0;
        for (; k + 4 <= vpl; k += 4) {
            __m128i ids = _mm_srlv_epi32(_mm_set1_epi32((int)w), shifts);
            _mm_storeu_si128((__m128i *)(out + k), _mm_and_si128(ids, masks));
            w >>= bits * 4;
        }
        for (; k < vpl; k++) {
            out[k] = (int32_t)(w & mask);
            w >>= bits;
        }
    }
}

/* Constant widths let the compiler unroll the short per-word loops for block palettes. */
__attribute__((target("avx2")))
static void unpack_narrow_avx2(const uint64_t *words, size_t full_words, int bits,
                               size_t vpl, int32_t *out) {
    switch (bits) {
        case 5: unpack_narrow_words(words, full_words, 5, 64 / 5, out); break;
        case 6: unpack_narrow_words(words, full_words, 6, 64 / 6, out); break;
        case 7: unpack_narrow_words(words, full_words, 7, 64 / 7, out); break;
        default: unpack_narrow_words(words, full_words, bits, vpl, out); break;
    }
}

/* ---- Shared Heightmap Section Scan (rattle-unpack::scan_u4_section_heights parity) ---- */

static inline int32_t scan_heightmap_exhausted(const uint16_t *left, size_t count) {
    for (size_t m = 0; m < count; m++) {
        if (left[m] != 0) return 0;
    }
    return 1;
}

static inline int32_t scan_u4_section_heights_scalar(
        const uint64_t *words, const uint8_t *lut, uint16_t base, size_t count,
        uint8_t *rem, uint16_t *heights, uint16_t *left) {
    uint8_t tmp_rem[256];
    uint16_t tmp_heights[1792];
    uint16_t tmp_left[7];
    memcpy(tmp_rem, rem, sizeof(tmp_rem));
    memcpy(tmp_heights, heights, sizeof(tmp_heights));
    memcpy(tmp_left, left, sizeof(tmp_left));

    const uint32_t active_mask = (1u << count) - 1u;
    for (size_t p = 0; p < 16; p++) {
        size_t y = 15 - p;
        uint16_t height = (uint16_t)(base + y);
        const uint64_t *plane_words = words + y * 16;
        int any = 0;
        for (size_t w_idx = 0; w_idx < 16; w_idx++) {
            uint64_t w = plane_words[w_idx];
            size_t col_base = w_idx * 16;
            for (size_t k = 0; k < 16; k++) {
                uint8_t idx = (uint8_t)((w >> (k * 4)) & 0xFULL);
                size_t col = col_base + k;
                uint8_t h = (uint8_t)(lut[idx] & tmp_rem[col]);
                if (h != 0) {
                    any = 1;
                    tmp_rem[col] ^= h;
                    uint32_t ah = (uint32_t)h & active_mask;
                    while (ah != 0) {
                        uint32_t m = (uint32_t)__builtin_ctz(ah);
                        ah &= ah - 1u;
                        if (tmp_left[m] == 0) {
                            return -1;
                        }
                        tmp_heights[m * 256 + col] = height;
                        tmp_left[m]--;
                    }
                }
            }
        }
        if (any && scan_heightmap_exhausted(tmp_left, count)) {
            break;
        }
    }

    memcpy(rem, tmp_rem, sizeof(tmp_rem));
    memcpy(heights, tmp_heights, sizeof(tmp_heights));
    memcpy(left, tmp_left, sizeof(tmp_left));
    return 0;
}

__attribute__((target("avx2")))
static int32_t scan_u4_section_heights_avx2(
        const uint64_t *words, const uint8_t *lut, uint16_t base, size_t count,
        uint8_t *rem, uint16_t *heights, uint16_t *left) {
    uint8_t tmp_rem[256];
    uint16_t tmp_heights[1792];
    uint16_t tmp_left[7];
    memcpy(tmp_rem, rem, sizeof(tmp_rem));
    memcpy(tmp_heights, heights, sizeof(tmp_heights));
    memcpy(tmp_left, left, sizeof(tmp_left));

    const __m128i mask0f = _mm_set1_epi8(0x0F);
    const __m256i zero = _mm256_setzero_si256();
    const __m256i lut256 = _mm256_broadcastsi128_si256(_mm_loadu_si128((const __m128i *)lut));
    const uint32_t active_mask = (1u << count) - 1u;

    for (size_t p = 0; p < 16; p++) {
        size_t y = 15 - p;
        uint16_t height = (uint16_t)(base + y);
        const uint8_t *plane_bytes = (const uint8_t *)(words + y * 16);
        int any = 0;

        for (size_t chunk = 0; chunk < 8; chunk++) {
            size_t col_base = chunk * 32;
            __m128i raw = _mm_loadu_si128((const __m128i *)(plane_bytes + chunk * 16));
            __m128i lo_nib = _mm_and_si128(raw, mask0f);
            __m128i hi_nib = _mm_and_si128(_mm_srli_epi16(raw, 4), mask0f);
            __m128i nib0 = _mm_unpacklo_epi8(lo_nib, hi_nib);
            __m128i nib1 = _mm_unpackhi_epi8(lo_nib, hi_nib);
            __m256i nibs = _mm256_inserti128_si256(_mm256_castsi128_si256(nib0), nib1, 1);

            __m256i lut_vals = _mm256_shuffle_epi8(lut256, nibs);
            __m256i rem_v = _mm256_loadu_si256((const __m256i *)(tmp_rem + col_base));
            __m256i hits_v = _mm256_and_si256(lut_vals, rem_v);
            uint32_t nz_mask = ~(uint32_t)_mm256_movemask_epi8(_mm256_cmpeq_epi8(hits_v, zero));

            if (nz_mask == 0) {
                continue;
            }
            any = 1;
            _mm256_storeu_si256((__m256i *)(tmp_rem + col_base), _mm256_xor_si256(rem_v, hits_v));

            uint8_t hit_buf[32];
            _mm256_storeu_si256((__m256i *)hit_buf, hits_v);
            while (nz_mask != 0) {
                uint32_t lane = (uint32_t)__builtin_ctz(nz_mask);
                nz_mask &= nz_mask - 1u;
                uint8_t h = hit_buf[lane];
                size_t col = col_base + lane;
                uint32_t ah = (uint32_t)h & active_mask;
                while (ah != 0) {
                    uint32_t m = (uint32_t)__builtin_ctz(ah);
                    ah &= ah - 1u;
                    if (tmp_left[m] == 0) {
                        return -1;
                    }
                    tmp_heights[m * 256 + col] = height;
                    tmp_left[m]--;
                }
            }
        }

        if (any && scan_heightmap_exhausted(tmp_left, count)) {
            break;
        }
    }

    memcpy(rem, tmp_rem, sizeof(tmp_rem));
    memcpy(heights, tmp_heights, sizeof(tmp_heights));
    memcpy(left, tmp_left, sizeof(tmp_left));
    return 0;
}

static inline int32_t scan_unpacked_section_heights(
        const int32_t *unpacked4096, const uint8_t *lut, uint16_t base, size_t count,
        uint8_t *rem, uint16_t *heights, uint16_t *left) {
    uint8_t tmp_rem[256];
    uint16_t tmp_heights[1792];
    uint16_t tmp_left[7];
    memcpy(tmp_rem, rem, sizeof(tmp_rem));
    memcpy(tmp_heights, heights, sizeof(tmp_heights));
    memcpy(tmp_left, left, sizeof(tmp_left));

    const uint32_t active_mask = (1u << count) - 1u;
    for (size_t p = 0; p < 16; p++) {
        size_t y = 15 - p;
        uint16_t height = (uint16_t)(base + y);
        const int32_t *plane = unpacked4096 + y * 256;
        int any = 0;
        for (size_t col = 0; col < 256; col++) {
            uint8_t r = tmp_rem[col];
            if (r == 0) continue;
            uint8_t h = (uint8_t)(lut[(uint32_t)plane[col]] & r);
            if (h != 0) {
                any = 1;
                tmp_rem[col] = (uint8_t)(r ^ h);
                uint32_t ah = (uint32_t)h & active_mask;
                while (ah != 0) {
                    uint32_t m = (uint32_t)__builtin_ctz(ah);
                    ah &= ah - 1u;
                    if (tmp_left[m] == 0) {
                        return -1;
                    }
                    tmp_heights[m * 256 + col] = height;
                    tmp_left[m]--;
                }
            }
        }
        if (any && scan_heightmap_exhausted(tmp_left, count)) {
            break;
        }
    }

    memcpy(rem, tmp_rem, sizeof(tmp_rem));
    memcpy(heights, tmp_heights, sizeof(tmp_heights));
    memcpy(left, tmp_left, sizeof(tmp_left));
    return 0;
}

static inline int32_t scan_u8_section_heights(
        const uint8_t *bytes4096, const uint8_t *lut, uint16_t base, size_t count,
        uint8_t *rem, uint16_t *heights, uint16_t *left) {
    uint8_t tmp_rem[256];
    uint16_t tmp_heights[1792];
    uint16_t tmp_left[7];
    memcpy(tmp_rem, rem, sizeof(tmp_rem));
    memcpy(tmp_heights, heights, sizeof(tmp_heights));
    memcpy(tmp_left, left, sizeof(tmp_left));

    const uint32_t active_mask = (1u << count) - 1u;
    for (size_t p = 0; p < 16; p++) {
        size_t y = 15 - p;
        uint16_t height = (uint16_t)(base + y);
        const uint8_t *plane = bytes4096 + y * 256;
        int any = 0;
        for (size_t col = 0; col < 256; col++) {
            uint8_t r = tmp_rem[col];
            if (r == 0) continue;
            uint8_t h = (uint8_t)(lut[plane[col]] & r);
            if (h != 0) {
                any = 1;
                tmp_rem[col] = (uint8_t)(r ^ h);
                uint32_t ah = (uint32_t)h & active_mask;
                while (ah != 0) {
                    uint32_t m = (uint32_t)__builtin_ctz(ah);
                    ah &= ah - 1u;
                    if (tmp_left[m] == 0) {
                        return -1;
                    }
                    tmp_heights[m * 256 + col] = height;
                    tmp_left[m]--;
                }
            }
        }
        if (any && scan_heightmap_exhausted(tmp_left, count)) {
            break;
        }
    }

    memcpy(rem, tmp_rem, sizeof(tmp_rem));
    memcpy(heights, tmp_heights, sizeof(tmp_heights));
    memcpy(left, tmp_left, sizeof(tmp_left));
    return 0;
}

/* ---- Shared Bulk Wire Codec helpers (64-bit bswap + Minecraft VarInt[]) ---- */

static inline void bswap64_bytes_scalar(const uint8_t *src, uint8_t *dst, size_t count_u64) {
    for (size_t i = 0; i < count_u64; i++) {
        uint64_t v;
        memcpy(&v, src + i * 8, 8);
        v = __builtin_bswap64(v);
        memcpy(dst + i * 8, &v, 8);
    }
}

__attribute__((target("avx2")))
static void bswap64_bytes_avx2(const uint8_t *src, uint8_t *dst, size_t count_u64) {
    const __m256i shuf = _mm256_setr_epi8(
            7, 6, 5, 4, 3, 2, 1, 0, 15, 14, 13, 12, 11, 10, 9, 8,
            7, 6, 5, 4, 3, 2, 1, 0, 15, 14, 13, 12, 11, 10, 9, 8);
    size_t i = 0;
    for (; i + 4 <= count_u64; i += 4) {
        __m256i v = _mm256_loadu_si256((const __m256i *)(src + i * 8));
        _mm256_storeu_si256((__m256i *)(dst + i * 8), _mm256_shuffle_epi8(v, shuf));
    }
    bswap64_bytes_scalar(src + i * 8, dst + i * 8, count_u64 - i);
}

static inline int64_t encode_varint_one(uint32_t v, uint8_t *dst, size_t pos, size_t dst_cap) {
    if (v < 0x80u) {
        if (pos + 1 > dst_cap) return -1;
        dst[pos] = (uint8_t)v;
        return (int64_t)(pos + 1);
    } else if (v < 0x4000u) {
        if (pos + 2 > dst_cap) return -1;
        dst[pos + 0] = (uint8_t)((v & 0x7Fu) | 0x80u);
        dst[pos + 1] = (uint8_t)(v >> 7);
        return (int64_t)(pos + 2);
    } else if (v < 0x200000u) {
        if (pos + 3 > dst_cap) return -1;
        dst[pos + 0] = (uint8_t)((v & 0x7Fu) | 0x80u);
        dst[pos + 1] = (uint8_t)(((v >> 7) & 0x7Fu) | 0x80u);
        dst[pos + 2] = (uint8_t)(v >> 14);
        return (int64_t)(pos + 3);
    } else if (v < 0x10000000u) {
        if (pos + 4 > dst_cap) return -1;
        dst[pos + 0] = (uint8_t)((v & 0x7Fu) | 0x80u);
        dst[pos + 1] = (uint8_t)(((v >> 7) & 0x7Fu) | 0x80u);
        dst[pos + 2] = (uint8_t)(((v >> 14) & 0x7Fu) | 0x80u);
        dst[pos + 3] = (uint8_t)(v >> 21);
        return (int64_t)(pos + 4);
    } else {
        if (pos + 5 > dst_cap) return -1;
        dst[pos + 0] = (uint8_t)((v & 0x7Fu) | 0x80u);
        dst[pos + 1] = (uint8_t)(((v >> 7) & 0x7Fu) | 0x80u);
        dst[pos + 2] = (uint8_t)(((v >> 14) & 0x7Fu) | 0x80u);
        dst[pos + 3] = (uint8_t)(((v >> 21) & 0x7Fu) | 0x80u);
        dst[pos + 4] = (uint8_t)(v >> 28);
        return (int64_t)(pos + 5);
    }
}

static inline int64_t encode_varint_slice_scalar(const int32_t *src, size_t count,
                                                 uint8_t *dst, size_t dst_cap) {
    size_t pos = 0;
    for (size_t i = 0; i < count; i++) {
        int64_t next = encode_varint_one((uint32_t)src[i], dst, pos, dst_cap);
        if (next < 0) return -1;
        pos = (size_t)next;
    }
    return (int64_t)pos;
}

__attribute__((target("avx2")))
static int64_t encode_varint_slice_avx2(const int32_t *src, size_t count,
                                        uint8_t *dst, size_t dst_cap) {
    const __m256i hi_mask = _mm256_set1_epi32((int)(~0x7Fu));
    const __m256i zero256 = _mm256_setzero_si256();
    const __m128i zero128 = _mm_setzero_si128();
    size_t pos = 0;
    size_t i = 0;

    while (i + 8 <= count) {
        if (pos + 8 <= dst_cap) {
            __m256i v = _mm256_loadu_si256((const __m256i *)(src + i));
            if (_mm256_testz_si256(v, hi_mask)) {
                __m256i p16 = _mm256_packus_epi32(v, zero256);
                __m256i p16_ord = _mm256_permute4x64_epi64(p16, _MM_SHUFFLE(3, 1, 2, 0));
                __m128i b8 = _mm_packus_epi16(_mm256_castsi256_si128(p16_ord), zero128);
                uint64_t packed = (uint64_t)_mm_cvtsi128_si64(b8);
                memcpy(dst + pos, &packed, 8);
                pos += 8;
                i += 8;
                continue;
            }
        }
        /* Encode this 8-element group in scalar before re-checking AVX2 */
        for (size_t k = 0; k < 8; k++) {
            int64_t next = encode_varint_one((uint32_t)src[i + k], dst, pos, dst_cap);
            if (next < 0) return -1;
            pos = (size_t)next;
        }
        i += 8;
    }
    for (; i < count; i++) {
        int64_t next = encode_varint_one((uint32_t)src[i], dst, pos, dst_cap);
        if (next < 0) return -1;
        pos = (size_t)next;
    }
    return (int64_t)pos;
}

static inline int64_t decode_varint_one(const uint8_t *src, size_t src_len,
                                        size_t pos, int32_t *out_val) {
    if (pos >= src_len) return -1;
    uint8_t b0 = src[pos];
    if ((b0 & 0x80u) == 0) {
        *out_val = (int32_t)b0;
        return (int64_t)(pos + 1);
    }
    uint32_t val = (uint32_t)(b0 & 0x7Fu);
    uint32_t shift = 7;
    pos++;
    for (;;) {
        if (pos >= src_len) return -1;
        uint8_t b = src[pos++];
        val |= ((uint32_t)(b & 0x7Fu)) << shift;
        if ((b & 0x80u) == 0) {
            *out_val = (int32_t)val;
            return (int64_t)pos;
        }
        shift += 7;
        if (shift >= 35) return -1;
    }
}

static inline int64_t decode_varint_slice_scalar(const uint8_t *src, size_t src_len,
                                                 int32_t *dst, size_t count) {
    size_t pos = 0;
    for (size_t i = 0; i < count; i++) {
        int64_t next = decode_varint_one(src, src_len, pos, &dst[i]);
        if (next < 0) return -1;
        pos = (size_t)next;
    }
    return (int64_t)pos;
}

__attribute__((target("avx2")))
static int64_t decode_varint_slice_avx2(const uint8_t *src, size_t src_len,
                                        int32_t *dst, size_t count) {
    size_t pos = 0;
    size_t i = 0;
    while (i + 8 <= count && pos + 8 <= src_len) {
        __m128i b8 = _mm_loadl_epi64((const __m128i *)(src + pos));
        if ((_mm_movemask_epi8(b8) & 0xFF) == 0) {
            _mm256_storeu_si256((__m256i *)(dst + i), _mm256_cvtepu8_epi32(b8));
            pos += 8;
            i += 8;
            continue;
        }
        size_t batch = count - i;
        if (batch > 4) batch = 4;
        for (size_t k = 0; k < batch; k++) {
            int64_t next = decode_varint_one(src, src_len, pos, &dst[i + k]);
            if (next < 0) return -1;
            pos = (size_t)next;
        }
        i += batch;
    }
    for (; i < count; i++) {
        int64_t next = decode_varint_one(src, src_len, pos, &dst[i]);
        if (next < 0) return -1;
        pos = (size_t)next;
    }
    return (int64_t)pos;
}

#endif
