package dev.oxidecore;

import net.minecraft.world.level.levelgen.DensityFunction;

/**
 * Mixin-implemented duck interface exposing the immutable parameters of a pure stateless
 * {@code DensityFunctions$Noise} leaf without reflection.
 */
public interface OxideNoiseLeaf {
    DensityFunction.NoiseHolder oxidecore$noiseHolder();

    double oxidecore$xzScale();

    double oxidecore$yScale();
}
