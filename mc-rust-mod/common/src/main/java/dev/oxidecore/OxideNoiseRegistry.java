package dev.oxidecore;

import dev.oxidecore.mixin.BlendedNoiseAccessor;
import dev.oxidecore.mixin.ImprovedNoiseAccessor;
import dev.oxidecore.mixin.NormalNoiseAccessor;
import dev.oxidecore.mixin.PerlinNoiseAccessor;
import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Weakly-keyed thread-safe registry mapping vanilla {@link PerlinNoise}, {@link NormalNoise},
 * and {@link BlendedNoise} instances to {@link OxideNoiseHandle}s.
 *
 * <p>Values never retain a strong reference back to their key, so unloading a world lets the
 * GC collect noise objects and automatically release native handles via {@link OxideNoiseHandle}'s
 * {@link java.lang.ref.Cleaner}.
 */
public final class OxideNoiseRegistry {
    private static final Map<PerlinNoise, OxideNoiseHandle> STANDARD_PERLIN_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<PerlinNoise, OxideNoiseHandle> BLENDED_8_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<PerlinNoise, OxideNoiseHandle> BLENDED_16_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<NormalNoise, NormalHandles> NORMAL_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<BlendedNoise, BlendedHandles> BLENDED_CACHE =
            Collections.synchronizedMap(new WeakHashMap<>());

    // Lazy reflection fallback used only when Mixin Accessors are not applied (e.g. JUnit tests)
    private static final Field F_IMPROVED_P = findField(ImprovedNoise.class, "p");
    private static final Field F_PERLIN_LEVELS = findField(PerlinNoise.class, "noiseLevels");
    private static final Field F_PERLIN_AMPS = findField(PerlinNoise.class, "amplitudes");
    private static final Field F_PERLIN_LOW_IN = findField(PerlinNoise.class, "lowestFreqInputFactor");
    private static final Field F_PERLIN_LOW_VAL = findField(PerlinNoise.class, "lowestFreqValueFactor");
    private static final Field F_NORMAL_FIRST = findField(NormalNoise.class, "first");
    private static final Field F_NORMAL_SECOND = findField(NormalNoise.class, "second");
    private static final Field F_NORMAL_VF = findField(NormalNoise.class, "valueFactor");
    private static final Field F_BLENDED_MIN = findField(BlendedNoise.class, "minLimitNoise");
    private static final Field F_BLENDED_MAX = findField(BlendedNoise.class, "maxLimitNoise");
    private static final Field F_BLENDED_MAIN = findField(BlendedNoise.class, "mainNoise");
    private static final Field F_BLENDED_XZ_MULT = findField(BlendedNoise.class, "xzMultiplier");
    private static final Field F_BLENDED_Y_MULT = findField(BlendedNoise.class, "yMultiplier");
    private static final Field F_BLENDED_XZ_FAC = findField(BlendedNoise.class, "xzFactor");
    private static final Field F_BLENDED_Y_FAC = findField(BlendedNoise.class, "yFactor");
    private static final Field F_BLENDED_SMEAR = findField(BlendedNoise.class, "smearScaleMultiplier");

    private OxideNoiseRegistry() {
    }

    public record NormalHandles(OxideNoiseHandle first, OxideNoiseHandle second, double valueFactor) {
    }

    public record BlendedHandles(
            OxideNoiseHandle minLimit,
            OxideNoiseHandle maxLimit,
            OxideNoiseHandle main,
            double xzMultiplier,
            double yMultiplier,
            double xzFactor,
            double yFactor,
            double smearScaleMultiplier) {
    }

    public static OxideNoiseHandle getStandardPerlin(PerlinNoise perlin) {
        if (perlin == null || !OxideNative.isV02Available()) {
            return null;
        }
        OxideNoiseHandle existing = STANDARD_PERLIN_CACHE.get(perlin);
        if (existing != null && !existing.isClosed()) {
            return existing;
        }
        OxideNoiseHandle created = createStandardPerlinHandle(perlin);
        if (created == null) {
            return null;
        }
        synchronized (STANDARD_PERLIN_CACHE) {
            OxideNoiseHandle raced = STANDARD_PERLIN_CACHE.get(perlin);
            if (raced != null && !raced.isClosed()) {
                created.close();
                return raced;
            }
            STANDARD_PERLIN_CACHE.put(perlin, created);
            return created;
        }
    }

    public static OxideNoiseHandle getBlendedPerlin(PerlinNoise perlin, int expectedOctaves) {
        if (perlin == null || !OxideNative.isV02Available()) {
            return null;
        }
        Map<PerlinNoise, OxideNoiseHandle> cache;
        if (expectedOctaves == 8) {
            cache = BLENDED_8_CACHE;
        } else if (expectedOctaves == 16) {
            cache = BLENDED_16_CACHE;
        } else {
            return null;
        }

        OxideNoiseHandle existing = cache.get(perlin);
        if (existing != null && !existing.isClosed()) {
            return existing;
        }
        OxideNoiseHandle created = createBlendedPerlinHandle(perlin, expectedOctaves);
        if (created == null) {
            return null;
        }
        synchronized (cache) {
            OxideNoiseHandle raced = cache.get(perlin);
            if (raced != null && !raced.isClosed()) {
                created.close();
                return raced;
            }
            cache.put(perlin, created);
            return created;
        }
    }

