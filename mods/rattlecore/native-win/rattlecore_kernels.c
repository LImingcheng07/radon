/*
 * RattleCore native x86-64 kernels (portable scalar + runtime-dispatched AVX2/BMI2).
 *
 * Every function implements the exact mathematical specification proved in Rattle/AnTT
 * (`rattle-nibble`, `rattle-pack`, `rattle-unpack`, `rattle-light-closest`) with
 * zero undefined behavior and runtime CPUID + XGETBV gating so older CPUs never fault.
 */

#include "rattlecore_kernels.h"
#include "rattlecore_simd.h"

#include <cpuid.h>
#include <stdatomic.h>
#include <string.h>

/* ---- Runtime AVX2 detection (safe on all x86-64 CPUs) ---- */

static uint64_t rc_xgetbv0(void) {
    uint32_t eax = 0, edx = 0;
    __asm__ volatile(".byte 0x0f, 0x01, 0xd0" : "=a"(eax), "=d"(edx) : "c"(0));
    return ((uint64_t)edx << 32) | eax;
}

static int32_t rc_detect_avx2_uncached(void) {
    unsigned int eax = 0, ebx = 0, ecx = 0, edx = 0;
    if (!__get_cpuid(0, &eax, &ebx, &ecx, &edx) || eax < 7) {
        return 0;
    }
    if (!__get_cpuid(1, &eax, &ebx, &ecx, &edx)) {
        return 0;
    }
    /* Check OSXSAVE (ECX bit 27) and AVX (ECX bit 28) */
    const unsigned int need_ecx1 = (1u << 27) | (1u << 28);
    if ((ecx & need_ecx1) != need_ecx1) {
        return 0;
    }
    /* Check OS enabled XMM (bit 1) + YMM (bit 2) state saving */
    if ((rc_xgetbv0() & 0x6ULL) != 0x6ULL) {
        return 0;
    }
    __cpuid_count(7, 0, eax, ebx, ecx, edx);
    const unsigned int need_ebx7 = (1u << 3) | (1u << 5) | (1u << 8); /* BMI1 | AVX2 | BMI2 */
    return (ebx & need_ebx7) == need_ebx7;
}

static _Atomic int32_t g_avx2_cached = -1;

int32_t rc_cpu_has_avx2(void) {
    int32_t v = atomic_load_explicit(&g_avx2_cached, memory_order_relaxed);
    if (v < 0) {
        v = rc_detect_avx2_uncached();
        atomic_store_explicit(&g_avx2_cached, v, memory_order_relaxed);
    }
    return v;
}

int32_t rc_backend_id(void) {
    return rc_cpu_has_avx2() ? RATTLECORE_BACKEND_WIN64_AVX2 : RATTLECORE_BACKEND_WIN64_SCALAR;
}

/* ---- SimpleBitStorage / PalettedContainer: unpack 4-bit ---- */

__attribute__((target("avx2")))
static void rc_unpack_u4_to_i32_avx2(const uint64_t *words, size_t full_words, int32_t *out) {
    const __m128i mask0f = _mm_set1_epi8(0x0F);
    const uint8_t *src = (const uint8_t *)words;
    size_t i = 0;
    /* Process 2 words (16 bytes -> 32 nibbles -> 32 int32s) per iteration */
    for (; i + 1 < full_words; i += 2) {
        __m128i raw = _mm_loadu_si128((const __m128i *)(src + i * 8));
        __m128i lo_nib = _mm_and_si128(raw, mask0f);
        __m128i hi_nib = _mm_and_si128(_mm_srli_epi16(raw, 4), mask0f);
        __m128i bytes0 = _mm_unpacklo_epi8(lo_nib, hi_nib); /* nibbles 0..15 */
        __m128i bytes1 = _mm_unpackhi_epi8(lo_nib, hi_nib); /* nibbles 16..31 */

        int32_t *dst = out + i * 16;
        _mm256_storeu_si256((__m256i *)(dst + 0),  _mm256_cvtepu8_epi32(bytes0));
        _mm256_storeu_si256((__m256i *)(dst + 8),  _mm256_cvtepu8_epi32(_mm_srli_si128(bytes0, 8)));
        _mm256_storeu_si256((__m256i *)(dst + 16), _mm256_cvtepu8_epi32(bytes1));
        _mm256_storeu_si256((__m256i *)(dst + 24), _mm256_cvtepu8_epi32(_mm_srli_si128(bytes1, 8)));
    }
    if (i < full_words) {
        uint64_t w = words[i];
        int32_t *dst = out + i * 16;
        for (int k = 0; k < 16; k++) {
            dst[k] = (int32_t)((w >> (k * 4)) & 0xFULL);
        }
    }
}

