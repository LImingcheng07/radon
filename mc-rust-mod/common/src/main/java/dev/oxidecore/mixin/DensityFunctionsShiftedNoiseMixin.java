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
 * Batch-accelerates {@code DensityFunctions$ShiftedNoise.fillArray} via OxideCore's native
 * 0-ULP {@code NormalNoise} SIMD batch evaluator with re-entrant scratch pooling.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.DensityFunctions$ShiftedNoise")
public abstract class DensityFunctionsShiftedNoiseMixin {
    @Shadow
    @Final
    private DensityFunction shiftX;

    @Shadow
    @Final
    private DensityFunction shiftY;

    @Shadow
    @Final
    private DensityFunction shiftZ;

    @Shadow
    @Final
    private double xzScale;

    @Shadow
    @Final
    private double yScale;

    @Shadow
    @Final
    private DensityFunction.NoiseHolder noise;

    @Inject(method = "fillArray", at = @At("HEAD"), cancellable = true)
    private void oxidecore$fillArray(double[] array, DensityFunction.ContextProvider contextProvider, CallbackInfo ci) {
        if (OxideNoiseSupport.fillShiftedNoise(
                this.shiftX, this.shiftY, this.shiftZ,
                this.xzScale, this.yScale, this.noise,
                array, contextProvider)) {
            ci.cancel();
        }
    }
}
