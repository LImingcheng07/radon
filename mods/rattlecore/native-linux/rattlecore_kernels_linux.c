/*
 * Linux x86-64 RattleCore native backend.
 *
 * Dynamically loads the Rattle PROVED (Axioms: none) -O3 shared libraries from the
 * same extraction directory as librattlecore_native.so, gates them behind runtime
 * CPUID+XGETBV (AVX, AVX2, BMI1 and BMI2, including MULX/SHRX),
 * verifies every library's *_is_proved() flag, and falls back to bit-exact portable
 * C / AVX2 routines for kernels not yet present or on pre-AVX2 CPUs.
 */

#define _GNU_SOURCE
#include "../native-win/rattlecore_kernels.h"
#include "../native-win/rattlecore_simd.h"

#include <cpuid.h>
#include <dlfcn.h>
#include <limits.h>
#include <pthread.h>
#include <stdbool.h>
#include <stdio.h>
#include <string.h>

/* ---- Rattle C ABI structs (matching rattle-litewait export wrapper/src/lib.rt) ---- */

typedef struct { uint32_t status; size_t value_len; } rl_status_len_t;
typedef struct { uint32_t status; uint32_t value; } rl_status_u32_t;
typedef struct { uint32_t status; uint64_t a; uint64_t b; uint64_t c; uint64_t d; } rl_closest4_t;
typedef struct {
    uint32_t status;
    size_t value_rem_len;
    size_t value_heights_len;
    size_t value_left_len;
} rl_scan_section_heights_t;
typedef struct {
    uint32_t status;
    size_t value_values_len;
    size_t value_consumed;
} rl_decode_varint_t;

typedef bool (*fn_is_proved_t)(void);
typedef rl_status_len_t (*fn_merge_layers_t)(const uint8_t *, size_t, const uint8_t *, size_t, uint8_t *, size_t);
typedef rl_status_len_t (*fn_pack_nibbles_t)(const uint8_t *, size_t, uint32_t, uint64_t *, size_t);
typedef rl_status_len_t (*fn_unpack_nibbles_t)(const uint64_t *, size_t, const uint8_t *, size_t, uint32_t, uint8_t, bool, uint8_t *, size_t);

typedef rl_status_len_t (*fn_pack_u32_u4_t)(const uint32_t *, size_t, uint64_t *, size_t);
typedef rl_status_len_t (*fn_pack_u32_u8_t)(const uint32_t *, size_t, uint64_t *, size_t);
typedef rl_status_len_t (*fn_remap_u4_t)(const uint64_t *, size_t, const uint8_t *, size_t, uint64_t *, size_t);
typedef rl_status_u32_t (*fn_count_u4_t)(const uint64_t *, size_t, const uint8_t *, size_t);

typedef rl_status_len_t (*fn_or_slice_t)(const uint8_t *, size_t, uint8_t, uint8_t *, size_t);
typedef rl_status_len_t (*fn_horiz_sq12_t)(const uint32_t *, size_t, const uint32_t *, size_t, uint32_t, uint32_t, uint32_t *, size_t);
typedef rl_closest4_t   (*fn_closest4_t)(const uint32_t *, size_t, const uint32_t *, size_t, uint32_t);

typedef rl_status_len_t (*fn_unpack_u4_u32_t)(const uint64_t *, size_t, size_t, uint32_t *, size_t);
typedef rl_status_len_t (*fn_unpack_u8_u32_t)(const uint64_t *, size_t, size_t, uint32_t *, size_t);
typedef rl_scan_section_heights_t (*fn_scan_u4_section_heights_t)(
        const uint64_t *, size_t, const uint8_t *, size_t, uint16_t, size_t,
        const uint8_t *, size_t, const uint16_t *, size_t, const uint16_t *, size_t,
        uint8_t *, size_t, uint16_t *, size_t, uint16_t *, size_t);
typedef rl_status_len_t (*fn_hist_t)(const uint64_t *, size_t, size_t, uint32_t *, size_t);
typedef bool (*fn_bytes_zero_t)(const uint8_t *, size_t);
typedef bool (*fn_bytes_eq_t)(const uint8_t *, size_t, uint8_t);
typedef rl_status_len_t (*fn_unpack_bits_t)(const uint64_t *, size_t, uint32_t, size_t, size_t, uint32_t *, size_t);
typedef rl_status_len_t (*fn_pack_bits_t)(const uint32_t *, size_t, uint32_t, size_t, uint64_t *, size_t);
typedef rl_status_len_t (*fn_bswap_u64_slice_t)(const uint64_t *, size_t, uint64_t *, size_t);
typedef rl_status_len_t (*fn_encode_varint_slice_t)(const uint32_t *, size_t, uint8_t *, size_t);
typedef rl_decode_varint_t (*fn_decode_varint_slice_t)(const uint8_t *, size_t, size_t, uint32_t *, size_t);

