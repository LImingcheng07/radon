package dev.oxidecore;

import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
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
        if (count < 16 || provider instanceof NoiseChunk || !OxideConfig.get().enableNoiseAcceleration || !OxideNative.isV02Available()) {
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
     * <p>Executes a single {@code provider.forIndex(i)} pass calling {@code shiftX/Y/Z.compute(ctx)}
     * in exact vanilla order so {@code NoiseChunk.interpolationCounter}, {@code CacheOnce}, and
     * {@code Cache2D} state remain 100% bit-identical to vanilla, then runs one SIMD batch call
     * for the stateless {@code NormalNoise} evaluation.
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
        if (count < 16 || provider instanceof NoiseChunk || !OxideConfig.get().enableNoiseAcceleration || !OxideNative.isV02Available()) {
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
                xs[i] = (double) ctx.blockX() * xzScale + shiftX.compute(ctx);
                ys[i] = (double) ctx.blockY() * yScale + shiftY.compute(ctx);
                zs[i] = (double) ctx.blockZ() * xzScale + shiftZ.compute(ctx);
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
        if (count < 8 || values.length < count || !OxideConfig.get().enableNoiseAcceleration || !OxideNative.isV02Available()) {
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
        if (count < 8 || !OxideConfig.get().enableNoiseAcceleration || !OxideNative.isV02Available()) {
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

    /**
     * Returns {@code true} iff {@code fn} is a direct, pure, stateless noise leaf
     * ({@code DensityFunctions$Noise} via {@link OxideNoiseLeaf} or {@link BlendedNoise})
     * with zero child density functions and zero {@code NoiseChunk} / cache state interaction.
     */
    public static boolean isPureLeafNoise(DensityFunction fn) {
        return fn instanceof OxideNoiseLeaf || (fn != null && fn.getClass() == BlendedNoise.class);
    }

    /**
     * Batch-accelerates {@code DensityFunctions$RangeChoice.fillArray} ONLY when
     * {@code whenInRange} or {@code whenOutOfRange} is a direct pure stateless leaf.
     *
     * <p>Executes {@code input.fillArray} followed by ONE exact vanilla {@code 0..count-1} pass
     * calling {@code provider.forIndex(i)} once per index; non-leaf branches execute immediately
     * at index {@code i} with exact vanilla counter/cache state, while pure-leaf coordinates are
     * gathered and evaluated in a single 0-ULP AVX2 batch call.
     */
    public static boolean fillRangeChoicePureLeaf(
            DensityFunction input,
            double minInclusive,
            double maxExclusive,
            DensityFunction whenInRange,
            DensityFunction whenOutOfRange,
            double[] array,
            DensityFunction.ContextProvider provider) {
        int count = array.length;
        if (count < 8 || provider instanceof NoiseChunk || !OxideConfig.get().enableNoiseAcceleration || !OxideNative.isV02Available()) {
            return false;
        }
        boolean inLeaf = isPureLeafNoise(whenInRange);
        boolean outLeaf = isPureLeafNoise(whenOutOfRange);
        if (!inLeaf && !outLeaf) {
            return false;
        }
        // Only handle the single-leaf case cleanly (in vanilla RangeChoice, one branch is always a constant/subtree)
        if (inLeaf && outLeaf) {
            return false;
        }

        DensityFunction leafFn = inLeaf ? whenInRange : whenOutOfRange;
        NormalNoise normalNoise = null;
        OxideNoiseRegistry.NormalHandles normalHandles = null;
        double xzScale = 0.0;
        double yScale = 0.0;
        BlendedNoise blended = null;
        OxideNoiseRegistry.BlendedHandles blendedHandles = null;

        if (leafFn instanceof OxideNoiseLeaf leaf) {
            normalNoise = leaf.oxidecore$noiseHolder().noise();
            if (normalNoise == null) {
                return false;
            }
            normalHandles = OxideNoiseRegistry.getNormalHandles(normalNoise);
            if (normalHandles == null) {
                return false;
            }
            xzScale = leaf.oxidecore$xzScale();
            yScale = leaf.oxidecore$yScale();
        } else if (leafFn != null && leafFn.getClass() == BlendedNoise.class) {
            blended = (BlendedNoise) leafFn;
            blendedHandles = OxideNoiseRegistry.getBlendedHandles(blended);
            if (blendedHandles == null) {
                return false;
            }
        } else {
            return false;
        }

        ScratchPool pool = POOL.get();
        ScratchSlot slot = pool.acquire();
        if (slot == null) {
            return false;
        }

        try {
            input.fillArray(array, provider);
            slot.ensureLeafGatherCapacity(count);
            int[] idxs = slot.leafIndices;
            double[] outVals = slot.leafOut;
            int m = 0;

            if (normalHandles != null) {
                slot.ensureDoubleCapacity(count);
                double[] xs = slot.xs;
                double[] ys = slot.ys;
                double[] zs = slot.zs;
                for (int i = 0; i < count; i++) {
                    double d0 = array[i];
                    boolean inRange = d0 >= minInclusive && d0 < maxExclusive;
                    DensityFunction.FunctionContext ctx = provider.forIndex(i);
                    if (inRange == inLeaf) {
                        idxs[m] = i;
                        xs[m] = (double) ctx.blockX() * xzScale;
                        ys[m] = (double) ctx.blockY() * yScale;
                        zs[m] = (double) ctx.blockZ() * xzScale;
                        m++;
                    } else {
                        array[i] = (inRange ? whenInRange : whenOutOfRange).compute(ctx);
                    }
                }
                if (m >= 4) {
                    int rc = OxideNative.noiseEvalNormalBatch(
                            normalHandles.first().rawHandle(),
                            normalHandles.second().rawHandle(),
                            normalHandles.valueFactor(),
                            xs, ys, zs, m, outVals);
                    Reference.reachabilityFence(normalHandles);
                    if (rc >= 0) {
                        OxideNative.STAT_NOISE_BATCH_POINTS.addAndGet(m);
                        for (int k = 0; k < m; k++) {
                            array[idxs[k]] = outVals[k];
                        }
                    } else {
                        for (int k = 0; k < m; k++) {
                            array[idxs[k]] = normalNoise.getValue(xs[k], ys[k], zs[k]);
                        }
                    }
                } else {
                    for (int k = 0; k < m; k++) {
                        array[idxs[k]] = normalNoise.getValue(xs[k], ys[k], zs[k]);
                    }
                }
            } else {
                slot.ensureIntCapacity(count);
                int[] bxs = slot.bxs;
                int[] bys = slot.bys;
                int[] bzs = slot.bzs;
                for (int i = 0; i < count; i++) {
                    double d0 = array[i];
                    boolean inRange = d0 >= minInclusive && d0 < maxExclusive;
                    DensityFunction.FunctionContext ctx = provider.forIndex(i);
                    if (inRange == inLeaf) {
                        idxs[m] = i;
                        bxs[m] = ctx.blockX();
                        bys[m] = ctx.blockY();
                        bzs[m] = ctx.blockZ();
                        m++;
                    } else {
                        array[i] = (inRange ? whenInRange : whenOutOfRange).compute(ctx);
                    }
                }
                if (m >= 4) {
                    int rc = OxideNative.noiseEvalBlendedBatch(
                            blendedHandles.minLimit().rawHandle(),
                            blendedHandles.maxLimit().rawHandle(),
                            blendedHandles.main().rawHandle(),
                            blendedHandles.xzMultiplier(),
                            blendedHandles.yMultiplier(),
                            blendedHandles.xzFactor(),
                            blendedHandles.yFactor(),
                            blendedHandles.smearScaleMultiplier(),
                            bxs, bys, bzs, m, outVals);
                    Reference.reachabilityFence(blendedHandles);
                    if (rc >= 0) {
                        OxideNative.STAT_NOISE_BATCH_POINTS.addAndGet(m);
                        for (int k = 0; k < m; k++) {
                            array[idxs[k]] = outVals[k];
                        }
                    } else {
                        for (int k = 0; k < m; k++) {
                            array[idxs[k]] = blended.compute(new DensityFunction.SinglePointContext(bxs[k], bys[k], bzs[k]));
                        }
                    }
                } else {
                    for (int k = 0; k < m; k++) {
                        array[idxs[k]] = blended.compute(new DensityFunction.SinglePointContext(bxs[k], bys[k], bzs[k]));
                    }
                }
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
        int[] bxs = new int[INITIAL_CAPACITY];
        int[] bys = new int[INITIAL_CAPACITY];
        int[] bzs = new int[INITIAL_CAPACITY];
        int[] leafIndices = new int[INITIAL_CAPACITY];
        double[] leafOut = new double[INITIAL_CAPACITY];

        void ensureDoubleCapacity(int n) {
            if (this.xs.length < n) {
                int cap = Math.max(n, this.xs.length * 2);
                this.xs = new double[cap];
                this.ys = new double[cap];
                this.zs = new double[cap];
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

        void ensureLeafGatherCapacity(int n) {
            if (this.leafIndices.length < n) {
                int cap = Math.max(n, this.leafIndices.length * 2);
                this.leafIndices = new int[cap];
                this.leafOut = new double[cap];
            }
        }
    }
}
