package dev.rattlecore;

/**
 * Pure-Java bit-exact reference implementations matching the Rattle/AnTT specifications
 * (`rattle-nibble`, `rattle-pack`, `rattle-unpack`, `rattle-light-closest`).
 * Used both as a zero-crash fallback on non-x86_64 platforms and as the oracle for parity tests.
 */
public final class RattleKernels {
    private RattleKernels() {
    }

    public static int unpackGenericReference(long[] words, int bits, int valuesPerLong, int[] out, int outLen) {
        if (outLen == 0) return 0;
        if (words == null || out == null || bits <= 0 || bits > 32 || valuesPerLong <= 0 || outLen > out.length) {
            return -1;
        }
        int needed = (outLen + valuesPerLong - 1) / valuesPerLong;
        if (words.length < needed) return -1;
        long mask = bits == 32 ? 0xFFFFFFFFL : (1L << bits) - 1L;
        int idx = 0;
        for (int wIdx = 0; wIdx < needed; wIdx++) {
            long w = words[wIdx];
            int count = Math.min(valuesPerLong, outLen - idx);
            for (int k = 0; k < count; k++) {
                out[idx++] = (int) (w & mask);
                w >>>= bits;
            }
        }
        return 0;
    }

    public static int packU4Reference(int[] src, int srcLen, long[] words) {
        if (srcLen == 0) return 0;
        if (src == null || words == null || srcLen < 0 || srcLen > src.length) return -1;
        int needed = (srcLen + 15) / 16;
        if (words.length < needed) return -1;
        for (int i = 0; i < needed; i++) {
            long w = 0L;
            int base = i * 16;
            int count = Math.min(16, srcLen - base);
            for (int k = 0; k < count; k++) {
                w |= ((long) (src[base + k] & 0xF)) << (k * 4);
            }
            words[i] = w;
        }
        return 0;
    }

    public static int packU8Reference(int[] src, int srcLen, long[] words) {
        if (srcLen == 0) return 0;
        if (src == null || words == null || srcLen < 0 || srcLen > src.length) return -1;
        int needed = (srcLen + 7) / 8;
        if (words.length < needed) return -1;
        for (int i = 0; i < needed; i++) {
            long w = 0L;
            int base = i * 8;
            int count = Math.min(8, srcLen - base);
            for (int k = 0; k < count; k++) {
                w |= ((long) (src[base + k] & 0xFF)) << (k * 8);
            }
            words[i] = w;
        }
        return 0;
    }

    public static int packGenericReference(int[] src, int srcLen, int bits, int valuesPerLong, long[] words) {
        if (srcLen == 0) return 0;
        if (src == null || words == null || srcLen < 0 || srcLen > src.length || bits <= 0 || bits > 32 || valuesPerLong <= 0) {
            return -1;
        }
        int needed = (srcLen + valuesPerLong - 1) / valuesPerLong;
        if (words.length < needed) return -1;
        long mask = bits == 32 ? 0xFFFFFFFFL : (1L << bits) - 1L;
        int idx = 0;
        for (int wIdx = 0; wIdx < needed; wIdx++) {
            int take = Math.min(valuesPerLong, srcLen - idx);
            long w = 0L;
            for (int k = take - 1; k >= 0; k--) {
                w = (w << bits) | ((long) src[idx + k] & mask);
            }
            words[wIdx] = w;
            idx += take;
        }
        return 0;
    }

    public static int remapU4WordsReference(long[] words, byte[] remap16, long[] out) {
        if (words == null || remap16 == null || out == null || remap16.length != 16 || out.length < words.length) {
            return -1;
        }
        for (int i = 0; i < words.length; i++) {
            long w = words[i];
            long r = 0L;
            for (int k = 0; k < 16; k++) {
                int nib = (int) ((w >>> (k * 4)) & 0xFL);
                r |= ((long) (remap16[nib] & 0xF)) << (k * 4);
            }
            out[i] = r;
        }
        return 0;
    }

