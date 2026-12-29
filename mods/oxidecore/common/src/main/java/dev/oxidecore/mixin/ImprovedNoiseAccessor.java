package dev.oxidecore.mixin;

import net.minecraft.world.level.levelgen.synth.ImprovedNoise;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ImprovedNoise.class)
public interface ImprovedNoiseAccessor {
    @Accessor("p")
    byte[] oxidecore$getP();

    @Accessor("xo")
    double oxidecore$getXo();

    @Accessor("yo")
    double oxidecore$getYo();

    @Accessor("zo")
    double oxidecore$getZo();
}
