package dev.oxidecore.mixin;

import dev.oxidecore.OxideNoiseSupport;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Batch-accelerates {@link BlendedNoise#fillArray} across all {@link DensityFunction.ContextProvider}
 * implementations (including {@code NoiseChunk}'s slice provider) without targeting fragile anonymous
 * inner classes. When the provider is a {@link NoiseChunk} cell directly, delegates cleanly to
 * {@link NoiseChunkMixin}'s cell path.
 */
@Mixin(BlendedNoise.class)
public abstract class BlendedNoiseMixin implements DensityFunction.SimpleFunction {
    @Override
    public void fillArray(double[] array, DensityFunction.ContextProvider contextProvider) {
        BlendedNoise self = (BlendedNoise) (Object) this;
        if (self.getClass() != BlendedNoise.class || contextProvider instanceof NoiseChunk) {
            contextProvider.fillAllDirectly(array, self);
            return;
        }
        if (!OxideNoiseSupport.fillBlendedNoiseProvider(self, array, contextProvider)) {
            contextProvider.fillAllDirectly(array, self);
        }
    }
}
