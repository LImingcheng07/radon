package dev.oxidecore.mixin;

import it.unimi.dsi.fastutil.doubles.DoubleList;
import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import net.minecraft.world.level.levelgen.synth.PerlinNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(PerlinNoise.class)
public interface PerlinNoiseAccessor {
    @Accessor("noiseLevels")
    ImprovedNoise[] oxidecore$getNoiseLevels();

    @Accessor("amplitudes")
    DoubleList oxidecore$getAmplitudes();

    @Accessor("lowestFreqInputFactor")
    double oxidecore$getLowestFreqInputFactor();

    @Accessor("lowestFreqValueFactor")
    double oxidecore$getLowestFreqValueFactor();
}
