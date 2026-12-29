package dev.oxidecore;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicLong;

/**
 * JNI bridge and dynamic native loader for OxideCore's Rust SIMD library.
 *
 * <p>Supports explicit override via {@code -Doxidecore.native.path=/abs/path}, otherwise
 * extracts the bundled platform library for Windows x86-64 or Linux x86-64 into a temporary
 * directory. If the native library is missing, fails to load, or runs on an unsupported
 * OS/architecture, OxideCore silently falls back to 100% vanilla Java with zero crashes.
 */
public final class OxideNative {
    /** Bit 0: AVX2 + BMI1 + BMI2. */
    public static final int CPU_FEATURE_AVX2_BMI = 1;
    /** Bit 1: AES-NI. */
    public static final int CPU_FEATURE_AES_NI = 1 << 1;
    /** Bit 2: PCLMULQDQ + SSSE3. */
    public static final int CPU_FEATURE_PCLMUL_SSSE3 = 1 << 2;

    public static final int ERR_INVALID_ARGS = -1;
    public static final int ERR_BUFFER_TOO_SMALL = -2;
    public static final int ERR_CORRUPT_OR_FAIL = -3;

    public static final AtomicLong STAT_ZLIB_INFLATE_CALLS = new AtomicLong();
    public static final AtomicLong STAT_ZLIB_DEFLATE_CALLS = new AtomicLong();
    public static final AtomicLong STAT_AES_BYTES = new AtomicLong();
    public static final AtomicLong STAT_REGION_INFLATE_CALLS = new AtomicLong();
    public static final AtomicLong STAT_REGION_DEFLATE_CALLS = new AtomicLong();
    public static final AtomicLong STAT_MIPMAP_LEVELS = new AtomicLong();
    public static final AtomicLong STAT_EXPLOSIONS_ACCEL = new AtomicLong();
    public static final AtomicLong STAT_EXPLOSION_EXPOSURES_ACCEL = new AtomicLong();
    public static final AtomicLong STAT_NOISE_BATCH_POINTS = new AtomicLong();
    public static final AtomicLong STAT_NBT_GZIP_OPS = new AtomicLong();

    private static volatile boolean loadAttempted = false;
    private static volatile boolean available = false;
    private static volatile boolean v02NativeReady = false;
    private static volatile int cpuFeatures = 0;
    private static volatile String statusMessage = "Not initialized";

    private OxideNative() {
    }

    public static boolean isAvailable() {
        if (!loadAttempted) {
            ensureLoaded();
        }
        return available;
    }

    public static boolean isV02Available() {
        if (!loadAttempted) {
            ensureLoaded();
        }
        return available && v02NativeReady;
    }

    public static int getCpuFeatures() {
        ensureLoaded();
        return cpuFeatures;
    }

    public static boolean hasAvx2() {
        return (getCpuFeatures() & CPU_FEATURE_AVX2_BMI) != 0;
    }

    public static boolean hasAesNi() {
        return (getCpuFeatures() & CPU_FEATURE_AES_NI) != 0;
    }

    public static boolean hasPclmul() {
        return (getCpuFeatures() & CPU_FEATURE_PCLMUL_SSSE3) != 0;
    }

    public static String getStatusSummary() {
        ensureLoaded();
        return statusMessage;
    }