int32_t rc_unpack_u4_to_i32(const uint64_t *words, size_t word_len, int32_t *out, size_t out_len) {
    if (out_len == 0) return 0;
    if (!words || !out) return -1;
    size_t needed = (out_len + 15) / 16;
    if (word_len < needed) return -1;

    size_t full_words = out_len / 16;
    if (full_words > 0) {
        if (rc_cpu_has_avx2()) {
            rc_unpack_u4_to_i32_avx2(words, full_words, out);
        } else {
            for (size_t i = 0; i < full_words; i++) {
                uint64_t w = words[i];
                int32_t *dst = out + i * 16;
                for (int k = 0; k < 16; k++) {
                    dst[k] = (int32_t)((w >> (k * 4)) & 0xFULL);
                }
            }
        }
    }
    size_t rem = out_len - full_words * 16;
    if (rem > 0) {
        uint64_t w = words[full_words];
        int32_t *dst = out + full_words * 16;
        for (size_t k = 0; k < rem; k++) {
            dst[k] = (int32_t)((w >> (k * 4)) & 0xFULL);
        }
    }
    return 0;
}

/* ---- SimpleBitStorage / PalettedContainer: unpack 8-bit ---- */

__attribute__((target("avx2")))
static void rc_unpack_u8_to_i32_avx2(const uint64_t *words, size_t full_words, int32_t *out) {
    const uint8_t *src = (const uint8_t *)words;
    size_t i = 0;
    for (; i + 1 < full_words; i += 2) {
        __m128i raw = _mm_loadu_si128((const __m128i *)(src + i * 8));
        int32_t *dst = out + i * 8;
        _mm256_storeu_si256((__m256i *)(dst + 0), _mm256_cvtepu8_epi32(raw));
        _mm256_storeu_si256((__m256i *)(dst + 8), _mm256_cvtepu8_epi32(_mm_srli_si128(raw, 8)));
    }
    if (i < full_words) {
        __m128i raw = _mm_loadl_epi64((const __m128i *)(src + i * 8));
        _mm256_storeu_si256((__m256i *)(out + i * 8), _mm256_cvtepu8_epi32(raw));
    }
}

int32_t rc_unpack_u8_to_i32(const uint64_t *words, size_t word_len, int32_t *out, size_t out_len) {
    if (out_len == 0) return 0;
    if (!words || !out) return -1;
    size_t needed = (out_len + 7) / 8;
    if (word_len < needed) return -1;

    size_t full_words = out_len / 8;
    if (full_words > 0) {
        if (rc_cpu_has_avx2()) {
            rc_unpack_u8_to_i32_avx2(words, full_words, out);
        } else {
            for (size_t i = 0; i < full_words; i++) {
                uint64_t w = words[i];
                int32_t *dst = out + i * 8;
                for (int k = 0; k < 8; k++) {
                    dst[k] = (int32_t)((w >> (k * 8)) & 0xFFULL);
                }
            }
        }
    }
    size_t rem = out_len - full_words * 8;
    if (rem > 0) {
        uint64_t w = words[full_words];
        int32_t *dst = out + full_words * 8;
        for (size_t k = 0; k < rem; k++) {
            dst[k] = (int32_t)((w >> (k * 8)) & 0xFFULL);
        }
    }
    return 0;
}

/* ---- SimpleBitStorage generic unpack (exact Minecraft 1.21.1 SimpleBitStorage.unpack(int[])) ---- */

int32_t rc_unpack_generic_to_i32(const uint64_t *words, size_t word_len, int32_t bits,
                                 int32_t values_per_long, int32_t *out, size_t out_len) {
    if (out_len == 0) return 0;
    if (!words || !out || bits <= 0 || bits > 32 || values_per_long != 64 / bits) return -1;
    if (bits == 4 && values_per_long == 16) {
        return rc_unpack_u4_to_i32(words, word_len, out, out_len);
    }
    if (bits == 8 && values_per_long == 8) {
        return rc_unpack_u8_to_i32(words, word_len, out, out_len);
    }
    size_t vpl = (size_t)values_per_long;
    size_t needed = (out_len + vpl - 1) / vpl;
    if (word_len < needed) return -1;

    uint64_t mask = (bits == 32) ? 0xFFFFFFFFULL : ((1ULL << bits) - 1ULL);
    size_t first = 0;
    if (bits <= 8 && values_per_long == 64 / bits && rc_cpu_has_avx2()) {
        first = out_len / vpl;
        unpack_narrow_avx2(words, first, bits, vpl, out);
    }
    size_t idx = first * vpl;
    for (size_t w_idx = first; w_idx < needed; w_idx++) {
        uint64_t w = words[w_idx];
        size_t count = out_len - idx;
        if (count > vpl) count = vpl;
        for (size_t k = 0; k < count; k++) {
            out[idx++] = (int32_t)(w & mask);
            w >>= bits;
        }
    }
    return 0;
}