static pthread_once_t g_init_once = PTHREAD_ONCE_INIT;
static int32_t g_avx2 = 0;
static int32_t g_rattle_active = 0;

static fn_merge_layers_t  g_rl_merge_layers = NULL;
static fn_pack_nibbles_t  g_rl_pack_nibbles = NULL;
static fn_unpack_nibbles_t g_rl_unpack_nibbles = NULL;
static fn_pack_u32_u4_t   g_rl_pack_u4 = NULL;
static fn_pack_u32_u8_t   g_rl_pack_u8 = NULL;
static fn_remap_u4_t      g_rl_remap_u4 = NULL;
static fn_count_u4_t      g_rl_count_u4 = NULL;
static fn_or_slice_t      g_rl_or_slice = NULL;
static fn_horiz_sq12_t    g_rl_horiz_sq12 = NULL;
static fn_closest4_t      g_rl_closest4 = NULL;
static fn_unpack_u4_u32_t g_rl_unpack_u4 = NULL;
static fn_unpack_u8_u32_t g_rl_unpack_u8 = NULL;
static fn_scan_u4_section_heights_t g_rl_scan_u4_section_heights = NULL;
static fn_hist_t          g_rl_hist_u4 = NULL;
static fn_hist_t          g_rl_hist_u8 = NULL;
static fn_bytes_zero_t    g_rl_bytes_all_zero = NULL;
static fn_bytes_eq_t      g_rl_bytes_all_eq = NULL;
static fn_unpack_bits_t   g_rl_unpack_bits = NULL;
static fn_pack_bits_t     g_rl_pack_bits = NULL;
static fn_bswap_u64_slice_t g_rl_bswap_u64_slice = NULL;
static fn_encode_varint_slice_t g_rl_encode_varint_slice = NULL;
static fn_decode_varint_slice_t g_rl_decode_varint_slice = NULL;

static uint64_t rc_xgetbv0(void) {
    uint32_t eax = 0, edx = 0;
    __asm__ volatile(".byte 0x0f, 0x01, 0xd0" : "=a"(eax), "=d"(edx) : "c"(0));
    return ((uint64_t)edx << 32) | eax;
}

static int32_t detect_avx2(void) {
    unsigned int eax = 0, ebx = 0, ecx = 0, edx = 0;
    if (!__get_cpuid(0, &eax, &ebx, &ecx, &edx) || eax < 7) return 0;
    if (!__get_cpuid(1, &eax, &ebx, &ecx, &edx)) return 0;
    const unsigned int need = (1u << 27) | (1u << 28);
    if ((ecx & need) != need) return 0;
    if ((rc_xgetbv0() & 0x6ULL) != 0x6ULL) return 0;
    __cpuid_count(7, 0, eax, ebx, ecx, edx);
    const unsigned int need_ebx7 = (1u << 3) | (1u << 5) | (1u << 8); /* BMI1 | AVX2 | BMI2 */
    return (ebx & need_ebx7) == need_ebx7;
}

static void *open_sibling(const char *dir, const char *filename, const char *proved_sym) {
    char path[PATH_MAX];
    int n = snprintf(path, sizeof(path), "%s/%s", dir, filename);
    if (n <= 0 || (size_t)n >= sizeof(path)) return NULL;
    void *h = dlopen(path, RTLD_NOW | RTLD_LOCAL);
    if (!h) return NULL;
    fn_is_proved_t is_proved = (fn_is_proved_t)dlsym(h, proved_sym);
    if (!is_proved || !is_proved()) {
        dlclose(h);
        return NULL;
    }
    return h;
}