    public static synchronized void ensureLoaded() {
        if (loadAttempted) {
            return;
        }
        loadAttempted = true;

        try {
            String override = System.getProperty("oxidecore.native.path");
            if (override != null && !override.isBlank()) {
                System.load(Path.of(override).toAbsolutePath().toString());
            } else {
                String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
                boolean isX64 = arch.equals("amd64") || arch.equals("x86_64");
                if (!isX64) {
                    statusMessage = "Java Fallback (unsupported arch: " + arch + ")";
                    OxideCore.LOGGER.info("OxideCore: {}", statusMessage);
                    return;
                }

                String resourcePath;
                String fileName;
                if (os.contains("win")) {
                    resourcePath = "/natives/windows-x86_64/oxidecore_native.dll";
                    fileName = "oxidecore_native.dll";
                } else if (os.contains("linux")) {
                    resourcePath = "/natives/linux-x86_64/liboxidecore_native.so";
                    fileName = "liboxidecore_native.so";
                } else {
                    statusMessage = "Java Fallback (unsupported OS: " + os + ")";
                    OxideCore.LOGGER.info("OxideCore: {}", statusMessage);
                    return;
                }

                extractAndLoad(resourcePath, fileName);
            }

            cpuFeatures = nativeCpuFeatures();
            available = true;
            try {
                v02NativeReady = nativeGzipCompressBound(0) > 0;
            } catch (UnsatisfiedLinkError e) {
                v02NativeReady = false;
                OxideCore.LOGGER.info(
                        "OxideCore v0.2 native symbols not found in loaded binary; "
                                + "v0.2 subsystems (explosions/noise/gzip NBT) using vanilla Java fallback.");
            }
            statusMessage = formatStatus(cpuFeatures);
            OxideCore.LOGGER.info("OxideCore native engine active: {} (v0.2={})", statusMessage, v02NativeReady);
        } catch (Throwable t) {
            available = false;
            v02NativeReady = false;
            cpuFeatures = 0;
            statusMessage = "Java Fallback";
            OxideCore.LOGGER.info("OxideCore native library unavailable ({}: {}); using vanilla Java fallback.",
                    t.getClass().getSimpleName(), t.getMessage());
        }
    }

    private static void extractAndLoad(String resourcePath, String fileName) throws IOException {
        try (InputStream in = OxideNative.class.getResourceAsStream(resourcePath)) {
            if (in == null) {
                throw new IOException("Bundled native resource not found: " + resourcePath);
            }
            Path tempDir = Files.createTempDirectory("oxidecore_natives_");
            tempDir.toFile().deleteOnExit();
            Path outFile = tempDir.resolve(fileName);
            Files.copy(in, outFile, StandardCopyOption.REPLACE_EXISTING);
            outFile.toFile().deleteOnExit();
            System.load(outFile.toAbsolutePath().toString());
        }
    }

    private static String formatStatus(int features) {
        List<String> flags = new ArrayList<>(3);
        if ((features & CPU_FEATURE_AVX2_BMI) != 0) {
            flags.add("AVX2");
        }
        if ((features & CPU_FEATURE_AES_NI) != 0) {
            flags.add("AES-NI");
        }
        if ((features & CPU_FEATURE_PCLMUL_SSSE3) != 0) {
            flags.add("PCLMUL");
        }
        if (flags.isEmpty()) {
            return "Rust Native [Scalar]";
        }
        return "Rust Native [" + String.join("+", flags) + "]";
    }

    /* ---- Safe public Java wrappers ---- */

    public static int zlibInflateDirect(ByteBuffer src, int srcOff, int srcLen,
                                        ByteBuffer dst, int dstOff, int dstCap) {
        if (!isAvailable() || src == null || dst == null || !src.isDirect() || !dst.isDirect()) {
            return ERR_INVALID_ARGS;
        }
        return nativeZlibInflateDirect(src, srcOff, srcLen, dst, dstOff, dstCap);
    }

    public static int zlibInflateArray(byte[] src, int srcOff, int srcLen,
                                       byte[] dst, int dstOff, int dstCap) {
        if (!isAvailable() || src == null || dst == null) {
            return ERR_INVALID_ARGS;
        }
        return nativeZlibInflateArray(src, srcOff, srcLen, dst, dstOff, dstCap);
    }

    public static int zlibDeflateDirect(ByteBuffer src, int srcOff, int srcLen,
                                        ByteBuffer dst, int dstOff, int dstCap, int level) {
        if (!isAvailable() || src == null || dst == null || !src.isDirect() || !dst.isDirect()) {
            return ERR_INVALID_ARGS;
        }
        return nativeZlibDeflateDirect(src, srcOff, srcLen, dst, dstOff, dstCap, clampLevel(level));
    }

