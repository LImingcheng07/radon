package dev.oxidecore;

import net.minecraft.DetectedVersion;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.Bootstrap;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.entity.monster.Creeper;
import net.minecraft.world.entity.monster.Zombie;
import net.minecraft.world.entity.projectile.WitherSkull;
import net.minecraft.world.entity.vehicle.MinecartTNT;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.ref.Reference;
import java.lang.reflect.Field;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Wave 3 (v0.2.0) JUnit 5 test suite covering:
 * <ul>
 *   <li>New {@link OxideConfig} toggles and {@link OxideMixinPlugin} coexistence detectors
 *       (Lithium, C2ME/Noisium, Sodium, Krypton)</li>
 *   <li>{@link OxideExplosionSupport#isDefaultExplosionEntity(Class)} and re-entrancy guards</li>
 *   <li>{@link OxideGzipStreams} roundtrip, fail-safe non-closing on error, and &gt;16 MiB spill path</li>
 *   <li>Graceful fallback when linked against a v0.1 native binary</li>
 *   <li>Conditional live-native parity tests (run automatically when {@link OxideNative#isV02Available()}
 *       is {@code true}) for Explosion raycast, Entity exposure, 0-ULP Perlin/Normal/BlendedNoise,
 *       and Gzip NBT I/O</li>
 * </ul>
 */
class OxideWave3Test {

    @Test
    void configWave3DefaultsAndToggles(@TempDir Path tempDir) {
        Path cfgPath = tempDir.resolve("config").resolve("oxidecore.properties");
        OxideConfig defaults = OxideConfig.load(cfgPath);
        assertTrue(defaults.enableExplosionAcceleration);
        assertTrue(defaults.enableNoiseAcceleration);
        assertTrue(defaults.enableNbtGzipAcceleration);

        OxideConfig masterOff = OxideConfig.fromPropertiesText("""
                enabled = false
                enable_explosion_acceleration = true
                enable_noise_acceleration = true
                enable_nbt_gzip_acceleration = true
                """);
        assertFalse(masterOff.enableExplosionAcceleration);
        assertFalse(masterOff.enableNoiseAcceleration);
        assertFalse(masterOff.enableNbtGzipAcceleration);

        OxideConfig selective = OxideConfig.fromPropertiesText("""
                enable_explosion_acceleration = false
                enable_noise_acceleration = true
                enable_nbt_gzip_acceleration = false
                """);
        assertFalse(selective.enableExplosionAcceleration);
        assertTrue(selective.enableNoiseAcceleration);
        assertFalse(selective.enableNbtGzipAcceleration);
    }

    @Test
    void mixinPluginWave3DetectorsAndGuards() throws Exception {
        assertFalse(OxideMixinPlugin.detectKryptonOrVelocityNative());
        assertFalse(OxideMixinPlugin.detectSodium());
        assertFalse(OxideMixinPlugin.detectLithiumExplosion());
        assertFalse(OxideMixinPlugin.detectNoiseConflict());

        OxideMixinPlugin plugin = new OxideMixinPlugin();
        Field configField = OxideMixinPlugin.class.getDeclaredField("config");
        configField.setAccessible(true);
        configField.set(plugin, OxideConfig.fromPropertiesText("""
                enable_explosion_acceleration = false
                enable_noise_acceleration = true
                enable_nbt_gzip_acceleration = false
                """));

        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.level.Explosion",
                "dev.oxidecore.mixin.ExplosionMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.level.EntityBasedExplosionDamageCalculator",
                "dev.oxidecore.mixin.EntityBasedExplosionDamageCalculatorAccessor"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.NoiseChunk",
                "dev.oxidecore.mixin.NoiseChunkMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.synth.BlendedNoise",
                "dev.oxidecore.mixin.BlendedNoiseMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.DensityFunctions$Noise",
                "dev.oxidecore.mixin.DensityFunctionsNoiseMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.DensityFunctions$ShiftedNoise",
                "dev.oxidecore.mixin.DensityFunctionsShiftedNoiseMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.nbt.NbtIo",
                "dev.oxidecore.mixin.NbtIoMixin"));

        // Verify all 6 Lithium explosion Mixin resource paths (including Lithium 0.13.1 split paths)
        String[] lithiumPaths = {
                "net/caffeinemc/mods/lithium/mixin/world/explosions/ExplosionMixin.class",
                "net/caffeinemc/mods/lithium/mixin/world/explosions/block_raycast/ExplosionMixin.class",
                "net/caffeinemc/mods/lithium/mixin/world/explosions/cache_exposure/ExplosionMixin.class",
                "me/jellysquid/mods/lithium/mixin/world/explosions/ExplosionMixin.class",
                "me/jellysquid/mods/lithium/mixin/world/explosions/block_raycast/ExplosionMixin.class",
                "me/jellysquid/mods/lithium/mixin/world/explosions/cache_exposure/ExplosionMixin.class"
        };
        URL dummyUrl = OxideWave3Test.class.getResource("OxideWave3Test.class");
        assertNotNull(dummyUrl);
        for (String path : lithiumPaths) {
            ClassLoader fakeCl = new ClassLoader(null) {
                @Override
                public URL getResource(String name) {
                    return path.equals(name) ? dummyUrl : null;
                }
            };
            assertTrue(OxideMixinPlugin.detectLithiumExplosion(fakeCl),
                    "detectLithiumExplosion must detect " + path);
        }

        // Verify Krypton FNP (NeoForge Mechanomania) detection
        String[] kryptonPaths = {
                "me/steinborn/krypton/mod/Krypton.class",
                "one/pkg/kfnp/shared/ModSharedBootstrap.class",
                "one/pkg/kfnp/shared/network/compression/MinecraftCompressDecoder.class"
        };
        for (String path : kryptonPaths) {
            ClassLoader fakeCl = new ClassLoader(null) {
                @Override
                public URL getResource(String name) {
                    return path.equals(name) ? dummyUrl : null;
                }
            };
            assertTrue(OxideMixinPlugin.detectKryptonOrVelocityNative(fakeCl),
                    "detectKryptonOrVelocityNative must detect " + path);
        }

        // Verify Lithium and C2ME/Noisium flags override config=true
        configField.set(plugin, OxideConfig.fromPropertiesText("enabled = true\n"));
        Field lithiumField = OxideMixinPlugin.class.getDeclaredField("lithiumExplosionDetected");
        lithiumField.setAccessible(true);
        lithiumField.setBoolean(plugin, true);
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.level.Explosion",
                "dev.oxidecore.mixin.ExplosionMixin"));

        Field noiseConflictField = OxideMixinPlugin.class.getDeclaredField("noiseConflictDetected");
        noiseConflictField.setAccessible(true);
        noiseConflictField.setBoolean(plugin, true);
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.NoiseChunk",
                "dev.oxidecore.mixin.NoiseChunkMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.DensityFunctions$Noise",
                "dev.oxidecore.mixin.DensityFunctionsNoiseMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.nbt.NbtIo",
                "dev.oxidecore.mixin.NbtIoMixin"));
    }

    @Test
    void explosionDefaultEntityDetectionAndReentrancyGuard() {
        assertTrue(OxideExplosionSupport.isDefaultExplosionEntity(PrimedTnt.class),
                "PrimedTnt uses default Entity explosion methods");
        assertTrue(OxideExplosionSupport.isDefaultExplosionEntity(Creeper.class),
                "Creeper uses default Entity explosion methods");
        assertTrue(OxideExplosionSupport.isDefaultExplosionEntity(EndCrystal.class),
                "EndCrystal uses default Entity explosion methods");
        assertTrue(OxideExplosionSupport.isDefaultExplosionEntity(Zombie.class),
                "Zombie uses default Entity explosion methods");

        assertFalse(OxideExplosionSupport.isDefaultExplosionEntity(WitherSkull.class),
                "WitherSkull overrides getBlockExplosionResistance and must fall back to vanilla");
        assertFalse(OxideExplosionSupport.isDefaultExplosionEntity(MinecartTNT.class),
                "MinecartTNT overrides explosion methods and must fall back to vanilla");
        assertFalse(OxideExplosionSupport.isDefaultExplosionEntity(null));
        assertFalse(OxideExplosionSupport.isDefaultExplosionEntity(Object.class));

        // Re-entrancy guard blocks nested acquisition on the same thread until released
        OxideExplosionSupport.Scratch outer = OxideExplosionSupport.tryAcquire();
        assertNotNull(outer);
        try {
            assertNull(OxideExplosionSupport.tryAcquire(),
                    "Nested explosion acquisition on same thread must return null");
        } finally {
            outer.release(0);
        }
        OxideExplosionSupport.Scratch after = OxideExplosionSupport.tryAcquire();
        assertNotNull(after);
        after.release(0);
    }

    @Test
    void gzipStreamsRoundTripAndCorruptSemantics() throws Exception {
        Random rng = new Random(0x621B_CAFE_1211L);
        byte[][] payloads = new byte[][]{
                new byte[0],
                "OxideCore v0.2.0 Gzip NBT Test".getBytes(StandardCharsets.UTF_8),
                makePatternBytes(65536),
                makeRandomBytes(rng, 24576),
                makePatternBytes(262144)
        };

        for (byte[] payload : payloads) {
            // 1. OxideGzipStreams.wrapOutput -> Java GZIPInputStream
            ByteArrayOutputStream oxideGzip = new ByteArrayOutputStream();
            try (DataOutputStream out = OxideGzipStreams.wrapOutput(oxideGzip, 6)) {
                out.write(payload);
            }
            byte[] byJava;
            try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(oxideGzip.toByteArray()))) {
                byJava = gis.readAllBytes();
            }
            assertArrayEquals(payload, byJava, "OxideGzipStreams output must inflate via vanilla GZIPInputStream");

            // 2. Java GZIPOutputStream -> OxideGzipStreams.wrapInput
            ByteArrayOutputStream javaGzip = new ByteArrayOutputStream();
            try (GZIPOutputStream gos = new GZIPOutputStream(javaGzip)) {
                gos.write(payload);
            }
            byte[] byOxide;
            try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(javaGzip.toByteArray()))) {
                byOxide = in.readAllBytes();
            }
            assertArrayEquals(payload, byOxide, "Vanilla GZIPOutputStream must inflate via OxideGzipStreams");

            // 3. Full OxideGzipStreams round-trip
            byte[] roundTrip;
            try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(oxideGzip.toByteArray()))) {
                roundTrip = in.readAllBytes();
            }
            assertArrayEquals(payload, roundTrip);
        }

        // Real MC CompoundTag round-trip via OxideGzipStreams
        CompoundTag root = buildSampleLevelTag();
        ByteArrayOutputStream nbtBytes = new ByteArrayOutputStream();
        try (DataOutputStream dos = OxideGzipStreams.wrapOutput(nbtBytes, 6)) {
            NbtIo.write(root, dos);
        }
        CompoundTag decoded;
        try (DataInputStream dis = OxideGzipStreams.wrapInput(new ByteArrayInputStream(nbtBytes.toByteArray()))) {
            decoded = NbtIo.read(dis, NbtAccounter.unlimitedHeap());
        }
        assertEquals(root, decoded, "CompoundTag round-trip via OxideGzipStreams must match identically");

        // Corrupt gzip payload must throw IOException (exact vanilla semantics, never crash JVM)
        byte[] corrupt = new byte[]{0x1F, (byte) 0x8B, 0x08, 0x00, 0x01, 0x02, 0x03};
        assertThrows(IOException.class, () -> {
            try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(corrupt))) {
                in.readAllBytes();
            }
        });

        // Empty stream must throw IOException (EOFException)
        assertThrows(IOException.class, () -> {
            try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(new byte[0]))) {
                in.readAllBytes();
            }
        });
    }

    @Test
    void gzipOutputStreamFailureDoesNotCloseDelegate() {
        AtomicBoolean delegateClosed = new AtomicBoolean(false);
        OutputStream failingDelegate = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("simulated disk full");
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                throw new IOException("simulated disk full");
            }

            @Override
            public void close() {
                delegateClosed.set(true);
            }
        };

        DataOutputStream wrapped = OxideGzipStreams.wrapOutput(failingDelegate, 6);
        assertThrows(IOException.class, () -> {
            wrapped.write(makePatternBytes(16384));
            wrapped.close();
        });
        assertFalse(delegateClosed.get(),
                "Delegate OutputStream (level.dat / playerdata) must NOT be closed if write/compression fails");
    }

    @Test
    void gzipStreamsSpillAbove16MiB() throws Exception {
        // 16 MiB + 4 KiB repetitive payload triggers streaming spill on output and >16 MiB fallback on inflate
        int len = OxideGzipStreams.MAX_BUFFERED_BYTES + 4096;
        byte[] huge = new byte[len];
        for (int i = 0; i < len; i++) {
            huge[i] = (byte) ((i * 31) ^ (i >>> 8));
        }

        ByteArrayOutputStream compressed = new ByteArrayOutputStream(1 << 20);
        try (DataOutputStream out = OxideGzipStreams.wrapOutput(compressed, 1)) {
            out.write(huge);
        }

        byte[] inflated;
        try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(compressed.toByteArray()))) {
            inflated = in.readAllBytes();
        }
        assertArrayEquals(huge, inflated, ">16 MiB streaming spill round-trip must be lossless");
    }

    @Test
    void failedSpillNeverRetriesOrClosesDelegate() throws Exception {
        // Reproduce mid-spill IOException (delegate accepts header + first chunk, then fails):
        // try-with-resources close() MUST NOT write a second gzip stream or close delegate.
        AtomicBoolean delegateClosed = new AtomicBoolean(false);
        AtomicInteger writesAfterFailure = new AtomicInteger(0);
        AtomicBoolean hasFailed = new AtomicBoolean(false);
        OutputStream midFailDelegate = new OutputStream() {
            private int written = 0;

            @Override
            public void write(int b) throws IOException {
                if (hasFailed.get()) {
                    writesAfterFailure.incrementAndGet();
                }
                if (++this.written > 64) {
                    hasFailed.set(true);
                    throw new IOException("simulated disk full mid-spill");
                }
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (hasFailed.get()) {
                    writesAfterFailure.addAndGet(len);
                }
                this.written += len;
                if (this.written > 64) {
                    hasFailed.set(true);
                    throw new IOException("simulated disk full mid-spill");
                }
            }

            @Override
            public void close() {
                delegateClosed.set(true);
            }
        };

        byte[] chunk = new byte[65536];
        for (int i = 0; i < chunk.length; i++) {
            chunk[i] = (byte) ((i * 131) ^ (i >>> 5));
        }

        assertThrows(IOException.class, () -> {
            try (DataOutputStream out = OxideGzipStreams.wrapOutput(midFailDelegate, 6)) {
                int total = 0;
                while (total <= OxideGzipStreams.MAX_BUFFERED_BYTES + 65536) {
                    out.write(chunk);
                    total += chunk.length;
                }
            }
        });
        assertTrue(hasFailed.get(), "Spill should have triggered delegate write failure");
        assertEquals(0, writesAfterFailure.get(),
                "close() after failed spill must NOT retry or write extra bytes to delegate");
        assertFalse(delegateClosed.get(),
                "close() after failed spill must NOT close delegate");
    }

    @Test
    void shiftedNoiseSinglePassPreservesProviderCallCount() {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked; skipping ShiftedNoise single-pass test");

        NormalNoise noise = NormalNoise.create(new XoroshiroRandomSource(0x12345L), -5, 1.0, 1.0, 0.5);
        DensityFunction.NoiseHolder holder = new DensityFunction.NoiseHolder(null, noise);
        DensityFunction shiftX = new DensityFunction.SimpleFunction() {
            @Override
            public double compute(FunctionContext ctx) {
                return (ctx.blockX() & 7) * 0.25;
            }

            @Override
            public double minValue() { return 0.0; }

            @Override
            public double maxValue() { return 2.0; }

            @Override
            public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { return null; }
        };
        DensityFunction zero = new DensityFunction.SimpleFunction() {
            @Override
            public double compute(FunctionContext ctx) { return 0.0; }

            @Override
            public double minValue() { return 0.0; }

            @Override
            public double maxValue() { return 0.0; }

            @Override
            public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { return null; }
        };

        int count = 49;
        AtomicInteger forIndexCalls = new AtomicInteger(0);
        DensityFunction.ContextProvider countingProvider = new DensityFunction.ContextProvider() {
            @Override
            public DensityFunction.FunctionContext forIndex(int i) {
                int call = forIndexCalls.getAndIncrement();
                assertEquals(i, call, "forIndex must be called sequentially once per index");
                return new DensityFunction.SinglePointContext(16, -64 + i * 8, 32);
            }

            @Override
            public void fillAllDirectly(double[] values, DensityFunction fn) {
                for (int i = 0; i < values.length; i++) {
                    values[i] = fn.compute(forIndex(i));
                }
            }
        };

        double[] actual = new double[count];
        assertTrue(OxideNoiseSupport.fillShiftedNoise(shiftX, zero, zero, 0.25, 0.125, holder, actual, countingProvider));
        assertEquals(count, forIndexCalls.get(),
                "fillShiftedNoise must call provider.forIndex exactly once per output element");

        for (int i = 0; i < count; i++) {
            DensityFunction.FunctionContext ctx = new DensityFunction.SinglePointContext(16, -64 + i * 8, 32);
            double expected = noise.getValue(ctx.blockX() * 0.25 + shiftX.compute(ctx), ctx.blockY() * 0.125, ctx.blockZ() * 0.25);
            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actual[i]),
                    "ShiftedNoise 0-ULP mismatch at index " + i);
        }
    }

    @Test
    void rangeChoicePureLeafPreservesCallOrderAndZeroUlpParity() {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked; skipping RangeChoice pure-leaf test");

        NormalNoise noise = NormalNoise.create(new XoroshiroRandomSource(0x55AA_1211L), -7, 1.0, 1.0, 0.5, 0.25);
        DensityFunction.NoiseHolder holder = new DensityFunction.NoiseHolder(null, noise);

        // Implement a pure OxideNoiseLeaf (matching DensityFunctions$Noise with Mixin applied)
        final class TestLeaf implements DensityFunction.SimpleFunction, OxideNoiseLeaf {
            @Override
            public DensityFunction.NoiseHolder oxidecore$noiseHolder() { return holder; }
            @Override
            public double oxidecore$xzScale() { return 1.5; }
            @Override
            public double oxidecore$yScale() { return 1.5; }
            @Override
            public double compute(FunctionContext ctx) {
                return noise.getValue(ctx.blockX() * 1.5, ctx.blockY() * 1.5, ctx.blockZ() * 1.5);
            }
            @Override
            public double minValue() { return -2.0; }
            @Override
            public double maxValue() { return 2.0; }
            @Override
            public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { return null; }
        }
        TestLeaf leaf = new TestLeaf();

        // Input selector returns blockY (mirrors Overworld yLimitedInterpolatable)
        DensityFunction inputY = new DensityFunction.SimpleFunction() {
            @Override
            public double compute(FunctionContext ctx) { return ctx.blockY(); }
            @Override
            public double minValue() { return -64.0; }
            @Override
            public double maxValue() { return 320.0; }
            @Override
            public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { return null; }
        };

        // Stateful out-of-range branch records the exact call counter at which it ran
        int count = 49;
        int[] outCounterObserved = new int[count];
        Arrays.fill(outCounterObserved, -1);
        AtomicInteger providerCounter = new AtomicInteger(0);
        DensityFunction statefulOut = new DensityFunction.SimpleFunction() {
            @Override
            public double compute(FunctionContext ctx) {
                int yIdx = (ctx.blockY() + 64) / 8;
                outCounterObserved[yIdx] = providerCounter.get();
                return -99.0 - yIdx;
            }
            @Override
            public double minValue() { return -200.0; }
            @Override
            public double maxValue() { return 0.0; }
            @Override
            public net.minecraft.util.KeyDispatchDataCodec<? extends DensityFunction> codec() { return null; }
        };

        DensityFunction.ContextProvider provider = new DensityFunction.ContextProvider() {
            @Override
            public DensityFunction.FunctionContext forIndex(int i) {
                providerCounter.incrementAndGet();
                return new DensityFunction.SinglePointContext(32, -64 + i * 8, -48);
            }
            @Override
            public void fillAllDirectly(double[] values, DensityFunction fn) {
                for (int i = 0; i < values.length; i++) {
                    values[i] = fn.compute(forIndex(i));
                }
            }
        };

        // Reference vanilla execution
        int[] expectedOutCounters = new int[count];
        Arrays.fill(expectedOutCounters, -1);
        double[] expected = new double[count];
        providerCounter.set(0);
        inputY.fillArray(expected, provider);
        for (int i = 0; i < count; i++) {
            double d0 = expected[i];
            DensityFunction.FunctionContext ctx = provider.forIndex(i);
            if (d0 >= -60.0 && d0 < 51.0) {
                expected[i] = leaf.compute(ctx);
            } else {
                expected[i] = statefulOut.compute(ctx);
                expectedOutCounters[i] = outCounterObserved[i];
            }
        }
        int expectedTotalCalls = providerCounter.get();

        // OxideCore pure-leaf RangeChoice execution
        Arrays.fill(outCounterObserved, -1);
        providerCounter.set(0);
        double[] actual = new double[count];
        assertTrue(OxideNoiseSupport.fillRangeChoicePureLeaf(inputY, -60.0, 51.0, leaf, statefulOut, actual, provider));
        assertEquals(expectedTotalCalls, providerCounter.get(),
                "RangeChoice pure-leaf must invoke provider.forIndex the exact same number of times as vanilla");
        assertArrayEquals(expectedOutCounters, outCounterObserved,
                "Out-of-range stateful branch must observe the exact same provider counter at every index");
        for (int i = 0; i < count; i++) {
            assertEquals(Double.doubleToRawLongBits(expected[i]), Double.doubleToRawLongBits(actual[i]),
                    "RangeChoice pure-leaf 0-ULP mismatch at index " + i);
        }

        // BlendedNoise subclass overriding compute() must NOT be treated as a pure leaf
        BlendedNoise subclassBlended = new BlendedNoise(new XoroshiroRandomSource(7L), 0.25, 0.125, 80.0, 160.0, 8.0) {
            @Override
            public double compute(FunctionContext ctx) {
                return 721.0;
            }
        };
        assertFalse(OxideNoiseSupport.isPureLeafNoise(subclassBlended),
                "BlendedNoise subclass must NOT match exact BlendedNoise.class pure-leaf check");
        assertFalse(OxideNoiseSupport.fillRangeChoicePureLeaf(inputY, -60.0, 51.0, subclassBlended, statefulOut, actual, provider),
                "fillRangeChoicePureLeaf must yield to vanilla when leaf is a BlendedNoise subclass");
    }

    @Test
    void singleLargeWriteAboveCapSpillsWithoutIntermediateBufferCopy() throws Exception {
        // Single 20 MiB write triggers immediate spill BEFORE buffering into ByteArrayOutputStream
        byte[] jumbo = new byte[20 << 20];
        for (int i = 0; i < jumbo.length; i += 4096) {
            jumbo[i] = (byte) (i >>> 12);
        }
        ByteArrayOutputStream gzOut = new ByteArrayOutputStream(1 << 18);
        try (DataOutputStream out = OxideGzipStreams.wrapOutput(gzOut, 1)) {
            out.write(jumbo);
        }
        try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(gzOut.toByteArray()))) {
            assertArrayEquals(jumbo, in.readAllBytes(), "20 MiB direct-spill Gzip roundtrip must match");
        }
        ByteArrayOutputStream zlOut = new ByteArrayOutputStream(1 << 18);
        try (OutputStream out = OxideZlibStreams.wrapOutput(zlOut, 1)) {
            out.write(jumbo);
        }
        try (java.io.InputStream in = OxideZlibStreams.wrapInput(new ByteArrayInputStream(zlOut.toByteArray()))) {
            assertArrayEquals(jumbo, in.readAllBytes(), "20 MiB direct-spill Zlib roundtrip must match");
        }
    }

    @Test
    void configSaveRoundTripAndAsyncBenchmarkLab(@TempDir Path tempDir) throws Exception {
        Path cfgFile = tempDir.resolve("oxidecore.properties");
        OxideConfig custom = OxideConfig.of(true, false, true, true, false, true, false, true, true, 3);
        assertTrue(OxideConfig.saveTo(cfgFile, custom, false));
        OxideConfig reloaded = OxideConfig.load(cfgFile);
        assertTrue(reloaded.enabled);
        assertFalse(reloaded.enableNetworkCompression);
        assertTrue(reloaded.enableNetworkEncryption);
        assertTrue(reloaded.enableRegionCompression);
        assertFalse(reloaded.enableMipmapAcceleration);
        assertTrue(reloaded.enableExplosionAcceleration);
        assertFalse(reloaded.enableNoiseAcceleration);
        assertTrue(reloaded.enableNbtGzipAcceleration);
        assertTrue(reloaded.enableDebugHud);
        assertEquals(3, reloaded.compressionLevel);

        // Verify atomic save leaves zero .tmp files and preserves existing target on write failure
        try (var stream = Files.list(tempDir)) {
            assertTrue(stream.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")),
                    "Atomic save must not leave leftover .tmp files");
        }
        Path blockerDir = tempDir.resolve("blocked_oxide.properties");
        Files.createDirectories(blockerDir);
        Files.writeString(blockerDir.resolve("keep.txt"), "intact");
        assertFalse(OxideConfig.saveTo(blockerDir, custom, false),
                "Saving over non-empty directory must return false without truncating");
        assertEquals("intact", Files.readString(blockerDir.resolve("keep.txt")));
        // Also test read-only existing file preservation (never truncated on move failure)
        String beforeRo = Files.readString(cfgFile);
        if (cfgFile.toFile().setReadOnly()) {
            try {
                boolean roSaved = OxideConfig.saveTo(cfgFile, OxideConfig.defaults(), false);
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
            var l = dev.oxidecore.client.OxideCoreScreen.computeLayout(sz[0], sz[1]);
            assertTrue(l.panelX() >= 0 && l.panelY() >= 0);
            assertTrue(l.panelX() + l.panelW() <= sz[0] && l.panelY() + l.panelH() <= sz[1]);
            assertTrue(l.resetX() + l.resetW() < l.saveX(), "Reset/Save overlap at " + sz[0] + "x" + sz[1]);
            assertTrue(l.saveX() + l.saveW() < l.doneX(), "Save/Done overlap at " + sz[0] + "x" + sz[1]);
            assertTrue(l.doneX() + l.doneW() <= l.panelX() + l.panelW());
            assertTrue(l.overviewBenchX() + l.overviewBenchW() < l.doneX());
            assertTrue(l.statusY() >= l.settingsBottom() && l.statusY() + l.statusH() <= l.footY());
            assertTrue(l.footY() + l.footH() <= l.panelY() + l.panelH());
            int rowsShown = Math.min(dev.oxidecore.client.OxideCoreScreen.SETTINGS_ROWS, l.visibleRows());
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

        if (OxideNative.isV02Available()) {
            dev.oxidecore.client.OxideBenchmarkRunner.startAsync();
            long deadline = System.currentTimeMillis() + 40_000L;
            while (dev.oxidecore.client.OxideBenchmarkRunner.isRunning() && System.currentTimeMillis() < deadline) {
                Thread.sleep(25);
            }
            assertFalse(dev.oxidecore.client.OxideBenchmarkRunner.isRunning(), "Oxide benchmark timed out");
            assertNull(dev.oxidecore.client.OxideBenchmarkRunner.getError());
            var results = dev.oxidecore.client.OxideBenchmarkRunner.getResults();
            assertEquals(dev.oxidecore.client.OxideBenchmarkRunner.TOTAL_TESTS, results.size());
            for (var r : results) {
                assertTrue(r.parityOk(), "Oxide benchmark parity failed for " + r.labelEn());
                assertTrue(r.speedup() > 0.0, "Invalid speedup for " + r.labelEn());
                if (r.labelEn().contains("Deflate")) {
                    assertEquals("RT", r.parityTag(), "Zlib Deflate must report honest RT parity tag");
                }
            }
        }
    }

    @Test
    void v02FallbackSafetyWhenNotLinked() {
        // Must never throw UnsatisfiedLinkError regardless of bundled binary version
        boolean v02 = OxideNative.isV02Available();
        if (!v02) {
            assertEquals(OxideNative.ERR_INVALID_ARGS, OxideNative.gzipCompressBound(64));
            assertEquals(0L, OxideNative.noiseCreatePerlin(
                    new byte[256], new double[1], new double[1], new double[1],
                    new double[1], new double[1], new double[1], 1));
        }
    }

    /* ---- Live-Native v0.2 Parity Tests (auto-run when v0.2 native symbols are linked) ---- */

    @Test
    void nativeExplosionRaycastParityWhenV02Loaded() {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked in bundled binary; skipping live native explosion raycast parity");

        float radius = 4.0F;
        double expX = 10.35;
        double expY = 64.12;
        double expZ = -22.77;
        int minBuildY = -64;
        int maxBuildY = 320;
        int reach = (int) Math.ceil((radius * 1.3F / 0.22500001F) * 0.300000012F) + 2;
        int originX = Mth.floor(expX) - reach;
        int originY = Math.max(minBuildY, Mth.floor(expY) - reach);
        int originZ = Mth.floor(expZ) - reach;
        int sideX = reach * 2 + 1;
        int sideY = Math.min(maxBuildY - 1, Mth.floor(expY) + reach) - originY + 1;
        int sideZ = reach * 2 + 1;

        float[] resistGrid = new float[sideX * sideY * sideZ];
        Arrays.fill(resistGrid, Float.NaN);
        Random worldRng = new Random(0xE0F10510L);
        for (int dy = 0; dy < sideY; dy++) {
            for (int dz = 0; dz < sideZ; dz++) {
                for (int dx = 0; dx < sideX; dx++) {
                    int idx = (dy * sideZ + dz) * sideX + dx;
                    if (dy < sideY / 2) {
                        int pick = worldRng.nextInt(10);
                        if (pick == 0) {
                            resistGrid[idx] = 1200.0F; // obsidian
                        } else if (pick == 1) {
                            resistGrid[idx] = 100.0F; // water
                        } else if (pick < 6) {
                            resistGrid[idx] = 6.0F; // stone
                        } else {
                            resistGrid[idx] = 0.5F; // dirt
                        }
                    } else if (worldRng.nextInt(8) == 0) {
                        resistGrid[idx] = 2.0F; // wood pillars above ground
                    }
                }
            }
        }

        Random rayRng = new Random(0x747_1352L);
        float[] rayStrengths = new float[1352];
        for (int i = 0; i < 1352; i++) {
            rayStrengths[i] = radius * (0.7F + rayRng.nextFloat() * 0.6F);
        }

        // Exact vanilla Java reference raycast
        Set<BlockPos> expected = new HashSet<>();
        int rIdx = 0;
        for (int j = 0; j < 16; j++) {
            for (int k = 0; k < 16; k++) {
                for (int l = 0; l < 16; l++) {
                    if (j == 0 || j == 15 || k == 0 || k == 15 || l == 0 || l == 15) {
                        double d0 = (double) ((float) j / 15.0F * 2.0F - 1.0F);
                        double d1 = (double) ((float) k / 15.0F * 2.0F - 1.0F);
                        double d2 = (double) ((float) l / 15.0F * 2.0F - 1.0F);
                        double d3 = Math.sqrt(d0 * d0 + d1 * d1 + d2 * d2);
                        d0 /= d3;
                        d1 /= d3;
                        d2 /= d3;
                        float f = rayStrengths[rIdx++];
                        double d4 = expX;
                        double d6 = expY;
                        double d8 = expZ;

                        for (; f > 0.0F; f -= 0.22500001F) {
                            int bx = Mth.floor(d4);
                            int by = Mth.floor(d6);
                            int bz = Mth.floor(d8);
                            if (by < minBuildY || by >= maxBuildY) {
                                break;
                            }
                            int dx = bx - originX;
                            int dy = by - originY;
                            int dz = bz - originZ;
                            if (dx >= 0 && dx < sideX && dy >= 0 && dy < sideY && dz >= 0 && dz < sideZ) {
                                float res = resistGrid[(dy * sideZ + dz) * sideX + dx];
                                if (!Float.isNaN(res)) {
                                    f -= (res + 0.3F) * 0.3F;
                                }
                            }
                            if (f > 0.0F) {
                                expected.add(new BlockPos(bx, by, bz));
                            }
                            d4 += d0 * 0.3F;
                            d6 += d1 * 0.3F;
                            d8 += d2 * 0.3F;
                        }
                    }
                }
            }
        }

        int[] outPacked = new int[resistGrid.length];
        int written = OxideNative.explosionRaycast(
                resistGrid, originX, originY, originZ, sideX, sideY, sideZ,
                minBuildY, maxBuildY, expX, expY, expZ, rayStrengths, outPacked);
        assertTrue(written >= 0, "nativeExplosionRaycast failed with rc=" + written);

        Set<BlockPos> actual = new HashSet<>(written * 2);
        for (int i = 0; i < written; i++) {
            int p = outPacked[i];
            int dx = (p >>> 20) & 0x3FF;
            int dy = (p >>> 10) & 0x3FF;
            int dz = p & 0x3FF;
            actual.add(new BlockPos(originX + dx, originY + dy, originZ + dz));
        }

        assertEquals(expected, actual, "Native explosion raycast BlockPos set must match vanilla 100.00%");
    }

    @Test
    void nativeExplosionEntityExposureParityWhenV02Loaded() {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked in bundled binary; skipping live native entity exposure parity");

        int originX = -8, originY = 60, originZ = -8;
        int sideX = 17, sideY = 17, sideZ = 17;
        byte[] grid = new byte[sideX * sideY * sideZ];

        // Solid floor at y = 63 across entire grid; entity standing directly on floor (minY == 64.0)
        // must still get exposure == 1.0f matching vanilla VoxelShape.clip!
        for (int dz = 0; dz < sideZ; dz++) {
            for (int dx = 0; dx < sideX; dx++) {
                grid[((63 - originY) * sideZ + dz) * sideX + dx] = 1;
            }
        }
        // Solid wall at x = 2 (dx = 10) blocking entity 1 completely
        for (int dy = 0; dy < sideY; dy++) {
            for (int dz = 0; dz < sideZ; dz++) {
                grid[(dy * sideZ + dz) * sideX + (2 - originX)] = 1;
            }
        }
        // Non-full fallback block (kind=2) at (-2, 64, 0) between explosion and entity 2
        grid[((64 - originY) * sideZ + (0 - originZ)) * sideX + (-2 - originX)] = 2;

        double expX = 0.5, expY = 64.5, expZ = 0.5;
        double[] aabbs = new double[]{
                // Entity 0: open air standing directly on solid stone floor y = 63 (minY == 64.0) -> exposure == 1.0f
                -0.3, 64.0, 2.2, 0.3, 65.8, 2.8,
                // Entity 1: behind full solid wall -> exposure == 0.0f
                4.2, 64.0, 0.2, 4.8, 65.8, 0.8,
                // Entity 2: behind kind=2 non-full block -> must return < 0.0f fallback sentinel
                -4.3, 64.0, 0.2, -3.7, 65.8, 0.8
        };
        float[] exposures = new float[3];
        int rc = OxideNative.explosionEntityExposureBatch(
                grid, originX, originY, originZ, sideX, sideY, sideZ,
                expX, expY, expZ, aabbs, 3, exposures);
        assertTrue(rc >= 0, "nativeExplosionEntityExposureBatch failed with rc=" + rc);

        assertEquals(1.0F, exposures[0], 0.0F, "Completely unobstructed entity must have exposure 1.0");
        assertEquals(0.0F, exposures[1], 0.0F, "Completely occluded entity must have exposure 0.0");
        assertTrue(exposures[2] < 0.0F, "Entity ray touching kind=2 cell must return negative fallback sentinel");
    }

    @BeforeAll
    static void initMinimalMinecraftRegistries() {
        // DensityFunction.<clinit> touches BuiltInRegistries.DENSITY_FUNCTION_TYPE.
        // :common:test runs against Mojang-mapped vanilla classes without client lang JSON assets,
        // so Bootstrap.bootStrap() finishes all BuiltInRegistries setup before CreativeModeTabs.validate().
        SharedConstants.setVersion(DetectedVersion.BUILT_IN);
        try {
            Bootstrap.bootStrap();
        } catch (Throwable ignored) {
            // BuiltInRegistries are already initialized; only client lang JSON validation is absent.
        }
    }

    @Test
    void nativeNoiseZeroUlpParityWhenV02Loaded() {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked in bundled binary; skipping live native noise parity");

        // 1. PerlinNoise 0-ULP parity
        PerlinNoise perlin = PerlinNoise.create(new XoroshiroRandomSource(123456789L), -7, 1.0, 1.0, 2.0, 0.0, 1.5, 0.5);
        OxideNoiseHandle perlinHandle = OxideNoiseRegistry.getStandardPerlin(perlin);
        assertNotNull(perlinHandle);

        int count = 256;
        double[] xs = new double[count];
        double[] ys = new double[count];
        double[] zs = new double[count];
        Random rng = new Random(0x9015E_020L);
        for (int i = 0; i < count; i++) {
            double scale = (i < 16) ? 40_000_000.0 : 512.0; // include PerlinNoise.wrap() boundary coordinates
            xs[i] = (rng.nextDouble() * 2.0 - 1.0) * scale;
            ys[i] = (rng.nextDouble() * 2.0 - 1.0) * 256.0;
            zs[i] = (rng.nextDouble() * 2.0 - 1.0) * scale;
        }

        double[] actualPerlin = new double[count];
        int rcPerlin = OxideNative.noiseEvalPerlinBatch(perlinHandle.rawHandle(), xs, ys, zs, count, actualPerlin);
        Reference.reachabilityFence(perlinHandle);
        assertTrue(rcPerlin >= 0, "nativeNoiseEvalPerlinBatch failed with rc=" + rcPerlin);
        for (int i = 0; i < count; i++) {
            double expected = perlin.getValue(xs[i], ys[i], zs[i]);
            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actualPerlin[i]),
                    "PerlinNoise 0-ULP mismatch at index " + i);
        }

        // 2. NormalNoise 0-ULP parity
        NormalNoise normal = NormalNoise.create(new XoroshiroRandomSource(987654321L), -6, 1.0, 0.0, 1.0, 1.0, 0.5);
        OxideNoiseRegistry.NormalHandles normalHandles = OxideNoiseRegistry.getNormalHandles(normal);
        assertNotNull(normalHandles);

        double[] actualNormal = new double[count];
        int rcNormal = OxideNative.noiseEvalNormalBatch(
                normalHandles.first().rawHandle(),
                normalHandles.second().rawHandle(),
                normalHandles.valueFactor(),
                xs, ys, zs, count, actualNormal);
        Reference.reachabilityFence(normalHandles);
        assertTrue(rcNormal >= 0, "nativeNoiseEvalNormalBatch failed with rc=" + rcNormal);
        for (int i = 0; i < count; i++) {
            double expected = normal.getValue(xs[i], ys[i], zs[i]);
            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actualNormal[i]),
                    "NormalNoise 0-ULP mismatch at index " + i);
        }

        // 3. BlendedNoise 0-ULP parity (exact Overworld-style parameters)
        BlendedNoise blended = new BlendedNoise(
                new XoroshiroRandomSource(0x5EED_1211L),
                0.25, 0.125, 80.0, 160.0, 8.0);
        OxideNoiseRegistry.BlendedHandles blendedHandles = OxideNoiseRegistry.getBlendedHandles(blended);
        assertNotNull(blendedHandles);

        int[] bxs = new int[count];
        int[] bys = new int[count];
        int[] bzs = new int[count];
        for (int i = 0; i < count; i++) {
            bxs[i] = (i < 16 ? 20_000_000 : 0) + rng.nextInt(4096) - 2048;
            bys[i] = rng.nextInt(384) - 64;
            bzs[i] = (i < 16 ? -20_000_000 : 0) + rng.nextInt(4096) - 2048;
        }
        double[] actualBlended = new double[count];
        int rcBlended = OxideNative.noiseEvalBlendedBatch(
                blendedHandles.minLimit().rawHandle(),
                blendedHandles.maxLimit().rawHandle(),
                blendedHandles.main().rawHandle(),
                blendedHandles.xzMultiplier(),
                blendedHandles.yMultiplier(),
                blendedHandles.xzFactor(),
                blendedHandles.yFactor(),
                blendedHandles.smearScaleMultiplier(),
                bxs, bys, bzs, count, actualBlended);
        Reference.reachabilityFence(blendedHandles);
        assertTrue(rcBlended >= 0, "nativeNoiseEvalBlendedBatch failed with rc=" + rcBlended);
        for (int i = 0; i < count; i++) {
            double expected = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
            assertEquals(Double.doubleToRawLongBits(expected), Double.doubleToRawLongBits(actualBlended[i]),
                    "BlendedNoise 0-ULP mismatch at index " + i);
        }

        // Also test PerlinNoise with legacy octave IntStream (-15..0) directly
        PerlinNoise legacy = PerlinNoise.createLegacyForBlendedNoise(
                new XoroshiroRandomSource(42L), IntStream.rangeClosed(-15, 0));
        assertNotNull(OxideNoiseRegistry.getBlendedPerlin(legacy, 16));
    }

    @Test
    void nativeGzipNbtParityWhenV02Loaded() throws Exception {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked in bundled binary; skipping live native Gzip NBT parity");

        long opsBefore = OxideNative.STAT_NBT_GZIP_OPS.get();
        CompoundTag root = buildSampleLevelTag();

        ByteArrayOutputStream compressed = new ByteArrayOutputStream();
        try (DataOutputStream out = OxideGzipStreams.wrapOutput(compressed, 6)) {
            NbtIo.write(root, out);
        }
        CompoundTag decoded;
        try (DataInputStream in = OxideGzipStreams.wrapInput(new ByteArrayInputStream(compressed.toByteArray()))) {
            decoded = NbtIo.read(in, NbtAccounter.unlimitedHeap());
        }
        assertEquals(root, decoded);
        assertTrue(OxideNative.STAT_NBT_GZIP_OPS.get() >= opsBefore + 2,
                "Expected native Gzip compress + decompress to increment STAT_NBT_GZIP_OPS");

        // Direct native array API with non-zero offsets & levels 1, 6, 9
        byte[] sample = makePatternBytes(32768);
        int bound = OxideNative.gzipCompressBound(sample.length);
        assertTrue(bound > 0);
        for (int level : new int[]{1, 6, 9}) {
            byte[] srcPadded = new byte[sample.length + 11];
            System.arraycopy(sample, 0, srcPadded, 5, sample.length);
            byte[] compPadded = new byte[bound + 13];
            int compLen = OxideNative.gzipDeflateArray(srcPadded, 5, sample.length, compPadded, 7, bound, level);
            assertTrue(compLen > 0);

            byte[] outPadded = new byte[sample.length + 9];
            int infLen = OxideNative.gzipInflateArray(compPadded, 7, compLen, outPadded, 3, sample.length);
            assertEquals(sample.length, infLen);
            assertArrayEquals(sample, Arrays.copyOfRange(outPadded, 3, 3 + infLen));
        }
    }

    @Test
    void windowsV02SpeedupBenchmarksWhenV02Loaded() throws Exception {
        Assumptions.assumeTrue(OxideNative.isV02Available(),
                "v0.2 native symbols not yet linked in bundled binary; skipping benchmarks");

        // 1. TNT explosion raycast (radius=4, 19x19x19 mixed stone/air crater): Java vanilla loop vs Rust JNI
        int side = 19;
        float[] resist = new float[side * side * side];
        Arrays.fill(resist, Float.NaN);
        for (int dy = 0; dy < 10; dy++) {
            for (int dz = 0; dz < side; dz++) {
                for (int dx = 0; dx < side; dx++) {
                    resist[(dy * side + dz) * side + dx] = ((dx + dz) % 7 == 0) ? 0.6F : 6.0F;
                }
            }
        }
        float[] strengths = new float[1352];
        Random rng = new Random(0x707_10000L);
        for (int i = 0; i < 1352; i++) {
            strengths[i] = 4.0F * (0.7F + rng.nextFloat() * 0.6F);
        }
        int[] outPacked = new int[side * side * side];

        // Warmup
        for (int w = 0; w < 20; w++) {
            runVanillaRaycast(resist, 0, 64, 0, side, 9.5, 73.5, 9.5, strengths);
            OxideNative.explosionRaycast(resist, 0, 64, 0, side, side, side, -64, 320, 9.5, 73.5, 9.5, strengths, outPacked);
        }
        int tntIters = 200;
        long t0 = System.nanoTime();
        int javaTotal = 0;
        for (int it = 0; it < tntIters; it++) {
            javaTotal += runVanillaRaycast(resist, 0, 64, 0, side, 9.5, 73.5, 9.5, strengths);
        }
        long javaTntNs = (System.nanoTime() - t0) / tntIters;

        t0 = System.nanoTime();
        int nativeTotal = 0;
        for (int it = 0; it < tntIters; it++) {
            nativeTotal += OxideNative.explosionRaycast(
                    resist, 0, 64, 0, side, side, side, -64, 320, 9.5, 73.5, 9.5, strengths, outPacked);
        }
        long nativeTntNs = (System.nanoTime() - t0) / tntIters;
        assertEquals(javaTotal, nativeTotal);
        System.out.printf("[OxideCore Bench] TNT raycast (1352 rays): Java %.1f us/TNT, Rust JNI %.1f us/TNT, %.2fx (10k TNT: %.1f ms -> %.1f ms)%n",
                javaTntNs / 1000.0, nativeTntNs / 1000.0, (double) javaTntNs / nativeTntNs,
                javaTntNs * 10000.0 / 1_000_000.0, nativeTntNs * 10000.0 / 1_000_000.0);

        // 1b. Entity exposure batch (1000 PrimedTnt-sized 0.98^3 AABBs x 27 rays each = 27,000 rays)
        int eSide = 21;
        byte[] kinds = new byte[eSide * eSide * eSide];
        for (int dy = 0; dy < 8; dy++) {
            for (int dz = 0; dz < eSide; dz++) {
                for (int dx = 0; dx < eSide; dx++) {
                    kinds[(dy * eSide + dz) * eSide + dx] = 1;
                }
            }
        }
        int eCount = 1000;
        double[] aabbs = new double[eCount * 6];
        float[] expOut = new float[eCount];
        for (int e = 0; e < eCount; e++) {
            double bx = 2.0 + rng.nextDouble() * 15.0;
            double by = 69.0 + rng.nextDouble() * 10.0;
            double bz = 2.0 + rng.nextDouble() * 15.0;
            aabbs[e * 6] = bx; aabbs[e * 6 + 1] = by; aabbs[e * 6 + 2] = bz;
            aabbs[e * 6 + 3] = bx + 0.98; aabbs[e * 6 + 4] = by + 0.98; aabbs[e * 6 + 5] = bz + 0.98;
        }
        for (int w = 0; w < 5; w++) {
            OxideNative.explosionEntityExposureBatch(kinds, 0, 64, 0, eSide, eSide, eSide, 10.5, 74.5, 10.5, aabbs, eCount, expOut);
        }
        int eIters = 20;
        t0 = System.nanoTime();
        for (int it = 0; it < eIters; it++) {
            int rce = OxideNative.explosionEntityExposureBatch(kinds, 0, 64, 0, eSide, eSide, eSide, 10.5, 74.5, 10.5, aabbs, eCount, expOut);
            assertEquals(eCount, rce);
        }
        long nativeExpNs = (System.nanoTime() - t0) / eIters;
        System.out.printf("[OxideCore Bench] Entity exposure batch (1000 entities x 27 rays = 27,000 rays): Rust JNI %.1f us (%.1f ns/ray)%n",
                nativeExpNs / 1000.0, nativeExpNs / 27000.0);

        // 2. NormalNoise 4096-point batch: Java NormalNoise.getValue vs Rust JNI
        NormalNoise normal = NormalNoise.create(new XoroshiroRandomSource(12345L), -7, 1.0, 1.0, 1.0, 1.0, 0.5, 0.5, 0.25, 0.25);
        OxideNoiseRegistry.NormalHandles nh = OxideNoiseRegistry.getNormalHandles(normal);
        assertNotNull(nh);
        int pts = 4096;
        double[] xs = new double[pts], ys = new double[pts], zs = new double[pts], out = new double[pts];
        for (int i = 0; i < pts; i++) {
            xs[i] = (i & 15) * 0.25 + 100.0;
            ys[i] = ((i >> 8) & 15) * 0.125 + 64.0;
            zs[i] = ((i >> 4) & 15) * 0.25 - 200.0;
        }
        for (int w = 0; w < 10; w++) {
            for (int i = 0; i < pts; i++) out[i] = normal.getValue(xs[i], ys[i], zs[i]);
            OxideNative.noiseEvalNormalBatch(nh.first().rawHandle(), nh.second().rawHandle(), nh.valueFactor(), xs, ys, zs, pts, out);
        }
        int noiseIters = 40;
        t0 = System.nanoTime();
        double sink = 0;
        for (int it = 0; it < noiseIters; it++) {
            for (int i = 0; i < pts; i++) out[i] = normal.getValue(xs[i], ys[i], zs[i]);
            sink += out[0];
        }
        long javaNoiseNs = (System.nanoTime() - t0) / noiseIters;

        t0 = System.nanoTime();
        for (int it = 0; it < noiseIters; it++) {
            OxideNative.noiseEvalNormalBatch(nh.first().rawHandle(), nh.second().rawHandle(), nh.valueFactor(), xs, ys, zs, pts, out);
            sink += out[0];
        }
        long nativeNoiseNs = (System.nanoTime() - t0) / noiseIters;
        Reference.reachabilityFence(nh);
        assertTrue(Double.isFinite(sink));
        System.out.printf("[OxideCore Bench] NormalNoise 4096 pts (16 octaves): Java %.1f us, Rust JNI %.1f us, %.2fx%n",
                javaNoiseNs / 1000.0, nativeNoiseNs / 1000.0, (double) javaNoiseNs / nativeNoiseNs);

        // 3. BlendedNoise 1024-point batch (40 octaves): Java BlendedNoise.compute vs Rust JNI
        BlendedNoise blended = new BlendedNoise(new XoroshiroRandomSource(54321L), 0.25, 0.125, 80.0, 160.0, 8.0);
        OxideNoiseRegistry.BlendedHandles bh = OxideNoiseRegistry.getBlendedHandles(blended);
        assertNotNull(bh);
        int bpts = 1024;
        int[] bxs = new int[bpts], bys = new int[bpts], bzs = new int[bpts];
        double[] bout = new double[bpts];
        for (int i = 0; i < bpts; i++) {
            bxs[i] = (i & 15) * 4;
            bys[i] = ((i >> 8) & 15) * 8;
            bzs[i] = ((i >> 4) & 15) * 4;
        }
        for (int w = 0; w < 5; w++) {
            for (int i = 0; i < bpts; i++) bout[i] = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
            OxideNative.noiseEvalBlendedBatch(bh.minLimit().rawHandle(), bh.maxLimit().rawHandle(), bh.main().rawHandle(),
                    bh.xzMultiplier(), bh.yMultiplier(), bh.xzFactor(), bh.yFactor(), bh.smearScaleMultiplier(), bxs, bys, bzs, bpts, bout);
        }
        int bIters = 15;
        t0 = System.nanoTime();
        for (int it = 0; it < bIters; it++) {
            for (int i = 0; i < bpts; i++) bout[i] = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
            sink += bout[0];
        }
        long javaBlendedNs = (System.nanoTime() - t0) / bIters;
        t0 = System.nanoTime();
        for (int it = 0; it < bIters; it++) {
            OxideNative.noiseEvalBlendedBatch(bh.minLimit().rawHandle(), bh.maxLimit().rawHandle(), bh.main().rawHandle(),
                    bh.xzMultiplier(), bh.yMultiplier(), bh.xzFactor(), bh.yFactor(), bh.smearScaleMultiplier(), bxs, bys, bzs, bpts, bout);
            sink += bout[0];
        }
        long nativeBlendedNs = (System.nanoTime() - t0) / bIters;
        Reference.reachabilityFence(bh);
        assertTrue(Double.isFinite(sink));
        System.out.printf("[OxideCore Bench] BlendedNoise 1024 pts (40 octaves): Java %.1f us, Rust JNI %.1f us, %.2fx%n",
                javaBlendedNs / 1000.0, nativeBlendedNs / 1000.0, (double) javaBlendedNs / nativeBlendedNs);

        // 4. Gzip NBT 64 KiB payload: Java GZIPInputStream/OutputStream vs Rust zlib-rs Gzip
        byte[] nbtPayload = makePatternBytes(65536);
        byte[] gzDst = new byte[OxideNative.gzipCompressBound(nbtPayload.length)];
        byte[] rawDst = new byte[nbtPayload.length];
        ByteArrayOutputStream jbaos = new ByteArrayOutputStream(16384);
        for (int w = 0; w < 10; w++) {
            jbaos.reset();
            try (GZIPOutputStream g = new GZIPOutputStream(jbaos)) { g.write(nbtPayload); }
            OxideNative.gzipDeflateArray(nbtPayload, 0, nbtPayload.length, gzDst, 0, gzDst.length, 6);
        }
        byte[] sampleGz = jbaos.toByteArray();
        int gIters = 100;
        t0 = System.nanoTime();
        for (int it = 0; it < gIters; it++) {
            jbaos.reset();
            try (GZIPOutputStream g = new GZIPOutputStream(jbaos)) { g.write(nbtPayload); }
        }
        long javaGzDefNs = (System.nanoTime() - t0) / gIters;
        t0 = System.nanoTime();
        int gzLen = 0;
        for (int it = 0; it < gIters; it++) {
            gzLen = OxideNative.gzipDeflateArray(nbtPayload, 0, nbtPayload.length, gzDst, 0, gzDst.length, 6);
        }
        long nativeGzDefNs = (System.nanoTime() - t0) / gIters;
        t0 = System.nanoTime();
        for (int it = 0; it < gIters; it++) {
            try (GZIPInputStream g = new GZIPInputStream(new ByteArrayInputStream(sampleGz))) {
                g.readAllBytes();
            }
        }
        long javaGzInfNs = (System.nanoTime() - t0) / gIters;
        t0 = System.nanoTime();
        for (int it = 0; it < gIters; it++) {
            OxideNative.gzipInflateArray(gzDst, 0, gzLen, rawDst, 0, rawDst.length);
        }
        long nativeGzInfNs = (System.nanoTime() - t0) / gIters;
        System.out.printf("[OxideCore Bench] Gzip NBT 64 KiB deflate: Java %.1f us, Rust JNI %.1f us, %.2fx | inflate: Java %.1f us, Rust JNI %.1f us, %.2fx%n",
                javaGzDefNs / 1000.0, nativeGzDefNs / 1000.0, (double) javaGzDefNs / nativeGzDefNs,
                javaGzInfNs / 1000.0, nativeGzInfNs / 1000.0, (double) javaGzInfNs / nativeGzInfNs);
    }

    private static int runVanillaRaycast(float[] resist, int ox, int oy, int oz, int side,
                                         double ex, double ey, double ez, float[] strengths) {
        Set<BlockPos> set = new HashSet<>();
        int rIdx = 0;
        for (int ix = 0; ix < 16; ix++) {
            for (int iy = 0; iy < 16; iy++) {
                for (int iz = 0; iz < 16; iz++) {
                    if (ix == 0 || ix == 15 || iy == 0 || iy == 15 || iz == 0 || iz == 15) {
                        double dx = (double) ((float) ix / 15.0F * 2.0F - 1.0F);
                        double dy = (double) ((float) iy / 15.0F * 2.0F - 1.0F);
                        double dz = (double) ((float) iz / 15.0F * 2.0F - 1.0F);
                        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        dx /= len;
                        dy /= len;
                        dz /= len;
                        float strength = strengths[rIdx++];
                        double px = ex, py = ey, pz = ez;
                        for (; strength > 0.0F; strength -= 0.22500001F) {
                            BlockPos pos = BlockPos.containing(px, py, pz);
                            int gx = pos.getX() - ox, gy = pos.getY() - oy, gz = pos.getZ() - oz;
                            float r = resist[(gy * side + gz) * side + gx];
                            if (!Float.isNaN(r)) {
                                strength -= (r + 0.3F) * 0.3F;
                            }
                            if (strength > 0.0F) {
                                set.add(pos);
                            }
                            px += dx * 0.30000001192092896D;
                            py += dy * 0.30000001192092896D;
                            pz += dz * 0.30000001192092896D;
                        }
                    }
                }
            }
        }
        return set.size();
    }

    private static CompoundTag buildSampleLevelTag() {
        CompoundTag root = new CompoundTag();
        CompoundTag data = new CompoundTag();
        data.putString("LevelName", "OxideCore Wave 3 World");
        data.putInt("DataVersion", 3955);
        data.putLong("Time", 123456789L);
        data.putDouble("BorderSize", 59999968.0);
        data.putByteArray("TestBytes", makePatternBytes(4096));
        ListTag list = new ListTag();
        for (int i = 0; i < 64; i++) {
            list.add(StringTag.valueOf("chunk_entry_" + i));
        }
        data.put("Entries", list);
        root.put("Data", data);
        return root;
    }

    private static byte[] makePatternBytes(int size) {
        byte[] data = new byte[size];
        for (int i = 0; i < size; i++) {
            data[i] = (byte) ((i % 29 == 0) ? (i / 29) : (i & 0x0F));
        }
        return data;
    }

    private static byte[] makeRandomBytes(Random rng, int len) {
        byte[] out = new byte[len];
        rng.nextBytes(out);
        return out;
    }
}