static void init_linux_backend(void) {
    g_avx2 = detect_avx2();
    if (!g_avx2) {
        /* A VM may expose AVX2 while masking BMI2. Do not even dlopen the ELFs. */
        return;
    }

    Dl_info info;
    if (!dladdr((void *)&init_linux_backend, &info) || !info.dli_fname) {
        return;
    }
    char dir[PATH_MAX];
    size_t len = strlen(info.dli_fname);
    if (len >= sizeof(dir)) return;
    memcpy(dir, info.dli_fname, len + 1);
    char *slash = strrchr(dir, '/');
    if (!slash) return;
    *slash = '\0';

    int loaded_any = 0;

    void *h_nibble = open_sibling(dir, "libhorizon_rattle_nibble.so", "horizon_rattle_nibble_is_proved");
    if (h_nibble) {
        g_rl_merge_layers  = (fn_merge_layers_t)dlsym(h_nibble, "horizon_rattle_nibble_merge_nibble_layers");
        g_rl_pack_nibbles  = (fn_pack_nibbles_t)dlsym(h_nibble, "horizon_rattle_nibble_pack_nibbles_from_u8_rows");
        g_rl_unpack_nibbles = (fn_unpack_nibbles_t)dlsym(h_nibble, "horizon_rattle_nibble_unpack_nibble_rows_to_u8");
        if (g_rl_merge_layers) loaded_any = 1;
    }

    void *h_pack = open_sibling(dir, "libhorizon_rattle_pack.so", "horizon_rattle_pack_is_proved");
    if (h_pack) {
        g_rl_pack_u4  = (fn_pack_u32_u4_t)dlsym(h_pack, "horizon_rattle_pack_pack_u32_to_u4");
        g_rl_pack_u8  = (fn_pack_u32_u8_t)dlsym(h_pack, "horizon_rattle_pack_pack_u32_to_u8");
        g_rl_remap_u4 = (fn_remap_u4_t)dlsym(h_pack, "horizon_rattle_pack_remap_u4_words");
        g_rl_count_u4 = (fn_count_u4_t)dlsym(h_pack, "horizon_rattle_pack_count_u4_mask");
        if (g_rl_pack_u4) loaded_any = 1;
    }

    void *h_lc = open_sibling(dir, "libhorizon_rattle_light_closest.so", "horizon_rattle_light_closest_is_proved");
    if (h_lc) {
        g_rl_or_slice   = (fn_or_slice_t)dlsym(h_lc, "horizon_rattle_light_closest_or_byte_slice");
        g_rl_horiz_sq12 = (fn_horiz_sq12_t)dlsym(h_lc, "horizon_rattle_light_closest_horizontal_sq_12_i32");
        g_rl_closest4   = (fn_closest4_t)dlsym(h_lc, "horizon_rattle_light_closest_closest4_12_i32");
        if (g_rl_or_slice) loaded_any = 1;
    }

    void *h_unpack = open_sibling(dir, "libhorizon_rattle_unpack.so", "horizon_rattle_unpack_is_proved");
    if (h_unpack) {
        g_rl_unpack_u4 = (fn_unpack_u4_u32_t)dlsym(h_unpack, "horizon_rattle_unpack_unpack_u4_to_u32");
        g_rl_unpack_u8 = (fn_unpack_u8_u32_t)dlsym(h_unpack, "horizon_rattle_unpack_unpack_u8_to_u32");
        g_rl_scan_u4_section_heights = (fn_scan_u4_section_heights_t)dlsym(
                h_unpack, "horizon_rattle_unpack_scan_u4_section_heights");
        if (g_rl_unpack_u4 || g_rl_scan_u4_section_heights) loaded_any = 1;
    }

    void *h_storage = open_sibling(dir, "libhorizon_rattle_mc_storage.so", "horizon_rattle_mc_storage_is_proved");
    if (h_storage) {
        g_rl_hist_u4 = (fn_hist_t)dlsym(h_storage, "horizon_rattle_mc_storage_histogram_u4");
        g_rl_hist_u8 = (fn_hist_t)dlsym(h_storage, "horizon_rattle_mc_storage_histogram_u8");
        g_rl_bytes_all_zero = (fn_bytes_zero_t)dlsym(h_storage, "horizon_rattle_mc_storage_bytes_all_zero");
        g_rl_bytes_all_eq = (fn_bytes_eq_t)dlsym(h_storage, "horizon_rattle_mc_storage_bytes_all_eq");
        g_rl_unpack_bits = (fn_unpack_bits_t)dlsym(h_storage, "horizon_rattle_mc_storage_unpack_bits_to_u32");
        g_rl_pack_bits = (fn_pack_bits_t)dlsym(h_storage, "horizon_rattle_mc_storage_pack_u32_to_bits");
        if (g_rl_hist_u4 || g_rl_hist_u8 || g_rl_bytes_all_zero || g_rl_bytes_all_eq ||
            g_rl_unpack_bits || g_rl_pack_bits) loaded_any = 1;
    }

    void *h_wire = open_sibling(dir, "libhorizon_rattle_mc_wire.so", "horizon_rattle_mc_wire_is_proved");
    if (h_wire) {
        g_rl_bswap_u64_slice = (fn_bswap_u64_slice_t)dlsym(h_wire, "horizon_rattle_mc_wire_bswap_u64_slice");
        g_rl_encode_varint_slice = (fn_encode_varint_slice_t)dlsym(h_wire, "horizon_rattle_mc_wire_encode_varint_slice");
        g_rl_decode_varint_slice = (fn_decode_varint_slice_t)dlsym(h_wire, "horizon_rattle_mc_wire_decode_varint_slice");
        if (g_rl_bswap_u64_slice || g_rl_encode_varint_slice || g_rl_decode_varint_slice) loaded_any = 1;
    }

    g_rattle_active = loaded_any;
}

