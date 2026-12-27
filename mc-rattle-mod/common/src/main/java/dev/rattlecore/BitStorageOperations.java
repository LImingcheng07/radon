package dev.rattlecore;

import java.util.function.IntConsumer;

/**
 * Re-entrant-safe bulk helpers for {@link net.minecraft.util.SimpleBitStorage#getAll(IntConsumer)}.
 */
public final class BitStorageOperations {
    private static final int DEFAULT_SCRATCH_SIZE = 4096;
    private static final int MAX_SCRATCH_SIZE = 65536;

    private static final class GetAllScratch {
        int[] buf = new int[DEFAULT_SCRATCH_SIZE];
        boolean inUse;
    }

    private static final ThreadLocal<GetAllScratch> GET_ALL_SCRATCH =
            ThreadLocal.withInitial(GetAllScratch::new);

    private BitStorageOperations() {
    }

    /**
     * Unpacks {@code data} in bulk via native SIMD/Rattle and feeds each value to {@code consumer}.
     * Returns {@code true} if handled, or {@code false} to let vanilla {@code getAll} run
     * (including on nested/re-entrant {@code getAll} calls inside {@code consumer.accept}).
     */
    public static boolean getAll(long[] data, int bits, int size, int valuesPerLong, IntConsumer consumer) {
        if (!RattleConfig.get().enableBitStorageUnpack
                || consumer == null || data == null || size < 64 || bits < 1 || bits > 8
                || valuesPerLong != 64 / bits || !RattleNative.isAvailable()) {
            return false;
        }
        GetAllScratch scratch = GET_ALL_SCRATCH.get();
        if (scratch.inUse) {
            return false;
        }
        int[] buf = scratch.buf;
        if (buf.length < size) {
            if (size > MAX_SCRATCH_SIZE) {
                return false;
            }
            buf = new int[size];
            scratch.buf = buf;
        }
        scratch.inUse = true;
        try {
            if (!RattleNative.unpackBitStorage(data, bits, valuesPerLong, buf, size)) {
                return false;
            }
            for (int i = 0; i < size; i++) {
                consumer.accept(buf[i]);
            }
            return true;
        } finally {
            scratch.inUse = false;
        }
    }
}
