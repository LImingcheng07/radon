package dev.rattlecore;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.CompositeByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.util.SimpleBitStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.net.URL;
import java.net.URLClassLoader;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for RattleCore v0.3.0 features:
 * - Multi-section heightmap priming formula & re-priming untouched columns
 * - Heightmap & WireCodec mixin plugin auto-yield and config switches
 * - Bulk FriendlyByteBuf long[] / VarInt[] codecs across heap, direct, sliced, composite & error paths
 * - SimpleBitStorage.getAll native acceleration & re-entrancy safety
 */
class HeightmapAndWireCodecTest {

    @Test
    void multiSectionHeightmapFormulaMatchesVanillaPrimeHeightmaps() {
        Random rng = new Random(0x484D5052494D45L);
        int minBuildHeight = -64;
        int numSections = 6; // y = -64 .. 31 (6 sections)
        int count = 4; // 4 heightmap types

        // Generate 6 4-bit sections (some all-air, some sparse, some dense)
        long[][] sectionWords = new long[numSections][256];
        byte[][] sectionLuts = new byte[numSections][16];
        for (int s = 0; s < numSections; s++) {
            if (s == 4) continue; // all-air section
            for (int w = 0; w < 256; w++) {
                sectionWords[s][w] = rng.nextLong();
            }
            sectionLuts[s][0] = 0; // palette 0 = air
            for (int p = 1; p < 16; p++) {
                // Sparse opaque blocks so multiple sections are traversed
                sectionLuts[s][p] = (rng.nextInt(12) == 0) ? (byte) rng.nextInt(1 << count) : 0;
            }
        }
        // Force column (x=0, z=0) to be completely air across ALL sections to verify untouched sentinel
        for (int s = 0; s < numSections; s++) {
            for (int y = 0; y < 16; y++) {
                sectionWords[s][y * 16] &= ~0xFL;
            }
        }
        // Force a block at lowest possible world Y = minBuildHeight (-64) at col (x=1, z=0) for map 0
        sectionWords[0][0] = (sectionWords[0][0] & ~0xF0L) | 0x10L;
        sectionLuts[0][1] |= 0x01;
        for (int s = 1; s < numSections; s++) {
            for (int y = 0; y < 16; y++) {
                sectionWords[s][y * 16] &= ~0xF0L;
            }
        }
        for (int y = 1; y < 16; y++) {
            sectionWords[0][y * 16] &= ~0xF0L;
        }

        // Pre-populate heightmaps with sentinel value 99 to prove untouched columns stay untouched on re-prime
        int[][] vanillaMaps = new int[count][256];
        int[][] rattleMaps = new int[count][256];
        for (int m = 0; m < count; m++) {
            Arrays.fill(vanillaMaps[m], 99);
            Arrays.fill(rattleMaps[m], 99);
        }

        // Vanilla primeHeightmaps algorithm
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                int col = z * 16 + x;
                int remaining = (1 << count) - 1;
                for (int y = minBuildHeight + numSections * 16 - 1; y >= minBuildHeight && remaining != 0; y--) {
                    int s = (y - minBuildHeight) >> 4;
                    int ly = (y - minBuildHeight) & 15;
                    int nib = (int) ((sectionWords[s][ly * 16 + (col >>> 4)] >>> ((col & 15) * 4)) & 0xFL);
                    int hit = (sectionLuts[s][nib] & 0xFF) & remaining;
                    if (hit != 0) {
                        remaining ^= hit;
                        for (int m = 0; m < count; m++) {
                            if ((hit & (1 << m)) != 0) {
                                // Vanilla calls setHeight(x, z, y + 1), which stores (y + 1) - minBuildHeight
                                vanillaMaps[m][col] = (y + 1) - minBuildHeight;
                            }
                        }
                    }
                }
            }
        }

        // RattleCore algorithm
        byte[] rem = new byte[256];
        Arrays.fill(rem, (byte) ((1 << count) - 1));
        short[] heights = new short[1792];
        short[] left = { 256, 256, 256, 256, 0, 0, 0 };
        for (int s = numSections - 1; s >= 0; s--) {
            int sectionBottomY = minBuildHeight + (s << 4);
            int base = (sectionBottomY - minBuildHeight) + 1;
            assertEquals(0, RattleNative.scanU4SectionHeights(
                    sectionWords[s], sectionLuts[s], base, count, rem, heights, left));
        }
        for (int m = 0; m < count; m++) {
            for (int col = 0; col < 256; col++) {
                int h = heights[m * 256 + col] & 0xFFFF;
                if (h != 0) {
                    int worldYPlus1 = h + minBuildHeight;
                    // setHeight(x, z, worldYPlus1) stores worldYPlus1 - minBuildHeight
                    rattleMaps[m][col] = worldYPlus1 - minBuildHeight;
                }
            }
        }

        for (int m = 0; m < count; m++) {
            assertArrayEquals(vanillaMaps[m], rattleMaps[m], "Heightmap mismatch for map " + m);
            // Untouched column (0,0) must still have sentinel 99
            assertEquals(99, rattleMaps[m][0]);
        }
        // Lowest block at y = -64 must store (-64 + 1) - (-64) = 1
        assertEquals(1, rattleMaps[0][1]);
    }

    @Test
    void heightmapAndWireCodecMixinPluginGuardsAndConfigFlags(@TempDir Path dir) throws Exception {
        Path cfgPath = dir.resolve("rattlecore.properties");
        RattleConfig def = RattleConfig.load(cfgPath);
        assertTrue(def.enableHeightmapPrime);
        assertTrue(def.enableWireCodec);
        String text = Files.readString(cfgPath);
        assertTrue(text.contains("enable_heightmap_prime=true"));
        assertTrue(text.contains("enable_wire_codec=true"));

        Files.writeString(cfgPath, "enable_heightmap_prime=false\nenable_wire_codec=false\n");
        RattleConfig off = RattleConfig.load(cfgPath);
        assertFalse(off.enableHeightmapPrime);
        assertFalse(off.enableWireCodec);

        RattleMixinPlugin plugin = new RattleMixinPlugin();
        plugin.onLoad("dev.rattlecore.mixin");
        assertTrue(plugin.shouldApplyMixin("Heightmap", "dev.rattlecore.mixin.HeightmapMixin"));
        assertTrue(plugin.shouldApplyMixin("FriendlyByteBuf", "dev.rattlecore.mixin.FriendlyByteBufMixin"));

        Thread thread = Thread.currentThread();
        ClassLoader original = thread.getContextClassLoader();
        for (String resource : new String[] {
                "net/caffeinemc/mods/lithium/mixin/world/chunk_heightmap/HeightmapMixin.class",
                "me/jellysquid/mods/lithium/mixin/world/chunk_heightmap/HeightmapMixin.class",
                "com/ishland/c2me/opts/worldgen/general/mixin/heightmap/MixinHeightmap.class" }) {
            Path root = Files.createTempDirectory(dir, "hm_compat");
            Files.createDirectories(root.resolve(resource).getParent());
            Files.createFile(root.resolve(resource));
            try (URLClassLoader loader = new URLClassLoader(new URL[] { root.toUri().toURL() }, original)) {
                thread.setContextClassLoader(loader);
                assertFalse(plugin.shouldApplyMixin("Heightmap", "dev.rattlecore.mixin.HeightmapMixin"),
                        "HeightmapMixin should yield when present: " + resource);
                assertTrue(plugin.shouldApplyMixin("FriendlyByteBuf", "dev.rattlecore.mixin.FriendlyByteBufMixin"));
            } finally {
                thread.setContextClassLoader(original);
            }
        }
    }

    @Test
    void wireCodecLongArrayParityAcrossBufferTypesAndErrorPaths() {
        Random rng = new Random(0x574952454C4F4E47L);
        long[] payload = rng.longs(600).toArray(); // > CHUNK_LONGS (512) to exercise multi-chunk composite too

        // Vanilla reference bytes
        FriendlyByteBuf vanilla = new FriendlyByteBuf(Unpooled.buffer());
        vanilla.writeByte(0x7A); // leading offset byte
        vanilla.writeLongArray(payload);
        vanilla.writeInt(0x12345678); // trailing sentinel
        byte[] expectedBytes = new byte[vanilla.readableBytes()];
        vanilla.getBytes(0, expectedBytes);
        vanilla.release();

        // Test Heap, Direct, and Composite ByteBufs
        ByteBuf[] backingBufs = {
                Unpooled.buffer(),
                Unpooled.directBuffer(),
                Unpooled.compositeBuffer()
        };
        for (ByteBuf raw : backingBufs) {
            try {
                FriendlyByteBuf fbuf = new FriendlyByteBuf(raw);
                fbuf.writeByte(0x7A);
                assertTrue(WireCodecOperations.writeLongArray(fbuf, payload));
                fbuf.writeInt(0x12345678);

                byte[] actualBytes = new byte[fbuf.readableBytes()];
                fbuf.getBytes(0, actualBytes);
                assertArrayEquals(expectedBytes, actualBytes, "writeLongArray mismatch for " + raw.getClass().getSimpleName());

                // Read back (allocating new array)
                assertEquals(0x7A, fbuf.readByte());
                long[] decoded = WireCodecOperations.readLongArray(fbuf, null, payload.length);
                assertNotNull(decoded);
                assertArrayEquals(payload, decoded);
                assertEquals(0x12345678, fbuf.readInt());

                // Read back reusing caller-supplied matching buffer even when maxSize < payload.length
                fbuf.readerIndex(1);
                long[] reused = new long[payload.length];
                long[] decodedReuse = WireCodecOperations.readLongArray(fbuf, reused, 10);
                assertSame(reused, decodedReuse);
                assertArrayEquals(payload, reused);
                assertEquals(0x12345678, fbuf.readInt());
            } finally {
                raw.release();
            }
        }

        // Composite split across chunks on read
        CompositeByteBuf comp = Unpooled.compositeBuffer();
        try {
            comp.addComponent(true, Unpooled.wrappedBuffer(Arrays.copyOfRange(expectedBytes, 0, 17)));
            comp.addComponent(true, Unpooled.wrappedBuffer(Arrays.copyOfRange(expectedBytes, 17, 1000)));
            comp.addComponent(true, Unpooled.wrappedBuffer(Arrays.copyOfRange(expectedBytes, 1000, expectedBytes.length)));
            FriendlyByteBuf fbuf = new FriendlyByteBuf(comp);
            assertEquals(0x7A, fbuf.readByte());
            long[] decoded = WireCodecOperations.readLongArray(fbuf, null, payload.length);
            assertArrayEquals(payload, decoded);
            assertEquals(0x12345678, fbuf.readInt());
        } finally {
            comp.release();
        }

        // Error paths must return null and leave readerIndex untouched so vanilla throws exact exception
        FriendlyByteBuf errBuf = new FriendlyByteBuf(Unpooled.wrappedBuffer(expectedBytes));
        try {
            errBuf.readerIndex(1);
            // Exceeds maxSize
            assertNull(WireCodecOperations.readLongArray(errBuf, null, payload.length - 1));
            assertEquals(1, errBuf.readerIndex());
            assertThrows(DecoderException.class, () -> errBuf.readLongArray(null, payload.length - 1));

            // Truncated payload
            FriendlyByteBuf trunc = new FriendlyByteBuf(Unpooled.wrappedBuffer(Arrays.copyOf(expectedBytes, 50)));
            trunc.readerIndex(1);
            assertNull(WireCodecOperations.readLongArray(trunc, null, payload.length));
            assertEquals(1, trunc.readerIndex());
            assertThrows(IndexOutOfBoundsException.class, () -> trunc.readLongArray(null, payload.length));

            // Little-endian ByteBuf must bail out to vanilla
            @SuppressWarnings("deprecation")
            FriendlyByteBuf le = new FriendlyByteBuf(Unpooled.buffer().order(ByteOrder.LITTLE_ENDIAN));
            assertFalse(WireCodecOperations.writeLongArray(le, payload));
            le.release();
        } finally {
            errBuf.release();
        }
    }

    @Test
    void wireCodecVarIntArrayParityAcrossBufferTypesAndErrorPaths() {
        Random rng = new Random(0x5749524556494E54L);
        int[] payload = new int[1000]; // > CHUNK_VARINTS (819) to exercise multi-chunk composite too
        for (int i = 0; i < 200; i++) payload[i] = rng.nextInt(128);
        for (int i = 200; i < payload.length; i++) payload[i] = rng.nextInt();
        payload[0] = 0;
        payload[1] = -1;
        payload[2] = Integer.MIN_VALUE;
        payload[3] = Integer.MAX_VALUE;

        FriendlyByteBuf vanilla = new FriendlyByteBuf(Unpooled.buffer());
        vanilla.writeByte(0x33);
        vanilla.writeVarIntArray(payload);
        vanilla.writeLong(0x1122334455667788L);
        byte[] expectedBytes = new byte[vanilla.readableBytes()];
        vanilla.getBytes(0, expectedBytes);
        vanilla.release();

        ByteBuf[] backingBufs = {
                Unpooled.buffer(),
                Unpooled.directBuffer(),
                Unpooled.compositeBuffer()
        };
        for (ByteBuf raw : backingBufs) {
            try {
                FriendlyByteBuf fbuf = new FriendlyByteBuf(raw);
                fbuf.writeByte(0x33);
                assertTrue(WireCodecOperations.writeVarIntArray(fbuf, payload));
                fbuf.writeLong(0x1122334455667788L);

                byte[] actualBytes = new byte[fbuf.readableBytes()];
                fbuf.getBytes(0, actualBytes);
                assertArrayEquals(expectedBytes, actualBytes, "writeVarIntArray mismatch for " + raw.getClass().getSimpleName());

                assertEquals(0x33, fbuf.readByte());
                int[] decoded = WireCodecOperations.readVarIntArray(fbuf, payload.length);
                assertNotNull(decoded);
                assertArrayEquals(payload, decoded);
                assertEquals(0x1122334455667788L, fbuf.readLong());
            } finally {
                raw.release();
            }
        }

        // Error paths: maxSize exceeded, truncated, 6-byte overflow must all leave readerIndex untouched
        FriendlyByteBuf overMax = new FriendlyByteBuf(Unpooled.wrappedBuffer(expectedBytes));
        overMax.readerIndex(1);
        assertNull(WireCodecOperations.readVarIntArray(overMax, payload.length - 1));
        assertEquals(1, overMax.readerIndex());
        assertThrows(DecoderException.class, () -> overMax.readVarIntArray(payload.length - 1));
        overMax.release();

        // 6-byte VarInt inside array payload
        FriendlyByteBuf badVi = new FriendlyByteBuf(Unpooled.buffer());
        badVi.writeVarInt(20);
        for (int i = 0; i < 10; i++) badVi.writeVarInt(i);
        badVi.writeBytes(new byte[] { (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, (byte) 0x80, 0x01 });
        for (int i = 0; i < 15; i++) badVi.writeByte(1);
        assertNull(WireCodecOperations.readVarIntArray(badVi, 100));
        assertEquals(0, badVi.readerIndex());
        assertThrows(RuntimeException.class, () -> badVi.readVarIntArray(100));
        badVi.release();
    }

    @Test
    void simpleBitStorageGetAllParityReentrancyAndExceptionSafety() {
        Random rng = new Random(0x474554414C4C3033L);
        for (int bits = 1; bits <= 8; bits++) {
            int mask = (1 << bits) - 1;
            for (int size : new int[] { 64, 65, 256, 4096, 4097 }) {
                SimpleBitStorage storage = new SimpleBitStorage(bits, size);
                for (int i = 0; i < size; i++) {
                    storage.set(i, rng.nextInt() & mask);
                }

                int[] vanilla = new int[size];
                int[] vIdx = { 0 };
                storage.getAll(v -> vanilla[vIdx[0]++] = v);

                int[] actual = new int[size];
                int[] aIdx = { 0 };
                assertTrue(BitStorageOperations.getAll(storage.getRaw(), bits, size, 64 / bits, v -> actual[aIdx[0]++] = v));
                assertArrayEquals(vanilla, actual, "getAll mismatch bits=" + bits + " size=" + size);
            }
        }

        // Nested re-entrancy test: inner getAll must return false (fall back to vanilla) without clobbering outer scratch
        SimpleBitStorage outer = new SimpleBitStorage(4, 128);
        SimpleBitStorage inner = new SimpleBitStorage(4, 128);
        for (int i = 0; i < 128; i++) {
            outer.set(i, i & 15);
            inner.set(i, (15 - (i & 15)));
        }
        List<Integer> outerSeen = new ArrayList<>(128);
        List<Integer> innerSeen = new ArrayList<>(128);
        boolean[] innerUsedFastPath = { true };
        assertTrue(BitStorageOperations.getAll(outer.getRaw(), 4, 128, 16, v -> {
            outerSeen.add(v);
            if (outerSeen.size() == 10) {
                innerUsedFastPath[0] = BitStorageOperations.getAll(inner.getRaw(), 4, 128, 16, innerSeen::add);
                if (!innerUsedFastPath[0]) {
                    inner.getAll(innerSeen::add);
                }
            }
        }));
        assertFalse(innerUsedFastPath[0], "Nested getAll must safely yield to vanilla fallback");
        assertEquals(128, outerSeen.size());
        assertEquals(128, innerSeen.size());
        for (int i = 0; i < 128; i++) {
            assertEquals(i & 15, outerSeen.get(i));
            assertEquals(15 - (i & 15), innerSeen.get(i));
        }

        // Exception inside consumer must release inUse flag so subsequent calls still use native fast path
        assertThrows(IllegalStateException.class, () ->
                BitStorageOperations.getAll(outer.getRaw(), 4, 128, 16, v -> {
                    throw new IllegalStateException("boom");
                }));
        int[] countAfter = { 0 };
        assertTrue(BitStorageOperations.getAll(outer.getRaw(), 4, 128, 16, v -> countAfter[0]++));
        assertEquals(128, countAfter[0]);
    }
}