    public static long countU4MaskReference(long[] words, byte[] mask16) {
        if (words == null || mask16 == null || mask16.length != 16) return -1L;
        long total = 0L;
        for (long w : words) {
            for (int k = 0; k < 16; k++) {
                int nib = (int) ((w >>> (k * 4)) & 0xFL);
                if (mask16[nib] != 0) total++;
            }
        }
        return Math.min(total, 0xFFFFFFFFL);
    }

    public static int histogramBitsReference(long[] words, int bits, int valuesPerLong, int count, int[] bins) {
        if (bits <= 0 || bits > 8 || valuesPerLong <= 0 || bins == null) return -1;
        int numBins = 1 << bits;
        if (bins.length < numBins) return -1;
        java.util.Arrays.fill(bins, 0, numBins, 0);
        if (count == 0) return 0;
        if (words == null || count < 0) return -1;
        int needed = (count + valuesPerLong - 1) / valuesPerLong;
        if (words.length < needed) return -1;
        long mask = (1L << bits) - 1L;
        int idx = 0;
        for (int wIdx = 0; wIdx < needed; wIdx++) {
            long w = words[wIdx];
            int take = Math.min(valuesPerLong, count - idx);
            for (int k = 0; k < take; k++) {
                bins[(int) (w & mask)]++;
                w >>>= bits;
                idx++;
            }
        }
        return 0;
    }

    public static int mergeNibbleLayersReference(byte[] sky, byte[] block, byte[] out) {
        if (sky == null || block == null || out == null || sky.length != 2048 || block.length != 2048 || out.length != 4096) {
            return -1;
        }
        for (int i = 0; i < 2048; i++) {
            int s = sky[i] & 0xFF;
            int b = block[i] & 0xFF;
            out[2 * i] = (byte) (((s & 0x0F) << 4) | (b & 0x0F));
            out[2 * i + 1] = (byte) ((s & 0xF0) | ((b >>> 4) & 0x0F));
        }
        return 0;
    }

    public static int packNibblesFromU8RowsReference(byte[] light, int shift, long[] outRows) {
        if (light == null || outRows == null || light.length != 4096 || shift < 0 || shift >= 8 || outRows.length < 256) {
            return -1;
        }
        for (int r = 0; r < 256; r++) {
            long row = 0L;
            int base = r * 16;
            for (int k = 0; k < 16; k++) {
                long nib = ((light[base + k] & 0xFF) >>> shift) & 0xFL;
                row |= nib << (k * 4);
            }
            outRows[r] = row;
        }
        return 0;
    }

    public static boolean bytesAllEqReference(byte[] data, byte target) {
        if (data == null) return false;
        for (byte b : data) {
            if (b != target) return false;
        }
        return true;
    }

    public static int orByteSliceReference(byte[] xs, byte mask, byte[] out) {
        if (xs == null || out == null || out.length < xs.length) return -1;
        for (int i = 0; i < xs.length; i++) {
            out[i] = (byte) (xs[i] | mask);
        }
        return 0;
    }

    public static int closest4Reference(int[] xs, int[] ys, int[] zs, int x, int y, int z, long[] out4) {
        if (xs == null || ys == null || zs == null || out4 == null
                || xs.length != 12 || ys.length != 12 || zs.length != 12 || out4.length < 4) {
            return -1;
        }
        long[] best = { -1L, -1L, -1L, -1L };
        for (int i = 0; i < 12; i++) {
            int dx = xs[i] - x;
            int dz = zs[i] - z;
            int dy = ys[i] - y;
            int dist = dx * dx + dz * dz + dy * dy;
            int biased = dist ^ 0x80000000;
            long key = (Integer.toUnsignedLong(biased) << 4) | Integer.toUnsignedLong(i);
            if (Long.compareUnsigned(key, best[3]) < 0) {
                best[3] = key;
                if (Long.compareUnsigned(best[3], best[2]) < 0) { long t = best[2]; best[2] = best[3]; best[3] = t; }
                if (Long.compareUnsigned(best[2], best[1]) < 0) { long t = best[1]; best[1] = best[2]; best[2] = t; }
                if (Long.compareUnsigned(best[1], best[0]) < 0) { long t = best[0]; best[0] = best[1]; best[1] = t; }
            }
        }
        System.arraycopy(best, 0, out4, 0, 4);
        return 0;
    }

