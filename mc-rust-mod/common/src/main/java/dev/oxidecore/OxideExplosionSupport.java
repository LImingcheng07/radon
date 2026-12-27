package dev.oxidecore;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.material.FluidState;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Shared thread-local scratch buffers and reflection-cached entity eligibility checks for
 * {@code ExplosionMixin}.
 *
 * <p>Method names on {@link Entity} are discovered once by exact parameter signature rather
 * than hardcoded Mojang names, ensuring 100% compatibility across Mojang dev/NeoForge and
 * Intermediary-remapped Fabric production runtimes.
 */
public final class OxideExplosionSupport {
    public static final int MAX_RAYCAST_SIDE = 64;
    public static final int MAX_EXPOSURE_SIDE = 96;
    public static final int RAY_COUNT = 1352;

    private static final Class<?>[] RESISTANCE_PARAMS = {
            Explosion.class, BlockGetter.class, BlockPos.class, BlockState.class, FluidState.class, float.class
    };
    private static final Class<?>[] SHOULD_EXPLODE_PARAMS = {
            Explosion.class, BlockGetter.class, BlockPos.class, BlockState.class, float.class
    };

    private static final String RESISTANCE_METHOD_NAME;
    private static final String SHOULD_EXPLODE_METHOD_NAME;

    static {
        String resName = null;
        String expName = null;
        for (Method m : Entity.class.getDeclaredMethods()) {
            if (m.getReturnType() == float.class && Arrays.equals(m.getParameterTypes(), RESISTANCE_PARAMS)) {
                resName = m.getName();
            } else if (m.getReturnType() == boolean.class && Arrays.equals(m.getParameterTypes(), SHOULD_EXPLODE_PARAMS)) {
                expName = m.getName();
            }
        }
        RESISTANCE_METHOD_NAME = resName;
        SHOULD_EXPLODE_METHOD_NAME = expName;
    }

    private static final ConcurrentHashMap<Class<?>, Boolean> DEFAULT_ENTITY_CACHE = new ConcurrentHashMap<>();
    private static final ThreadLocal<Scratch> SCRATCH = ThreadLocal.withInitial(Scratch::new);

    private OxideExplosionSupport() {
    }

    /**
     * Returns {@code true} iff {@code entityClass} inherits both
     * {@code Entity#getBlockExplosionResistance} and {@code Entity#shouldBlockExplode}
     * directly from {@link Entity} without overriding either.
     */
    public static boolean isDefaultExplosionEntity(Class<?> entityClass) {
        if (entityClass == null
                || !Entity.class.isAssignableFrom(entityClass)
                || RESISTANCE_METHOD_NAME == null
                || SHOULD_EXPLODE_METHOD_NAME == null) {
            return false;
        }
        if (entityClass == Entity.class) {
            return true;
        }
        return DEFAULT_ENTITY_CACHE.computeIfAbsent(entityClass, OxideExplosionSupport::checkDefaultEntity);
    }

    private static boolean checkDefaultEntity(Class<?> cls) {
        try {
            Method m1 = cls.getMethod(RESISTANCE_METHOD_NAME, RESISTANCE_PARAMS);
            if (m1.getDeclaringClass() != Entity.class) {
                return false;
            }
            Method m2 = cls.getMethod(SHOULD_EXPLODE_METHOD_NAME, SHOULD_EXPLODE_PARAMS);
            return m2.getDeclaringClass() == Entity.class;
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return false;
        }
    }

    /**
     * Acquires this thread's scratch state, or returns {@code null} if an explosion is already
     * executing on this thread (re-entrancy guard for nested explosions).
     */
    public static Scratch tryAcquire() {
        Scratch s = SCRATCH.get();
        if (s.inUse) {
            return null;
        }
        s.inUse = true;
        return s;
    }

    public static final class Scratch {
        boolean inUse = false;

        public float[] resistGrid = new float[24 * 24 * 24];
        public int[] packedOffsets = new int[24 * 24 * 24];
        public final float[] rayStrengths = new float[RAY_COUNT];

        public byte[] cellKindGrid = new byte[32 * 32 * 32];
        public double[] entityAabbs = new double[64 * 6];
        public float[] entityExposures = new float[64];

        public LevelChunk[] chunkCache = new LevelChunk[64];
        public final ArrayList<Entity> candidates = new ArrayList<>(32);
        public double[] candDistFactor = new double[32];
        public double[] candDirX = new double[32];
        public double[] candDirY = new double[32];
        public double[] candDirZ = new double[32];

        public void ensureRaycastCapacity(int totalCells) {
            if (this.resistGrid.length < totalCells) {
                this.resistGrid = new float[totalCells];
            }
            if (this.packedOffsets.length < totalCells) {
                this.packedOffsets = new int[totalCells];
            }
        }

        public void ensureExposureGridCapacity(int totalCells) {
            if (this.cellKindGrid.length < totalCells) {
                this.cellKindGrid = new byte[totalCells];
            }
        }

        public void ensureChunkCacheCapacity(int chunkCount) {
            if (this.chunkCache.length < chunkCount) {
                this.chunkCache = new LevelChunk[chunkCount];
            }
        }

        public void ensureCandidateCapacity(int n) {
            if (this.candDistFactor.length < n) {
                int next = Math.max(n, this.candDistFactor.length * 2);
                this.candDistFactor = new double[next];
                this.candDirX = new double[next];
                this.candDirY = new double[next];
                this.candDirZ = new double[next];
            }
            if (this.entityAabbs.length < n * 6) {
                int next = Math.max(n, this.entityExposures.length * 2);
                this.entityAabbs = new double[next * 6];
                this.entityExposures = new float[next];
            }
        }

        public void release(int cachedChunkSlots) {
            this.candidates.clear();
            if (cachedChunkSlots > 0) {
                Arrays.fill(this.chunkCache, 0, Math.min(cachedChunkSlots, this.chunkCache.length), null);
            }
            this.inUse = false;
        }
    }
}