    public static int zlibDeflateArray(byte[] src, int srcOff, int srcLen,
                                       byte[] dst, int dstOff, int dstCap, int level) {
        if (!isAvailable() || src == null || dst == null) {
            return ERR_INVALID_ARGS;
        }
        return nativeZlibDeflateArray(src, srcOff, srcLen, dst, dstOff, dstCap, clampLevel(level));
    }

    public static int zlibCompressBound(int srcLen) {
        if (!isAvailable() || srcLen < 0) {
            return ERR_INVALID_ARGS;
        }
        return nativeZlibCompressBound(srcLen);
    }

    public static OxideAesCipher createAesCipher(byte[] key16, boolean encrypt) {
        if (!isAvailable() || key16 == null || key16.length != 16) {
            return null;
        }
        long handle = nativeAesCfb8Create(key16, encrypt);
        if (handle == 0L) {
            return null;
        }
        return new OxideAesCipher(handle);
    }

    static void aesCfb8Free(long handle) {
        if (handle != 0L && available) {
            nativeAesCfb8Free(handle);
        }
    }

    static int aesCfb8ProcessDirect(long handle, ByteBuffer src, int srcOff,
                                    ByteBuffer dst, int dstOff, int len) {
        if (handle == 0L || !available || src == null || dst == null || !src.isDirect() || !dst.isDirect()) {
            return ERR_INVALID_ARGS;
        }
        return nativeAesCfb8ProcessDirect(handle, src, srcOff, dst, dstOff, len);
    }

    static int aesCfb8ProcessArray(long handle, byte[] src, int srcOff,
                                   byte[] dst, int dstOff, int len) {
        if (handle == 0L || !available || src == null || dst == null) {
            return ERR_INVALID_ARGS;
        }
        return nativeAesCfb8ProcessArray(handle, src, srcOff, dst, dstOff, len);
    }

    public static int mipmapHasTransparent(long pixelsPtr, int width, int height) {
        if (!isAvailable() || pixelsPtr == 0L || width <= 0 || height <= 0) {
            return ERR_INVALID_ARGS;
        }
        return nativeMipmapHasTransparent(pixelsPtr, width, height);
    }

    public static int mipmapDownsample(long srcPtr, int srcW, int srcH,
                                       long dstPtr, int dstW, int dstH,
                                       boolean hasAlpha, float[] pow22) {
        if (!isAvailable() || srcPtr == 0L || dstPtr == 0L || pow22 == null || pow22.length < 256) {
            return ERR_INVALID_ARGS;
        }
        return nativeMipmapDownsample(srcPtr, srcW, srcH, dstPtr, dstW, dstH, hasAlpha, pow22);
    }

    /* ---- Safe public Java wrappers (v0.2 subsystems) ---- */

    public static int explosionRaycast(
            float[] resistGrid,
            int originX, int originY, int originZ,
            int sideX, int sideY, int sideZ,
            int minBuildY, int maxBuildY,
            double expX, double expY, double expZ,
            float[] rayStrengths1352,
            int[] outPackedOffsets) {
        if (!isV02Available() || resistGrid == null || rayStrengths1352 == null || outPackedOffsets == null
                || sideX <= 0 || sideY <= 0 || sideZ <= 0 || rayStrengths1352.length < 1352) {
            return ERR_INVALID_ARGS;
        }
        return nativeExplosionRaycast(
                resistGrid, originX, originY, originZ,
                sideX, sideY, sideZ, minBuildY, maxBuildY,
                expX, expY, expZ, rayStrengths1352, outPackedOffsets);
    }

    public static int explosionEntityExposureBatch(
            byte[] cellKindGrid,
            int originX, int originY, int originZ,
            int sideX, int sideY, int sideZ,
            double expX, double expY, double expZ,
            double[] entityAabbs6, int entityCount,
            float[] outExposures) {
        if (!isV02Available() || cellKindGrid == null || entityAabbs6 == null || outExposures == null
                || sideX <= 0 || sideY <= 0 || sideZ <= 0
                || entityCount <= 0 || entityAabbs6.length < entityCount * 6 || outExposures.length < entityCount) {
            return ERR_INVALID_ARGS;
        }
        return nativeExplosionEntityExposureBatch(
                cellKindGrid, originX, originY, originZ,
                sideX, sideY, sideZ, expX, expY, expZ,
                entityAabbs6, entityCount, outExposures);
    }

