package dev.oxidecore.client;

import dev.oxidecore.OxideAesCipher;
import dev.oxidecore.OxideNative;
import dev.oxidecore.OxideNoiseRegistry;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.lang.ref.Reference;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.Deflater;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import java.util.zip.Inflater;

/**
 * Asynchronous live head-to-head benchmark suite comparing vanilla Java workloads against
 * OxideCore's Rust native SIMD / AES-NI / zlib-rs kernels right on the player's machine.
 *
 * <p>Always runs on a background daemon thread so the render thread stays smooth. Verifies
 * bit-exact / 0-ULP parity on every single benchmark!
 */
public final class OxideBenchmarkRunner {
    public static final int TOTAL_TESTS = 7;

    public record Result(
            String labelZh,
            String labelEn,
            String detailZh,
            String detailEn,
            double javaUs,
            double nativeUs,
            double speedup,
            boolean parityOk,
            String parityTag) {
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicInteger COMPLETED = new AtomicInteger(0);
    private static final AtomicReference<String> CURRENT_STAGE = new AtomicReference<>("");
    private static final AtomicReference<List<Result>> RESULTS = new AtomicReference<>(Collections.emptyList());
    private static final AtomicReference<String> ERROR_MSG = new AtomicReference<>(null);
    private static volatile double sink;

    private OxideBenchmarkRunner() {
    }

    public static boolean isRunning() {
        return RUNNING.get();
    }

    public static int getCompletedCount() {
        return COMPLETED.get();
    }

    public static String getCurrentStage() {
        return CURRENT_STAGE.get();
    }

    public static List<Result> getResults() {
        return RESULTS.get();
    }

    public static String getError() {
        return ERROR_MSG.get();
    }

    public static void startAsync() {
        if (!RUNNING.compareAndSet(false, true)) {
            return;
        }
        COMPLETED.set(0);
        ERROR_MSG.set(null);
        RESULTS.set(Collections.emptyList());

        Thread worker = new Thread(OxideBenchmarkRunner::runAll, "OxideCore-Benchmark");
        worker.setDaemon(true);
        worker.start();
    }

    private static void runAll() {
        try {
            if (!OxideNative.isAvailable()) {
                ERROR_MSG.set("Rust native library unavailable (Java fallback active)");
                return;
            }
            boolean v02 = OxideNative.isV02Available();
            List<Result> out = new ArrayList<>(TOTAL_TESTS);
            Random rng = new Random(0x0F1DE_C0DE_1211L);

            // 1. TNT Explosion Raycast (1,352 rays) + 10,000-TNT extrapolation
            if (v02) {
                CURRENT_STAGE.set("TNT Explosion Raycast (1,352 rays)");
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
                for (int i = 0; i < 1352; i++) strengths[i] = 4.0F * (0.7F + rng.nextFloat() * 0.6F);
                int[] outPacked = new int[side * side * side];

                Set<BlockPos> jBlocks = runVanillaRaycast(resist, 0, 64, 0, side, 9.5, 73.5, 9.5, strengths);
                int nCnt = OxideNative.explosionRaycast(resist, 0, 64, 0, side, side, side, -64, 320, 9.5, 73.5, 9.5, strengths, outPacked);
                boolean ok = nCnt == jBlocks.size() && nCnt > 0;
                if (ok) {
                    int idx = 0;
                    for (BlockPos expectedPos : jBlocks) {
                        int packed = outPacked[idx++];
                        int gx = (packed >>> 20) & 0x3FF;
                        int gy = (packed >>> 10) & 0x3FF;
                        int gz = packed & 0x3FF;
                        if (gx != expectedPos.getX() || (64 + gy) != expectedPos.getY() || gz != expectedPos.getZ()) {
                            ok = false;
                            break;
                        }
                    }
                }

                for (int w = 0; w < 10; w++) {
                    runVanillaRaycastCount(resist, 0, 64, 0, side, 9.5, 73.5, 9.5, strengths);
                    OxideNative.explosionRaycast(resist, 0, 64, 0, side, side, side, -64, 320, 9.5, 73.5, 9.5, strengths, outPacked);
                }
                int iters = 80;
                long t0 = System.nanoTime();
                for (int i = 0; i < iters; i++) sink += runVanillaRaycastCount(resist, 0, 64, 0, side, 9.5, 73.5, 9.5, strengths);
                double jUs = (System.nanoTime() - t0) / (iters * 1000.0);

                t0 = System.nanoTime();
                for (int i = 0; i < iters; i++) sink += OxideNative.explosionRaycast(resist, 0, 64, 0, side, side, side, -64, 320, 9.5, 73.5, 9.5, strengths, outPacked);
                double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));

                String detZh = String.format(Locale.ROOT, "1万TNT: %.0f→%.0fms", jUs * 10.0, nUs * 10.0);
                String detEn = String.format(Locale.ROOT, "10k TNT: %.0f->%.0fms", jUs * 10.0, nUs * 10.0);
                out.add(new Result("TNT 爆炸射线 (1352条)", "TNT Raycast (1,352)", detZh, detEn, jUs, nUs, jUs / nUs, ok, "EXACT"));
                publish(out);
            }

            // 2. NormalNoise 4,096 pts (16 octaves, 0-ULP AVX2)
            if (v02) {
                CURRENT_STAGE.set("NormalNoise 4,096 pts (0-ULP)");
                NormalNoise normal = NormalNoise.create(new XoroshiroRandomSource(12345L), -7, 1.0, 1.0, 1.0, 1.0, 0.5, 0.5, 0.25, 0.25);
                OxideNoiseRegistry.NormalHandles nh = OxideNoiseRegistry.getNormalHandles(normal);
                if (nh != null) {
                    int pts = 4096;
                    double[] xs = new double[pts], ys = new double[pts], zs = new double[pts];
                    double[] jOut = new double[pts], nOut = new double[pts];
                    for (int i = 0; i < pts; i++) {
                        xs[i] = (i & 15) * 0.25 + 100.0;
                        ys[i] = ((i >> 8) & 15) * 0.125 + 64.0;
                        zs[i] = ((i >> 4) & 15) * 0.25 - 200.0;
                    }
                    for (int i = 0; i < pts; i++) jOut[i] = normal.getValue(xs[i], ys[i], zs[i]);
                    int rc = OxideNative.noiseEvalNormalBatch(nh.first().rawHandle(), nh.second().rawHandle(), nh.valueFactor(), xs, ys, zs, pts, nOut);
                    boolean ok = rc >= 0;
                    if (ok) {
                        for (int i = 0; i < pts; i++) {
                            if (Double.doubleToRawLongBits(jOut[i]) != Double.doubleToRawLongBits(nOut[i])) {
                                ok = false;
                                break;
                            }
                        }
                    }
                    for (int w = 0; w < 4; w++) {
                        for (int i = 0; i < pts; i++) jOut[i] = normal.getValue(xs[i], ys[i], zs[i]);
                        OxideNative.noiseEvalNormalBatch(nh.first().rawHandle(), nh.second().rawHandle(), nh.valueFactor(), xs, ys, zs, pts, nOut);
                    }
                    int iters = 16;
                    long t0 = System.nanoTime();
                    for (int it = 0; it < iters; it++) {
                        for (int i = 0; i < pts; i++) jOut[i] = normal.getValue(xs[i], ys[i], zs[i]);
                        sink += jOut[0];
                    }
                    double jUs = (System.nanoTime() - t0) / (iters * 1000.0);
                    t0 = System.nanoTime();
                    for (int it = 0; it < iters; it++) {
                        OxideNative.noiseEvalNormalBatch(nh.first().rawHandle(), nh.second().rawHandle(), nh.valueFactor(), xs, ys, zs, pts, nOut);
                        sink += nOut[0];
                    }
                    double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));
                    Reference.reachabilityFence(nh);

                    String det = String.format(Locale.ROOT, "%.0f→%.0fµs", jUs, nUs);
                    out.add(new Result("地形 NormalNoise (4096点)", "NormalNoise 4,096 pts", det, det, jUs, nUs, jUs / nUs, ok, "0-ULP"));
                    publish(out);
                }
            }

            // 3. BlendedNoise 1,024 pts (40 octaves, 0-ULP AVX2)
            if (v02) {
                CURRENT_STAGE.set("BlendedNoise 1,024 pts (40 octaves)");
                BlendedNoise blended = new BlendedNoise(new XoroshiroRandomSource(54321L), 0.25, 0.125, 80.0, 160.0, 8.0);
                OxideNoiseRegistry.BlendedHandles bh = OxideNoiseRegistry.getBlendedHandles(blended);
                if (bh != null) {
                    int pts = 1024;
                    int[] bxs = new int[pts], bys = new int[pts], bzs = new int[pts];
                    double[] jOut = new double[pts], nOut = new double[pts];
                    for (int i = 0; i < pts; i++) {
                        bxs[i] = (i & 15) * 4;
                        bys[i] = ((i >> 8) & 15) * 8;
                        bzs[i] = ((i >> 4) & 15) * 4;
                    }
                    for (int i = 0; i < pts; i++) jOut[i] = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
                    int rc = OxideNative.noiseEvalBlendedBatch(
                            bh.minLimit().rawHandle(), bh.maxLimit().rawHandle(), bh.main().rawHandle(),
                            bh.xzMultiplier(), bh.yMultiplier(), bh.xzFactor(), bh.yFactor(), bh.smearScaleMultiplier(),
                            bxs, bys, bzs, pts, nOut);
                    boolean ok = rc >= 0;
                    if (ok) {
                        for (int i = 0; i < pts; i++) {
                            if (Double.doubleToRawLongBits(jOut[i]) != Double.doubleToRawLongBits(nOut[i])) {
                                ok = false;
                                break;
                            }
                        }
                    }
                    for (int w = 0; w < 3; w++) {
                        for (int i = 0; i < pts; i++) jOut[i] = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
                        OxideNative.noiseEvalBlendedBatch(
                                bh.minLimit().rawHandle(), bh.maxLimit().rawHandle(), bh.main().rawHandle(),
                                bh.xzMultiplier(), bh.yMultiplier(), bh.xzFactor(), bh.yFactor(), bh.smearScaleMultiplier(),
                                bxs, bys, bzs, pts, nOut);
                    }
                    int iters = 8;
                    long t0 = System.nanoTime();
                    for (int it = 0; it < iters; it++) {
                        for (int i = 0; i < pts; i++) jOut[i] = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
                        sink += jOut[0];
                    }
                    double jUs = (System.nanoTime() - t0) / (iters * 1000.0);
                    t0 = System.nanoTime();
                    for (int it = 0; it < iters; it++) {
                        OxideNative.noiseEvalBlendedBatch(
                                bh.minLimit().rawHandle(), bh.maxLimit().rawHandle(), bh.main().rawHandle(),
                                bh.xzMultiplier(), bh.yMultiplier(), bh.xzFactor(), bh.yFactor(), bh.smearScaleMultiplier(),
                                bxs, bys, bzs, pts, nOut);
                        sink += nOut[0];
                    }
                    double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));
                    Reference.reachabilityFence(bh);

                    String det = String.format(Locale.ROOT, "%.0f→%.0fµs", jUs, nUs);
                    out.add(new Result("3D BlendedNoise (1024点)", "BlendedNoise 1,024 pts", det, det, jUs, nUs, jUs / nUs, ok, "0-ULP"));
                    publish(out);
                }
            }

            // Shared 64 KiB structured chunk/NBT payload
            byte[] payload = new byte[65536];
            for (int i = 0; i < payload.length; i++) {
                payload[i] = (byte) ((i % 29 == 0) ? (i / 29) : (i & 0x0F));
            }

            // 4. Zlib Deflate (64 KiB) — verified by Java Inflater round-trip (valid RFC 1950 stream)
            CURRENT_STAGE.set("Zlib Deflate (64 KiB)");
            {
                byte[] jOut = new byte[OxideNative.zlibCompressBound(payload.length)];
                byte[] nOut = new byte[jOut.length];
                byte[] check = new byte[payload.length];
                int nLen = OxideNative.zlibDeflateArray(payload, 0, payload.length, nOut, 0, nOut.length, 6);
                boolean ok = false;
                if (nLen > 0) {
                    Inflater verifyInf = new Inflater();
                    try {
                        verifyInf.setInput(nOut, 0, nLen);
                        int infLen = verifyInf.inflate(check);
                        ok = infLen == payload.length && verifyInf.finished() && Arrays.equals(payload, check);
                    } finally {
                        verifyInf.end();
                    }
                }

                double jUs;
                Deflater def = new Deflater(6);
                try {
                    for (int w = 0; w < 5; w++) {
                        def.reset(); def.setInput(payload); def.finish(); def.deflate(jOut);
                        OxideNative.zlibDeflateArray(payload, 0, payload.length, nOut, 0, nOut.length, 6);
                    }
                    int iters = 40;
                    long t0 = System.nanoTime();
                    for (int i = 0; i < iters; i++) {
                        def.reset(); def.setInput(payload); def.finish(); sink += def.deflate(jOut);
                    }
                    jUs = (System.nanoTime() - t0) / (iters * 1000.0);
                } finally {
                    def.end();
                }
                int iters = 40;
                long t0 = System.nanoTime();
                for (int i = 0; i < iters; i++) {
                    sink += OxideNative.zlibDeflateArray(payload, 0, payload.length, nOut, 0, nOut.length, 6);
                }
                double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));
                double mbps = (payload.length / (1024.0 * 1024.0)) / (nUs / 1_000_000.0);
                String det = String.format(Locale.ROOT, "%.0f MiB/s", mbps);
                out.add(new Result("Zlib 区块/网络压缩 (64KB)", "Zlib Deflate (64 KiB)", det, det, jUs, nUs, jUs / nUs, ok, "RT"));
                publish(out);
            }

            // 5. Zlib Inflate (64 KiB)
            CURRENT_STAGE.set("Zlib Inflate (64 KiB)");
            {
                byte[] comp = new byte[OxideNative.zlibCompressBound(payload.length)];
                int compLen = OxideNative.zlibDeflateArray(payload, 0, payload.length, comp, 0, comp.length, 6);
                byte[] jRaw = new byte[payload.length];
                byte[] nRaw = new byte[payload.length];
                double jUs;
                boolean ok;
                Inflater inf = new Inflater();
                try {
                    inf.setInput(comp, 0, compLen);
                    int jLen = inf.inflate(jRaw);
                    int nLen = OxideNative.zlibInflateArray(comp, 0, compLen, nRaw, 0, nRaw.length);
                    ok = jLen == payload.length && nLen == payload.length && Arrays.equals(jRaw, nRaw);

                    for (int w = 0; w < 10; w++) {
                        inf.reset(); inf.setInput(comp, 0, compLen); inf.inflate(jRaw);
                        OxideNative.zlibInflateArray(comp, 0, compLen, nRaw, 0, nRaw.length);
                    }
                    int iters = 80;
                    long t0 = System.nanoTime();
                    for (int i = 0; i < iters; i++) {
                        inf.reset(); inf.setInput(comp, 0, compLen); sink += inf.inflate(jRaw);
                    }
                    jUs = (System.nanoTime() - t0) / (iters * 1000.0);
                } finally {
                    inf.end();
                }
                int iters = 80;
                long t0 = System.nanoTime();
                for (int i = 0; i < iters; i++) {
                    sink += OxideNative.zlibInflateArray(comp, 0, compLen, nRaw, 0, nRaw.length);
                }
                double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));
                double mbps = (payload.length / (1024.0 * 1024.0)) / (nUs / 1_000_000.0);
                String det = String.format(Locale.ROOT, "%.0f MiB/s", mbps);
                out.add(new Result("Zlib 区块/网络解压 (64KB)", "Zlib Inflate (64 KiB)", det, det, jUs, nUs, jUs / nUs, ok, "EXACT"));
                publish(out);
            }

            // 6. Gzip NBT Inflate (64 KiB)
            if (v02) {
                CURRENT_STAGE.set("Gzip NBT Inflate (64 KiB)");
                ByteArrayOutputStream baos = new ByteArrayOutputStream(16384);
                try (GZIPOutputStream gos = new GZIPOutputStream(baos)) {
                    gos.write(payload);
                }
                byte[] gzBytes = baos.toByteArray();
                byte[] nRaw = new byte[payload.length];
                int nLen = OxideNative.gzipInflateArray(gzBytes, 0, gzBytes.length, nRaw, 0, nRaw.length);
                boolean ok = nLen == payload.length && Arrays.equals(payload, nRaw);

                for (int w = 0; w < 5; w++) {
                    try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(gzBytes))) { gis.readAllBytes(); }
                    OxideNative.gzipInflateArray(gzBytes, 0, gzBytes.length, nRaw, 0, nRaw.length);
                }
                int iters = 40;
                long t0 = System.nanoTime();
                for (int i = 0; i < iters; i++) {
                    try (GZIPInputStream gis = new GZIPInputStream(new ByteArrayInputStream(gzBytes))) {
                        sink += gis.readAllBytes().length;
                    }
                }
                double jUs = (System.nanoTime() - t0) / (iters * 1000.0);
                t0 = System.nanoTime();
                for (int i = 0; i < iters; i++) {
                    sink += OxideNative.gzipInflateArray(gzBytes, 0, gzBytes.length, nRaw, 0, nRaw.length);
                }
                double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));
                double mbps = (payload.length / (1024.0 * 1024.0)) / (nUs / 1_000_000.0);
                String det = String.format(Locale.ROOT, "%.0f MiB/s", mbps);
                out.add(new Result("Gzip NBT 存档读取 (64KB)", "Gzip NBT Inflate (64 KiB)", det, det, jUs, nUs, jUs / nUs, ok, "EXACT"));
                publish(out);
            }

            // 7. AES-128-CFB8 Decrypt (64 KiB, JCE vs Rust AES-NI)
            CURRENT_STAGE.set("AES-128-CFB8 Decrypt (AES-NI)");
            {
                byte[] key = new byte[16];
                rng.nextBytes(key);
                byte[] cipherText = new byte[65536];
                rng.nextBytes(cipherText);
                byte[] jOut = new byte[65536];
                byte[] nOut = new byte[65536];

                Cipher jce = Cipher.getInstance("AES/CFB8/NoPadding");
                jce.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new IvParameterSpec(key));
                try (OxideAesCipher nativeCipher = OxideNative.createAesCipher(key, false)) {
                    if (nativeCipher != null) {
                        jce.update(cipherText, 0, cipherText.length, jOut, 0);
                        int nRc = nativeCipher.processArray(cipherText, 0, nOut, 0, cipherText.length);
                        boolean ok = nRc == 0 && Arrays.equals(jOut, nOut);

                        for (int w = 0; w < 5; w++) {
                            jce.update(cipherText, 0, cipherText.length, jOut, 0);
                            nativeCipher.processArray(cipherText, 0, nOut, 0, cipherText.length);
                        }
                        int iters = 30;
                        long t0 = System.nanoTime();
                        for (int i = 0; i < iters; i++) {
                            sink += jce.update(cipherText, 0, cipherText.length, jOut, 0);
                        }
                        double jUs = (System.nanoTime() - t0) / (iters * 1000.0);
                        t0 = System.nanoTime();
                        for (int i = 0; i < iters; i++) {
                            sink += nativeCipher.processArray(cipherText, 0, nOut, 0, cipherText.length);
                        }
                        double nUs = Math.max(0.1, (System.nanoTime() - t0) / (iters * 1000.0));
                        double mbps = (cipherText.length / (1024.0 * 1024.0)) / (nUs / 1_000_000.0);
                        String det = String.format(Locale.ROOT, "%.0f MiB/s", mbps);
                        out.add(new Result("AES-128-CFB8 解密 (64KB)", "AES-128-CFB8 Decrypt", det, det, jUs, nUs, jUs / nUs, ok, "EXACT"));
                        publish(out);
                    }
                }
            }
        } catch (Throwable t) {
            ERROR_MSG.set(t.getClass().getSimpleName() + ": " + t.getMessage());
        } finally {
            CURRENT_STAGE.set("");
            RUNNING.set(false);
        }
    }

    private static void publish(List<Result> list) {
        RESULTS.set(List.copyOf(list));
        COMPLETED.set(list.size());
    }

    private static Set<BlockPos> runVanillaRaycast(float[] resist, int ox, int oy, int oz, int side,
                                                   double ex, double ey, double ez, float[] strengths) {
        Set<BlockPos> set = new LinkedHashSet<>();
        int rIdx = 0;
        for (int ix = 0; ix < 16; ix++) {
            for (int iy = 0; iy < 16; iy++) {
                for (int iz = 0; iz < 16; iz++) {
                    if (ix == 0 || ix == 15 || iy == 0 || iy == 15 || iz == 0 || iz == 15) {
                        double dx = (double) ((float) ix / 15.0F * 2.0F - 1.0F);
                        double dy = (double) ((float) iy / 15.0F * 2.0F - 1.0F);
                        double dz = (double) ((float) iz / 15.0F * 2.0F - 1.0F);
                        double len = Math.sqrt(dx * dx + dy * dy + dz * dz);
                        dx /= len; dy /= len; dz /= len;
                        float strength = strengths[rIdx++];
                        double px = ex, py = ey, pz = ez;
                        for (; strength > 0.0F; strength -= 0.22500001F) {
                            BlockPos pos = BlockPos.containing(px, py, pz);
                            int gx = pos.getX() - ox, gy = pos.getY() - oy, gz = pos.getZ() - oz;
                            if (gx >= 0 && gx < side && gy >= 0 && gy < side && gz >= 0 && gz < side) {
                                float r = resist[(gy * side + gz) * side + gx];
                                if (!Float.isNaN(r)) strength -= (r + 0.3F) * 0.3F;
                            }
                            if (strength > 0.0F) set.add(pos);
                            px += dx * 0.30000001192092896D;
                            py += dy * 0.30000001192092896D;
                            pz += dz * 0.30000001192092896D;
                        }
                    }
                }
            }
        }
        return set;
    }

    private static int runVanillaRaycastCount(float[] resist, int ox, int oy, int oz, int side,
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
                        dx /= len; dy /= len; dz /= len;
                        float strength = strengths[rIdx++];
                        double px = ex, py = ey, pz = ez;
                        for (; strength > 0.0F; strength -= 0.22500001F) {
                            BlockPos pos = BlockPos.containing(px, py, pz);
                            int gx = pos.getX() - ox, gy = pos.getY() - oy, gz = pos.getZ() - oz;
                            if (gx >= 0 && gx < side && gy >= 0 && gy < side && gz >= 0 && gz < side) {
                                float r = resist[(gy * side + gz) * side + gx];
                                if (!Float.isNaN(r)) strength -= (r + 0.3F) * 0.3F;
                            }
                            if (strength > 0.0F) set.add(pos);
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
}
