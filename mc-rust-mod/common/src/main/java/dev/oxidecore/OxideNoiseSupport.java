package dev.oxidecore;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;

import java.lang.ref.Reference;

/**
 * Re-entrant thread-local scratch pools and batch evaluation helpers for worldgen noise Mixins
 * ({@code DensityFunctions$Noise}, {@code DensityFunctions$ShiftedNoise}, and {@link BlendedNoise}).
 */
public final class OxideNoiseSupport {
    private static final int POOL_DEPTH = 4;
    private static final int INITIAL_CAPACITY = 256;

    private static final ThreadLocal<ScratchPool> POOL = ThreadLocal.withInitial(ScratchPool::new);

    private OxideNoiseSupport() {
    }

    /**
     * Evaluates a {@link DensityFunctions.Noise} batch natively when eligible.
     *
     * @return {@code true} if {@code array} was fully populated (caller should cancel vanilla);
     *         {@code false} if caller should fall through to vanilla untouched.
     */
    public static boolean fillNormalNoise(
            DensityFunction.NoiseHolder holder,
            double xzScale,
            double yScale,
            double[] array,
            DensityFunction.ContextProvider provider) {
        int count = array.length;
        if (count < 16 || !OxideNative.isV02Available()) {
            return false;
        }
        NormalNoise normalNoise = holder.noise();
        if (normalNoise == null) {
            return false;
        }
        OxideNoiseRegistry.NormalHandles handles = OxideNoiseRegistry.getNormalHandles(normalNoise);
        if (handles == null) {
            return false;
        }

        ScratchPool pool = POOL.get();
        ScratchSlot slot = pool.acquire();
        if (slot == null) {
            return false;
        }

        try {
            slot.ensureDoubleCapacity(count);
            double[] xs = slot.xs;
            double[] ys = slot.ys;
            double[] zs = slot.zs;
            for (int i = 0; i < count; i++) {
                DensityFunction.FunctionContext ctx = provider.forIndex(i);
                xs[i] = (double) ctx.blockX() * xzScale;
                ys[i] = (double) ctx.blockY() * yScale;
                zs[i] = (double) ctx.blockZ() * xzScale;
            }

            int rc = OxideNative.noiseEvalNormalBatch(
                    handles.first().rawHandle(),
                    handles.second().rawHandle(),
                    handles.valueFactor(),
                    xs, ys, zs, count, array);
            Reference.reachabilityFence(handles);

            if (rc >= 0) {
                OxideNative.STAT_NOISE_BATCH_POINTS.addAndGet(count);
                return true;
            }
            // Safe Java fallback using already-sampled coordinates so provider.forIndex is never double-called
            for (int i = 0; i < count; i++) {
                array[i] = normalNoise.getValue(xs[i], ys[i], zs[i]);
            }
            return true;
        } finally {
            pool.release();
        }
    }

    /**
     * Evaluates a {@link DensityFunctions.ShiftedNoise} batch natively when eligible.
     *
     * @return {@code true} if {@code array} was fully populated (caller should cancel vanilla);
     *         {@code false} if caller should fall through to vanilla untouched.
     */
    public static boolean fillShiftedNoise(
            DensityFunction shiftX,
            DensityFunction shiftY,
            DensityFunction shiftZ,
            double xzScale,
            double yScale,
            DensityFunction.NoiseHolder holder,
            double[] array,
            DensityFunction.ContextProvider provider) {
        int count = array.length;
        if (count < 16 || !OxideNative.isV02Available()) {
            return false;
        }
        NormalNoise normalNoise = holder.noise();
        if (normalNoise == null) {
            return false;
        }
        OxideNoiseRegistry.NormalHandles handles = OxideNoiseRegistry.getNormalHandles(normalNoise);
        if (handles == null) {
            return false;
        }

        ScratchPool pool = POOL.get();
        ScratchSlot slot = pool.acquire();
        if (slot == null) {
            return false;
        }

        try {
            slot.ensureDoubleCapacity(count);
            slot.ensureExactShiftCapacity(count);
            double[] sx = slot.sx;
            double[] sy = slot.sy;
            double[] sz = slot.sz;
            double[] xs = slot.xs;
            double[] ys = slot.ys;
            double[] zs = slot.zs;

            // Nested shiftX/Y/Z.fillArray calls may acquire deeper slots from this thread's pool;
            // sx/sy/sz have exact length == count so fillArray implementations match array.length.
            shiftX.fillArray(sx, provider);
            shiftY.fillArray(sy, provider);
            shiftZ.fillArray(sz, provider);

            for (int i = 0; i < count; i++) {
                DensityFunction.FunctionContext ctx = provider.forIndex(i);
                xs[i] = (double) ctx.blockX() * xzScale + sx[i];
                ys[i] = (double) ctx.blockY() * yScale + sy[i];
                zs[i] = (double) ctx.blockZ() * xzScale + sz[i];
            }

            int rc = OxideNative.noiseEvalNormalBatch(
                    handles.first().rawHandle(),
                    handles.second().rawHandle(),
                    handles.valueFactor(),
                    xs, ys, zs, count, array);
            Reference.reachabilityFence(handles);

            if (rc >= 0) {
                OxideNative.STAT_NOISE_BATCH_POINTS.addAndGet(count);
                return true;
            }
            for (int i = 0; i < count; i++) {
                array[i] = normalNoise.getValue(xs[i], ys[i], zs[i]);
            }
            return true;
        } finally {
            pool.release();
        }
    }

