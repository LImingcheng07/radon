package dev.oxidecore.mixin;

import dev.oxidecore.OxideNoiseLeaf;
import dev.oxidecore.OxideNoiseSupport;
import net.minecraft.world.level.levelgen.DensityFunction;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Batch-accelerates {@code DensityFunctions$Noise.fillArray} via OxideCore's native
 * 0-ULP {@code NormalNoise} SIMD batch evaluator, and exposes its immutable parameters via
 * {@link OxideNoiseLeaf} for pure-leaf batching inside {@code RangeChoice}.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$Noise")
public abstract class DensityFunctionsNoiseMixin implements OxideNoiseLeaf {
    @Shadow
    @Final
    private DensityFunction.NoiseHolder noise;

    @Shadow
    @Final
    private double xzScale;

    @Shadow
    @Final
    private double yScale;

    @Override
    public DensityFunction.NoiseHolder oxidecore$noiseHolder() {
        return this.noise;
    }

    @Override
    public double oxidecore$xzScale() {
        return this.xzScale;
    }

    @Override
    public double oxidecore$yScale() {
        return this.yScale;
    }

    @Inject(method = "fillArray", at = @At("HEAD"), cancellable = true)
    private void oxidecore$fillArray(double[] array, DensityFunction.ContextProvider contextProvider, CallbackInfo ci) {
        if (OxideNoiseSupport.fillNormalNoise(this.noise, this.xzScale, this.yScale, array, contextProvider)) {
            ci.cancel();
        }
    }
}
