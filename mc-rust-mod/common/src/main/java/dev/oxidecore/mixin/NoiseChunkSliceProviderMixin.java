package dev.oxidecore.mixin;

import dev.oxidecore.OxideNoiseSupport;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Batch-accelerates {@link BlendedNoise} evaluations inside {@code NoiseChunk}'s
 * {@code sliceFillingContextProvider} ({@code NoiseChunk$1#fillAllDirectly}), which is the
 * primary vertical-column terrain noise path during chunk generation.
 */
@Mixin(targets = "net.minecraft.world.level.levelgen.NoiseChunk$1")
public abstract class NoiseChunkSliceProviderMixin {
    @Inject(method = "fillAllDirectly", at = @At("HEAD"), cancellable = true)
    private void oxidecore$fillAllDirectly(double[] values, DensityFunction function, CallbackInfo ci) {
        if (function instanceof BlendedNoise blended) {
            DensityFunction.ContextProvider provider = (DensityFunction.ContextProvider) (Object) this;
            if (OxideNoiseSupport.fillBlendedNoiseProvider(blended, values, provider)) {
                ci.cancel();
            }
        }
    }
}
