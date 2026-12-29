package dev.oxidecore;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Random;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.Inflater;
import java.util.zip.InflaterInputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Comprehensive JUnit 5 test suite for OxideCore.
 *
 * <p>Tests config parsing, WeakHashMap cipher registry lifecycle, region zlib stream
 * interoperability (both with and without the native library), and—when the native
 * library is loaded via {@code -Doxidecore.native.path} or bundled resources—full
 * byte-for-byte parity against Java reference implementations for zlib, AES-128-CFB8,
 * and Minecraft's mipmap generator.
 */
class OxideParityTest {

    @Test
    void configDefaultsAndFileCreation(@TempDir Path tempDir) {
        Path cfgPath = tempDir.resolve("config").resolve("oxidecore.properties");
        assertFalse(Files.exists(cfgPath));

        OxideConfig cfg = OxideConfig.load(cfgPath);
        assertTrue(Files.exists(cfgPath), "Missing config file should be auto-created");
        assertTrue(cfg.enabled);
        assertTrue(cfg.enableNetworkCompression);
        assertTrue(cfg.enableNetworkEncryption);
        assertTrue(cfg.enableRegionCompression);
        assertTrue(cfg.enableMipmapAcceleration);
        assertTrue(cfg.enableDebugHud);
        assertEquals(6, cfg.compressionLevel);
    }

    @Test
    void configParsingAndClamping() {
        OxideConfig disabled = OxideConfig.fromPropertiesText("""
                # Master switch disables all hooks except debug HUD
                enabled = false
                enable_network_compression = true
                enable_network_encryption = true
                enable_region_compression = true
                enable_mipmap_acceleration = true
                enable_debug_hud : false
                compression_level = 99
                """);
        assertFalse(disabled.enabled);
        assertFalse(disabled.enableNetworkCompression);
        assertFalse(disabled.enableNetworkEncryption);
        assertFalse(disabled.enableRegionCompression);
        assertFalse(disabled.enableMipmapAcceleration);
        assertFalse(disabled.enableDebugHud);
        assertEquals(9, disabled.compressionLevel);

        OxideConfig lowLevel = OxideConfig.fromPropertiesText("""
                ! Alternative comment syntax
                compression_level = 0
                enable_network_encryption = false
                enable_mipmap_acceleration = false
                """);
        assertTrue(lowLevel.enabled);
        assertTrue(lowLevel.enableNetworkCompression);
        assertFalse(lowLevel.enableNetworkEncryption);
        assertTrue(lowLevel.enableRegionCompression);
        assertFalse(lowLevel.enableMipmapAcceleration);
        assertEquals(1, lowLevel.compressionLevel);

        OxideConfig invalidLevel = OxideConfig.fromPropertiesText("compression_level = not_a_number\n");
        assertEquals(6, invalidLevel.compressionLevel);
    }

    @Test
    void mixinPluginKryptonDetectionAndGuards() {
        assertFalse(OxideMixinPlugin.detectKryptonOrVelocityNative(),
                "Krypton / Velocity-Native should not be detected in vanilla test classpath");
        OxideMixinPlugin plugin = new OxideMixinPlugin();
        // Before onLoad, defaults to allowing mixins safely
        assertTrue(plugin.shouldApplyMixin("net.minecraft.network.CompressionDecoder",
                "dev.oxidecore.mixin.CompressionDecoderMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.chunk.storage.RegionFileVersion",
                "dev.oxidecore.mixin.RegionFileVersionMixin"));
    }

