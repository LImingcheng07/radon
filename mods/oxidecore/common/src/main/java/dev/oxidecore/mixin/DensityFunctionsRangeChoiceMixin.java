package dev.oxidecore.mixin;

import dev.oxidecore.OxideNoiseSupport;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Pure-leaf batching for {@code DensityFunctions$RangeChoice.fillArray} (e.g. Overworld
 * {@code yLimitedInterpolatable} ore vein noises {@code ORE_VEININESS}, {@code ORE_VEIN_A},
 * {@code ORE_VEIN_B}).
 *
 * <p>Activates ONLY when {@code whenInRange} or {@code whenOutOfRange} is a direct stateless leaf
 * ({@code DensityFunctions$Noise} or {@code BlendedNoise}). Preserves exact vanilla
 * {@code contextProvider.forIndex(i)} order/count and never alters {@code NoiseChunk.interpolationCounter},
 * {@code CacheOnce}, or {@code Cache2D} state.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$RangeChoice")
public abstract class DensityFunctionsRangeChoiceMixin {
    @Shadow
    @Final
    private DensityFunction input;

    @Shadow
    @Final
    private double minInclusive;

    @Shadow
    @Final
    private double maxExclusive;

    @Shadow
    @Final
    private DensityFunction whenInRange;

    @Shadow
    @Final
    private DensityFunction whenOutOfRange;

    @Inject(method = "fillArray", at = @At("HEAD"), cancellable = true)
    private void oxidecore$fillArray(double[] array, DensityFunction.ContextProvider contextProvider, CallbackInfo ci) {
        if (OxideNoiseSupport.fillRangeChoicePureLeaf(
                this.input,
                this.minInclusive,
                this.maxExclusive,
                this.whenInRange,
                this.whenOutOfRange,
                array,
                contextProvider)) {
            ci.cancel();
        }
    }
}
