package dev.rattlecore.client;

import dev.rattlecore.RattleKernels;
import dev.rattlecore.RattleNative;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntUnaryOperator;

/**
 * Asynchronous live head-to-head microbenchmark runner comparing vanilla Java reference kernels
 * against {@link RattleNative} JNI SIMD kernels right on the player's CPU.
 *
 * <p>Always runs on a background daemon thread and verifies bit-exact output parity on every
 * single workload before recording speedup numbers.
 */
public final class RattleBenchmarkRunner {
    public static final int TOTAL_TESTS = 6;

    public record Result(
            String labelZh,
            String labelEn,
            double javaNs,
            double nativeNs,
            double speedup,
            boolean parityOk) {
    }

    private static final AtomicBoolean RUNNING = new AtomicBoolean(false);
    private static final AtomicInteger COMPLETED = new AtomicInteger(0);
    private static final AtomicReference<String> CURRENT_STAGE = new AtomicReference<>("");
    private static final AtomicReference<List<Result>> RESULTS = new AtomicReference<>(Collections.emptyList());
    private static final AtomicReference<String> ERROR_MSG = new AtomicReference<>(null);
    private static volatile int sink;

    private RattleBenchmarkRunner() {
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

        Thread worker = new Thread(RattleBenchmarkRunner::runAll, "RattleCore-Benchmark");
        worker.setDaemon(true);
        worker.start();
    }

