package dev.oxidecore.mixin;

import dev.oxidecore.OxideNoiseSupport;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.synth.BlendedNoise;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Batch-accelerates {@link BlendedNoise} evaluations inside {@link NoiseChunk#fillAllDirectly},
 * leaving {@link NoiseChunk}'s mutable iteration fields in the exact post-loop state as vanilla.
 */
@Mixin(NoiseChunk.class)
public abstract class NoiseChunkMixin {
    @Shadow
    private int cellStartBlockX;

    @Shadow
    int cellStartBlockY;

    @Shadow
    private int cellStartBlockZ;

    @Shadow
    int inCellX;

    @Shadow
    int inCellY;

    @Shadow
    int inCellZ;

    @Shadow
    @Final
    int cellWidth;

    @Shadow
    @Final
    int cellHeight;

    @Shadow
    int arrayIndex;

    @Inject(method = "fillAllDirectly", at = @At("HEAD"), cancellable = true)
    private void oxidecore$fillAllDirectly(double[] values, DensityFunction function, CallbackInfo ci) {
        if (function != null
                && function.getClass() == BlendedNoise.class
                && this.cellWidth > 0
                && this.cellHeight > 0
                && OxideNoiseSupport.fillBlendedNoiseCell(
                        (BlendedNoise) function,
                        this.cellStartBlockX,
                        this.cellStartBlockY,
                        this.cellStartBlockZ,
                        this.cellWidth,
                        this.cellHeight,
                        values)) {
            this.inCellY = 0;
            this.inCellX = this.cellWidth - 1;
            this.inCellZ = this.cellWidth - 1;
            this.arrayIndex = this.cellHeight * this.cellWidth * this.cellWidth;
            ci.cancel();
        }
    }
}
