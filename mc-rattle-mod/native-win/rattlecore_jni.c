/*
 * Zero-copy JNI bindings for dev.rattlecore.RattleNative.
 * Uses GetPrimitiveArrayCritical so Java byte[]/int[]/long[] cross into native SIMD
 * without heap allocations or array copies, safe under G1GC / ZGC / Shenandoah.
 */

#include "rattlecore_kernels.h"

#include <jni.h>
#include <stdint.h>

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeBackendId(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return (jint)rc_backend_id();
}

JNIEXPORT jboolean JNICALL Java_dev_rattlecore_RattleNative_nativeHasAvx2(JNIEnv *env, jclass cls) {
    (void)env; (void)cls;
    return rc_cpu_has_avx2() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeUnpackGeneric(
        JNIEnv *env, jclass cls,
        jlongArray wordsArr, jint bits, jint valuesPerLong,
        jintArray outArr, jint outLen) {
    (void)cls;
    if (!wordsArr || !outArr || outLen < 0) return -1;
    jsize wordLen = (*env)->GetArrayLength(env, wordsArr);
    jsize outCap  = (*env)->GetArrayLength(env, outArr);
    if (outLen > outCap) return -1;
    if (outLen == 0) return 0;

    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) return -2;
    jint *out = (*env)->GetPrimitiveArrayCritical(env, outArr, NULL);
    if (!out) {
        (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_unpack_generic_to_i32(
            (const uint64_t *)words, (size_t)wordLen,
            (int32_t)bits, (int32_t)valuesPerLong,
            (int32_t *)out, (size_t)outLen);

    (*env)->ReleasePrimitiveArrayCritical(env, outArr, out, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativePackU4(
        JNIEnv *env, jclass cls, jintArray srcArr, jint srcLen, jlongArray wordsArr) {
    (void)cls;
    if (!srcArr || !wordsArr || srcLen < 0) return -1;
    jsize srcCap  = (*env)->GetArrayLength(env, srcArr);
    jsize wordLen = (*env)->GetArrayLength(env, wordsArr);
    if (srcLen > srcCap) return -1;
    if (srcLen == 0) return 0;

    jint *src = (*env)->GetPrimitiveArrayCritical(env, srcArr, NULL);
    if (!src) return -2;
    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) {
        (*env)->ReleasePrimitiveArrayCritical(env, srcArr, src, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_pack_i32_to_u4((const int32_t *)src, (size_t)srcLen, (uint64_t *)words, (size_t)wordLen);

    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, srcArr, src, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativePackU8(
        JNIEnv *env, jclass cls, jintArray srcArr, jint srcLen, jlongArray wordsArr) {
    (void)cls;
    if (!srcArr || !wordsArr || srcLen < 0) return -1;
    jsize srcCap  = (*env)->GetArrayLength(env, srcArr);
    jsize wordLen = (*env)->GetArrayLength(env, wordsArr);
    if (srcLen > srcCap) return -1;
    if (srcLen == 0) return 0;

    jint *src = (*env)->GetPrimitiveArrayCritical(env, srcArr, NULL);
    if (!src) return -2;
    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) {
        (*env)->ReleasePrimitiveArrayCritical(env, srcArr, src, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_pack_i32_to_u8((const int32_t *)src, (size_t)srcLen, (uint64_t *)words, (size_t)wordLen);

    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, srcArr, src, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativePackGeneric(
        JNIEnv *env, jclass cls,
        jintArray srcArr, jint srcLen, jint bits, jint valuesPerLong, jlongArray wordsArr) {
    (void)cls;
    if (!srcArr || !wordsArr || srcLen < 0) return -1;
    jsize srcCap  = (*env)->GetArrayLength(env, srcArr);
    jsize wordLen = (*env)->GetArrayLength(env, wordsArr);
    if (srcLen > srcCap) return -1;
    if (srcLen == 0) return 0;

    jint *src = (*env)->GetPrimitiveArrayCritical(env, srcArr, NULL);
    if (!src) return -2;
    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) {
        (*env)->ReleasePrimitiveArrayCritical(env, srcArr, src, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_pack_generic_from_i32(
            (const int32_t *)src, (size_t)srcLen,
            (int32_t)bits, (int32_t)valuesPerLong,
            (uint64_t *)words, (size_t)wordLen);

    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, srcArr, src, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeRemapU4Words(
        JNIEnv *env, jclass cls, jlongArray wordsArr, jbyteArray remapArr, jlongArray outArr) {
    (void)cls;
    if (!wordsArr || !remapArr || !outArr) return -1;
    jsize wordLen  = (*env)->GetArrayLength(env, wordsArr);
    jsize remapLen = (*env)->GetArrayLength(env, remapArr);
    jsize outLen   = (*env)->GetArrayLength(env, outArr);
    if (remapLen != 16 || outLen < wordLen) return -1;
    if (wordLen == 0) return 0;

    uint8_t remap16[16];
    (*env)->GetByteArrayRegion(env, remapArr, 0, 16, (jbyte *)remap16);

    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) return -2;
    jlong *out = (*env)->GetPrimitiveArrayCritical(env, outArr, NULL);
    if (!out) {
        (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_remap_u4_words((const uint64_t *)words, (size_t)wordLen, remap16, (uint64_t *)out);

    (*env)->ReleasePrimitiveArrayCritical(env, outArr, out, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jlong JNICALL Java_dev_rattlecore_RattleNative_nativeCountU4Mask(
        JNIEnv *env, jclass cls, jlongArray wordsArr, jbyteArray maskArr) {
    (void)cls;
    if (!wordsArr || !maskArr) return -1L;
    jsize wordLen = (*env)->GetArrayLength(env, wordsArr);
    jsize maskLen = (*env)->GetArrayLength(env, maskArr);
    if (maskLen != 16) return -1L;
    if (wordLen == 0) return 0L;

    uint8_t mask16[16];
    (*env)->GetByteArrayRegion(env, maskArr, 0, 16, (jbyte *)mask16);

    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) return -2L;

    uint32_t count = rc_count_u4_mask((const uint64_t *)words, (size_t)wordLen, mask16);

    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
    return (jlong)count;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeHistogramBits(
        JNIEnv *env, jclass cls,
        jlongArray wordsArr, jint bits, jint valuesPerLong, jint count, jintArray binsArr) {
    (void)cls;
    if (!wordsArr || !binsArr || count < 0 || bits <= 0 || bits > 8) return -1;
    jsize wordLen = (*env)->GetArrayLength(env, wordsArr);
    jsize binsLen = (*env)->GetArrayLength(env, binsArr);

    jlong *words = (*env)->GetPrimitiveArrayCritical(env, wordsArr, NULL);
    if (!words) return -2;
    jint *bins = (*env)->GetPrimitiveArrayCritical(env, binsArr, NULL);
    if (!bins) {
        (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_histogram_bits(
            (const uint64_t *)words, (size_t)wordLen,
            (int32_t)bits, (int32_t)valuesPerLong,
            (size_t)count, (int32_t *)bins, (size_t)binsLen);

    (*env)->ReleasePrimitiveArrayCritical(env, binsArr, bins, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, wordsArr, words, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeMergeNibbleLayers(
        JNIEnv *env, jclass cls, jbyteArray skyArr, jbyteArray blockArr, jbyteArray outArr) {
    (void)cls;
    if (!skyArr || !blockArr || !outArr) return -1;
    jsize skyLen = (*env)->GetArrayLength(env, skyArr);
    jsize blkLen = (*env)->GetArrayLength(env, blockArr);
    jsize outLen = (*env)->GetArrayLength(env, outArr);
    if (skyLen != 2048 || blkLen != 2048 || outLen != 4096) return -1;

    jbyte *sky = (*env)->GetPrimitiveArrayCritical(env, skyArr, NULL);
    if (!sky) return -2;
    jbyte *blk = (*env)->GetPrimitiveArrayCritical(env, blockArr, NULL);
    if (!blk) {
        (*env)->ReleasePrimitiveArrayCritical(env, skyArr, sky, JNI_ABORT);
        return -2;
    }
    jbyte *out = (*env)->GetPrimitiveArrayCritical(env, outArr, NULL);
    if (!out) {
        (*env)->ReleasePrimitiveArrayCritical(env, blockArr, blk, JNI_ABORT);
        (*env)->ReleasePrimitiveArrayCritical(env, skyArr, sky, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_merge_nibble_layers(
            (const uint8_t *)sky, 2048,
            (const uint8_t *)blk, 2048,
            (uint8_t *)out, 4096);

    (*env)->ReleasePrimitiveArrayCritical(env, outArr, out, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, blockArr, blk, JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, skyArr, sky, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativePackNibblesFromU8Rows(
        JNIEnv *env, jclass cls, jbyteArray lightArr, jint shift, jlongArray outRowsArr) {
    (void)cls;
    if (!lightArr || !outRowsArr || shift < 0 || shift >= 8) return -1;
    jsize lightLen = (*env)->GetArrayLength(env, lightArr);
    jsize rowsLen  = (*env)->GetArrayLength(env, outRowsArr);
    if (lightLen != 4096 || rowsLen < 256) return -1;

    jbyte *light = (*env)->GetPrimitiveArrayCritical(env, lightArr, NULL);
    if (!light) return -2;
    jlong *rows = (*env)->GetPrimitiveArrayCritical(env, outRowsArr, NULL);
    if (!rows) {
        (*env)->ReleasePrimitiveArrayCritical(env, lightArr, light, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_pack_nibbles_from_u8_rows(
            (const uint8_t *)light, 4096, (uint32_t)shift,
            (uint64_t *)rows, (size_t)rowsLen);

    (*env)->ReleasePrimitiveArrayCritical(env, outRowsArr, rows, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, lightArr, light, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jboolean JNICALL Java_dev_rattlecore_RattleNative_nativeBytesAllZero(
        JNIEnv *env, jclass cls, jbyteArray dataArr) {
    (void)cls;
    if (!dataArr) return JNI_TRUE;
    jsize len = (*env)->GetArrayLength(env, dataArr);
    if (len == 0) return JNI_TRUE;

    jbyte *data = (*env)->GetPrimitiveArrayCritical(env, dataArr, NULL);
    if (!data) return JNI_FALSE;

    int32_t zero = rc_bytes_all_zero((const uint8_t *)data, (size_t)len);

    (*env)->ReleasePrimitiveArrayCritical(env, dataArr, data, JNI_ABORT);
    return zero ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_dev_rattlecore_RattleNative_nativeBytesAllEq(
        JNIEnv *env, jclass cls, jbyteArray dataArr, jbyte target) {
    (void)cls;
    if (!dataArr) return JNI_FALSE;
    jsize len = (*env)->GetArrayLength(env, dataArr);
    if (len == 0) return JNI_TRUE;

    jbyte *data = (*env)->GetPrimitiveArrayCritical(env, dataArr, NULL);
    if (!data) return JNI_FALSE;
    int32_t equal = rc_bytes_all_eq((const uint8_t *)data, (size_t)len, (uint8_t)target);
    (*env)->ReleasePrimitiveArrayCritical(env, dataArr, data, JNI_ABORT);
    return equal ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeOrByteSlice(
        JNIEnv *env, jclass cls, jbyteArray xsArr, jbyte mask, jbyteArray outArr) {
    (void)cls;
    if (!xsArr || !outArr) return -1;
    jsize len = (*env)->GetArrayLength(env, xsArr);
    if ((*env)->GetArrayLength(env, outArr) < len) return -1;
    if (len == 0) return 0;

    jbyte *xs = (*env)->GetPrimitiveArrayCritical(env, xsArr, NULL);
    if (!xs) return -2;
    jbyte *out = (*env)->GetPrimitiveArrayCritical(env, outArr, NULL);
    if (!out) {
        (*env)->ReleasePrimitiveArrayCritical(env, xsArr, xs, JNI_ABORT);
        return -2;
    }

    int32_t rc = rc_or_byte_slice((const uint8_t *)xs, (size_t)len, (uint8_t)mask, (uint8_t *)out);

    (*env)->ReleasePrimitiveArrayCritical(env, outArr, out, rc == 0 ? 0 : JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, xsArr, xs, JNI_ABORT);
    return (jint)rc;
}

JNIEXPORT jint JNICALL Java_dev_rattlecore_RattleNative_nativeClosest4(
        JNIEnv *env, jclass cls,
        jintArray xsArr, jintArray ysArr, jintArray zsArr,
        jint x, jint y, jint z, jlongArray out4Arr) {
    (void)cls;
    if (!xsArr || !ysArr || !zsArr || !out4Arr) return -1;
    if ((*env)->GetArrayLength(env, xsArr) != 12 ||
        (*env)->GetArrayLength(env, ysArr) != 12 ||
        (*env)->GetArrayLength(env, zsArr) != 12 ||
        (*env)->GetArrayLength(env, out4Arr) < 4) {
        return -1;
    }

    uint32_t xs[12], ys[12], zs[12], hs[12];
    uint64_t out4[4];
    (*env)->GetIntArrayRegion(env, xsArr, 0, 12, (jint *)xs);
    (*env)->GetIntArrayRegion(env, ysArr, 0, 12, (jint *)ys);
    (*env)->GetIntArrayRegion(env, zsArr, 0, 12, (jint *)zs);

    rc_horizontal_sq_12_i32(xs, zs, (uint32_t)x, (uint32_t)z, hs);
    rc_closest4_12_i32(ys, hs, (uint32_t)y, out4);

    (*env)->SetLongArrayRegion(env, out4Arr, 0, 4, (const jlong *)out4);
    return 0;
}
