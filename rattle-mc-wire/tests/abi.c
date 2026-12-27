// Linux x86-64 ABI smoke test. Declarations mirror export/manifest.json and
// the repr(C) results in export/wrapper/src/lib.rt.
#include <assert.h>
#include <stdbool.h>
#include <stddef.h>
#include <stdint.h>
#include <string.h>

typedef struct {
    uint32_t status;
    size_t value_len;
} horizon_rattle_mc_wire_bswap_u64_slice_result,
  horizon_rattle_mc_wire_pack_block_pos_batch_result,
  horizon_rattle_mc_wire_encode_varint_slice_result;

typedef struct {
    uint32_t status;
    size_t value_values_len;
    size_t value_consumed;
} horizon_rattle_mc_wire_decode_varint_slice_result;

typedef struct {
    uint32_t status;
    size_t value_xs_len;
    size_t value_ys_len;
    size_t value_zs_len;
} horizon_rattle_mc_wire_unpack_block_pos_batch_result;

bool horizon_rattle_mc_wire_is_proved(void);
horizon_rattle_mc_wire_bswap_u64_slice_result horizon_rattle_mc_wire_bswap_u64_slice(const uint64_t *words, size_t words_len, uint64_t *out_value, size_t out_value_room);
horizon_rattle_mc_wire_pack_block_pos_batch_result horizon_rattle_mc_wire_pack_block_pos_batch(const int32_t *xs, size_t xs_len, const int32_t *ys, size_t ys_len, const int32_t *zs, size_t zs_len, uint64_t *out_value, size_t out_value_room);
horizon_rattle_mc_wire_unpack_block_pos_batch_result horizon_rattle_mc_wire_unpack_block_pos_batch(const uint64_t *packed, size_t packed_len, int32_t *out_value_xs, size_t out_value_xs_room, int32_t *out_value_ys, size_t out_value_ys_room, int32_t *out_value_zs, size_t out_value_zs_room);
horizon_rattle_mc_wire_encode_varint_slice_result horizon_rattle_mc_wire_encode_varint_slice(const uint32_t *values, size_t values_len, uint8_t *out_value, size_t out_value_room);
horizon_rattle_mc_wire_decode_varint_slice_result horizon_rattle_mc_wire_decode_varint_slice(const uint8_t *bytes, size_t bytes_len, size_t expected_count, uint32_t *out_value_values, size_t out_value_values_room);

int main(void) {
    assert(horizon_rattle_mc_wire_is_proved());

    const uint64_t input = UINT64_C(0x0102030405060708);
    uint64_t word;
    horizon_rattle_mc_wire_bswap_u64_slice_result s =
        horizon_rattle_mc_wire_bswap_u64_slice(&input, 1, &word, 1);
    assert(s.status == 0 && s.value_len == 1 && word == UINT64_C(0x0807060504030201));

    const uint32_t values[] = {128, UINT32_MAX};
    const uint8_t wire[] = {128, 1, 255, 255, 255, 255, 15};
    uint8_t bytes[8] = {42};
    horizon_rattle_mc_wire_encode_varint_slice_result e =
        horizon_rattle_mc_wire_encode_varint_slice(values, 2, bytes, 1);
    assert(e.status == 3 && e.value_len == sizeof wire && bytes[0] == 42);
    e = horizon_rattle_mc_wire_encode_varint_slice(values, 2, bytes, sizeof bytes);
    assert(e.status == 0 && e.value_len == sizeof wire && !memcmp(bytes, wire, sizeof wire));

    uint32_t decoded[2];
    horizon_rattle_mc_wire_decode_varint_slice_result d =
        horizon_rattle_mc_wire_decode_varint_slice(bytes, sizeof bytes, 2, decoded, 1);
    assert(d.status == 3 && d.value_values_len == 2 && d.value_consumed == 7);
    d = horizon_rattle_mc_wire_decode_varint_slice(bytes, sizeof bytes, 2, decoded, 2);
    assert(d.status == 0 && d.value_values_len == 2 && d.value_consumed == 7);
    assert(!memcmp(decoded, values, sizeof values));
    d = horizon_rattle_mc_wire_decode_varint_slice(bytes, 6, 2, decoded, 2);
    assert(d.status == 1 && d.value_values_len == 0 && d.value_consumed == 0);

    const int32_t x = -33554432, y = -2048, z = 33554431;
    horizon_rattle_mc_wire_pack_block_pos_batch_result p =
        horizon_rattle_mc_wire_pack_block_pos_batch(&x, 1, &y, 0, &z, 1, &word, 1);
    assert(p.status == 1 && p.value_len == 0);
    p = horizon_rattle_mc_wire_pack_block_pos_batch(&x, 1, &y, 1, &z, 1, &word, 1);
    assert(p.status == 0 && p.value_len == 1);
    int32_t a, b, c;
    horizon_rattle_mc_wire_unpack_block_pos_batch_result u =
        horizon_rattle_mc_wire_unpack_block_pos_batch(&word, 1, &a, 1, &b, 1, &c, 1);
    assert(u.status == 0 && u.value_xs_len == 1 && u.value_ys_len == 1 && u.value_zs_len == 1);
    assert(a == x && b == y && c == z);
    return 0;
}
