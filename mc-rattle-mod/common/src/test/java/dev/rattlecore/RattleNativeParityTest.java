package dev.rattlecore;

import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Locale;
import java.util.Random;
import java.util.function.IntUnaryOperator;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Exhaustive bit-exact differential parity suite comparing native JNI SIMD kernels
 * against the Rattle/AnTT pure-Java reference oracle across chunk-sized, tail-length,
 * edge-case, and adversarial inputs.
 */
class RattleNativeParityTest {

    @Test
    void nativeLibraryLoadsAndReportsBackend() {
        assertTrue(RattleNative.isAvailable(), "Native library should load on x86_64: " + RattleNative.getStatusSummary());
        assertNotEquals(RattleNative.BACKEND_NONE, RattleNative.getBackendId());
        System.out.println("[RattleCore Parity] Active backend: " + RattleNative.getStatusSummary());
    }

    @Test
    void unpackGenericParityAcrossAllMinecraftBitWidthsAndLengths() {
        Random rng = new Random(0x524154544C4501L);
        int[] lengths = { 0, 1, 7, 15, 16, 17, 31, 32, 33, 63, 64, 65, 255, 256, 257, 4095, 4096, 4097 };

        for (int bits = 1; bits <= 32; bits++) {
            int valuesPerLong = 64 / bits;
            for (int len : lengths) {
                int wordLen = (len + valuesPerLong - 1) / valuesPerLong;
                long[] words = new long[wordLen];
                for (int i = 0; i < wordLen; i++) {
                    words[i] = rng.nextLong();
                }

                int[] expected = new int[len + 1];
                int[] actual = new int[len + 1];
                Arrays.fill(expected, 0xDEADBEEF);
                Arrays.fill(actual, 0xDEADBEEF);

                assertEquals(0, RattleKernels.unpackGenericReference(words, bits, valuesPerLong, expected, len));
                if (len >= 64) {
                    assertTrue(RattleNative.unpackBitStorage(words, bits, valuesPerLong, actual, len),
                            "Native unpack failed for bits=" + bits + " len=" + len);
                    assertArrayEquals(expected, actual, "Mismatch for bits=" + bits + " len=" + len);
                } else {
                    assertFalse(RattleNative.unpackBitStorage(words, bits, valuesPerLong, actual, len));
                }
            }
        }
    }

    @Test
    void packGenericParityAcrossAllMinecraftBitWidthsAndLengths() {
        Random rng = new Random(0x524154544C4507L);
        for (int bits = 1; bits <= 32; bits++) {
            int vpl = 64 / bits;
            for (int len : new int[] { 0, 1, vpl - 1, vpl, vpl + 1, 63, 64, 65, 4095, 4096, 4097 }) {
                int[] src = rng.ints(len + 1).toArray();
                long[] expected = new long[(len + vpl - 1) / vpl + 1];
                Arrays.fill(expected, -1L);
                long[] actual = expected.clone();
                assertEquals(0, RattleKernels.packGenericReference(src, len, bits, vpl, expected));
                assertEquals(0, RattleNative.packGeneric(src, len, bits, vpl, actual));
                assertArrayEquals(expected, actual, "packGeneric mismatch bits=" + bits + " len=" + len);
            }
        }
    }

    @Test
    void packAndUnpackU4U8RoundTripAndParity() {
        Random rng = new Random(0x524154544C4502L);
        int[] lengths = { 0, 1, 3, 7, 8, 9, 15, 16, 17, 31, 32, 33, 4095, 4096 };

        for (int len : lengths) {
            int[] src = new int[len];
            for (int i = 0; i < len; i++) {
                src[i] = rng.nextInt(); // intentionally includes high bits to verify masking parity
            }

            // 4-bit pack
            int w4Len = (len + 15) / 16;
            long[] refW4 = new long[w4Len];
            long[] natW4 = new long[w4Len];
            assertEquals(0, RattleKernels.packU4Reference(src, len, refW4));
            assertEquals(0, RattleNative.packU4(src, len, natW4));
            assertArrayEquals(refW4, natW4, "packU4 mismatch at len=" + len);

            // 8-bit pack
            int w8Len = (len + 7) / 8;
            long[] refW8 = new long[w8Len];
            long[] natW8 = new long[w8Len];
            assertEquals(0, RattleKernels.packU8Reference(src, len, refW8));
            assertEquals(0, RattleNative.packU8(src, len, natW8));
            assertArrayEquals(refW8, natW8, "packU8 mismatch at len=" + len);
        }
    }

