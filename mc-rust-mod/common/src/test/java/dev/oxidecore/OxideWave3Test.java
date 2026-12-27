package dev.oxidecore;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.StringTag;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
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
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.NoiseChunk$1",
                "dev.oxidecore.mixin.NoiseChunkSliceProviderMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.DensityFunctions$Noise",
                "dev.oxidecore.mixin.DensityFunctionsNoiseMixin"));
        assertTrue(plugin.shouldApplyMixin("net.minecraft.world.level.levelgen.DensityFunctions$ShiftedNoise",
                "dev.oxidecore.mixin.DensityFunctionsShiftedNoiseMixin"));
        assertFalse(plugin.shouldApplyMixin("net.minecraft.nbt.NbtIo",
                "dev.oxidecore.mixin.NbtIoMixin"));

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
                // Entity 0: open air -> exposure == 1.0f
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
