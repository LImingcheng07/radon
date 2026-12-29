package dev.oxidecore.mixin;

import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BlendedNoise.class)
public interface BlendedNoiseAccessor {
    @Accessor("minLimitNoise")
    PerlinNoise oxidecore$getMinLimitNoise();

    @Accessor("maxLimitNoise")
    PerlinNoise oxidecore$getMaxLimitNoise();

    @Accessor("mainNoise")
    PerlinNoise oxidecore$getMainNoise();

    @Accessor("xzMultiplier")
    double oxidecore$getXzMultiplier();

    @Accessor("yMultiplier")
    double oxidecore$getYMultiplier();

    @Accessor("xzFactor")
    double oxidecore$getXzFactor();

    @Accessor("yFactor")
    double oxidecore$getYFactor();

    @Accessor("smearScaleMultiplier")
    double oxidecore$getSmearScaleMultiplier();
}
