package dev.rattlecore;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Zero-copy JNI loader and dispatcher for RattleCore native SIMD kernels.
 *
 * <ul>
 *   <li>On Linux x86-64: loads the Rattle PROVED ({@code Axioms: none}) {@code -O3} shared library + JNI shim.</li>
 *   <li>On Windows x86-64: loads the parity-verified AVX2/scalar DLL compiled against the exact same Rattle AnTT specs.</li>
 *   <li>On any other OS/architecture or load error: safely disables native hooks and falls back to vanilla Java.</li>
 * </ul>
 */
public final class RattleNative {
    public static final int BACKEND_NONE = 0;
    public static final int BACKEND_WIN64_AVX2 = 1;
    public static final int BACKEND_WIN64_SCALAR = 2;
    public static final int BACKEND_LINUX_RATTLE = 3;
    public static final int BACKEND_LINUX_AVX2 = 4;
    public static final int BACKEND_LINUX_SCALAR = 5;

    private static volatile boolean loadAttempted = false;
    private static volatile boolean available = false;
    private static volatile int backendId = BACKEND_NONE;
    private static volatile boolean hasAvx2 = false;
    private static volatile String statusMessage = "Not initialized";

    public static final AtomicLong STAT_UNPACK_CALLS = new AtomicLong();
    public static final AtomicLong STAT_HISTOGRAM_CALLS = new AtomicLong();
    public static final AtomicLong STAT_COPYFROM_CALLS = new AtomicLong();
    public static final AtomicLong STAT_DATALAYER_ZERO_CALLS = new AtomicLong();
    public static final AtomicLong STAT_DATALAYER_COMPACT_CALLS = new AtomicLong();
    public static final AtomicLong STAT_NIBBLE_MERGE_CALLS = new AtomicLong();
    public static final AtomicLong STAT_HEIGHTMAP_SECTIONS = new AtomicLong();
    public static final AtomicLong STAT_WIRE_OPS = new AtomicLong();

    private RattleNative() {
    }

    public static boolean isAvailable() {
        if (!loadAttempted) {
            ensureLoaded();
        }
        return available;
    }

    public static int getBackendId() {
        ensureLoaded();
        return backendId;
    }

    public static boolean hasAvx2() {
        ensureLoaded();
        return hasAvx2;
    }

    public static String getStatusSummary() {
        ensureLoaded();
        return statusMessage;
    }

    public static String getBackendDisplayName() {
        return switch (getBackendId()) {
            case BACKEND_LINUX_RATTLE -> "Linux x86-64 Rattle PROVED (-O3 ELF)";
            case BACKEND_LINUX_AVX2 -> "Linux x86-64 C AVX2";
            case BACKEND_LINUX_SCALAR -> "Linux x86-64 C Scalar";
            case BACKEND_WIN64_AVX2 -> "Windows x86-64 AVX2 (Rattle-Spec Parity Verified)";
            case BACKEND_WIN64_SCALAR -> "Windows x86-64 Scalar (Rattle-Spec Parity Verified)";
            default -> "Java Vanilla Fallback";
        };
    }

    public static synchronized void ensureLoaded() {
        if (loadAttempted) {
            return;
        }
        loadAttempted = true;

        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        boolean isX64 = arch.equals("amd64") || arch.equals("x86_64");

        if (!isX64) {
            statusMessage = "Unsupported arch (" + arch + "), using vanilla Java fallback";
            RattleCore.LOGGER.info("RattleCore: {}", statusMessage);
            return;
        }

        String resourcePath;
        String libPrefix;
        String libSuffix;
        if (os.contains("win")) {
            resourcePath = "/natives/windows-x86_64/rattlecore_native.dll";
            libPrefix = "rattlecore_native_";
            libSuffix = ".dll";
        } else if (os.contains("linux")) {
            resourcePath = "/natives/linux-x86_64/librattlecore_native.so";
            libPrefix = "librattlecore_native_";
            libSuffix = ".so";
        } else {
            statusMessage = "Unsupported OS (" + os + "), using vanilla Java fallback";
            RattleCore.LOGGER.info("RattleCore: {}", statusMessage);
            return;
        }

        try {
            // Optional override for development/testing: -Drattlecore.native.path=/abs/path/to/lib
            String override = System.getProperty("rattlecore.native.path");
            if (override != null && !override.isBlank()) {
                System.load(Path.of(override).toAbsolutePath().toString());
            } else {
                extractAndLoad(resourcePath, libPrefix, libSuffix, os.contains("linux"));
            }
            backendId = nativeBackendId();
            hasAvx2 = nativeHasAvx2();
            available = true;
            statusMessage = getBackendDisplayName() + (hasAvx2 ? " [AVX2]" : " [Scalar]");
            RattleCore.LOGGER.info("RattleCore native engine active: {}", statusMessage);
        } catch (Throwable t) {
            available = false;
            backendId = BACKEND_NONE;
            statusMessage = "Native load failed (" + t.getClass().getSimpleName() + ": " + t.getMessage() + "), using vanilla Java fallback";
            RattleCore.LOGGER.warn("RattleCore: {}", statusMessage);
        }
    }