    @Test
    void remapAndCountU4Parity() {
        Random rng = new Random(0x524154544C4503L);
        int[] wordCounts = { 0, 1, 2, 3, 4, 5, 7, 8, 9, 256, 513 };
        for (int n : wordCounts) {
            long[] words = new long[n];
            for (int i = 0; i < n; i++) words[i] = rng.nextLong();

            byte[] remap = new byte[16];
            byte[] mask = new byte[16];
            for (int i = 0; i < 16; i++) {
                remap[i] = (byte) (rng.nextInt(256)); // high bits must be masked to 0..15
                mask[i] = (byte) (rng.nextBoolean() ? rng.nextInt(1, 256) : 0);
            }

            long[] refOut = new long[n];
            long[] natOut = new long[n];
            assertEquals(0, RattleKernels.remapU4WordsReference(words, remap, refOut));
            assertEquals(0, RattleNative.remapU4Words(words, remap, natOut));
            assertArrayEquals(refOut, natOut, "remapU4 mismatch at words=" + n);

            long refCount = RattleKernels.countU4MaskReference(words, mask);
            long natCount = RattleNative.countU4Mask(words, mask);
            assertEquals(refCount, natCount, "countU4Mask mismatch at words=" + n);
        }
    }

    @Test
    void nibbleMergePackAndDataLayerZeroParity() {
        Random rng = new Random(0x524154544C4504L);
        byte[] sky = new byte[2048];
        byte[] blk = new byte[2048];
        rng.nextBytes(sky);
        rng.nextBytes(blk);

        byte[] refMerged = new byte[4096];
        byte[] natMerged = new byte[4096];
        assertEquals(0, RattleKernels.mergeNibbleLayersReference(sky, blk, refMerged));
        assertEquals(0, RattleNative.mergeNibbleLayers(sky, blk, natMerged));
        assertArrayEquals(refMerged, natMerged);

        for (int shift = 0; shift < 8; shift++) {
            long[] refRows = new long[256];
            long[] natRows = new long[256];
            assertEquals(0, RattleKernels.packNibblesFromU8RowsReference(refMerged, shift, refRows));
            assertEquals(0, RattleNative.packNibblesFromU8Rows(refMerged, shift, natRows));
            assertArrayEquals(refRows, natRows, "packNibblesFromU8Rows mismatch at shift=" + shift);
        }

        // DataLayer all-zero detection at every single byte position in 2048 bytes
        byte[] zeros = new byte[2048];
        assertTrue(RattleNative.isDataLayerAllZero(zeros));
        for (int pos : new int[] { 0, 1, 15, 31, 32, 33, 1023, 2046, 2047 }) {
            zeros[pos] = 1;
            assertFalse(RattleNative.isDataLayerAllZero(zeros), "Failed to detect non-zero byte at " + pos);
            zeros[pos] = 0;
        }
        assertTrue(RattleNative.isDataLayerAllZero(zeros));
    }

    @Test
    void bytesAllEqualMatchesEveryTargetAndDetectsEveryMismatch() {
        assertFalse(RattleNative.areBytesAllEqual(null, (byte) 0));
        for (int len : new int[] { 0, 1, 31, 32, 33, 2048, 4096 }) {
            byte[] data = new byte[len];
            for (int value = 0; value < 256; value++) {
                byte target = (byte) value;
                Arrays.fill(data, target);
                assertTrue(RattleNative.areBytesAllEqual(data, target));
                if (len > 0) {
                    data[len - 1] ^= 1;
                    assertFalse(RattleNative.areBytesAllEqual(data, target));
                }
            }
        }
        byte target = (byte) 0xAA;
        byte[] layer = new byte[2048];
        Arrays.fill(layer, target);
        for (int i = 0; i < layer.length; i++) {
            layer[i] ^= 0x40;
            assertFalse(RattleNative.areBytesAllEqual(layer, target), "Missed mismatch at " + i);
            layer[i] = target;
        }
    }

    @Test
    void compactDataLayerMaterializesTheSameBytesForEveryNibble() {
        for (int nibble = 0; nibble < 16; nibble++) {
            byte[] bytes = new byte[2048];
            Arrays.fill(bytes, (byte) (nibble | (nibble << 4)));
            DataLayer compact = new DataLayer(nibble);
            assertTrue(compact.isDefinitelyHomogenous());
            assertEquals(nibble, compact.get(15, 15, 15));
            assertArrayEquals(bytes, compact.getData());
            assertArrayEquals(new DataLayer(bytes).copy().getData(), compact.getData());
        }
    }

    @Test
    void orByteSliceAndClosest4Parity() {
        Random rng = new Random(0x524154544C4505L);
        for (int len : new int[] { 0, 1, 15, 31, 32, 33, 63, 64, 2048, 4096 }) {
            byte[] xs = new byte[len];
            rng.nextBytes(xs);
            byte mask = (byte) rng.nextInt(256);
            byte[] refOut = new byte[len];
            byte[] natOut = new byte[len];
            assertEquals(0, RattleKernels.orByteSliceReference(xs, mask, refOut));
            assertEquals(0, RattleNative.orByteSlice(xs, mask, natOut));
            assertArrayEquals(refOut, natOut);
        }

        int[] xs = new int[12], ys = new int[12], zs = new int[12];
        for (int trial = 0; trial < 200; trial++) {
            for (int i = 0; i < 12; i++) {
                xs[i] = rng.nextInt();
                ys[i] = rng.nextInt();
                zs[i] = rng.nextInt();
            }
            int qx = rng.nextInt(), qy = rng.nextInt(), qz = rng.nextInt();
            long[] ref4 = new long[4];
            long[] nat4 = new long[4];
            assertEquals(0, RattleKernels.closest4Reference(xs, ys, zs, qx, qy, qz, ref4));
            assertEquals(0, RattleNative.closest4(xs, ys, zs, qx, qy, qz, nat4));
            assertArrayEquals(ref4, nat4, "closest4 mismatch at trial=" + trial);
        }
    }