/* ---- SimpleBitStorage / PalettedContainer: pack 4-bit & 8-bit (rattle-pack specs) ---- */

__attribute__((target("avx2")))
static void rc_pack_i32_to_u4_avx2(const int32_t *src, size_t full_words, uint64_t *words) {
    const __m256i mask0f = _mm256_set1_epi32(0x0F);
    const __m128i pack_shuf = _mm_setr_epi8(0, 4, 8, 12, 1, 5, 9, 13, -1, -1, -1, -1, -1, -1, -1, -1);
    for (size_t i = 0; i < full_words; i++) {
        const int32_t *p = src + i * 16;
        __m256i v0 = _mm256_and_si256(_mm256_loadu_si256((const __m256i *)(p + 0)), mask0f);
        __m256i v1 = _mm256_and_si256(_mm256_loadu_si256((const __m256i *)(p + 8)), mask0f);
        /* Pack 16x i32 (values 0..15) down to 16x u8 in order */
        __m256i p16 = _mm256_packus_epi32(v0, v1); /* [0..3, 8..11 | 4..7, 12..15] */
        __m256i p16_ord = _mm256_permute4x64_epi64(p16, _MM_SHUFFLE(3, 1, 2, 0)); /* [0..7 | 8..15] */
        __m128i lo8 = _mm256_castsi256_si128(p16_ord);
        __m128i hi8 = _mm256_extracti128_si256(p16_ord, 1);
        __m128i b16 = _mm_packus_epi16(lo8, hi8); /* 16 bytes: nibbles 0..15 */
        /* Combine adjacent pairs (even | (odd << 4)) into 8 bytes */
        __m128i even = _mm_and_si128(b16, _mm_set1_epi16(0x00FF));
        __m128i odd  = _mm_slli_epi16(_mm_srli_epi16(b16, 8), 4);
        __m128i pairs16 = _mm_or_si128(even, odd); /* 8 lanes in low byte of each epi16 */
        __m128i packed8 = _mm_packus_epi16(pairs16, _mm_setzero_si128());
        (void)pack_shuf;
        uint64_t word = (uint64_t)_mm_cvtsi128_si64(packed8);
        words[i] = word;
    }
}

int32_t rc_pack_i32_to_u4(const int32_t *src, size_t src_len, uint64_t *words, size_t word_len) {
    if (src_len == 0) return 0;
    if (!src || !words) return -1;
    size_t needed = (src_len + 15) / 16;
    if (word_len < needed) return -1;

    size_t full_words = src_len / 16;
    if (full_words > 0) {
        if (rc_cpu_has_avx2()) {
            rc_pack_i32_to_u4_avx2(src, full_words, words);
        } else {
            for (size_t i = 0; i < full_words; i++) {
                uint64_t w = 0;
                const int32_t *p = src + i * 16;
                for (int k = 0; k < 16; k++) {
                    w |= ((uint64_t)((uint32_t)p[k] & 0xFu)) << (k * 4);
                }
                words[i] = w;
            }
        }
    }
    size_t rem = src_len - full_words * 16;
    if (rem > 0) {
        uint64_t w = 0;
        const int32_t *p = src + full_words * 16;
        for (size_t k = 0; k < rem; k++) {
            w |= ((uint64_t)((uint32_t)p[k] & 0xFu)) << (k * 4);
        }
        words[full_words] = w;
    }
    return 0;
}

__attribute__((target("avx2")))
static void rc_pack_i32_to_u8_avx2(const int32_t *src, size_t full_words, uint64_t *words) {
    const __m256i maskff = _mm256_set1_epi32(0xFF);
    for (size_t i = 0; i < full_words; i++) {
        __m256i v = _mm256_and_si256(_mm256_loadu_si256((const __m256i *)(src + i * 8)), maskff);
        __m256i p16 = _mm256_packus_epi32(v, _mm256_setzero_si256());
        __m256i p16_ord = _mm256_permute4x64_epi64(p16, _MM_SHUFFLE(3, 1, 2, 0));
        __m128i lo = _mm256_castsi256_si128(p16_ord);
        __m128i b8 = _mm_packus_epi16(lo, _mm_setzero_si128());
        words[i] = (uint64_t)_mm_cvtsi128_si64(b8);
    }
}