    /** Pure-Java oracle matching rattle-unpack::scan_u4_section_heights bit-for-bit. */
    public static int scanU4SectionHeightsReference(
            long[] words, byte[] lut, int base, int count,
            byte[] rem, short[] heights, short[] left) {
        if (words == null || lut == null || rem == null || heights == null || left == null) return -1;
        if (words.length != 256 || lut.length != 16 || count < 0 || count > 7
                || rem.length != 256 || heights.length != 1792 || left.length != 7) {
            return -1;
        }
        if (count == 0) return 0;
        if (base < 0 || base > 65520) return -1;

        byte[] tmpRem = rem.clone();
        short[] tmpHeights = heights.clone();
        short[] tmpLeft = left.clone();

        for (int y = 15; y >= 0; y--) {
            short height = (short) (base + y);
            boolean any = false;
            int planeBase = y * 16;
            for (int col = 0; col < 256; col++) {
                int idx = (int) ((words[planeBase + (col >>> 4)] >>> ((col & 15) * 4)) & 0xFL);
                int h = (lut[idx] & 0xFF) & (tmpRem[col] & 0xFF);
                if (h != 0) {
                    any = true;
                    tmpRem[col] = (byte) ((tmpRem[col] & 0xFF) ^ h);
                    for (int m = 0; m < count; m++) {
                        if ((h & (1 << m)) != 0) {
                            int remLeft = tmpLeft[m] & 0xFFFF;
                            if (remLeft == 0) {
                                return -1;
                            }
                            tmpHeights[m * 256 + col] = height;
                            tmpLeft[m] = (short) (remLeft - 1);
                        }
                    }
                }
            }
            if (any) {
                boolean done = true;
                for (int m = 0; m < count; m++) {
                    if (tmpLeft[m] != 0) {
                        done = false;
                        break;
                    }
                }
                if (done) break;
            }
        }

        System.arraycopy(tmpRem, 0, rem, 0, 256);
        System.arraycopy(tmpHeights, 0, heights, 0, 1792);
        System.arraycopy(tmpLeft, 0, left, 0, 7);
        return 0;
    }

    /** Pure-Java oracle for 1..8-bit SimpleBitStorage section top-down heightmap scan. */
    public static int scanBitsSectionHeightsReference(
            long[] words, int bits, int valuesPerLong, byte[] lut, int lutLen, int base, int count,
            byte[] rem, short[] heights, short[] left) {
        if (words == null || lut == null || rem == null || heights == null || left == null) return -1;
        if (bits < 1 || bits > 8 || valuesPerLong != 64 / bits) return -1;
        int expectedLut = 1 << bits;
        if (lutLen != expectedLut || lut.length < lutLen || count < 0 || count > 7
                || rem.length != 256 || heights.length != 1792 || left.length != 7) {
            return -1;
        }
        int needed = (4096 + valuesPerLong - 1) / valuesPerLong;
        if (words.length < needed) return -1;
        if (count == 0) return 0;
        if (base < 0 || base > 65520) return -1;

        int[] unpacked = new int[4096];
        if (unpackGenericReference(words, bits, valuesPerLong, unpacked, 4096) != 0) {
            return -1;
        }

        byte[] tmpRem = rem.clone();
        short[] tmpHeights = heights.clone();
        short[] tmpLeft = left.clone();

        for (int y = 15; y >= 0; y--) {
            short height = (short) (base + y);
            boolean any = false;
            int planeBase = y * 256;
            for (int col = 0; col < 256; col++) {
                int r = tmpRem[col] & 0xFF;
                if (r == 0) continue;
                int h = (lut[unpacked[planeBase + col]] & 0xFF) & r;
                if (h != 0) {
                    any = true;
                    tmpRem[col] = (byte) (r ^ h);
                    for (int m = 0; m < count; m++) {
                        if ((h & (1 << m)) != 0) {
                            int remLeft = tmpLeft[m] & 0xFFFF;
                            if (remLeft == 0) {
                                return -1;
                            }
                            tmpHeights[m * 256 + col] = height;
                            tmpLeft[m] = (short) (remLeft - 1);
                        }
                    }
                }
            }
            if (any) {
                boolean done = true;
                for (int m = 0; m < count; m++) {
                    if (tmpLeft[m] != 0) {
                        done = false;
                        break;
                    }
                }
                if (done) break;
            }
        }

        System.arraycopy(tmpRem, 0, rem, 0, 256);
        System.arraycopy(tmpHeights, 0, heights, 0, 1792);
        System.arraycopy(tmpLeft, 0, left, 0, 7);
        return 0;
    }

