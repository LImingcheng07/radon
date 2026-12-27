package dev.oxidecore.mixin;

import dev.oxidecore.OxideNative;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;

/**
 * Preserves {@code fillArray} batching across {@code DensityFunctions$Ap2} ({@code MUL}, {@code MIN},
 * {@code MAX}) when at least 75% of the column requires {@code argument2}.
 *
 * <p>In vanilla Minecraft 1.21.1, {@code NoiseRouterData.slide()} wraps the entire terrain tree
 * ({@code SLOPED_CHEESE} / {@code BlendedNoise} / caves) inside {@code lerp -> Ap2(MUL, yClampedGradient, terrain)}.
 * Because vanilla {@code Ap2.fillArray(MUL)} falls back to per-point {@code argument2.compute(...)},
 * {@code fillArray} batching never reached {@code BlendedNoise} or cave noises.
 *
 * <p>Passing the exact original {@code contextProvider} and full {@code array.length} keeps
 * {@code NoiseChunk.CacheOnce} / {@code Cache2D} / {@code NoiseInterpolator} state 100% vanilla-exact.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Ap2")
public abstract class DensityFunctionsAp2Mixin {
    // TwoArgumentSimpleFunction.Type enum ordinals: 0=ADD, 1=MUL, 2=MIN, 3=MAX
    @Unique
    private static final int OXIDECORE$OP_UNKNOWN = -1;
    @Unique
    private static final int OXIDECORE$OP_UNSUPPORTED = -2;
    @Unique
    private static volatile Field oxidecore$typeField;
    @Unique
    private static volatile boolean oxidecore$typeFieldResolved;

    @Shadow
    @Final
    private DensityFunction argument1;

    @Shadow
    @Final
    private DensityFunction argument2;

    @Unique
    private int oxidecore$opKind = OXIDECORE$OP_UNKNOWN;

    @Unique
    private int oxidecore$resolveOpKind() {
        int cached = this.oxidecore$opKind;
        if (cached != OXIDECORE$OP_UNKNOWN) {
            return cached;
        }
        Field f = oxidecore$typeField;
        if (!oxidecore$typeFieldResolved) {
            for (Field candidate : this.getClass().getDeclaredFields()) {
                if (candidate.getType().isEnum()) {
                    candidate.setAccessible(true);
                    f = candidate;
                    oxidecore$typeField = candidate;
                    break;
                }
            }
            oxidecore$typeFieldResolved = true;
        }
        int resolved = OXIDECORE$OP_UNSUPPORTED;
        if (f != null) {
            try {
                Object enumVal = f.get(this);
                if (enumVal instanceof Enum<?> e) {
                    resolved = e.ordinal();
                }
            } catch (IllegalAccessException ignored) {
                resolved = OXIDECORE$OP_UNSUPPORTED;
            }
        }
        this.oxidecore$opKind = resolved;
        return resolved;
    }

    @Inject(method = "fillArray", at = @At("HEAD"), cancellable = true)
    private void oxidecore$fillArray(double[] array, DensityFunction.ContextProvider contextProvider, CallbackInfo ci) {
        int len = array.length;
        if (len < 16 || !OxideNative.isV02Available()) {
            return;
        }
        int op = oxidecore$resolveOpKind();
        if (op < 1 || op > 3) {
            // 0 = ADD (already batched by vanilla), or unknown
            return;
        }

        this.argument1.fillArray(array, contextProvider);
        int threshold = (len * 3) >>> 2; // 75%

        switch (op) {
            case 1 -> { // MUL
                int needed = 0;
                for (int i = 0; i < len; i++) {
                    if (array[i] != 0.0) {
                        needed++;
                    }
                }
                if (needed >= threshold) {
                    double[] arg2 = new double[len];
                    this.argument2.fillArray(arg2, contextProvider);
                    for (int i = 0; i < len; i++) {
                        double d1 = array[i];
                        array[i] = d1 == 0.0 ? 0.0 : d1 * arg2[i];
                    }
                } else {
                    for (int i = 0; i < len; i++) {
                        double d1 = array[i];
                        array[i] = d1 == 0.0 ? 0.0 : d1 * this.argument2.compute(contextProvider.forIndex(i));
                    }
                }
                ci.cancel();
            }
            case 2 -> { // MIN
                double arg2Min = this.argument2.minValue();
                int needed = 0;
                for (int i = 0; i < len; i++) {
                    if (array[i] >= arg2Min) {
                        needed++;
                    }
                }
                if (needed >= threshold) {
                    double[] arg2 = new double[len];
                    this.argument2.fillArray(arg2, contextProvider);
                    for (int i = 0; i < len; i++) {
                        double d4 = array[i];
                        array[i] = d4 < arg2Min ? d4 : Math.min(d4, arg2[i]);
                    }
                } else {
                    for (int i = 0; i < len; i++) {
                        double d4 = array[i];
                        array[i] = d4 < arg2Min ? d4 : Math.min(d4, this.argument2.compute(contextProvider.forIndex(i)));
                    }
                }
                ci.cancel();
            }
            case 3 -> { // MAX
                double arg2Max = this.argument2.maxValue();
                int needed = 0;
                for (int i = 0; i < len; i++) {
                    if (array[i] <= arg2Max) {
                        needed++;
                    }
                }
                if (needed >= threshold) {
                    double[] arg2 = new double[len];
                    this.argument2.fillArray(arg2, contextProvider);
                    for (int i = 0; i < len; i++) {
                        double d2 = array[i];
                        array[i] = d2 > arg2Max ? d2 : Math.max(d2, arg2[i]);
                    }
                } else {
                    for (int i = 0; i < len; i++) {
                        double d2 = array[i];
                        array[i] = d2 > arg2Max ? d2 : Math.max(d2, this.argument2.compute(contextProvider.forIndex(i)));
                    }
                }
                ci.cancel();
            }
            default -> {
            }
        }
    }
}