int32_t rc_pack_i32_to_u8(const int32_t *src, size_t src_len, uint64_t *words, size_t word_len) {
    if (src_len == 0) return 0;
    if (!src || !words) return -1;
    size_t needed = (src_len + 7) / 8;
    if (word_len < needed) return -1;

    size_t full_words = src_len / 8;
    if (full_words > 0) {
        if (rc_cpu_has_avx2()) {
            rc_pack_i32_to_u8_avx2(src, full_words, words);
        } else {
            for (size_t i = 0; i < full_words; i++) {
                uint64_t w = 0;
                const int32_t *p = src + i * 8;
                for (int k = 0; k < 8; k++) {
                    w |= ((uint64_t)((uint32_t)p[k] & 0xFFu)) << (k * 8);
                }
                words[i] = w;
            }
        }
    }
    size_t rem = src_len - full_words * 8;
    if (rem > 0) {
        uint64_t w = 0;
        const int32_t *p = src + full_words * 8;
        for (size_t k = 0; k < rem; k++) {
            w |= ((uint64_t)((uint32_t)p[k] & 0xFFu)) << (k * 8);
        }
        words[full_words] = w;
    }
    return 0;
}

int32_t rc_pack_generic_from_i32(const int32_t *src, size_t src_len, int32_t bits,
                                 int32_t values_per_long, uint64_t *words, size_t word_len) {
    if (src_len == 0) return 0;
    if (!src || !words || bits <= 0 || bits > 32 || values_per_long != 64 / bits) return -1;
    if (bits == 4 && values_per_long == 16) {
        return rc_pack_i32_to_u4(src, src_len, words, word_len);
    }
    if (bits == 8 && values_per_long == 8) {
        return rc_pack_i32_to_u8(src, src_len, words, word_len);
    }
    size_t vpl = (size_t)values_per_long;
    size_t needed = (src_len + vpl - 1) / vpl;
    if (word_len < needed) return -1;

    uint64_t mask = (bits == 32) ? 0xFFFFFFFFULL : ((1ULL << bits) - 1ULL);
    size_t idx = 0;
    for (size_t w_idx = 0; w_idx < needed; w_idx++) {
        size_t take = src_len - idx;
        if (take > vpl) take = vpl;
        uint64_t w = 0;
        for (size_t k = take; k > 0; k--) {
            w = (w << bits) | ((uint64_t)(uint32_t)src[idx + k - 1] & mask);
        }
        words[w_idx] = w;
        idx += take;
    }
    return 0;
}

/* ---- remap_u4_words & count_u4_mask (rattle-pack specs) ---- */

__attribute__((target("avx2")))
static void rc_remap_u4_words_avx2(const uint64_t *words, size_t word_len, const uint8_t remap16[16], uint64_t *out) {
    __m128i lut128 = _mm_and_si128(_mm_loadu_si128((const __m128i *)remap16), _mm_set1_epi8(0x0F));
    __m256i lut_lo = _mm256_broadcastsi128_si256(lut128);
    __m256i lut_hi = _mm256_slli_epi16(lut_lo, 4);
    __m256i mask0f = _mm256_set1_epi8(0x0F);

    size_t i = 0;
    for (; i + 4 <= word_len; i += 4) {
        __m256i v = _mm256_loadu_si256((const __m256i *)(words + i));
        __m256i lo = _mm256_and_si256(v, mask0f);
        __m256i hi = _mm256_and_si256(_mm256_srli_epi16(v, 4), mask0f);
        __m256i res = _mm256_or_si256(_mm256_shuffle_epi8(lut_lo, lo), _mm256_shuffle_epi8(lut_hi, hi));
        _mm256_storeu_si256((__m256i *)(out + i), res);
    }
    for (; i < word_len; i++) {
        uint64_t w = words[i], r = 0;
        for (int k = 0; k < 16; k++) {
            uint8_t nib = (uint8_t)((w >> (k * 4)) & 0xFULL);
            r |= ((uint64_t)(remap16[nib] & 0x0Fu)) << (k * 4);
        }
        out[i] = r;
    }
}

int32_t rc_remap_u4_words(const uint64_t *words, size_t word_len, const uint8_t remap16[16], uint64_t *out) {
    if (word_len == 0) return 0;
    if (!words || !remap16 || !out) return -1;
    if (rc_cpu_has_avx2()) {
        rc_remap_u4_words_avx2(words, word_len, remap16, out);
    } else {
        for (size_t i = 0; i < word_len; i++) {
            uint64_t w = words[i], r = 0;
            for (int k = 0; k < 16; k++) {
                uint8_t nib = (uint8_t)((w >> (k * 4)) & 0xFULL);
                r |= ((uint64_t)(remap16[nib] & 0x0Fu)) << (k * 4);
            }
            out[i] = r;
        }
    }
    return 0;
}