    private static void extractAndLoad(String resourcePath, String prefix, String suffix, boolean isLinux) throws IOException {
        Path tempDir = Files.createTempDirectory("rattlecore_natives_");
        tempDir.toFile().deleteOnExit();

        // On Linux, also extract any bundled Rattle PROVED .so dependencies into the same temp dir so RPATH $ORIGIN finds them
        if (isLinux) {
            String[] deps = {
                    "libhorizon_rattle_nibble.so",
                    "libhorizon_rattle_pack.so",
                    "libhorizon_rattle_unpack.so",
                    "libhorizon_rattle_light_closest.so",
                    "libhorizon_rattle_mc_storage.so",
                    "libhorizon_rattle_mc_wire.so",
                    "libhorizon_rattle_java_props.so"
            };
            for (String dep : deps) {
                try (InputStream depIn = RattleNative.class.getResourceAsStream("/natives/linux-x86_64/" + dep)) {
                    if (depIn != null) {
                        Path depOut = tempDir.resolve(dep);
                        Files.copy(depIn, depOut, StandardCopyOption.REPLACE_EXISTING);
                        depOut.toFile().deleteOnExit();
                    }
                }
            }
        }

        try (InputStream in = RattleNative.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("Bundled native library missing: " + resourcePath);
            }
            Path outFile = tempDir.resolve(prefix + "bin" + suffix);
            Files.copy(in, outFile, StandardCopyOption.REPLACE_EXISTING);
            outFile.toFile().deleteOnExit();
            System.load(outFile.toAbsolutePath().toString());
        }
    }

    /* ---- High-level safe Java wrappers with automatic fallback ---- */

    public static boolean unpackBitStorage(long[] words, int bits, int valuesPerLong, int[] out, int outLen) {
        if (unpackBitStorageUntracked(words, bits, valuesPerLong, out, outLen)) {
            STAT_UNPACK_CALLS.incrementAndGet();
            return true;
        }
        return false;
    }

    /** Same native unpack path without incrementing gameplay telemetry (used by in-game Benchmark Lab). */
    public static boolean unpackBitStorageUntracked(long[] words, int bits, int valuesPerLong, int[] out, int outLen) {
        return isAvailable() && outLen >= 64 && nativeUnpackGeneric(words, bits, valuesPerLong, out, outLen) == 0;
    }

    public static boolean histogramBitStorage(long[] words, int bits, int valuesPerLong, int count, int[] bins) {
        if (bits <= 0 || bits > 8 || bins == null || bins.length < (1 << bits)) {
            return false;
        }
        if (isAvailable() && count >= 64) {
            int rc = nativeHistogramBits(words, bits, valuesPerLong, count, bins);
            if (rc == 0) {
                STAT_HISTOGRAM_CALLS.incrementAndGet();
                return true;
            }
        }
        if (RattleKernels.histogramBitsReference(words, bits, valuesPerLong, count, bins) == 0) {
            STAT_HISTOGRAM_CALLS.incrementAndGet();
            return true;
        }
        return false;
    }

    public static boolean isDataLayerAllZero(byte[] data) {
        if (data == null || data.length == 0) {
            return true;
        }
        if (isAvailable()) {
            STAT_DATALAYER_ZERO_CALLS.incrementAndGet();
            return nativeBytesAllZero(data);
        }
        for (byte b : data) {
            if (b != 0) {
                return false;
            }
        }
        return true;
    }

    public static boolean areBytesAllEqual(byte[] data, byte target) {
        if (data == null) return false;
        if (isAvailable()) return nativeBytesAllEq(data, target);
        return RattleKernels.bytesAllEqReference(data, target);
    }

    public static int packU4(int[] src, int srcLen, long[] outWords) {
        if (isAvailable()) {
            return nativePackU4(src, srcLen, outWords);
        }
        return RattleKernels.packU4Reference(src, srcLen, outWords);
    }

    public static int packU8(int[] src, int srcLen, long[] outWords) {
        if (isAvailable()) {
            return nativePackU8(src, srcLen, outWords);
        }
        return RattleKernels.packU8Reference(src, srcLen, outWords);
    }

    public static int packGeneric(int[] src, int srcLen, int bits, int valuesPerLong, long[] outWords) {
        if (isAvailable()) {
            return nativePackGeneric(src, srcLen, bits, valuesPerLong, outWords);
        }
        return RattleKernels.packGenericReference(src, srcLen, bits, valuesPerLong, outWords);
    }

    public static int remapU4Words(long[] words, byte[] remap16, long[] out) {
        if (isAvailable()) {
            return nativeRemapU4Words(words, remap16, out);
        }
        return RattleKernels.remapU4WordsReference(words, remap16, out);
    }

    public static long countU4Mask(long[] words, byte[] mask16) {
        if (isAvailable()) {
            return nativeCountU4Mask(words, mask16);
        }
        return RattleKernels.countU4MaskReference(words, mask16);
    }

    public static int mergeNibbleLayers(byte[] sky2048, byte[] block2048, byte[] out4096) {
        if (isAvailable()) {
            STAT_NIBBLE_MERGE_CALLS.incrementAndGet();
            return nativeMergeNibbleLayers(sky2048, block2048, out4096);
        }
        return RattleKernels.mergeNibbleLayersReference(sky2048, block2048, out4096);
    }

    public static int packNibblesFromU8Rows(byte[] light4096, int shift, long[] outRows256) {
        if (isAvailable()) {
            return nativePackNibblesFromU8Rows(light4096, shift, outRows256);
        }
        return RattleKernels.packNibblesFromU8RowsReference(light4096, shift, outRows256);
    }

    public static int orByteSlice(byte[] xs, byte mask, byte[] out) {
        if (isAvailable()) {
            return nativeOrByteSlice(xs, mask, out);
        }
        return RattleKernels.orByteSliceReference(xs, mask, out);
    }

    public static int closest4(int[] xs12, int[] ys12, int[] zs12, int x, int y, int z, long[] out4) {
        if (isAvailable()) {
            return nativeClosest4(xs12, ys12, zs12, x, y, z, out4);
        }
        return RattleKernels.closest4Reference(xs12, ys12, zs12, x, y, z, out4);
    }

    public static int scanU4SectionHeights(long[] words, byte[] lut, int base, int count,
                                           byte[] rem, short[] heights, short[] left) {
        if (isAvailable()) {
            return nativeScanU4SectionHeights(words, lut, base, count, rem, heights, left);
        }
        return RattleKernels.scanU4SectionHeightsReference(words, lut, base, count, rem, heights, left);
    }

    public static int scanBitsSectionHeights(long[] words, int bits, int valuesPerLong,
                                             byte[] lut, int lutLen, int base, int count,
                                             byte[] rem, short[] heights, short[] left) {
        if (isAvailable()) {
            return nativeScanBitsSectionHeights(words, bits, valuesPerLong, lut, lutLen, base, count, rem, heights, left);
        }
        return RattleKernels.scanBitsSectionHeightsReference(words, bits, valuesPerLong, lut, lutLen, base, count, rem, heights, left);
    }

    public static int bswapLongsToBytes(long[] src, int srcOff, int count, byte[] dst, int dstOff) {
        if (isAvailable()) {
            return nativeBswapLongsToBytes(src, srcOff, count, dst, dstOff);
        }
        return RattleKernels.bswapLongsToBytesReference(src, srcOff, count, dst, dstOff);
    }

    public static int bswapLongsToDirectBytes(long[] src, int srcOff, int count, ByteBuffer dst, int dstOff) {
        if (isAvailable() && dst != null && dst.isDirect() && !dst.isReadOnly()) {
            return nativeBswapLongsToDirectBytes(src, srcOff, count, dst, dstOff);
        }
        return -1;
    }

    public static int bswapBytesToLongs(byte[] src, int srcOff, long[] dst, int dstOff, int count) {
        if (isAvailable()) {
            return nativeBswapBytesToLongs(src, srcOff, dst, dstOff, count);
        }
        return RattleKernels.bswapBytesToLongsReference(src, srcOff, dst, dstOff, count);
    }

    public static int bswapDirectBytesToLongs(ByteBuffer src, int srcOff, long[] dst, int dstOff, int count) {
        if (isAvailable() && src != null && src.isDirect()) {
            return nativeBswapDirectBytesToLongs(src, srcOff, dst, dstOff, count);
        }
        return -1;
    }

    public static int encodeVarIntSlice(int[] src, int srcOff, int count, byte[] dst, int dstOff, int dstLen) {
        if (isAvailable()) {
            return nativeEncodeVarIntSlice(src, srcOff, count, dst, dstOff, dstLen);
        }
        return RattleKernels.encodeVarIntSliceReference(src, srcOff, count, dst, dstOff, dstLen);
    }

    public static int encodeVarIntSliceDirect(int[] src, int srcOff, int count, ByteBuffer dst, int dstOff, int dstLen) {
        if (isAvailable() && dst != null && dst.isDirect() && !dst.isReadOnly()) {
            return nativeEncodeVarIntSliceDirect(src, srcOff, count, dst, dstOff, dstLen);
        }
        return -1;
    }

    public static int decodeVarIntSlice(byte[] src, int srcOff, int srcLen, int[] dst, int dstOff, int count) {
        if (isAvailable()) {
            return nativeDecodeVarIntSlice(src, srcOff, srcLen, dst, dstOff, count);
        }
        return RattleKernels.decodeVarIntSliceReference(src, srcOff, srcLen, dst, dstOff, count);
    }

    public static int decodeVarIntSliceDirect(ByteBuffer src, int srcOff, int srcLen, int[] dst, int dstOff, int count) {
        if (isAvailable() && src != null && src.isDirect()) {
            return nativeDecodeVarIntSliceDirect(src, srcOff, srcLen, dst, dstOff, count);
        }
        return -1;
    }

    /* ---- Native JNI declarations ---- */

    private static native int nativeBackendId();
    private static native boolean nativeHasAvx2();
    private static native int nativeUnpackGeneric(long[] words, int bits, int valuesPerLong, int[] out, int outLen);
    private static native int nativePackU4(int[] src, int srcLen, long[] words);
    private static native int nativePackU8(int[] src, int srcLen, long[] words);
    private static native int nativePackGeneric(int[] src, int srcLen, int bits, int valuesPerLong, long[] words);
    private static native int nativeRemapU4Words(long[] words, byte[] remap, long[] out);
    private static native long nativeCountU4Mask(long[] words, byte[] mask);
    private static native int nativeHistogramBits(long[] words, int bits, int valuesPerLong, int count, int[] bins);
    private static native int nativeMergeNibbleLayers(byte[] sky, byte[] block, byte[] out);
    private static native int nativePackNibblesFromU8Rows(byte[] light, int shift, long[] outRows);
    private static native boolean nativeBytesAllZero(byte[] data);
    private static native boolean nativeBytesAllEq(byte[] data, byte target);
    private static native int nativeOrByteSlice(byte[] xs, byte mask, byte[] out);
    private static native int nativeClosest4(int[] xs, int[] ys, int[] zs, int x, int y, int z, long[] out4);
    private static native int nativeScanU4SectionHeights(long[] words, byte[] lut, int base, int count,
                                                         byte[] rem, short[] heights, short[] left);
    private static native int nativeScanBitsSectionHeights(long[] words, int bits, int valuesPerLong,
                                                           byte[] lut, int lutLen, int base, int count,
                                                           byte[] rem, short[] heights, short[] left);
    private static native int nativeBswapLongsToBytes(long[] src, int srcOff, int count, byte[] dst, int dstOff);
    private static native int nativeBswapLongsToDirectBytes(long[] src, int srcOff, int count, ByteBuffer dst, int dstOff);
    private static native int nativeBswapBytesToLongs(byte[] src, int srcOff, long[] dst, int dstOff, int count);
    private static native int nativeBswapDirectBytesToLongs(ByteBuffer src, int srcOff, long[] dst, int dstOff, int count);
    private static native int nativeEncodeVarIntSlice(int[] src, int srcOff, int count, byte[] dst, int dstOff, int dstLen);
    private static native int nativeEncodeVarIntSliceDirect(int[] src, int srcOff, int count, ByteBuffer dst, int dstOff, int dstLen);
    private static native int nativeDecodeVarIntSlice(byte[] src, int srcOff, int srcLen, int[] dst, int dstOff, int count);
    private static native int nativeDecodeVarIntSliceDirect(ByteBuffer src, int srcOff, int srcLen, int[] dst, int dstOff, int count);
}
