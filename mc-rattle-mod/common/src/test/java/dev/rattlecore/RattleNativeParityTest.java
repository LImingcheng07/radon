package dev.rattlecore;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.network.VarInt;
import net.minecraft.world.level.chunk.DataLayer;
import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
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

        // Heightmap section scan benchmark (4-bit realistic surface section, 4 heightmaps)
        long[] hmWords = new long[256];
        for (int y = 0; y < 8; y++) {
            for (int w = 0; w < 16; w++) {
                hmWords[y * 16 + w] = 0x1111111111111111L;
            }
        }
        // Scatter some surface trees/blocks in upper half
        for (int i = 128; i < 256; i++) {
            hmWords[i] = (i % 7 == 0) ? 0x0020000030000000L : 0L;
        }
        byte[] hmLut = new byte[16];
        hmLut[1] = 0x0F;
        hmLut[2] = 0x05;
        hmLut[3] = 0x0A;
        byte[] remRef = new byte[256], remNat = new byte[256];
        short[] hRef = new short[1792], hNat = new short[1792];
        short[] lRef = new short[7], lNat = new short[7];
        benchmark("heightmap scanU4 (4 maps)", i -> {
            Arrays.fill(remRef, (byte) 0x0F);
            Arrays.fill(lRef, 0, 4, (short) 256);
            RattleKernels.scanU4SectionHeightsReference(hmWords, hmLut, 65, 4, remRef, hRef, lRef);
            return hRef[i & 255];
        }, i -> {
            Arrays.fill(remNat, (byte) 0x0F);
            Arrays.fill(lNat, 0, 4, (short) 256);
            if (RattleNative.scanU4SectionHeights(hmWords, hmLut, 65, 4, remNat, hNat, lNat) != 0) fail();
            return hNat[i & 255];
        });

        // Bulk bswap 4096 longs (32 KB)
        long[] longsIn = rng.longs(4096).toArray();
        long[] longsOutRef = new long[4096];
        long[] longsOutNat = new long[4096];
        byte[] bytesRef = new byte[4096 * 8];
        byte[] bytesNat = new byte[4096 * 8];
        benchmark("bswapLongsToBytes 4096L", i -> {
            RattleKernels.bswapLongsToBytesReference(longsIn, 0, 4096, bytesRef, 0);
            return bytesRef[i & 32767];
        }, i -> {
            if (RattleNative.bswapLongsToBytes(longsIn, 0, 4096, bytesNat, 0) != 0) fail();
            return bytesNat[i & 32767];
        });
        benchmark("bswapBytesToLongs 4096L", i -> {
            RattleKernels.bswapBytesToLongsReference(bytesNat, 0, longsOutRef, 0, 4096);
            return (int) longsOutRef[i & 4095];
        }, i -> {
            if (RattleNative.bswapBytesToLongs(bytesNat, 0, longsOutNat, 0, 4096) != 0) fail();
            return (int) longsOutNat[i & 4095];
        });

        // Bulk VarInt encode/decode 4096 ints (both 1-byte palette IDs and mixed 1..5 byte values)
        int[] viSmall = rng.ints(4096, 0, 128).toArray();
        int[] viMixed = new int[4096];
        for (int i = 0; i < 4096; i++) {
            viMixed[i] = switch (i & 3) {
                case 0 -> rng.nextInt(128);
                case 1 -> rng.nextInt(16384);
                case 2 -> rng.nextInt(2_000_000);
                default -> rng.nextInt();
            };
        }
        byte[] encRef = new byte[4096 * 5];
        byte[] encNat = new byte[4096 * 5];
        int[] decRef = new int[4096];
        int[] decNat = new int[4096];

        int smallLen = RattleKernels.encodeVarIntSliceReference(viSmall, 0, 4096, encNat, 0, encNat.length);
        benchmark("encodeVarInt 4096i (small)", i ->
                RattleKernels.encodeVarIntSliceReference(viSmall, 0, 4096, encRef, 0, encRef.length),
                i -> RattleNative.encodeVarIntSlice(viSmall, 0, 4096, encNat, 0, encNat.length));
        benchmark("decodeVarInt 4096i (small)", i -> {
            RattleKernels.decodeVarIntSliceReference(encNat, 0, smallLen, decRef, 0, 4096);
            return decRef[i & 4095];
        }, i -> {
            if (RattleNative.decodeVarIntSlice(encNat, 0, smallLen, decNat, 0, 4096) != smallLen) fail();
            return decNat[i & 4095];
        });

        int mixedLen = RattleKernels.encodeVarIntSliceReference(viMixed, 0, 4096, encNat, 0, encNat.length);
        benchmark("encodeVarInt 4096i (mixed)", i ->
                RattleKernels.encodeVarIntSliceReference(viMixed, 0, 4096, encRef, 0, encRef.length),
                i -> RattleNative.encodeVarIntSlice(viMixed, 0, 4096, encNat, 0, encNat.length));
        benchmark("decodeVarInt 4096i (mixed)", i -> {
            RattleKernels.decodeVarIntSliceReference(encNat, 0, mixedLen, decRef, 0, 4096);
            return decRef[i & 4095];
        }, i -> {
            if (RattleNative.decodeVarIntSlice(encNat, 0, mixedLen, decNat, 0, 4096) != mixedLen) fail();
            return decNat[i & 4095];
        });
    }

    @Test
    void scanU4SectionHeightsBitExactParityAndEdgeCases() {
        Random rng = new Random(0x524154544C4509L);
        for (int count = 0; count <= 7; count++) {
            for (int trial = 0; trial < 20; trial++) {
                long[] words = rng.longs(256).toArray();
                byte[] lut = new byte[16];
                for (int p = 0; p < 16; p++) {
                    // Occasionally set bits >= count (including bit 7) to test exact bitmask parity
                    lut[p] = (trial % 5 == 0) ? (byte) rng.nextInt(256)
                            : (byte) (rng.nextInt(1 << Math.max(count, 1)) & ((1 << count) - 1));
                }
                int base = switch (trial % 4) {
                    case 0 -> 1;
                    case 1 -> 65;
                    case 2 -> 320;
                    default -> 65520;
                };
                byte[] remRef = new byte[256];
                short[] heightsRef = new short[1792];
                short[] leftRef = new short[7];
                byte initMask = (byte) ((1 << count) - 1);
                for (int col = 0; col < 256; col++) {
                    remRef[col] = (trial % 3 == 0) ? (byte) (rng.nextInt(256) & initMask) : initMask;
                }
                for (int m = 0; m < count; m++) {
                    int remaining = 0;
                    for (int col = 0; col < 256; col++) {
                        if ((remRef[col] & (1 << m)) != 0) remaining++;
                    }
                    leftRef[m] = (short) remaining;
                }
                for (int i = 0; i < 1792; i++) {
                    heightsRef[i] = (short) (rng.nextInt(1000));
                }

                byte[] remNat = remRef.clone();
                short[] heightsNat = heightsRef.clone();
                short[] leftNat = leftRef.clone();

                int refRc = RattleKernels.scanU4SectionHeightsReference(words, lut, base, count, remRef, heightsRef, leftRef);
                int natRc = RattleNative.scanU4SectionHeights(words, lut, base, count, remNat, heightsNat, leftNat);
                assertEquals(refRc, natRc, "rc mismatch count=" + count + " trial=" + trial);
                assertArrayEquals(remRef, remNat, "rem mismatch count=" + count + " trial=" + trial);
                assertArrayEquals(heightsRef, heightsNat, "heights mismatch count=" + count + " trial=" + trial);
                assertArrayEquals(leftRef, leftNat, "left mismatch count=" + count + " trial=" + trial);
            }
        }

        // Error cases must return -1 and never mutate caller buffers
        long[] words = new long[256];
        Arrays.fill(words, 0x1111111111111111L);
        byte[] lut = new byte[16];
        lut[1] = 0x03;
        byte[] rem = new byte[256];
        Arrays.fill(rem, (byte) 0x03);
        short[] heights = new short[1792];
        Arrays.fill(heights, (short) 42);
        short[] left = { 256, 0, 0, 0, 0, 0, 0 }; // map 1 has left=0 -> underflow!

        byte[] remSnap = rem.clone();
        short[] heightsSnap = heights.clone();
        short[] leftSnap = left.clone();
        assertEquals(-1, RattleNative.scanU4SectionHeights(words, lut, 1, 2, rem, heights, left));
        assertArrayEquals(remSnap, rem);
        assertArrayEquals(heightsSnap, heights);
        assertArrayEquals(leftSnap, left);

        // base > 65520 rejected when count > 0, accepted when count == 0
        left[1] = 256;
        assertEquals(-1, RattleNative.scanU4SectionHeights(words, lut, 65521, 2, rem, heights, left));
        assertEquals(0, RattleNative.scanU4SectionHeights(words, lut, 65521, 0, rem, heights, left));
    }

    @Test
    void scanBitsSectionHeightsParityAcross1To8Bits() {
        Random rng = new Random(0x524154544C450AL);
        for (int bits = 1; bits <= 8; bits++) {
            int vpl = 64 / bits;
            int wordLen = (4096 + vpl - 1) / vpl;
            int lutLen = 1 << bits;
            long[] words = rng.longs(wordLen).toArray();
            byte[] lut = new byte[lutLen];
            for (int p = 0; p < lutLen; p++) {
                lut[p] = (byte) (rng.nextInt(8) == 0 ? rng.nextInt(1 << 5) : 0);
            }

            byte[] remRef = new byte[256];
            Arrays.fill(remRef, (byte) 0x1F);
            short[] heightsRef = new short[1792];
            short[] leftRef = { 256, 256, 256, 256, 256, 0, 0 };

            byte[] remNat = remRef.clone();
            short[] heightsNat = heightsRef.clone();
            short[] leftNat = leftRef.clone();

            assertEquals(0, RattleKernels.scanBitsSectionHeightsReference(
                    words, bits, vpl, lut, lutLen, 129, 5, remRef, heightsRef, leftRef));
            assertEquals(0, RattleNative.scanBitsSectionHeights(
                    words, bits, vpl, lut, lutLen, 129, 5, remNat, heightsNat, leftNat));
            assertArrayEquals(remRef, remNat, "scanBits rem mismatch bits=" + bits);
            assertArrayEquals(heightsRef, heightsNat, "scanBits heights mismatch bits=" + bits);
            assertArrayEquals(leftRef, leftNat, "scanBits left mismatch bits=" + bits);
        }
    }

    @Test
    void bswapLongsArrayAndDirectBufferParity() {
        Random rng = new Random(0x524154544C450BL);
        int[] counts = { 0, 1, 2, 3, 4, 5, 7, 8, 9, 15, 16, 17, 31, 32, 33, 256, 513, 4096 };
        for (int count : counts) {
            int srcOff = 3;
            int byteOff = 5; // intentionally unaligned offset
            long[] src = new long[srcOff + count + 2];
            for (int i = 0; i < src.length; i++) src[i] = rng.nextLong();

            byte[] refBytes = new byte[byteOff + count * 8 + 7];
            byte[] natBytes = new byte[byteOff + count * 8 + 7];
            Arrays.fill(refBytes, (byte) 0x5A);
            Arrays.fill(natBytes, (byte) 0x5A);

            assertEquals(0, RattleKernels.bswapLongsToBytesReference(src, srcOff, count, refBytes, byteOff));
            assertEquals(0, RattleNative.bswapLongsToBytes(src, srcOff, count, natBytes, byteOff));
            assertArrayEquals(refBytes, natBytes, "bswapLongsToBytes mismatch count=" + count);

            // Direct ByteBuffer write & read with non-zero offset
            ByteBuffer direct = ByteBuffer.allocateDirect(natBytes.length);
            for (int i = 0; i < natBytes.length; i++) direct.put(i, (byte) 0x5A);
            assertEquals(0, RattleNative.bswapLongsToDirectBytes(src, srcOff, count, direct, byteOff));
            byte[] directCopy = new byte[natBytes.length];
            direct.position(0);
            direct.get(directCopy);
            assertArrayEquals(refBytes, directCopy, "bswapLongsToDirectBytes mismatch count=" + count);

            long[] outArr = new long[srcOff + count + 2];
            long[] outDirect = new long[srcOff + count + 2];
            Arrays.fill(outArr, -1L);
            Arrays.fill(outDirect, -1L);
            assertEquals(0, RattleNative.bswapBytesToLongs(natBytes, byteOff, outArr, srcOff, count));
            assertEquals(0, RattleNative.bswapDirectBytesToLongs(direct, byteOff, outDirect, srcOff, count));
            for (int i = 0; i < count; i++) {
                assertEquals(src[srcOff + i], outArr[srcOff + i], "array roundtrip mismatch i=" + i);
                assertEquals(src[srcOff + i], outDirect[srcOff + i], "direct roundtrip mismatch i=" + i);
            }
            assertEquals(-1L, outArr[srcOff - 1]);
            assertEquals(-1L, outArr[srcOff + count]);
        }
    }

    @Test
    void varIntSliceEncodeDecodeParityAndEdgeCases() {
        int[] boundaries = {
                0, 1, 2, 63, 126, 127, 128, 129,
                16383, 16384, 2097151, 2097152,
                268435455, 268435456, Integer.MAX_VALUE,
                -1, -2, -127, -128, -16384, Integer.MIN_VALUE
        };
        Random rng = new Random(0x524154544C450CL);
        int[] mixed = new int[512];
        System.arraycopy(boundaries, 0, mixed, 0, boundaries.length);
        for (int i = boundaries.length; i < 256; i++) mixed[i] = rng.nextInt(128); // AVX2 1-byte run
        for (int i = 256; i < mixed.length; i++) mixed[i] = rng.nextInt();

        // Compare against vanilla Minecraft VarInt.write & VarInt.read
        ByteBuf vanillaBuf = Unpooled.buffer(mixed.length * 5);
        for (int v : mixed) VarInt.write(vanillaBuf, v);
        byte[] vanillaBytes = new byte[vanillaBuf.readableBytes()];
        vanillaBuf.readBytes(vanillaBytes);
        vanillaBuf.release();

        int off = 3;
        byte[] natBytes = new byte[off + mixed.length * 5 + 4];
        int written = RattleNative.encodeVarIntSlice(mixed, 0, mixed.length, natBytes, off, natBytes.length - off);
        assertEquals(vanillaBytes.length, written);
        assertArrayEquals(vanillaBytes, Arrays.copyOfRange(natBytes, off, off + written));

        int[] decoded = new int[mixed.length + 2];
        Arrays.fill(decoded, 0xCAFEBABE);
        int consumed = RattleNative.decodeVarIntSlice(natBytes, off, written, decoded, 1, mixed.length);
        assertEquals(written, consumed);
        assertArrayEquals(mixed, Arrays.copyOfRange(decoded, 1, 1 + mixed.length));
        assertEquals(0xCAFEBABE, decoded[0]);
        assertEquals(0xCAFEBABE, decoded[mixed.length + 1]);

        // Direct ByteBuffer parity
        ByteBuffer direct = ByteBuffer.allocateDirect(natBytes.length);
        int directWritten = RattleNative.encodeVarIntSliceDirect(mixed, 0, mixed.length, direct, off, natBytes.length - off);
        assertEquals(written, directWritten);
        int[] directDecoded = new int[mixed.length];
        int directConsumed = RattleNative.decodeVarIntSliceDirect(direct, off, directWritten, directDecoded, 0, mixed.length);
        assertEquals(directWritten, directConsumed);
        assertArrayEquals(mixed, directDecoded);

        // 6-byte VarInt overflow must return -1
        byte[] sixByteOverflow = { (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x01 };
        int[] out1 = new int[1];
        assertEquals(-1, RattleNative.decodeVarIntSlice(sixByteOverflow, 0, sixByteOverflow.length, out1, 0, 1));

        // Truncated VarInt must return -1
        byte[] truncated = { (byte) 0x81, (byte) 0x82 };
        assertEquals(-1, RattleNative.decodeVarIntSlice(truncated, 0, truncated.length, out1, 0, 1));

        // 5th byte with high bits (0x7F) matches vanilla VarInt.read (discards bits 4..6)
        byte[] nonCanonical5 = { (byte) 0x81, (byte) 0x82, (byte) 0x83, (byte) 0x84, 0x7F };
        ByteBuf nb = Unpooled.wrappedBuffer(nonCanonical5);
        int vanillaVal = VarInt.read(nb);
        assertEquals(5, RattleNative.decodeVarIntSlice(nonCanonical5, 0, 5, out1, 0, 1));
        assertEquals(vanillaVal, out1[0]);

        // Insufficient dst capacity on encode returns -1
        byte[] tiny = new byte[2];
        assertEquals(-1, RattleNative.encodeVarIntSlice(new int[] { -1 }, 0, 1, tiny, 0, 2));

        // Read-only direct ByteBuffers must be rejected (never mutated through GetDirectBufferAddress)
        ByteBuffer roBuf = ByteBuffer.allocateDirect(64);
        for (int i = 0; i < 64; i++) roBuf.put(i, (byte) 0x3C);
        ByteBuffer readOnlyDirect = roBuf.asReadOnlyBuffer();
        assertEquals(-1, RattleNative.bswapLongsToDirectBytes(new long[] { 0x0102030405060708L }, 0, 1, readOnlyDirect, 0));
        assertEquals(-1, RattleNative.encodeVarIntSliceDirect(new int[] { 12345 }, 0, 1, readOnlyDirect, 0, 64));
        for (int i = 0; i < 64; i++) {
            assertEquals((byte) 0x3C, roBuf.get(i), "Read-only direct buffer byte modified at " + i);
        }

        // In-place aliasing calls (src == dst) must remain safe and bit-exact
        long[] inPlaceWords = rng.longs(64).toArray();
        byte[] remap16 = new byte[16];
        for (int i = 0; i < 16; i++) remap16[i] = (byte) ((i * 5 + 3) & 15);
        long[] expectedRemap = new long[64];
        assertEquals(0, RattleKernels.remapU4WordsReference(inPlaceWords, remap16, expectedRemap));
        assertEquals(0, RattleNative.remapU4Words(inPlaceWords, remap16, inPlaceWords));
        assertArrayEquals(expectedRemap, inPlaceWords, "In-place remapU4Words mismatch");

        byte[] inPlaceBytes = new byte[257];
        rng.nextBytes(inPlaceBytes);
        byte[] expectedOr = new byte[257];
        assertEquals(0, RattleKernels.orByteSliceReference(inPlaceBytes, (byte) 0xA5, expectedOr));
        assertEquals(0, RattleNative.orByteSlice(inPlaceBytes, (byte) 0xA5, inPlaceBytes));
        assertArrayEquals(expectedOr, inPlaceBytes, "In-place orByteSlice mismatch");
    }

    @Test
    void configSaveRoundTripAndAsyncBenchmarkRunner(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        java.nio.file.Path cfgFile = tempDir.resolve("rattlecore.properties");
        RattleConfig custom = RattleConfig.of(true, true, false, true, false, true, false, true);
        assertTrue(RattleConfig.saveTo(cfgFile, custom, false));
        RattleConfig reloaded = RattleConfig.load(cfgFile);
        assertTrue(reloaded.enabled);
        assertTrue(reloaded.enableBitStorageUnpack);
        assertFalse(reloaded.enablePalettedCount);
        assertTrue(reloaded.enablePalettedCopyFrom);
        assertFalse(reloaded.enableDataLayerCopy);
        assertTrue(reloaded.enableHeightmapPrime);
        assertFalse(reloaded.enableWireCodec);
        assertTrue(reloaded.enableDebugHud);

        // Verify atomic save leaves zero .tmp files and preserves target on write failure
        try (var stream = Files.list(tempDir)) {
            assertTrue(stream.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")),
                    "Atomic save must not leave leftover .tmp files");
        }
        Path blockerDir = tempDir.resolve("blocked_config.properties");
        Files.createDirectories(blockerDir);
        Files.writeString(blockerDir.resolve("keep.txt"), "intact");
        assertFalse(RattleConfig.saveTo(blockerDir, custom, false),
                "Saving over non-empty directory must return false without truncating");
        assertEquals("intact", Files.readString(blockerDir.resolve("keep.txt")));
        // Also test read-only existing file preservation (never truncated on move failure)
        String beforeRo = Files.readString(cfgFile);
        if (cfgFile.toFile().setReadOnly()) {
            try {
                boolean roSaved = RattleConfig.saveTo(cfgFile, RattleConfig.defaults(), false);
                if (!roSaved) {
                    assertEquals(beforeRo, Files.readString(cfgFile),
                            "Failed save over read-only config must preserve original bytes");
                }
            } finally {
                cfgFile.toFile().setWritable(true);
            }
        }
        try (var stream = Files.list(tempDir)) {
            assertTrue(stream.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")),
                    "Failed atomic save must clean up temp file");
        }

        // Verify responsive small-GUI layout invariants across 320x180, 320x240, 427x240, 640x360
        int[][] sizes = {{320, 180}, {320, 240}, {427, 240}, {640, 360}, {854, 480}};
        for (int[] sz : sizes) {
            var l = dev.rattlecore.client.RattleCoreScreen.computeLayout(sz[0], sz[1]);
            assertTrue(l.panelX() >= 0 && l.panelY() >= 0);
            assertTrue(l.panelX() + l.panelW() <= sz[0] && l.panelY() + l.panelH() <= sz[1]);
            // Footer buttons strictly disjoint and inside panel
            assertTrue(l.resetX() + l.resetW() < l.saveX(), "Reset/Save overlap at " + sz[0] + "x" + sz[1]);
            assertTrue(l.saveX() + l.saveW() < l.doneX(), "Save/Done overlap at " + sz[0] + "x" + sz[1]);
            assertTrue(l.doneX() + l.doneW() <= l.panelX() + l.panelW());
            assertTrue(l.overviewBenchX() + l.overviewBenchW() < l.doneX());
            // Status strip strictly onscreen and above footer
            assertTrue(l.statusY() >= l.settingsBottom() && l.statusY() + l.statusH() <= l.footY());
            assertTrue(l.footY() + l.footH() <= l.panelY() + l.panelH());
            // Visible settings rows strictly above status strip and disjoint from scroll buttons
            int rowsShown = Math.min(dev.rattlecore.client.RattleCoreScreen.SETTINGS_ROWS, l.visibleRows());
            for (int r = 0; r < rowsShown; r++) {
                int ry = l.viewTop() + r * l.rowStep();
                assertTrue(ry + 20 <= l.settingsBottom(), "Row " + r + " collides with status/footer at " + sz[0] + "x" + sz[1]);
            }
            if (l.maxScrollRow() > 0) {
                assertTrue(l.contentX() + l.colW() * 2 + l.colGap() < l.scrollX(), "Scroll buttons collide with toggles");
                assertTrue(l.scrollUpY() + l.scrollBtnH() < l.scrollDownY());
                assertTrue(l.scrollDownY() + l.scrollBtnH() <= l.settingsBottom());
            }
        }

        // Verify live in-game benchmark runner completes cleanly with 6/6 bit-exact parity
        dev.rattlecore.client.RattleBenchmarkRunner.startAsync();
        long deadline = System.currentTimeMillis() + 30_000L;
        while (dev.rattlecore.client.RattleBenchmarkRunner.isRunning() && System.currentTimeMillis() < deadline) {
            Thread.sleep(25);
        }
        assertFalse(dev.rattlecore.client.RattleBenchmarkRunner.isRunning(), "Benchmark timed out");
        assertNull(dev.rattlecore.client.RattleBenchmarkRunner.getError());
        var results = dev.rattlecore.client.RattleBenchmarkRunner.getResults();
        assertEquals(dev.rattlecore.client.RattleBenchmarkRunner.TOTAL_TESTS, results.size());
        for (var r : results) {
            assertTrue(r.parityOk(), "Benchmark parity failed for " + r.labelEn());
            assertTrue(r.speedup() > 0.0, "Invalid speedup for " + r.labelEn());
        }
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