__attribute__((target("avx2")))
static uint64_t rc_count_u4_mask_avx2(const uint64_t *words, size_t word_len, const uint8_t mask16[16]) {
    uint8_t norm[16];
    for (int j = 0; j < 16; j++) norm[j] = mask16[j] ? 1 : 0;
    __m256i lut = _mm256_broadcastsi128_si256(_mm_loadu_si128((const __m128i *)norm));
    __m256i mask0f = _mm256_set1_epi8(0x0F);
    __m256i zero = _mm256_setzero_si256();
    __m256i acc = _mm256_setzero_si256();

    size_t i = 0;
    for (; i + 4 <= word_len; i += 4) {
        __m256i v = _mm256_loadu_si256((const __m256i *)(words + i));
        __m256i lo = _mm256_and_si256(v, mask0f);
        __m256i hi = _mm256_and_si256(_mm256_srli_epi16(v, 4), mask0f);
        __m256i hits = _mm256_add_epi8(_mm256_shuffle_epi8(lut, lo), _mm256_shuffle_epi8(lut, hi));
        acc = _mm256_add_epi64(acc, _mm256_sad_epu8(hits, zero));
    }
    uint64_t lanes[4];
    _mm256_storeu_si256((__m256i *)lanes, acc);
    uint64_t total = lanes[0] + lanes[1] + lanes[2] + lanes[3];
    for (; i < word_len; i++) {
        uint64_t w = words[i];
        for (int k = 0; k < 16; k++) {
            total += norm[(w >> (k * 4)) & 0xFULL];
        }
    }
    return total;
}

uint32_t rc_count_u4_mask(const uint64_t *words, size_t word_len, const uint8_t mask16[16]) {
    if (!words || !mask16 || word_len == 0) return 0;
    uint64_t total = 0;
    if (rc_cpu_has_avx2()) {
        total = rc_count_u4_mask_avx2(words, word_len, mask16);
    } else {
        for (size_t i = 0; i < word_len; i++) {
            uint64_t w = words[i];
            for (int k = 0; k < 16; k++) {
                if (mask16[(w >> (k * 4)) & 0xFULL]) total++;
            }
        }
    }
    return total > UINT32_MAX ? UINT32_MAX : (uint32_t)total;
}

/* ---- Palette ID frequency histogram for Minecraft PalettedContainer.count (bits 1..8) ---- */

int32_t rc_histogram_bits(const uint64_t *words, size_t word_len, int32_t bits,
                          int32_t values_per_long, size_t count, int32_t *bins, size_t bins_len) {
    if (bits <= 0 || bits > 8 || values_per_long != 64 / bits || !bins) return -1;
    size_t num_bins = (size_t)1u << bits;
    if (bins_len < num_bins) return -1;
    memset(bins, 0, num_bins * sizeof(int32_t));
    if (count == 0) return 0;
    if (!words) return -1;

    size_t vpl = (size_t)values_per_long;
    size_t needed = (count + vpl - 1) / vpl;
    if (word_len < needed) return -1;

    if (bits == 4 && values_per_long == 16) {
        int32_t b0[16] = {0}, b1[16] = {0}, b2[16] = {0}, b3[16] = {0};
        size_t full_words = count / 16;
        for (size_t i = 0; i < full_words; i++) {
            uint64_t w = words[i];
            b0[(w >>  0) & 0xF]++; b1[(w >>  4) & 0xF]++; b2[(w >>  8) & 0xF]++; b3[(w >> 12) & 0xF]++;
            b0[(w >> 16) & 0xF]++; b1[(w >> 20) & 0xF]++; b2[(w >> 24) & 0xF]++; b3[(w >> 28) & 0xF]++;
            b0[(w >> 32) & 0xF]++; b1[(w >> 36) & 0xF]++; b2[(w >> 40) & 0xF]++; b3[(w >> 44) & 0xF]++;
            b0[(w >> 48) & 0xF]++; b1[(w >> 52) & 0xF]++; b2[(w >> 56) & 0xF]++; b3[(w >> 60) & 0xF]++;
        }
        for (int j = 0; j < 16; j++) {
            bins[j] = b0[j] + b1[j] + b2[j] + b3[j];
        }
        size_t rem = count - full_words * 16;
        if (rem > 0) {
            uint64_t w = words[full_words];
            for (size_t k = 0; k < rem; k++) {
                bins[(w >> (k * 4)) & 0xF]++;
            }
        }
        return 0;
    }

    if (bits == 8 && values_per_long == 8) {
        const uint8_t *bytes = (const uint8_t *)words;
        size_t i = 0;
        for (; i + 4 <= count; i += 4) {
            bins[bytes[i + 0]]++;
            bins[bytes[i + 1]]++;
            bins[bytes[i + 2]]++;
            bins[bytes[i + 3]]++;
        }
        for (; i < count; i++) {
            bins[bytes[i]]++;
        }
        return 0;
    }

    uint64_t mask = (1ULL << bits) - 1ULL;
    size_t idx = 0;
    for (size_t w_idx = 0; w_idx < needed; w_idx++) {
        uint64_t w = words[w_idx];
        size_t take = count - idx;
        if (take > vpl) take = vpl;
        for (size_t k = 0; k < take; k++) {
            bins[w & mask]++;
            w >>= bits;
            idx++;
        }
    }
    return 0;
}