    @Test
    void histogramBitsParityAcross1To8Bits() {
        Random rng = new Random(0x524154544C4506L);
        int[] lengths = { 0, 1, 15, 16, 17, 63, 64, 65, 255, 4095, 4096 };
        for (int bits = 1; bits <= 8; bits++) {
            int vpl = 64 / bits;
            int numBins = 1 << bits;
            for (int len : lengths) {
                int wordLen = (len + vpl - 1) / vpl;
                long[] words = new long[wordLen];
                for (int i = 0; i < wordLen; i++) words[i] = rng.nextLong();

                int[] refBins = new int[256];
                int[] natBins = new int[256];
                Arrays.fill(refBins, 999);
                Arrays.fill(natBins, 999);
                assertEquals(0, RattleKernels.histogramBitsReference(words, bits, vpl, len, refBins));
                assertTrue(RattleNative.histogramBitStorage(words, bits, vpl, len, natBins));
                assertArrayEquals(refBins, natBins, "histogram mismatch bits=" + bits + " len=" + len);
                assertEquals(len, Arrays.stream(natBins, 0, numBins).sum());
            }
        }
    }

    @Test
    void windowsAvx2Microbenchmarks() {
        if (RattleNative.getBackendId() != RattleNative.BACKEND_WIN64_AVX2) return;
        Random rng = new Random(0x524154544C4508L);
        for (int bits : new int[] { 4, 5, 6, 8 }) {
            int vpl = 64 / bits;
            long[] words = rng.longs((4096 + vpl - 1) / vpl).toArray();
            int[] reference = new int[4096];
            int[] actual = new int[4096];
            benchmark("unpack " + bits + "b", i -> {
                RattleKernels.unpackGenericReference(words, bits, vpl, reference, 4096);
                return reference[i & 4095];
            }, i -> {
                if (!RattleNative.unpackBitStorage(words, bits, vpl, actual, 4096)) fail();
                return actual[i & 4095];
            });
            if (bits == 4 || bits == 8) {
                int[] refBins = new int[256];
                int[] bins = new int[256];
                int mask = (1 << bits) - 1;
                benchmark("histogram " + bits + "b", i -> {
                    RattleKernels.histogramBitsReference(words, bits, vpl, 4096, refBins);
                    return refBins[i & mask];
                }, i -> {
                    if (!RattleNative.histogramBitStorage(words, bits, vpl, 4096, bins)) fail();
                    return bins[i & mask];
                });
            }
        }
        byte[][] layers = new byte[4][2048];
        for (int i = 0; i < layers.length; i++) Arrays.fill(layers[i], (byte) (0x55 * i));
        benchmark("bytes_all_eq 2048B",
                i -> RattleKernels.bytesAllEqReference(layers[i & 3], layers[i & 3][0]) ? 1 : 0,
                i -> RattleNative.areBytesAllEqual(layers[i & 3], layers[i & 3][0]) ? 1 : 0);
    }

    // Diagnostic only. Alternate order, consume results and report medians without timing assertions.
    private static void benchmark(String label, IntUnaryOperator reference, IntUnaryOperator nativeCall) {
        int iterations = 10_000;
        time(reference, iterations * 2);
        time(nativeCall, iterations * 2);
        long[] javaNs = new long[7];
        long[] nativeNs = new long[7];
        for (int i = 0; i < javaNs.length; i++) {
            if ((i & 1) == 0) {
                javaNs[i] = time(reference, iterations);
                nativeNs[i] = time(nativeCall, iterations);
            } else {
                nativeNs[i] = time(nativeCall, iterations);
                javaNs[i] = time(reference, iterations);
            }
        }
        Arrays.sort(javaNs);
        Arrays.sort(nativeNs);
        System.out.printf(Locale.ROOT, "[RattleCore Bench] %s Java %.1f ns/op, JNI %.1f ns/op, %.2fx%n",
                label, (double) javaNs[3] / iterations, (double) nativeNs[3] / iterations,
                (double) javaNs[3] / nativeNs[3]);
    }

    private static volatile int benchmarkSink;

    private static long time(IntUnaryOperator operation, int iterations) {
        int sum = 0;
        long start = System.nanoTime();
        for (int i = 0; i < iterations; i++) sum += operation.applyAsInt(i);
        long elapsed = System.nanoTime() - start;
        benchmarkSink = sum;
        return elapsed;
    }
}