    public static long noiseCreatePerlin(
            byte[] permsFlat,
            double[] xos, double[] yos, double[] zos,
            double[] amps, double[] freqs, double[] valueFactors,
            int octaveCount) {
        if (!isV02Available() || permsFlat == null || xos == null || yos == null || zos == null
                || amps == null || freqs == null || valueFactors == null
                || octaveCount <= 0
                || permsFlat.length < octaveCount * 256
                || xos.length < octaveCount || yos.length < octaveCount || zos.length < octaveCount
                || amps.length < octaveCount || freqs.length < octaveCount || valueFactors.length < octaveCount) {
            return 0L;
        }
        return nativeNoiseCreatePerlin(permsFlat, xos, yos, zos, amps, freqs, valueFactors, octaveCount);
    }

    public static void noiseFree(long handle) {
        if (handle != 0L && available && v02NativeReady) {
            nativeNoiseFree(handle);
        }
    }

    public static int noiseEvalPerlinBatch(
            long handle,
            double[] xs, double[] ys, double[] zs,
            int count, double[] out) {
        if (!isV02Available() || handle == 0L || xs == null || ys == null || zs == null || out == null
                || count <= 0 || xs.length < count || ys.length < count || zs.length < count || out.length < count) {
            return ERR_INVALID_ARGS;
        }
        return nativeNoiseEvalPerlinBatch(handle, xs, ys, zs, count, out);
    }

    public static int noiseEvalNormalBatch(
            long firstHandle, long secondHandle, double valueFactor,
            double[] xs, double[] ys, double[] zs,
            int count, double[] out) {
        if (!isV02Available() || firstHandle == 0L || secondHandle == 0L
                || xs == null || ys == null || zs == null || out == null
                || count <= 0 || xs.length < count || ys.length < count || zs.length < count || out.length < count) {
            return ERR_INVALID_ARGS;
        }
        return nativeNoiseEvalNormalBatch(firstHandle, secondHandle, valueFactor, xs, ys, zs, count, out);
    }

    public static int noiseEvalBlendedBatch(
            long minLimitHandle, long maxLimitHandle, long mainHandle,
            double xzMultiplier, double yMultiplier,
            double xzFactor, double yFactor, double smearScaleMultiplier,
            int[] blockXs, int[] blockYs, int[] blockZs,
            int count, double[] out) {
        if (!isV02Available() || minLimitHandle == 0L || maxLimitHandle == 0L || mainHandle == 0L
                || blockXs == null || blockYs == null || blockZs == null || out == null
                || count <= 0 || blockXs.length < count || blockYs.length < count
                || blockZs.length < count || out.length < count) {
            return ERR_INVALID_ARGS;
        }
        return nativeNoiseEvalBlendedBatch(
                minLimitHandle, maxLimitHandle, mainHandle,
                xzMultiplier, yMultiplier, xzFactor, yFactor, smearScaleMultiplier,
                blockXs, blockYs, blockZs, count, out);
    }

    public static int gzipCompressBound(int srcLen) {
        if (!isV02Available() || srcLen < 0) {
            return ERR_INVALID_ARGS;
        }
        return nativeGzipCompressBound(srcLen);
    }

    public static int gzipInflateArray(
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap) {
        if (!isV02Available() || src == null || dst == null) {
            return ERR_INVALID_ARGS;
        }
        return nativeGzipInflateArray(src, srcOff, srcLen, dst, dstOff, dstCap);
    }

    public static int gzipDeflateArray(
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap, int level) {
        if (!isV02Available() || src == null || dst == null) {
            return ERR_INVALID_ARGS;
        }
        return nativeGzipDeflateArray(src, srcOff, srcLen, dst, dstOff, dstCap, clampLevel(level));
    }