    public static NormalHandles getNormalHandles(NormalNoise normal) {
        if (normal == null || !OxideNative.isV02Available()) {
            return null;
        }
        NormalHandles cached = NORMAL_CACHE.get(normal);
        if (cached != null) {
            return cached;
        }
        PerlinNoise first;
        PerlinNoise second;
        double valueFactor;
        if (normal instanceof NormalNoiseAccessor acc) {
            first = acc.oxidecore$getFirst();
            second = acc.oxidecore$getSecond();
            valueFactor = acc.oxidecore$getValueFactor();
        } else {
            first = (PerlinNoise) readField(F_NORMAL_FIRST, normal);
            second = (PerlinNoise) readField(F_NORMAL_SECOND, normal);
            Double vf = (Double) readField(F_NORMAL_VF, normal);
            if (vf == null) {
                return null;
            }
            valueFactor = vf;
        }
        OxideNoiseHandle hFirst = getStandardPerlin(first);
        OxideNoiseHandle hSecond = getStandardPerlin(second);
        if (hFirst == null || hSecond == null) {
            return null;
        }
        NormalHandles built = new NormalHandles(hFirst, hSecond, valueFactor);
        NORMAL_CACHE.put(normal, built);
        return built;
    }

    public static BlendedHandles getBlendedHandles(BlendedNoise blended) {
        if (blended == null || !OxideNative.isV02Available()) {
            return null;
        }
        BlendedHandles cached = BLENDED_CACHE.get(blended);
        if (cached != null) {
            return cached;
        }
        PerlinNoise minLimit;
        PerlinNoise maxLimit;
        PerlinNoise main;
        double xzMultiplier;
        double yMultiplier;
        double xzFactor;
        double yFactor;
        double smearScaleMultiplier;
        if (blended instanceof BlendedNoiseAccessor acc) {
            minLimit = acc.oxidecore$getMinLimitNoise();
            maxLimit = acc.oxidecore$getMaxLimitNoise();
            main = acc.oxidecore$getMainNoise();
            xzMultiplier = acc.oxidecore$getXzMultiplier();
            yMultiplier = acc.oxidecore$getYMultiplier();
            xzFactor = acc.oxidecore$getXzFactor();
            yFactor = acc.oxidecore$getYFactor();
            smearScaleMultiplier = acc.oxidecore$getSmearScaleMultiplier();
        } else {
            minLimit = (PerlinNoise) readField(F_BLENDED_MIN, blended);
            maxLimit = (PerlinNoise) readField(F_BLENDED_MAX, blended);
            main = (PerlinNoise) readField(F_BLENDED_MAIN, blended);
            Double xzm = (Double) readField(F_BLENDED_XZ_MULT, blended);
            Double ym = (Double) readField(F_BLENDED_Y_MULT, blended);
            Double xzf = (Double) readField(F_BLENDED_XZ_FAC, blended);
            Double yf = (Double) readField(F_BLENDED_Y_FAC, blended);
            Double sm = (Double) readField(F_BLENDED_SMEAR, blended);
            if (xzm == null || ym == null || xzf == null || yf == null || sm == null) {
                return null;
            }
            xzMultiplier = xzm;
            yMultiplier = ym;
            xzFactor = xzf;
            yFactor = yf;
            smearScaleMultiplier = sm;
        }
        OxideNoiseHandle hMin = getBlendedPerlin(minLimit, 16);
        OxideNoiseHandle hMax = getBlendedPerlin(maxLimit, 16);
        OxideNoiseHandle hMain = getBlendedPerlin(main, 8);
        if (hMin == null || hMax == null || hMain == null) {
            return null;
        }
        BlendedHandles built = new BlendedHandles(
                hMin, hMax, hMain, xzMultiplier, yMultiplier, xzFactor, yFactor, smearScaleMultiplier);
        BLENDED_CACHE.put(blended, built);
        return built;
    }