/* ---- Lighting / Nibble kernels (rattle-nibble specs) ---- */

__attribute__((target("avx2")))
static void rc_merge_nibble_layers_avx2(const uint8_t *sky, const uint8_t *block, uint8_t *out) {
    const __m256i mask0f = _mm256_set1_epi8(0x0F);
    const __m256i maskf0 = _mm256_set1_epi8((char)0xF0);
    for (size_t i = 0; i < 2048; i += 32) {
        __m256i s = _mm256_loadu_si256((const __m256i *)(sky + i));
        __m256i b = _mm256_loadu_si256((const __m256i *)(block + i));
        /* even[j] = ((s[j] & 0x0F) << 4) | (b[j] & 0x0F) */
        __m256i even = _mm256_or_si256(_mm256_slli_epi16(_mm256_and_si256(s, mask0f), 4),
                                       _mm256_and_si256(b, mask0f));
        /* odd[j]  = (s[j] & 0xF0) | ((b[j] >> 4) & 0x0F) */
        __m256i odd  = _mm256_or_si256(_mm256_and_si256(s, maskf0),
                                       _mm256_and_si256(_mm256_srli_epi16(b, 4), mask0f));
        /* Interleave even & odd across 128-bit lanes and fix lane order */
        __m256i il_lo = _mm256_unpacklo_epi8(even, odd);
        __m256i il_hi = _mm256_unpackhi_epi8(even, odd);
        __m256i out0  = _mm256_permute2x128_si256(il_lo, il_hi, 0x20);
        __m256i out1  = _mm256_permute2x128_si256(il_lo, il_hi, 0x31);
        _mm256_storeu_si256((__m256i *)(out + i * 2),      out0);
        _mm256_storeu_si256((__m256i *)(out + i * 2 + 32), out1);
    }
}

int32_t rc_merge_nibble_layers(const uint8_t *sky, size_t sky_len,
                               const uint8_t *block, size_t block_len,
                               uint8_t *out, size_t out_len) {
    if (!sky || !block || !out || sky_len != 2048 || block_len != 2048 || out_len != 4096) {
        return -1;
    }
    if (rc_cpu_has_avx2()) {
        rc_merge_nibble_layers_avx2(sky, block, out);
    } else {
        for (size_t i = 0; i < 2048; i++) {
            uint8_t s = sky[i], b = block[i];
            out[2 * i]     = (uint8_t)(((s & 0x0Fu) << 4) | (b & 0x0Fu));
            out[2 * i + 1] = (uint8_t)((s & 0xF0u) | ((b >> 4) & 0x0Fu));
        }
    }
    return 0;
}

__attribute__((target("avx2")))
static void rc_pack_nibbles_from_u8_rows_avx2(const uint8_t *light, uint32_t shift, uint64_t *out_rows) {
    const __m128i mask0f = _mm_set1_epi8(0x0F);
    const __m128i shuf_even = _mm_setr_epi8(0, 2, 4, 6, 8, 10, 12, 14, -1, -1, -1, -1, -1, -1, -1, -1);
    const __m128i shuf_odd  = _mm_setr_epi8(1, 3, 5, 7, 9, 11, 13, 15, -1, -1, -1, -1, -1, -1, -1, -1);
    const __m128i shift_cnt = _mm_cvtsi32_si128((int)shift);

    for (size_t r = 0; r < 256; r++) {
        __m128i raw = _mm_loadu_si128((const __m128i *)(light + r * 16));
        /* Shift right by `shift` (< 8) on bytes via 16-bit shift + mask */
        __m128i even16 = _mm_and_si128(raw, _mm_set1_epi16(0x00FF));
        __m128i odd16  = _mm_srli_epi16(raw, 8);
        __m128i n_even = _mm_and_si128(_mm_srl_epi16(even16, shift_cnt), mask0f);
        __m128i n_odd  = _mm_and_si128(_mm_srl_epi16(odd16, shift_cnt), mask0f);
        __m128i combined16 = _mm_or_si128(n_even, _mm_slli_epi16(n_odd, 4));
        __m128i packed8 = _mm_packus_epi16(combined16, _mm_setzero_si128());
        (void)shuf_even;
        (void)shuf_odd;
        out_rows[r] = (uint64_t)_mm_cvtsi128_si64(packed8);
    }
}