static inline void ensure_init(void) {
    pthread_once(&g_init_once, init_linux_backend);
}

/* Rattle C-exported functions accept Rust-style &[T] + &mut [U] slices and require non-aliasing ranges. */
static inline int ptr_ranges_overlap(const void *a, size_t a_bytes, const void *b, size_t b_bytes) {
    if (a_bytes == 0 || b_bytes == 0) return 0;
    uintptr_t a0 = (uintptr_t)a;
    uintptr_t b0 = (uintptr_t)b;
    uintptr_t a1 = a0 + a_bytes;
    uintptr_t b1 = b0 + b_bytes;
    if (a1 < a0 || b1 < b0) return 1;
    return (a0 < b1) && (b0 < a1);
}

int32_t rc_cpu_has_avx2(void) {
    ensure_init();
    return g_avx2;
}

int32_t rc_backend_id(void) {
    ensure_init();
    if (g_rattle_active) return RATTLECORE_BACKEND_LINUX_RATTLE;
    return g_avx2 ? RATTLECORE_BACKEND_LINUX_AVX2 : RATTLECORE_BACKEND_LINUX_SCALAR;
}

/* ---- Portable AVX2 helpers for kernels not delegated to Rattle .so ---- */

__attribute__((target("avx2")))
static void unpack_u4_avx2(const uint64_t *words, size_t full_words, int32_t *out) {
    const __m128i mask0f = _mm_set1_epi8(0x0F);
    const uint8_t *src = (const uint8_t *)words;
    size_t i = 0;
    for (; i + 1 < full_words; i += 2) {
        __m128i raw = _mm_loadu_si128((const __m128i *)(src + i * 8));
        __m128i lo = _mm_and_si128(raw, mask0f);
        __m128i hi = _mm_and_si128(_mm_srli_epi16(raw, 4), mask0f);
        __m128i b0 = _mm_unpacklo_epi8(lo, hi);
        __m128i b1 = _mm_unpackhi_epi8(lo, hi);
        int32_t *dst = out + i * 16;
        _mm256_storeu_si256((__m256i *)(dst + 0),  _mm256_cvtepu8_epi32(b0));
        _mm256_storeu_si256((__m256i *)(dst + 8),  _mm256_cvtepu8_epi32(_mm_srli_si128(b0, 8)));
        _mm256_storeu_si256((__m256i *)(dst + 16), _mm256_cvtepu8_epi32(b1));
        _mm256_storeu_si256((__m256i *)(dst + 24), _mm256_cvtepu8_epi32(_mm_srli_si128(b1, 8)));
    }
    if (i < full_words) {
        uint64_t w = words[i];
        int32_t *dst = out + i * 16;
        for (int k = 0; k < 16; k++) dst[k] = (int32_t)((w >> (k * 4)) & 0xFULL);
    }
}