    private static OxideNoiseHandle createStandardPerlinHandle(PerlinNoise perlin) {
        ImprovedNoise[] levels;
        DoubleList amplitudes;
        double lowestFreqInput;
        double lowestFreqValue;
        if (perlin instanceof PerlinNoiseAccessor acc) {
            levels = acc.oxidecore$getNoiseLevels();
            amplitudes = acc.oxidecore$getAmplitudes();
            lowestFreqInput = acc.oxidecore$getLowestFreqInputFactor();
            lowestFreqValue = acc.oxidecore$getLowestFreqValueFactor();
        } else {
            levels = (ImprovedNoise[]) readField(F_PERLIN_LEVELS, perlin);
            amplitudes = (DoubleList) readField(F_PERLIN_AMPS, perlin);
            Double lfi = (Double) readField(F_PERLIN_LOW_IN, perlin);
            Double lfv = (Double) readField(F_PERLIN_LOW_VAL, perlin);
            if (lfi == null || lfv == null) {
                return null;
            }
            lowestFreqInput = lfi;
            lowestFreqValue = lfv;
        }
        if (levels == null || amplitudes == null || levels.length != amplitudes.size()) {
            return null;
        }

        int activeCount = 0;
        for (ImprovedNoise level : levels) {
            if (level != null) {
                activeCount++;
            }
        }
        if (activeCount == 0) {
            return null;
        }

        byte[] permsFlat = new byte[activeCount * 256];
        double[] xos = new double[activeCount];
        double[] yos = new double[activeCount];
        double[] zos = new double[activeCount];
        double[] amps = new double[activeCount];
        double[] freqs = new double[activeCount];
        double[] valueFactors = new double[activeCount];

        double freq = lowestFreqInput;
        double vf = lowestFreqValue;
        int slot = 0;
        for (int i = 0; i < levels.length; i++) {
            ImprovedNoise oct = levels[i];
            if (oct != null) {
                byte[] p = getPermTable(oct);
                if (p == null || p.length != 256) {
                    return null;
                }
                System.arraycopy(p, 0, permsFlat, slot * 256, 256);
                xos[slot] = getXo(oct);
                yos[slot] = getYo(oct);
                zos[slot] = getZo(oct);
                amps[slot] = amplitudes.getDouble(i);
                freqs[slot] = freq;
                valueFactors[slot] = vf;
                slot++;
            }
            freq *= 2.0;
            vf /= 2.0;
        }

        long raw = OxideNative.noiseCreatePerlin(permsFlat, xos, yos, zos, amps, freqs, valueFactors, activeCount);
        return raw != 0L ? new OxideNoiseHandle(raw) : null;
    }

    private static OxideNoiseHandle createBlendedPerlinHandle(PerlinNoise perlin, int expectedOctaves) {
        ImprovedNoise[] levels;
        if (perlin instanceof PerlinNoiseAccessor acc) {
            levels = acc.oxidecore$getNoiseLevels();
        } else {
            levels = (ImprovedNoise[]) readField(F_PERLIN_LEVELS, perlin);
        }
        if (levels == null || levels.length < expectedOctaves) {
            return null;
        }

        byte[] permsFlat = new byte[expectedOctaves * 256];
        double[] xos = new double[expectedOctaves];
        double[] yos = new double[expectedOctaves];
        double[] zos = new double[expectedOctaves];
        double[] amps = new double[expectedOctaves];
        double[] freqs = new double[expectedOctaves];
        double[] valueFactors = new double[expectedOctaves];

        double scale = 1.0;
        for (int i = 0; i < expectedOctaves; i++) {
            ImprovedNoise oct = perlin.getOctaveNoise(i);
            freqs[i] = scale;
            valueFactors[i] = 1.0 / scale;
            if (oct != null) {
                byte[] p = getPermTable(oct);
                if (p == null || p.length != 256) {
                    return null;
                }
                System.arraycopy(p, 0, permsFlat, i * 256, 256);
                xos[i] = getXo(oct);
                yos[i] = getYo(oct);
                zos[i] = getZo(oct);
                amps[i] = 1.0;
            } else {
                amps[i] = Double.NaN;
            }
            scale /= 2.0;
        }

        long raw = OxideNative.noiseCreatePerlin(permsFlat, xos, yos, zos, amps, freqs, valueFactors, expectedOctaves);
        return raw != 0L ? new OxideNoiseHandle(raw) : null;
    }

    private static byte[] getPermTable(ImprovedNoise oct) {
        if ((Object) oct instanceof ImprovedNoiseAccessor acc) {
            return acc.oxidecore$getP();
        }
        return (byte[]) readField(F_IMPROVED_P, oct);
    }

    private static double getXo(ImprovedNoise oct) {
        if ((Object) oct instanceof ImprovedNoiseAccessor acc) {
            return acc.oxidecore$getXo();
        }
        return oct.xo;
    }

    private static double getYo(ImprovedNoise oct) {
        if ((Object) oct instanceof ImprovedNoiseAccessor acc) {
            return acc.oxidecore$getYo();
        }
        return oct.yo;
    }

    private static double getZo(ImprovedNoise oct) {
        if ((Object) oct instanceof ImprovedNoiseAccessor acc) {
            return acc.oxidecore$getZo();
        }
        return oct.zo;
    }

    private static Field findField(Class<?> cls, String name) {
        try {
            Field f = cls.getDeclaredField(name);
            f.setAccessible(true);
            return f;
        } catch (ReflectiveOperationException | SecurityException ignored) {
            return null;
        }
    }

    private static Object readField(Field f, Object target) {
        if (f == null || target == null) {
            return null;
        }
        try {
            return f.get(target);
        } catch (IllegalAccessException ignored) {
            return null;
        }
    }
}
