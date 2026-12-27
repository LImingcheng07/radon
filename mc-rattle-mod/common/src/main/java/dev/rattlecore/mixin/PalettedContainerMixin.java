package dev.rattlecore.mixin;

import dev.rattlecore.RattleNative;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Accelerates {@link PalettedContainer#count(PalettedContainer.CountConsumer)} for 1..8-bit
 * {@link SimpleBitStorage} sections by replacing the per-section {@code Int2IntOpenHashMap}
 * allocation and 4,096 hash probes with a zero-allocation native 4-way histogram.
 */
@Mixin(PalettedContainer.class)
public abstract class PalettedContainerMixin<T> {
    @Shadow
    private volatile PalettedContainer.Data<T> data;

    @Inject(method = "count", at = @At("HEAD"), cancellable = true)
    private void rattlecore$countFast(PalettedContainer.CountConsumer<T> countConsumer, CallbackInfo ci) {
        PalettedContainer.Data<T> localData = this.data;
        Palette<T> palette = localData.palette();
        if (palette.getSize() == 1) {
            return;
        }
        BitStorage storage = localData.storage();
        if (!(storage instanceof SimpleBitStorage sbs)) {
            return;
        }
        int bits = sbs.getBits();
        int size = sbs.getSize();
        if (bits < 1 || bits > 8 || size < 64) {
            return;
        }
        int valuesPerLong = 64 / bits;
        int[] bins = new int[1 << bits];
        if (RattleNative.histogramBitStorage(sbs.getRaw(), bits, valuesPerLong, size, bins)) {
            for (int id = 0; id < bins.length; id++) {
                int c = bins[id];
                if (c != 0) {
                    countConsumer.accept(palette.valueFor(id), c);
                }
            }
            ci.cancel();
        }
    }
}