int32_t rc_pack_nibbles_from_u8_rows(const uint8_t *light, size_t light_len,
                                     uint32_t shift, uint64_t *out_rows, size_t out_rows_len) {
    if (!light || !out_rows || light_len != 4096 || shift >= 8 || out_rows_len < 256) {
        return -1;
    }
    if (rc_cpu_has_avx2()) {
        rc_pack_nibbles_from_u8_rows_avx2(light, shift, out_rows);
    } else {
        for (size_t r = 0; r < 256; r++) {
            uint64_t row = 0;
            const uint8_t *p = light + r * 16;
            for (int k = 0; k < 16; k++) {
                uint64_t nib = ((uint64_t)(p[k] >> shift)) & 0xFULL;
                row |= nib << (k * 4);
            }
            out_rows[r] = row;
        }
    }
    return 0;
}

int32_t rc_unpack_nibble_rows_to_u8(const uint64_t *rows, size_t rows_len,
                                    const uint8_t *init, size_t len,
                                    uint32_t shift, uint8_t rest, int32_t use_or,
                                    uint8_t *out) {
    if (shift >= 8) return -1;
    if (len == 0) return 0;
    if (!rows || !init || !out) return -1;
    size_t needed = (len + 15) / 16;
    if (rows_len < needed) return -1;

    for (size_t i = 0; i < len; i++) {
        uint64_t row = rows[i >> 4];
        uint32_t nib = (uint32_t)((row >> ((i & 15) * 4)) & 0xFULL);
        uint8_t v = (uint8_t)(((nib << shift) & 0xFFu) | rest);
        out[i] = use_or ? (uint8_t)(init[i] | v) : v;
    }
    return 0;
}

__attribute__((target("avx2")))
static int32_t rc_bytes_all_zero_avx2(const uint8_t *data, size_t len) {
    size_t i = 0;
    for (; i + 32 <= len; i += 32) {
        __m256i v = _mm256_loadu_si256((const __m256i *)(data + i));
        if (!_mm256_testz_si256(v, v)) {
            return 0;
        }
    }
    for (; i < len; i++) {
        if (data[i] != 0) return 0;
    }
    return 1;
}

int32_t rc_bytes_all_zero(const uint8_t *data, size_t len) {
    if (len == 0) return 1;
    if (!data) return 1;
    if (rc_cpu_has_avx2()) {
        return rc_bytes_all_zero_avx2(data, len);
    }
    for (size_t i = 0; i < len; i++) {
        if (data[i] != 0) return 0;
    }
    return 1;
}

int32_t rc_bytes_all_eq(const uint8_t *data, size_t len, uint8_t target) {
    if (len == 0) return 1;
    if (!data) return 0;
    if (rc_cpu_has_avx2()) return bytes_all_eq_avx2(data, len, target);
    return bytes_all_eq_scalar(data, len, target);
}

__attribute__((target("avx2")))
static void rc_or_byte_slice_avx2(const uint8_t *xs, size_t len, uint8_t mask, uint8_t *out) {
    __m256i m = _mm256_set1_epi8((char)mask);
    size_t i = 0;
    for (; i + 32 <= len; i += 32) {
        __m256i v = _mm256_loadu_si256((const __m256i *)(xs + i));
        _mm256_storeu_si256((__m256i *)(out + i), _mm256_or_si256(v, m));
    }
    for (; i < len; i++) {
        out[i] = (uint8_t)(xs[i] | mask);
    }
}

int32_t rc_or_byte_slice(const uint8_t *xs, size_t len, uint8_t mask, uint8_t *out) {
    if (len == 0) return 0;
    if (!xs || !out) return -1;
    if (rc_cpu_has_avx2()) {
        rc_or_byte_slice_avx2(xs, len, mask, out);
    } else {
        for (size_t i = 0; i < len; i++) {
            out[i] = (uint8_t)(xs[i] | mask);
        }
    }
    return 0;
}

/* ---- Biome Closest-4 kernels (rattle-light-closest specs) ---- */

int32_t rc_horizontal_sq_12_i32(const uint32_t *xs, const uint32_t *zs, uint32_t x, uint32_t z, uint32_t *out12) {
    if (!xs || !zs || !out12) return -1;
    for (int i = 0; i < 12; i++) {
        uint32_t dx = xs[i] - x;
        uint32_t dz = zs[i] - z;
        out12[i] = (uint32_t)(dx * dx + dz * dz);
    }
    return 0;
}

int32_t rc_closest4_12_i32(const uint32_t *ys, const uint32_t *hs, uint32_t y, uint64_t *out4) {
    if (!ys || !hs || !out4) return -1;
    uint64_t best[4] = { UINT64_MAX, UINT64_MAX, UINT64_MAX, UINT64_MAX };
    for (uint32_t i = 0; i < 12; i++) {
        uint32_t dy = ys[i] - y;
        uint32_t dist = (uint32_t)(hs[i] + dy * dy);
        uint32_t biased = dist ^ 0x80000000u;
        uint64_t key = (((uint64_t)biased) << 4) | (uint64_t)i;
        if (key < best[3]) {
            best[3] = key;
            if (best[3] < best[2]) { uint64_t t = best[2]; best[2] = best[3]; best[3] = t; }
            if (best[2] < best[1]) { uint64_t t = best[1]; best[1] = best[2]; best[2] = t; }
            if (best[1] < best[0]) { uint64_t t = best[0]; best[0] = best[1]; best[1] = t; }
        }
    }
    out4[0] = best[0];
    out4[1] = best[1];
    out4[2] = best[2];
    out4[3] = best[3];
    return 0;
}