    /**
     * Evaluates a {@link BlendedNoise} batch for a cell of {@code cellHeight x cellWidth x cellWidth}
     * points in exact {@code NoiseChunk.fillAllDirectly} loop order.
     */
    public static boolean fillBlendedNoiseCell(
            BlendedNoise blended,
            int cellStartBlockX,
            int cellStartBlockY,
            int cellStartBlockZ,
            int cellWidth,
            int cellHeight,
            double[] values) {
        int count = cellHeight * cellWidth * cellWidth;
        if (count < 8 || values.length < count || !OxideNative.isV02Available()) {
            return false;
        }
        OxideNoiseRegistry.BlendedHandles handles = OxideNoiseRegistry.getBlendedHandles(blended);
        if (handles == null) {
            return false;
        }

        ScratchPool pool = POOL.get();
        ScratchSlot slot = pool.acquire();
        if (slot == null) {
            return false;
        }

        try {
            slot.ensureIntCapacity(count);
            int[] bxs = slot.bxs;
            int[] bys = slot.bys;
            int[] bzs = slot.bzs;

            int idx = 0;
            for (int i = cellHeight - 1; i >= 0; i--) {
                int wy = cellStartBlockY + i;
                for (int j = 0; j < cellWidth; j++) {
                    int wx = cellStartBlockX + j;
                    for (int k = 0; k < cellWidth; k++) {
                        bxs[idx] = wx;
                        bys[idx] = wy;
                        bzs[idx] = cellStartBlockZ + k;
                        idx++;
                    }
                }
            }

            int rc = OxideNative.noiseEvalBlendedBatch(
                    handles.minLimit().rawHandle(),
                    handles.maxLimit().rawHandle(),
                    handles.main().rawHandle(),
                    handles.xzMultiplier(),
                    handles.yMultiplier(),
                    handles.xzFactor(),
                    handles.yFactor(),
                    handles.smearScaleMultiplier(),
                    bxs, bys, bzs, count, values);
            Reference.reachabilityFence(handles);

            if (rc >= 0) {
                OxideNative.STAT_NOISE_BATCH_POINTS.addAndGet(count);
                return true;
            }
            return false;
        } finally {
            pool.release();
        }
    }

    /**
     * Evaluates a {@link BlendedNoise} batch using an arbitrary {@link DensityFunction.ContextProvider}
     * (such as {@code NoiseChunk}'s {@code sliceFillingContextProvider}).
     */
    public static boolean fillBlendedNoiseProvider(
            BlendedNoise blended,
            double[] values,
            DensityFunction.ContextProvider provider) {
        int count = values.length;
        if (count < 8 || !OxideNative.isV02Available()) {
            return false;
        }
        OxideNoiseRegistry.BlendedHandles handles = OxideNoiseRegistry.getBlendedHandles(blended);
        if (handles == null) {
            return false;
        }

        ScratchPool pool = POOL.get();
        ScratchSlot slot = pool.acquire();
        if (slot == null) {
            return false;
        }

        try {
            slot.ensureIntCapacity(count);
            int[] bxs = slot.bxs;
            int[] bys = slot.bys;
            int[] bzs = slot.bzs;

            for (int i = 0; i < count; i++) {
                DensityFunction.FunctionContext ctx = provider.forIndex(i);
                bxs[i] = ctx.blockX();
                bys[i] = ctx.blockY();
                bzs[i] = ctx.blockZ();
            }

            int rc = OxideNative.noiseEvalBlendedBatch(
                    handles.minLimit().rawHandle(),
                    handles.maxLimit().rawHandle(),
                    handles.main().rawHandle(),
                    handles.xzMultiplier(),
                    handles.yMultiplier(),
                    handles.xzFactor(),
                    handles.yFactor(),
                    handles.smearScaleMultiplier(),
                    bxs, bys, bzs, count, values);
            Reference.reachabilityFence(handles);

            if (rc >= 0) {
                OxideNative.STAT_NOISE_BATCH_POINTS.addAndGet(count);
                return true;
            }
            // Native call failed after provider.forIndex was already advanced; evaluate in Java
            for (int i = 0; i < count; i++) {
                values[i] = blended.compute(new DensityFunction.SinglePointContext(bxs[i], bys[i], bzs[i]));
            }
            return true;
        } finally {
            pool.release();
        }
    }

    private static final class ScratchPool {
        private final ScratchSlot[] slots = new ScratchSlot[POOL_DEPTH];
        private int depth = 0;

        ScratchPool() {
            for (int i = 0; i < POOL_DEPTH; i++) {
                this.slots[i] = new ScratchSlot();
            }
        }

        ScratchSlot acquire() {
            if (this.depth >= POOL_DEPTH) {
                return null;
            }
            return this.slots[this.depth++];
        }

        void release() {
            if (this.depth > 0) {
                this.depth--;
            }
        }
    }

    private static final class ScratchSlot {
        double[] xs = new double[INITIAL_CAPACITY];
        double[] ys = new double[INITIAL_CAPACITY];
        double[] zs = new double[INITIAL_CAPACITY];
        int shiftLen = 0;
        double[] sx;
        double[] sy;
        double[] sz;
        int[] bxs = new int[INITIAL_CAPACITY];
        int[] bys = new int[INITIAL_CAPACITY];
        int[] bzs = new int[INITIAL_CAPACITY];

        void ensureDoubleCapacity(int n) {
            if (this.xs.length < n) {
                int cap = Math.max(n, this.xs.length * 2);
                this.xs = new double[cap];
                this.ys = new double[cap];
                this.zs = new double[cap];
            }
        }

        void ensureExactShiftCapacity(int n) {
            if (this.shiftLen != n) {
                this.sx = new double[n];
                this.sy = new double[n];
                this.sz = new double[n];
                this.shiftLen = n;
            }
        }

        void ensureIntCapacity(int n) {
            if (this.bxs.length < n) {
                int cap = Math.max(n, this.bxs.length * 2);
                this.bxs = new int[cap];
                this.bys = new int[cap];
                this.bzs = new int[cap];
            }
        }
    }
}