    public static int bswapLongsToBytesReference(long[] src, int srcOff, int count, byte[] dst, int dstOff) {
        if (src == null || dst == null || srcOff < 0 || count < 0 || dstOff < 0) return -1;
        if ((long) srcOff + count > src.length || (long) dstOff + (long) count * 8L > dst.length) return -1;
        for (int i = 0; i < count; i++) {
            long v = src[srcOff + i];
            int p = dstOff + i * 8;
            dst[p + 0] = (byte) (v >>> 56);
            dst[p + 1] = (byte) (v >>> 48);
            dst[p + 2] = (byte) (v >>> 40);
            dst[p + 3] = (byte) (v >>> 32);
            dst[p + 4] = (byte) (v >>> 24);
            dst[p + 5] = (byte) (v >>> 16);
            dst[p + 6] = (byte) (v >>> 8);
            dst[p + 7] = (byte) v;
        }
        return 0;
    }

    public static int bswapBytesToLongsReference(byte[] src, int srcOff, long[] dst, int dstOff, int count) {
        if (src == null || dst == null || srcOff < 0 || dstOff < 0 || count < 0) return -1;
        if ((long) srcOff + (long) count * 8L > src.length || (long) dstOff + count > dst.length) return -1;
        for (int i = 0; i < count; i++) {
            int p = srcOff + i * 8;
            dst[dstOff + i] = ((long) (src[p + 0] & 0xFF) << 56)
                    | ((long) (src[p + 1] & 0xFF) << 48)
                    | ((long) (src[p + 2] & 0xFF) << 40)
                    | ((long) (src[p + 3] & 0xFF) << 32)
                    | ((long) (src[p + 4] & 0xFF) << 24)
                    | ((long) (src[p + 5] & 0xFF) << 16)
                    | ((long) (src[p + 6] & 0xFF) << 8)
                    | ((long) (src[p + 7] & 0xFF));
        }
        return 0;
    }

    public static int encodeVarIntSliceReference(int[] src, int srcOff, int count, byte[] dst, int dstOff, int dstLen) {
        if (src == null || dst == null || srcOff < 0 || count < 0 || dstOff < 0 || dstLen < 0) return -1;
        if ((long) srcOff + count > src.length || (long) dstOff + dstLen > dst.length) return -1;
        int pos = 0;
        for (int i = 0; i < count; i++) {
            int v = src[srcOff + i];
            while ((v & ~0x7F) != 0) {
                if (pos >= dstLen) return -1;
                dst[dstOff + pos++] = (byte) ((v & 0x7F) | 0x80);
                v >>>= 7;
            }
            if (pos >= dstLen) return -1;
            dst[dstOff + pos++] = (byte) v;
        }
        return pos;
    }

    public static int decodeVarIntSliceReference(byte[] src, int srcOff, int srcLen, int[] dst, int dstOff, int count) {
        if (src == null || dst == null || srcOff < 0 || srcLen < 0 || dstOff < 0 || count < 0) return -1;
        if ((long) srcOff + srcLen > src.length || (long) dstOff + count > dst.length) return -1;
        int pos = 0;
        for (int i = 0; i < count; i++) {
            int val = 0;
            int bytes = 0;
            byte b;
            do {
                if (pos >= srcLen) return -1;
                b = src[srcOff + pos++];
                val |= (b & 0x7F) << (bytes++ * 7);
                if (bytes > 5) return -1;
            } while ((b & 0x80) != 0);
            dst[dstOff + i] = val;
        }
        return pos;
    }
}