__attribute__((target("avx2")))
static void unpack_u8_avx2(const uint64_t *words, size_t full_words, int32_t *out) {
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

__attribute__((target("avx2")))
static int32_t bytes_all_zero_avx2(const uint8_t *data, size_t len) {
    size_t i = 0;
    for (; i + 32 <= len; i += 32) {
        __m256i v = _mm256_loadu_si256((const __m256i *)(data + i));
        if (!_mm256_testz_si256(v, v)) return 0;
    }
    for (; i < len; i++) if (data[i] != 0) return 0;
    return 1;
}

/* ---- Exported kernel implementations ---- */

int32_t rc_unpack_u4_to_i32(const uint64_t *words, size_t word_len, int32_t *out, size_t out_len) {
    ensure_init();
    if (out_len == 0) return 0;
    if (!words || !out) return -1;
    if (g_rl_unpack_u4) {
        rl_status_len_t r = g_rl_unpack_u4(words, word_len, out_len, (uint32_t *)out, out_len);
        if (r.status == 0 && r.value_len == out_len) return 0;
    }
    size_t needed = (out_len + 15) / 16;
    if (word_len < needed) return -1;
    size_t full_words = out_len / 16;
    if (full_words > 0) {
        if (g_avx2) unpack_u4_avx2(words, full_words, out);
        else {
            for (size_t i = 0; i < full_words; i++) {
                uint64_t w = words[i];
                for (int k = 0; k < 16; k++) out[i * 16 + k] = (int32_t)((w >> (k * 4)) & 0xFULL);
            }
        }
    }
    size_t rem = out_len - full_words * 16;
    if (rem > 0) {
        uint64_t w = words[full_words];
        for (size_t k = 0; k < rem; k++) out[full_words * 16 + k] = (int32_t)((w >> (k * 4)) & 0xFULL);
    }
    return 0;
}

int32_t rc_unpack_u8_to_i32(const uint64_t *words, size_t word_len, int32_t *out, size_t out_len) {
    ensure_init();
    if (out_len == 0) return 0;
    if (!words || !out) return -1;
    if (g_rl_unpack_u8) {
        rl_status_len_t r = g_rl_unpack_u8(words, word_len, out_len, (uint32_t *)out, out_len);
        if (r.status == 0 && r.value_len == out_len) return 0;
    }
    size_t needed = (out_len + 7) / 8;
    if (word_len < needed) return -1;
    size_t full_words = out_len / 8;
    if (full_words > 0) {
        if (g_avx2) unpack_u8_avx2(words, full_words, out);
        else {
            for (size_t i = 0; i < full_words; i++) {
                uint64_t w = words[i];
                for (int k = 0; k < 8; k++) out[i * 8 + k] = (int32_t)((w >> (k * 8)) & 0xFFULL);
            }
        }
    }
    size_t rem = out_len - full_words * 8;
    if (rem > 0) {
        uint64_t w = words[full_words];
        for (size_t k = 0; k < rem; k++) out[full_words * 8 + k] = (int32_t)((w >> (k * 8)) & 0xFFULL);
    }
    return 0;
}

int32_t rc_unpack_generic_to_i32(const uint64_t *words, size_t word_len, int32_t bits,
                                 int32_t values_per_long, int32_t *out, size_t out_len) {
    if (out_len == 0) return 0;
    if (!words || !out || bits <= 0 || bits > 32 || values_per_long != 64 / bits) return -1;
    size_t vpl = (size_t)values_per_long;
    size_t needed = (out_len + vpl - 1) / vpl;
    if (word_len < needed) return -1;
    ensure_init();
    if (bits <= 16 && g_rl_unpack_bits) {
        rl_status_len_t r = g_rl_unpack_bits(words, word_len, (uint32_t)bits, vpl, out_len,
                                            (uint32_t *)out, out_len);
        if (r.status == 0 && r.value_len == out_len) return 0;
    }
    if (bits == 4 && values_per_long == 16) return rc_unpack_u4_to_i32(words, word_len, out, out_len);
    if (bits == 8 && values_per_long == 8)  return rc_unpack_u8_to_i32(words, word_len, out, out_len);
    uint64_t mask = (bits == 32) ? 0xFFFFFFFFULL : ((1ULL << bits) - 1ULL);
    size_t first = 0;
    if (bits <= 8 && values_per_long == 64 / bits && g_avx2) {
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

int32_t rc_pack_i32_to_u4(const int32_t *src, size_t src_len, uint64_t *words, size_t word_len) {
    ensure_init();
    if (src_len == 0) return 0;
    if (!src || !words) return -1;
    size_t needed = (src_len + 15) / 16;
    if (word_len < needed) return -1;
    if (g_rl_pack_u4) {
        rl_status_len_t r = g_rl_pack_u4((const uint32_t *)src, src_len, words, word_len);
        if (r.status == 0 && r.value_len == needed) return 0;
    }
    for (size_t i = 0; i < needed; i++) {
        uint64_t w = 0;
        size_t base = i * 16, count = src_len - base;
        if (count > 16) count = 16;
        for (size_t k = 0; k < count; k++) w |= ((uint64_t)((uint32_t)src[base + k] & 0xFu)) << (k * 4);
        words[i] = w;
    }
    return 0;
}

int32_t rc_pack_i32_to_u8(const int32_t *src, size_t src_len, uint64_t *words, size_t word_len) {
    ensure_init();
    if (src_len == 0) return 0;
    if (!src || !words) return -1;
    size_t needed = (src_len + 7) / 8;
    if (word_len < needed) return -1;
    if (g_rl_pack_u8) {
        rl_status_len_t r = g_rl_pack_u8((const uint32_t *)src, src_len, words, word_len);
        if (r.status == 0 && r.value_len == needed) return 0;
    }
    for (size_t i = 0; i < needed; i++) {
        uint64_t w = 0;
        size_t base = i * 8, count = src_len - base;
        if (count > 8) count = 8;
        for (size_t k = 0; k < count; k++) w |= ((uint64_t)((uint32_t)src[base + k] & 0xFFu)) << (k * 8);
        words[i] = w;
    }
    return 0;
}

int32_t rc_pack_generic_from_i32(const int32_t *src, size_t src_len, int32_t bits,
                                 int32_t values_per_long, uint64_t *words, size_t word_len) {
    if (src_len == 0) return 0;
    if (!src || !words || bits <= 0 || bits > 32 || values_per_long != 64 / bits) return -1;
    size_t vpl = (size_t)values_per_long;
    size_t needed = (src_len + vpl - 1) / vpl;
    if (word_len < needed) return -1;
    ensure_init();
    if (bits <= 16 && g_rl_pack_bits) {
        rl_status_len_t r = g_rl_pack_bits((const uint32_t *)src, src_len, (uint32_t)bits, vpl, words, needed);
        if (r.status == 0 && r.value_len == needed) return 0;
    }
    if (bits == 4 && values_per_long == 16) return rc_pack_i32_to_u4(src, src_len, words, word_len);
    if (bits == 8 && values_per_long == 8)  return rc_pack_i32_to_u8(src, src_len, words, word_len);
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

int32_t rc_remap_u4_words(const uint64_t *words, size_t word_len, const uint8_t remap16[16], uint64_t *out) {
    ensure_init();
    if (word_len == 0) return 0;
    if (!words || !remap16 || !out) return -1;
    if (g_rl_remap_u4 && !ptr_ranges_overlap(words, word_len * sizeof(uint64_t), out, word_len * sizeof(uint64_t))) {
        rl_status_len_t r = g_rl_remap_u4(words, word_len, remap16, 16, out, word_len);
        return (r.status == 0 && r.value_len == word_len) ? 0 : -1;
    }
    for (size_t i = 0; i < word_len; i++) {
        uint64_t w = words[i], res = 0;
        for (int k = 0; k < 16; k++) res |= ((uint64_t)(remap16[(w >> (k * 4)) & 0xFULL] & 0xFu)) << (k * 4);
        out[i] = res;
    }
    return 0;
}

uint32_t rc_count_u4_mask(const uint64_t *words, size_t word_len, const uint8_t mask16[16]) {
    ensure_init();
    if (!words || !mask16 || word_len == 0) return 0;
    if (g_rl_count_u4) {
        rl_status_u32_t r = g_rl_count_u4(words, word_len, mask16, 16);
        if (r.status == 0) return r.value;
    }
    uint64_t total = 0;
    for (size_t i = 0; i < word_len; i++) {
        uint64_t w = words[i];
        for (int k = 0; k < 16; k++) if (mask16[(w >> (k * 4)) & 0xFULL]) total++;
    }
    return total > UINT32_MAX ? UINT32_MAX : (uint32_t)total;
}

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

    ensure_init();
    fn_hist_t hist = NULL;
    if (bits == 4 && values_per_long == 16) hist = g_rl_hist_u4;
    if (bits == 8 && values_per_long == 8) hist = g_rl_hist_u8;
    if (hist) {
        rl_status_len_t r = hist(words, word_len, count, (uint32_t *)bins, num_bins);
        if (r.status == 0 && r.value_len == num_bins) return 0;
        /* A failed kernel may already have written part of the output. */
        memset(bins, 0, num_bins * sizeof(*bins));
    }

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
        for (int j = 0; j < 16; j++) bins[j] = b0[j] + b1[j] + b2[j] + b3[j];
        size_t rem = count - full_words * 16;
        if (rem > 0) {
            uint64_t w = words[full_words];
            for (size_t k = 0; k < rem; k++) bins[(w >> (k * 4)) & 0xF]++;
        }
        return 0;
    }

    if (bits == 8 && values_per_long == 8) {
        const uint8_t *bytes = (const uint8_t *)words;
        size_t i = 0;
        for (; i + 4 <= count; i += 4) {
            bins[bytes[i + 0]]++; bins[bytes[i + 1]]++; bins[bytes[i + 2]]++; bins[bytes[i + 3]]++;
        }
        for (; i < count; i++) bins[bytes[i]]++;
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

int32_t rc_merge_nibble_layers(const uint8_t *sky, size_t sky_len,
                               const uint8_t *block, size_t block_len,
                               uint8_t *out, size_t out_len) {
    ensure_init();
    if (!sky || !block || !out || sky_len != 2048 || block_len != 2048 || out_len != 4096) return -1;
    if (g_rl_merge_layers) {
        rl_status_len_t r = g_rl_merge_layers(sky, 2048, block, 2048, out, 4096);
        return (r.status == 0 && r.value_len == 4096) ? 0 : -1;
    }
    for (size_t i = 0; i < 2048; i++) {
        uint8_t s = sky[i], b = block[i];
        out[2 * i]     = (uint8_t)(((s & 0x0Fu) << 4) | (b & 0x0Fu));
        out[2 * i + 1] = (uint8_t)((s & 0xF0u) | ((b >> 4) & 0x0Fu));
    }
    return 0;
}

int32_t rc_pack_nibbles_from_u8_rows(const uint8_t *light, size_t light_len,
                                     uint32_t shift, uint64_t *out_rows, size_t out_rows_len) {
    ensure_init();
    if (!light || !out_rows || light_len != 4096 || shift >= 8 || out_rows_len < 256) return -1;
    if (g_rl_pack_nibbles) {
        rl_status_len_t r = g_rl_pack_nibbles(light, 4096, shift, out_rows, out_rows_len);
        return (r.status == 0 && r.value_len == 256) ? 0 : -1;
    }
    for (size_t r = 0; r < 256; r++) {
        uint64_t row = 0;
        for (int k = 0; k < 16; k++) row |= ((uint64_t)((light[r * 16 + k] >> shift) & 0xFu)) << (k * 4);
        out_rows[r] = row;
    }
    return 0;
}

int32_t rc_unpack_nibble_rows_to_u8(const uint64_t *rows, size_t rows_len,
                                    const uint8_t *init, size_t len,
                                    uint32_t shift, uint8_t rest, int32_t use_or,
                                    uint8_t *out) {
    ensure_init();
    if (shift >= 8) return -1;
    if (len == 0) return 0;
    if (!rows || !init || !out) return -1;
    if (g_rl_unpack_nibbles
            && !ptr_ranges_overlap(init, len, out, len)
            && !ptr_ranges_overlap(rows, rows_len * sizeof(uint64_t), out, len)) {
        rl_status_len_t r = g_rl_unpack_nibbles(rows, rows_len, init, len, shift, rest, use_or != 0, out, len);
        return (r.status == 0 && r.value_len == len) ? 0 : -1;
    }
    size_t needed = (len + 15) / 16;
    if (rows_len < needed) return -1;
    for (size_t i = 0; i < len; i++) {
        uint32_t nib = (uint32_t)((rows[i >> 4] >> ((i & 15) * 4)) & 0xFULL);
        uint8_t v = (uint8_t)(((nib << shift) & 0xFFu) | rest);
        out[i] = use_or ? (uint8_t)(init[i] | v) : v;
    }
    return 0;
}

int32_t rc_bytes_all_zero(const uint8_t *data, size_t len) {
    ensure_init();
    if (len == 0 || !data) return 1;
    if (g_rl_bytes_all_zero) return g_rl_bytes_all_zero(data, len);
    if (g_avx2) return bytes_all_zero_avx2(data, len);
    for (size_t i = 0; i < len; i++) if (data[i] != 0) return 0;
    return 1;
}

int32_t rc_bytes_all_eq(const uint8_t *data, size_t len, uint8_t target) {
    if (len == 0) return 1;
    if (!data) return 0;
    ensure_init();
    if (g_rl_bytes_all_eq) return g_rl_bytes_all_eq(data, len, target);
    if (g_avx2) return bytes_all_eq_avx2(data, len, target);
    return bytes_all_eq_scalar(data, len, target);
}

int32_t rc_or_byte_slice(const uint8_t *xs, size_t len, uint8_t mask, uint8_t *out) {
    ensure_init();
    if (len == 0) return 0;
    if (!xs || !out) return -1;
    if (g_rl_or_slice && !ptr_ranges_overlap(xs, len, out, len)) {
        rl_status_len_t r = g_rl_or_slice(xs, len, mask, out, len);
        return (r.status == 0 && r.value_len == len) ? 0 : -1;
    }
    for (size_t i = 0; i < len; i++) out[i] = (uint8_t)(xs[i] | mask);
    return 0;
}

int32_t rc_horizontal_sq_12_i32(const uint32_t *xs, const uint32_t *zs, uint32_t x, uint32_t z, uint32_t *out12) {
    ensure_init();
    if (!xs || !zs || !out12) return -1;
    if (g_rl_horiz_sq12) {
        rl_status_len_t r = g_rl_horiz_sq12(xs, 12, zs, 12, x, z, out12, 12);
        return (r.status == 0 && r.value_len == 12) ? 0 : -1;
    }
    for (int i = 0; i < 12; i++) {
        uint32_t dx = xs[i] - x, dz = zs[i] - z;
        out12[i] = (uint32_t)(dx * dx + dz * dz);
    }
    return 0;
}

int32_t rc_closest4_12_i32(const uint32_t *ys, const uint32_t *hs, uint32_t y, uint64_t *out4) {
    ensure_init();
    if (!ys || !hs || !out4) return -1;
    if (g_rl_closest4) {
        rl_closest4_t r = g_rl_closest4(ys, 12, hs, 12, y);
        if (r.status == 0) {
            out4[0] = r.a; out4[1] = r.b; out4[2] = r.c; out4[3] = r.d;
            return 0;
        }
    }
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
    memcpy(out4, best, sizeof(best));
    return 0;
}

/* ---- Heightmap priming kernels (Rattle PROVED scan_u4_section_heights + AVX2/scalar fallback) ---- */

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

    ensure_init();
    if (g_rl_scan_u4_section_heights) {
        uint8_t out_rem[256];
        uint16_t out_heights[1792];
        uint16_t out_left[7];
        rl_scan_section_heights_t r = g_rl_scan_u4_section_heights(
                words, words_len, lut, lut_len, base, count,
                rem, rem_len, heights, heights_len, left, left_len,
                out_rem, 256, out_heights, 1792, out_left, 7);
        if (r.status == 0 && r.value_rem_len == 256 &&
            r.value_heights_len == 1792 && r.value_left_len == 7) {
            memcpy(rem, out_rem, sizeof(out_rem));
            memcpy(heights, out_heights, sizeof(out_heights));
            memcpy(left, out_left, sizeof(out_left));
            return 0;
        }
        if (r.status == 1) {
            return -1;
        }
    }

    if (g_avx2) {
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
    ensure_init();
    if (g_rl_bswap_u64_slice
            && (((uintptr_t)dst & 7u) == 0)
            && !ptr_ranges_overlap(src, count * sizeof(uint64_t), dst, count * sizeof(uint64_t))) {
        rl_status_len_t r = g_rl_bswap_u64_slice(src, count, (uint64_t *)dst, count);
        if (r.status == 0 && r.value_len == count) return 0;
    }
    if (g_avx2) {
        bswap64_bytes_avx2((const uint8_t *)src, dst, count);
    } else {
        bswap64_bytes_scalar((const uint8_t *)src, dst, count);
    }
    return 0;
}

int32_t rc_bswap_bytes_to_longs(const uint8_t *src, size_t count, uint64_t *dst) {
    if (count == 0) return 0;
    if (!src || !dst) return -1;
    ensure_init();
    if (g_rl_bswap_u64_slice
            && (((uintptr_t)src & 7u) == 0)
            && !ptr_ranges_overlap(src, count * sizeof(uint64_t), dst, count * sizeof(uint64_t))) {
        rl_status_len_t r = g_rl_bswap_u64_slice((const uint64_t *)src, count, dst, count);
        if (r.status == 0 && r.value_len == count) return 0;
    }
    if (g_avx2) {
        bswap64_bytes_avx2(src, (uint8_t *)dst, count);
    } else {
        bswap64_bytes_scalar(src, (uint8_t *)dst, count);
    }
    return 0;
}

int64_t rc_encode_varint_slice(const int32_t *src, size_t count, uint8_t *dst, size_t dst_cap) {
    if (count == 0) return 0;
    if (!src || !dst || dst_cap < count) return -1;
    ensure_init();
    if (g_rl_encode_varint_slice
            && !ptr_ranges_overlap(src, count * sizeof(int32_t), dst, dst_cap)) {
        rl_status_len_t r = g_rl_encode_varint_slice((const uint32_t *)src, count, dst, dst_cap);
        if (r.status == 0 && r.value_len <= dst_cap) return (int64_t)r.value_len;
        if (r.status == 3) return -1;
    }
    if (g_avx2) {
        return encode_varint_slice_avx2(src, count, dst, dst_cap);
    }
    return encode_varint_slice_scalar(src, count, dst, dst_cap);
}

int64_t rc_decode_varint_slice(const uint8_t *src, size_t src_len, int32_t *dst, size_t count) {
    if (count == 0) return 0;
    if (!src || !dst || src_len < count) return -1;
    ensure_init();
    if (g_rl_decode_varint_slice
            && !ptr_ranges_overlap(src, src_len, dst, count * sizeof(int32_t))) {
        rl_decode_varint_t r = g_rl_decode_varint_slice(src, src_len, count, (uint32_t *)dst, count);
        if (r.status == 0 && r.value_values_len == count && r.value_consumed <= src_len) {
            return (int64_t)r.value_consumed;
        }
        if (r.status == 1) return -1;
    }
    if (g_avx2) {
        return decode_varint_slice_avx2(src, src_len, dst, count);
    }
    return decode_varint_slice_scalar(src, src_len, dst, count);
}
