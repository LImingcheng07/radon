#ifndef RATTLECORE_SIMD_H
#define RATTLECORE_SIMD_H

#include <immintrin.h>
#include <stddef.h>
#include <stdint.h>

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

#endif