    private static int clampLevel(int level) {
        if (level < OxideConfig.MIN_COMPRESSION_LEVEL) {
            return OxideConfig.MIN_COMPRESSION_LEVEL;
        }
        if (level > OxideConfig.MAX_COMPRESSION_LEVEL) {
            return OxideConfig.MAX_COMPRESSION_LEVEL;
        }
        return level;
    }

    /* ---- Exact 12 JNI native declarations (v0.1, UNCHANGED) ---- */

    private static native int nativeCpuFeatures();
    private static native int nativeZlibInflateDirect(ByteBuffer src, int srcOff, int srcLen, ByteBuffer dst, int dstOff, int dstCap);
    private static native int nativeZlibInflateArray(byte[] src, int srcOff, int srcLen, byte[] dst, int dstOff, int dstCap);
    private static native int nativeZlibDeflateDirect(ByteBuffer src, int srcOff, int srcLen, ByteBuffer dst, int dstOff, int dstCap, int level);
    private static native int nativeZlibDeflateArray(byte[] src, int srcOff, int srcLen, byte[] dst, int dstOff, int dstCap, int level);
    private static native int nativeZlibCompressBound(int srcLen);
    private static native long nativeAesCfb8Create(byte[] key16, boolean encrypt);
    private static native void nativeAesCfb8Free(long handle);
    private static native int nativeAesCfb8ProcessDirect(long handle, ByteBuffer src, int srcOff, ByteBuffer dst, int dstOff, int len);
    private static native int nativeAesCfb8ProcessArray(long handle, byte[] src, int srcOff, byte[] dst, int dstOff, int len);
    private static native int nativeMipmapHasTransparent(long pixelsPtr, int width, int height);
    private static native int nativeMipmapDownsample(long srcPtr, int srcW, int srcH, long dstPtr, int dstW, int dstH, boolean hasAlpha, float[] pow22);

    /* ---- Exact 10 JNI native declarations (v0.2, byte-for-byte contract with oxide-native) ---- */

    // ---- Explosion Engine ----
    private static native int nativeExplosionRaycast(
            float[] resistGrid,
            int originX, int originY, int originZ,
            int sideX, int sideY, int sideZ,
            int minBuildY, int maxBuildY,
            double expX, double expY, double expZ,
            float[] rayStrengths1352,
            int[] outPackedOffsets);

    private static native int nativeExplosionEntityExposureBatch(
            byte[] cellKindGrid,
            int originX, int originY, int originZ,
            int sideX, int sideY, int sideZ,
            double expX, double expY, double expZ,
            double[] entityAabbs6, int entityCount,
            float[] outExposures);

    // ---- Worldgen Noise Batch Engine ----
    private static native long nativeNoiseCreatePerlin(
            byte[] permsFlat,
            double[] xos, double[] yos, double[] zos,
            double[] amps, double[] freqs, double[] valueFactors,
            int octaveCount);

    private static native void nativeNoiseFree(long handle);

    private static native int nativeNoiseEvalPerlinBatch(
            long handle,
            double[] xs, double[] ys, double[] zs,
            int count, double[] out);

    private static native int nativeNoiseEvalNormalBatch(
            long firstHandle, long secondHandle, double valueFactor,
            double[] xs, double[] ys, double[] zs,
            int count, double[] out);

    private static native int nativeNoiseEvalBlendedBatch(
            long minLimitHandle, long maxLimitHandle, long mainHandle,
            double xzMultiplier, double yMultiplier,
            double xzFactor, double yFactor, double smearScaleMultiplier,
            int[] blockXs, int[] blockYs, int[] blockZs,
            int count, double[] out);

    // ---- Gzip NBT Codec ----
    private static native int nativeGzipCompressBound(int srcLen);

    private static native int nativeGzipInflateArray(
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap);

    private static native int nativeGzipDeflateArray(
            byte[] src, int srcOff, int srcLen,
            byte[] dst, int dstOff, int dstCap, int level);
}