    @Test
    void cipherRegistryLifecycleAndValidation() throws Exception {
        byte[] key16 = new byte[16];
        for (int i = 0; i < 16; i++) {
            key16[i] = (byte) (i * 13 + 7);
        }

        Cipher enc = Cipher.getInstance("AES/CFB8/NoPadding");
        enc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key16, "AES"), new IvParameterSpec(key16));

        OxideCipherRegistry.register(enc, key16, true);
        // Mutating caller's array must not mutate stored key
        key16[0] ^= (byte) 0xFF;

        OxideCipherRegistry.CipherKeyInfo info = OxideCipherRegistry.lookup(enc);
        assertNotNull(info);
        assertTrue(info.encrypt());
        assertEquals(7, info.key16()[0]);
        assertEquals(16, info.key16().length);

        // Non-16-byte keys and nulls must be ignored cleanly
        Cipher badCipher = Cipher.getInstance("AES/CFB8/NoPadding");
        OxideCipherRegistry.register(badCipher, new byte[24], false);
        assertNull(OxideCipherRegistry.lookup(badCipher));
        OxideCipherRegistry.register(null, new byte[16], true);
        assertNull(OxideCipherRegistry.lookup(null));

        // Explicit removal works
        assertNotNull(OxideCipherRegistry.remove(enc));
        assertNull(OxideCipherRegistry.lookup(enc));

        // WeakHashMap allows GC reclamation of unreferenced Cipher entries
        Cipher ephemeral = Cipher.getInstance("AES/CFB8/NoPadding");
        OxideCipherRegistry.register(ephemeral, new byte[16], false);
        assertNotNull(OxideCipherRegistry.lookup(ephemeral));
        WeakReference<Cipher> ref = new WeakReference<>(ephemeral);
        ephemeral = null;
        for (int i = 0; i < 20 && ref.get() != null; i++) {
            System.gc();
            Thread.sleep(10);
        }
        // Trigger WeakHashMap expungeStaleEntries via lookup
        OxideCipherRegistry.lookup(badCipher);
        if (ref.get() == null) {
            assertEquals(0, OxideCipherRegistry.size());
        }
    }

    @Test
    void zlibStreamsRoundTripWithJavaStandardStreams() throws Exception {
        Random rng = new Random(0xC0FFEE1234L);
        byte[][] payloads = new byte[][]{
                new byte[0],
                "Hello Minecraft 1.21.1 OxideCore!".getBytes(StandardCharsets.UTF_8),
                makeRepetitiveChunkPayload(65536),
                makeRandomBytes(rng, 32768),
                makeRepetitiveChunkPayload(196608)
        };

        for (byte[] payload : payloads) {
            // 1. OxideZlibStreams.wrapOutput -> Java InflaterInputStream
            ByteArrayOutputStream oxideCompressed = new ByteArrayOutputStream();
            try (OutputStream out = OxideZlibStreams.wrapOutput(oxideCompressed, 6)) {
                out.write(payload);
            }
            byte[] inflatedByJava;
            try (InputStream in = new InflaterInputStream(new ByteArrayInputStream(oxideCompressed.toByteArray()))) {
                inflatedByJava = in.readAllBytes();
            }
            assertArrayEquals(payload, inflatedByJava, "Oxide output must inflate via vanilla Java InflaterInputStream");

            // 2. Java DeflaterOutputStream -> OxideZlibStreams.wrapInput
            ByteArrayOutputStream javaCompressed = new ByteArrayOutputStream();
            try (DeflaterOutputStream dos = new DeflaterOutputStream(javaCompressed)) {
                dos.write(payload);
            }
            byte[] inflatedByOxide;
            try (InputStream in = OxideZlibStreams.wrapInput(new ByteArrayInputStream(javaCompressed.toByteArray()))) {
                inflatedByOxide = in.readAllBytes();
            }
            assertArrayEquals(payload, inflatedByOxide, "Vanilla Java DeflaterOutputStream must inflate via OxideZlibStreams");

            // 3. OxideZlibStreams.wrapOutput -> OxideZlibStreams.wrapInput
            byte[] roundTripped;
            try (InputStream in = OxideZlibStreams.wrapInput(new ByteArrayInputStream(oxideCompressed.toByteArray()))) {
                roundTripped = in.readAllBytes();
            }
            assertArrayEquals(payload, roundTripped, "OxideZlibStreams full round-trip mismatch");
        }

        // Corrupt zlib stream should fail gracefully with IOException on read (never crash JVM)
        byte[] garbage = new byte[]{0x01, 0x02, 0x03, 0x04, 0x05, 0x06, 0x07, 0x08};
        try (InputStream badIn = OxideZlibStreams.wrapInput(new ByteArrayInputStream(garbage))) {
            assertThrows(IOException.class, badIn::readAllBytes);
        }
    }

    @Test
    void nativeZlibParityWhenLoaded() throws Exception {
        Assumptions.assumeTrue(OxideNative.isAvailable(),
                "Native library not loaded (set -Doxidecore.native.path to run native parity tests)");

        Random rng = new Random(0x5A17_BEEFL);
        byte[][] payloads = new byte[][]{
                "Short packet payload".getBytes(StandardCharsets.UTF_8),
                makeRepetitiveChunkPayload(32768),
                makeRandomBytes(rng, 16384),
                makeRepetitiveChunkPayload(131072)
        };

        int[] levels = {1, 6, 9};
        for (byte[] plain : payloads) {
            int bound = OxideNative.zlibCompressBound(plain.length);
            assertTrue(bound > 0);

            for (int level : levels) {
                // Array deflate with non-zero offsets
                byte[] srcPadded = new byte[plain.length + 11];
                System.arraycopy(plain, 0, srcPadded, 5, plain.length);
                byte[] compPadded = new byte[bound + 13];

                int compLen = OxideNative.zlibDeflateArray(srcPadded, 5, plain.length, compPadded, 7, bound, level);
                assertTrue(compLen > 0, "Native array deflate failed with code " + compLen);

                // Verify Java Inflater decodes native-deflated bytes identically
                byte[] javaDecoded = javaInflate(compPadded, 7, compLen, plain.length);
                assertArrayEquals(plain, javaDecoded, "Java Inflater mismatch on level " + level);

                // Verify native array inflate with non-zero offsets
                byte[] outPadded = new byte[plain.length + 9];
                int infLen = OxideNative.zlibInflateArray(compPadded, 7, compLen, outPadded, 3, plain.length);
                assertEquals(plain.length, infLen);
                assertArrayEquals(plain, Arrays.copyOfRange(outPadded, 3, 3 + infLen));

                // Direct ByteBuffer round-trip with non-zero offsets
                ByteBuffer srcDirect = ByteBuffer.allocateDirect(plain.length + 16);
                srcDirect.position(4);
                srcDirect.put(plain);
                ByteBuffer compDirect = ByteBuffer.allocateDirect(bound + 16);
                int directCompLen = OxideNative.zlibDeflateDirect(srcDirect, 4, plain.length, compDirect, 6, bound, level);
                assertTrue(directCompLen > 0);

                ByteBuffer outDirect = ByteBuffer.allocateDirect(plain.length + 16);
                int directInfLen = OxideNative.zlibInflateDirect(compDirect, 6, directCompLen, outDirect, 8, plain.length);
                assertEquals(plain.length, directInfLen);
                byte[] directOutBytes = new byte[plain.length];
                outDirect.position(8);
                outDirect.get(directOutBytes);
                assertArrayEquals(plain, directOutBytes);
            }

            // Java Deflater -> Native inflate
            byte[] javaComp = javaDeflate(plain, 6);
            byte[] nativeFromJava = new byte[plain.length];
            int decodedLen = OxideNative.zlibInflateArray(javaComp, 0, javaComp.length, nativeFromJava, 0, nativeFromJava.length);
            assertEquals(plain.length, decodedLen);
            assertArrayEquals(plain, nativeFromJava);
        }

        // Buffer-too-small returns -2
        byte[] sample = makeRepetitiveChunkPayload(8192);
        byte[] comp = javaDeflate(sample, 6);
        byte[] tiny = new byte[16];
        assertEquals(OxideNative.ERR_BUFFER_TOO_SMALL,
                OxideNative.zlibInflateArray(comp, 0, comp.length, tiny, 0, tiny.length));

        // Corrupt input returns < 0
        byte[] corrupt = {0x78, (byte) 0x9C, 0x00, 0x11, 0x22, 0x33};
        byte[] dst = new byte[64];
        assertTrue(OxideNative.zlibInflateArray(corrupt, 0, corrupt.length, dst, 0, dst.length) < 0);
    }

    @Test
    void nativeAesCfb8ParityAgainstJceWhenLoaded() throws Exception {
        Assumptions.assumeTrue(OxideNative.isAvailable(),
                "Native library not loaded (set -Doxidecore.native.path to run native parity tests)");

        Random rng = new Random(0xAE5_CF88L);
        byte[] key = makeRandomBytes(rng, 16);
        int[] chunkSizes = {1, 2, 7, 15, 16, 17, 31, 64, 257, 4096};

        Cipher jceEnc = Cipher.getInstance("AES/CFB8/NoPadding");
        jceEnc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
        Cipher jceDec = Cipher.getInstance("AES/CFB8/NoPadding");
        jceDec.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));

        try (OxideAesCipher nativeEnc = OxideNative.createAesCipher(key, true);
             OxideAesCipher nativeDec = OxideNative.createAesCipher(key, false)) {
            assertNotNull(nativeEnc);
            assertNotNull(nativeDec);

            // Stream across both array and direct buffers to verify continuous CFB8 shift-register state
            for (int idx = 0; idx < chunkSizes.length; idx++) {
                int len = chunkSizes[idx];
                byte[] plain = makeRandomBytes(rng, len);
                byte[] expectedCipher = jceEnc.update(plain);
                byte[] actualCipher = new byte[len];
                byte[] actualPlain = new byte[len];

                if ((idx & 1) == 0) {
                    byte[] paddedIn = new byte[len + 10];
                    System.arraycopy(plain, 0, paddedIn, 3, len);
                    byte[] paddedOut = new byte[len + 10];
                    assertEquals(0, nativeEnc.processArray(paddedIn, 3, paddedOut, 5, len));
                    System.arraycopy(paddedOut, 5, actualCipher, 0, len);

                    byte[] paddedPlain = new byte[len + 10];
                    assertEquals(0, nativeDec.processArray(paddedOut, 5, paddedPlain, 2, len));
                    System.arraycopy(paddedPlain, 2, actualPlain, 0, len);
                } else {
                    ByteBuffer inBuf = ByteBuffer.allocateDirect(len + 16);
                    inBuf.position(4);
                    inBuf.put(plain);
                    ByteBuffer cipherBuf = ByteBuffer.allocateDirect(len + 16);
                    assertEquals(0, nativeEnc.processDirect(inBuf, 4, cipherBuf, 6, len));
                    cipherBuf.position(6);
                    cipherBuf.get(actualCipher);

                    ByteBuffer plainBuf = ByteBuffer.allocateDirect(len + 16);
                    assertEquals(0, nativeDec.processDirect(cipherBuf, 6, plainBuf, 8, len));
                    plainBuf.position(8);
                    plainBuf.get(actualPlain);
                }

                assertArrayEquals(expectedCipher, actualCipher, "AES-128-CFB8 encrypt mismatch at chunk " + idx);
                assertArrayEquals(plain, actualPlain, "AES-128-CFB8 decrypt mismatch at chunk " + idx);
                assertArrayEquals(plain, jceDec.update(actualCipher), "JCE decrypt of native ciphertext mismatch");
            }

            nativeEnc.close();
            nativeEnc.close(); // idempotent
            assertTrue(nativeEnc.isClosed());
        }
    }

    @Test
    void mipmapReferenceAlgorithmSanity() {
        float[] pow22 = buildPow22();

        int white = 0xFFFFFFFF;
        assertEquals(white, referenceAlphaBlend(white, white, white, white, false, pow22));
        assertEquals(white, referenceAlphaBlend(white, white, white, white, true, pow22));
        assertEquals(0, referenceAlphaBlend(0, 0, 0, 0, true, pow22));
    }

    @Test
    void nativeMipmapParityWhenLoaded() {
        Assumptions.assumeTrue(OxideNative.isAvailable(),
                "Native library not loaded (set -Doxidecore.native.path to run native parity tests)");

        float[] pow22 = buildPow22();
        Random rng = new Random(0x1234_5678L);
        verifyMipmapImage(rng, 32, 32, false, pow22);
        verifyMipmapImage(rng, 32, 32, true, pow22);
        verifyMipmapImage(rng, 16, 16, true, pow22);
    }

    private static void verifyMipmapImage(Random rng, int srcW, int srcH, boolean includeTransparent, float[] pow22) {
        int dstW = srcW >> 1;
        int dstH = srcH >> 1;
        int[] srcPixels = new int[srcW * srcH];
        for (int i = 0; i < srcPixels.length; i++) {
            int r = rng.nextInt(256);
            int g = rng.nextInt(256);
            int b = rng.nextInt(256);
            int a = includeTransparent && (i % 5 == 0) ? 0 : (1 + rng.nextInt(255));
            srcPixels[i] = (a << 24) | (b << 16) | (g << 8) | r;
        }

        long srcPtr = OffHeapMem.alloc((long) srcPixels.length * 4L);
        long dstPtr = OffHeapMem.alloc((long) dstW * dstH * 4L);
        assertTrue(srcPtr != 0L && dstPtr != 0L);
        try {
            for (int i = 0; i < srcPixels.length; i++) {
                OffHeapMem.putInt(srcPtr + (long) i * 4L, srcPixels[i]);
            }

            int expectedTransparent = includeTransparent ? 1 : 0;
            int actualTransparent = OxideNative.mipmapHasTransparent(srcPtr, srcW, srcH);
            assertEquals(expectedTransparent, actualTransparent);

            int rc = OxideNative.mipmapDownsample(srcPtr, srcW, srcH, dstPtr, dstW, dstH, includeTransparent, pow22);
            assertEquals(0, rc, "Native mipmap downsample failed with rc=" + rc);

            for (int y = 0; y < dstH; y++) {
                for (int x = 0; x < dstW; x++) {
                    int p00 = srcPixels[(2 * y) * srcW + (2 * x)];
                    int p10 = srcPixels[(2 * y) * srcW + (2 * x + 1)];
                    int p01 = srcPixels[(2 * y + 1) * srcW + (2 * x)];
                    int p11 = srcPixels[(2 * y + 1) * srcW + (2 * x + 1)];
                    int expected = referenceAlphaBlend(p00, p10, p01, p11, includeTransparent, pow22);
                    int actual = OffHeapMem.getInt(dstPtr + (long) (y * dstW + x) * 4L);
                    assertPixelClose(expected, actual, x, y, includeTransparent);
                }
            }
        } finally {
            OffHeapMem.free(srcPtr);
            OffHeapMem.free(dstPtr);
        }
    }

    private static final class OffHeapMem {
        private static final Object UNSAFE;
        private static final Method ALLOCATE;
        private static final Method FREE;
        private static final Method PUT_INT;
        private static final Method GET_INT;

        static {
            try {
                Class<?> unsafeClass = Class.forName("sun.misc.Unsafe");
                Field f = unsafeClass.getDeclaredField("theUnsafe");
                f.setAccessible(true);
                UNSAFE = f.get(null);
                ALLOCATE = unsafeClass.getMethod("allocateMemory", long.class);
                FREE = unsafeClass.getMethod("freeMemory", long.class);
                PUT_INT = unsafeClass.getMethod("putInt", long.class, int.class);
                GET_INT = unsafeClass.getMethod("getInt", long.class);
            } catch (ReflectiveOperationException e) {
                throw new ExceptionInInitializerError(e);
            }
        }

        static long alloc(long bytes) {
            try {
                return (long) ALLOCATE.invoke(UNSAFE, bytes);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }

        static void free(long addr) {
            try {
                FREE.invoke(UNSAFE, addr);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }

        static void putInt(long addr, int value) {
            try {
                PUT_INT.invoke(UNSAFE, addr, value);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }

        static int getInt(long addr) {
            try {
                return (int) GET_INT.invoke(UNSAFE, addr);
            } catch (ReflectiveOperationException e) {
                throw new RuntimeException(e);
            }
        }
    }

    private static void assertPixelClose(int expected, int actual, int x, int y, boolean hasAlpha) {
        for (int shift = 0; shift <= 24; shift += 8) {
            int ec = (expected >>> shift) & 0xFF;
            int ac = (actual >>> shift) & 0xFF;
            assertTrue(Math.abs(ec - ac) <= 1,
                    String.format("Mipmap channel mismatch at (%d,%d) hasAlpha=%s shift=%d expected=%d actual=%d",
                            x, y, hasAlpha, shift, ec, ac));
        }
    }

    /* ---- Vanilla reference helpers ---- */

    private static float[] buildPow22() {
        float[] pow22 = new float[256];
        for (int i = 0; i < 256; i++) {
            pow22[i] = (float) Math.pow((float) i / 255.0F, 2.2D);
        }
        return pow22;
    }

    private static int referenceAlphaBlend(int p0, int p1, int p2, int p3, boolean hasAlpha, float[] pow22) {
        if (hasAlpha) {
            float a = 0.0F;
            float b = 0.0F;
            float g = 0.0F;
            float r = 0.0F;
            int[] ps = {p0, p1, p2, p3};
            for (int p : ps) {
                if ((p >> 24) != 0) {
                    a += pow22[(p >> 24) & 0xFF];
                    b += pow22[(p >> 16) & 0xFF];
                    g += pow22[(p >> 8) & 0xFF];
                    r += pow22[p & 0xFF];
                }
            }
            a /= 4.0F;
            b /= 4.0F;
            g /= 4.0F;
            r /= 4.0F;
            int oa = (int) (Math.pow(a, 0.45454545454545453D) * 255.0D);
            int ob = (int) (Math.pow(b, 0.45454545454545453D) * 255.0D);
            int og = (int) (Math.pow(g, 0.45454545454545453D) * 255.0D);
            int or = (int) (Math.pow(r, 0.45454545454545453D) * 255.0D);
            if (oa < 96) {
                oa = 0;
            }
            return (oa << 24) | (ob << 16) | (og << 8) | or;
        } else {
            int oa = referenceGammaBlend(p0, p1, p2, p3, 24, pow22);
            int ob = referenceGammaBlend(p0, p1, p2, p3, 16, pow22);
            int og = referenceGammaBlend(p0, p1, p2, p3, 8, pow22);
            int or = referenceGammaBlend(p0, p1, p2, p3, 0, pow22);
            return (oa << 24) | (ob << 16) | (og << 8) | or;
        }
    }

    private static int referenceGammaBlend(int p0, int p1, int p2, int p3, int shift, float[] pow22) {
        float f0 = pow22[(p0 >> shift) & 0xFF];
        float f1 = pow22[(p1 >> shift) & 0xFF];
        float f2 = pow22[(p2 >> shift) & 0xFF];
        float f3 = pow22[(p3 >> shift) & 0xFF];
        float avg = (float) Math.pow((double) (f0 + f1 + f2 + f3) * 0.25D, 0.45454545454545453D);
        return (int) ((double) avg * 255.0D);
    }

    private static byte[] javaDeflate(byte[] input, int level) {
        Deflater def = new Deflater(level);
        try {
            def.setInput(input);
            def.finish();
            ByteArrayOutputStream baos = new ByteArrayOutputStream(input.length);
            byte[] buf = new byte[4096];
            while (!def.finished()) {
                int n = def.deflate(buf);
                baos.write(buf, 0, n);
            }
            return baos.toByteArray();
        } finally {
            def.end();
        }
    }

    private static byte[] javaInflate(byte[] comp, int off, int len, int expectedLen) throws Exception {
        Inflater inf = new Inflater();
        try {
            inf.setInput(comp, off, len);
            byte[] out = new byte[expectedLen];
            int written = inf.inflate(out);
            assertEquals(expectedLen, written);
            return out;
        } finally {
            inf.end();
        }
    }

    private static byte[] makeRepetitiveChunkPayload(int size) {
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++) {
            data[i] = (byte) ((i % 29 == 0) ? (i / 29) : (i & 0x0F));
        }
        return data;
    }

    @Test
    void outputStreamFailureDoesNotCloseDelegate() {
        java.util.concurrent.atomic.AtomicBoolean delegateClosed = new java.util.concurrent.atomic.AtomicBoolean(false);
        java.io.OutputStream failingDelegate = new java.io.OutputStream() {
            @Override
            public void write(int b) throws java.io.IOException {
                throw new java.io.IOException("simulated disk full");
            }

            @Override
            public void write(byte[] b, int off, int len) throws java.io.IOException {
                throw new java.io.IOException("simulated disk full");
            }

            @Override
            public void close() {
                delegateClosed.set(true);
            }
        };

        java.io.OutputStream wrapped = OxideZlibStreams.wrapOutput(failingDelegate, 6);
        assertThrows(java.io.IOException.class, () -> {
            wrapped.write(makeRepetitiveChunkPayload(8192));
            wrapped.close();
        });
        assertFalse(delegateClosed.get(),
                "RegionFile ChunkBuffer delegate must NOT be closed if compression/write failed");
    }

    @Test
    void nativeZlibAllowsTrailingBytesAfterStreamEnd() {
        Assumptions.assumeTrue(OxideNative.isAvailable(), "Native library not loaded; skipping");
        byte[] payload = makeRepetitiveChunkPayload(4096);
        byte[] comp = javaDeflate(payload, 6);
        byte[] withTrailing = new byte[comp.length + 3];
        System.arraycopy(comp, 0, withTrailing, 0, comp.length);
        withTrailing[comp.length] = (byte) 0xAA;
        withTrailing[comp.length + 1] = (byte) 0xBB;
        withTrailing[comp.length + 2] = (byte) 0xCC;

        byte[] out = new byte[payload.length];
        int written = OxideNative.zlibInflateArray(withTrailing, 0, withTrailing.length, out, 0, out.length);
        assertEquals(payload.length, written);
        assertArrayEquals(payload, out);
    }

    private static byte[] makeRandomBytes(Random rng, int len) {
        byte[] out = new byte[len];
        rng.nextBytes(out);
        return out;
    }
}
