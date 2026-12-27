package dev.oxidecore.mixin;

import net.minecraft.world.level.levelgen.synth.NormalNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(NormalNoise.class)
public interface NormalNoiseAccessor {
    @Accessor("first")
    PerlinNoise oxidecore$getFirst();

    @Accessor("second")
    PerlinNoise oxidecore$getSecond();

    @Accessor("valueFactor")
    double oxidecore$getValueFactor();
}