/* ---- Heightmap priming kernels (rattle-unpack::scan_u4_section_heights parity) ---- */

int32_t rc_scan_u4_section_heights(
        const uint64_t *words, size_t words_len,
        const uint8_t *lut, size_t lut_len,
        uint16_t base, size_t count,
        uint8_t *rem, size_t rem_len,
        uint16_t *heights, size_t heights_len,
        uint16_t *left, size_t left_len) {
    if (!words || !lut || !rem || !heights || !left) return -1;
    if (words_len != 256 || lut_len != 16 || count > 7 ||
        rem_len != 256 || heights_len != 1792 || left_len != 7) {
        return -1;
    }
    if (count == 0) return 0;
    if (base > 65520) return -1;

    if (rc_cpu_has_avx2()) {
        return scan_u4_section_heights_avx2(words, lut, base, count, rem, heights, left);
    }
    return scan_u4_section_heights_scalar(words, lut, base, count, rem, heights, left);
}

int32_t rc_scan_bits_section_heights(
        const uint64_t *words, size_t words_len,
        int32_t bits, int32_t values_per_long,
        const uint8_t *lut, size_t lut_len,
        uint16_t base, size_t count,
        uint8_t *rem, size_t rem_len,
        uint16_t *heights, size_t heights_len,
        uint16_t *left, size_t left_len) {
    if (!words || !lut || !rem || !heights || !left) return -1;
    if (bits < 1 || bits > 8 || values_per_long != 64 / bits) return -1;
    if (lut_len != ((size_t)1u << bits) || count > 7 ||
        rem_len != 256 || heights_len != 1792 || left_len != 7) {
        return -1;
    }
    size_t vpl = (size_t)values_per_long;
    size_t needed = (4096 + vpl - 1) / vpl;
    if (words_len < needed) return -1;
    if (count == 0) return 0;
    if (base > 65520) return -1;

    if (bits == 4 && words_len == 256) {
        return rc_scan_u4_section_heights(words, words_len, lut, lut_len, base, count,
                                          rem, rem_len, heights, heights_len, left, left_len);
    }
    if (bits == 8) {
        return scan_u8_section_heights((const uint8_t *)words, lut, base, count, rem, heights, left);
    }
    int32_t unpacked[4096];
    if (rc_unpack_generic_to_i32(words, words_len, bits, values_per_long, unpacked, 4096) != 0) {
        return -1;
    }
    return scan_unpacked_section_heights(unpacked, lut, base, count, rem, heights, left);
}

/* ---- Bulk Minecraft Wire Codec kernels ---- */

int32_t rc_bswap_longs_to_bytes(const uint64_t *src, size_t count, uint8_t *dst) {
    if (count == 0) return 0;
    if (!src || !dst) return -1;
    if (rc_cpu_has_avx2()) {
        bswap64_bytes_avx2((const uint8_t *)src, dst, count);
    } else {
        bswap64_bytes_scalar((const uint8_t *)src, dst, count);
    }
    return 0;
}

int32_t rc_bswap_bytes_to_longs(const uint8_t *src, size_t count, uint64_t *dst) {
    if (count == 0) return 0;
    if (!src || !dst) return -1;
    if (rc_cpu_has_avx2()) {
        bswap64_bytes_avx2(src, (uint8_t *)dst, count);
    } else {
        bswap64_bytes_scalar(src, (uint8_t *)dst, count);
    }
    return 0;
}

int64_t rc_encode_varint_slice(const int32_t *src, size_t count, uint8_t *dst, size_t dst_cap) {
    if (count == 0) return 0;
    if (!src || !dst || dst_cap < count) return -1;
    if (rc_cpu_has_avx2()) {
        return encode_varint_slice_avx2(src, count, dst, dst_cap);
    }
    return encode_varint_slice_scalar(src, count, dst, dst_cap);
}

int64_t rc_decode_varint_slice(const uint8_t *src, size_t src_len, int32_t *dst, size_t count) {
    if (count == 0) return 0;
    if (!src || !dst || src_len < count) return -1;
    if (rc_cpu_has_avx2()) {
        return decode_varint_slice_avx2(src, src_len, dst, count);
    }
    return decode_varint_slice_scalar(src, src_len, dst, count);
}