    private static void runAll() {
        try {
            if (!RattleNative.isAvailable()) {
                ERROR_MSG.set("Native library unavailable (Java fallback active)");
                return;
            }
            Random rng = new Random(0x524154544C4504L);
            List<Result> out = new ArrayList<>(TOTAL_TESTS);

            // 1. Unpack 4-bit (4,096 blocks)
            CURRENT_STAGE.set("Unpack 4-bit (4,096)");
            {
                long[] words = rng.longs(256).toArray();
                int[] ref = new int[4096];
                int[] nat = new int[4096];
                RattleKernels.unpackGenericReference(words, 4, 16, ref, 4096);
                boolean ok = RattleNative.unpackBitStorageUntracked(words, 4, 16, nat, 4096) && Arrays.equals(ref, nat);
                out.add(measure("4-bit 区块解包 (4096)", "Unpack 4-bit (4,096)", 1800,
                        i -> { RattleKernels.unpackGenericReference(words, 4, 16, ref, 4096); return ref[i & 4095]; },
                        i -> { RattleNative.unpackBitStorageUntracked(words, 4, 16, nat, 4096); return nat[i & 4095]; },
                        ok));
                publish(out);
            }

            // 2. Unpack 8-bit (4,096 blocks)
            CURRENT_STAGE.set("Unpack 8-bit (4,096)");
            {
                long[] words = rng.longs(512).toArray();
                int[] ref = new int[4096];
                int[] nat = new int[4096];
                RattleKernels.unpackGenericReference(words, 8, 8, ref, 4096);
                boolean ok = RattleNative.unpackBitStorageUntracked(words, 8, 8, nat, 4096) && Arrays.equals(ref, nat);
                out.add(measure("8-bit 区块解包 (4096)", "Unpack 8-bit (4,096)", 1800,
                        i -> { RattleKernels.unpackGenericReference(words, 8, 8, ref, 4096); return ref[i & 4095]; },
                        i -> { RattleNative.unpackBitStorageUntracked(words, 8, 8, nat, 4096); return nat[i & 4095]; },
                        ok));
                publish(out);
            }

            // 3. Heightmap scanU4 (4 heightmaps, 4,096 blocks)
            CURRENT_STAGE.set("Heightmap scanU4 (4 maps)");
            {
                long[] words = new long[256];
                for (int y = 0; y < 8; y++) {
                    for (int w = 0; w < 16; w++) words[y * 16 + w] = 0x1111111111111111L;
                }
                for (int i = 128; i < 256; i++) words[i] = (i % 7 == 0) ? 0x0020000030000000L : 0L;
                byte[] lut = new byte[16];
                lut[1] = 0x0F; lut[2] = 0x05; lut[3] = 0x0A;
                byte[] remRef = new byte[256], remNat = new byte[256];
                short[] hRef = new short[1792], hNat = new short[1792];
                short[] lRef = new short[7], lNat = new short[7];
                Arrays.fill(remRef, (byte) 0x0F); Arrays.fill(lRef, 0, 4, (short) 256);
                Arrays.fill(remNat, (byte) 0x0F); Arrays.fill(lNat, 0, 4, (short) 256);
                int r1 = RattleKernels.scanU4SectionHeightsReference(words, lut, 65, 4, remRef, hRef, lRef);
                int r2 = RattleNative.scanU4SectionHeights(words, lut, 65, 4, remNat, hNat, lNat);
                boolean ok = r1 == 0 && r2 == 0 && Arrays.equals(remRef, remNat)
                        && Arrays.equals(hRef, hNat) && Arrays.equals(lRef, lNat);
                out.add(measure("高度图 4 图并行扫描", "Heightmap scanU4 (4 maps)", 1200,
                        i -> {
                            Arrays.fill(remRef, (byte) 0x0F); Arrays.fill(lRef, 0, 4, (short) 256);
                            RattleKernels.scanU4SectionHeightsReference(words, lut, 65, 4, remRef, hRef, lRef);
                            return hRef[i & 255];
                        },
                        i -> {
                            Arrays.fill(remNat, (byte) 0x0F); Arrays.fill(lNat, 0, 4, (short) 256);
                            RattleNative.scanU4SectionHeights(words, lut, 65, 4, remNat, hNat, lNat);
                            return hNat[i & 255];
                        },
                        ok));
                publish(out);
            }

            // 4. Bulk bswap64 (4,096 longs = 32 KiB)
            CURRENT_STAGE.set("Wire bswap64 (32 KB)");
            {
                long[] src = rng.longs(4096).toArray();
                byte[] ref = new byte[4096 * 8];
                byte[] nat = new byte[4096 * 8];
                RattleKernels.bswapLongsToBytesReference(src, 0, 4096, ref, 0);
                boolean ok = RattleNative.bswapLongsToBytes(src, 0, 4096, nat, 0) == 0 && Arrays.equals(ref, nat);
                out.add(measure("网络 LongArray 批量端序 (32KB)", "Wire bswap64 (32 KB)", 1000,
                        i -> { RattleKernels.bswapLongsToBytesReference(src, 0, 4096, ref, 0); return ref[i & 32767]; },
                        i -> { RattleNative.bswapLongsToBytes(src, 0, 4096, nat, 0); return nat[i & 32767]; },
                        ok));
                publish(out);
            }

            // 5. Bulk VarInt Decode (4,096 small palette IDs)
            CURRENT_STAGE.set("Wire VarInt Decode (4,096)");
            {
                int[] vals = rng.ints(4096, 0, 128).toArray();
                byte[] wire = new byte[4096 * 5];
                int wireLen = RattleKernels.encodeVarIntSliceReference(vals, 0, 4096, wire, 0, wire.length);
                int[] ref = new int[4096];
                int[] nat = new int[4096];
                int c1 = RattleKernels.decodeVarIntSliceReference(wire, 0, wireLen, ref, 0, 4096);
                int c2 = RattleNative.decodeVarIntSlice(wire, 0, wireLen, nat, 0, 4096);
                boolean ok = c1 == wireLen && c2 == wireLen && Arrays.equals(ref, nat);
                out.add(measure("网络 VarInt 批量解码 (4096)", "Wire VarInt Decode (4,096)", 1800,
                        i -> { RattleKernels.decodeVarIntSliceReference(wire, 0, wireLen, ref, 0, 4096); return ref[i & 4095]; },
                        i -> { RattleNative.decodeVarIntSlice(wire, 0, wireLen, nat, 0, 4096); return nat[i & 4095]; },
                        ok));
                publish(out);
            }

            // 6. DataLayer bytes_all_eq (2,048 B)
            CURRENT_STAGE.set("DataLayer All-Equal (2,048 B)");
            {
                byte[] layer = new byte[2048];
                Arrays.fill(layer, (byte) 0xFF);
                boolean ok = RattleKernels.bytesAllEqReference(layer, (byte) 0xFF)
                        == RattleNative.areBytesAllEqual(layer, (byte) 0xFF);
                out.add(measure("光照层均匀扫描 (2048 B)", "DataLayer All-Equal (2,048 B)", 4000,
                        i -> RattleKernels.bytesAllEqReference(layer, (byte) 0xFF) ? 1 : 0,
                        i -> RattleNative.areBytesAllEqual(layer, (byte) 0xFF) ? 1 : 0,
                        ok));
                publish(out);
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

    private static Result measure(
            String labelZh, String labelEn, int iters,
            IntUnaryOperator javaOp, IntUnaryOperator nativeOp, boolean parityOk) {
        // Warmup both JIT and native caches
        time(javaOp, Math.min(iters, 600));
        time(nativeOp, Math.min(iters, 600));
        long[] jTimes = new long[5];
        long[] nTimes = new long[5];
        for (int r = 0; r < 5; r++) {
            if ((r & 1) == 0) {
                jTimes[r] = time(javaOp, iters);
                nTimes[r] = time(nativeOp, iters);
            } else {
                nTimes[r] = time(nativeOp, iters);
                jTimes[r] = time(javaOp, iters);
            }
        }
        Arrays.sort(jTimes);
        Arrays.sort(nTimes);
        double jNs = (double) jTimes[2] / iters;
        double nNs = Math.max(1.0, (double) nTimes[2] / iters);
        return new Result(labelZh, labelEn, jNs, nNs, jNs / nNs, parityOk);
    }

    private static long time(IntUnaryOperator op, int iters) {
        int acc = 0;
        long t0 = System.nanoTime();
        for (int i = 0; i < iters; i++) {
            acc += op.applyAsInt(i);
        }
        long dt = System.nanoTime() - t0;
        sink = acc;
        return dt;
    }
}
