package dev.rattlecore.mixin;

import dev.rattlecore.PaletteOperations;
import net.minecraft.util.BitStorage;
import net.minecraft.util.SimpleBitStorage;
import net.minecraft.world.level.chunk.Palette;
import net.minecraft.world.level.chunk.PalettedContainer;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Accelerates {@link PalettedContainer.Data#copyFrom(Palette, BitStorage)} during palette
 * resizes by replacing 4,096 individual {@code get} + {@code set} magic-division calls with
 * native bulk unpack, first-seen-order palette remapping, and native bulk pack.
 */
@Mixin(PalettedContainer.Data.class)
public abstract class PalettedContainerDataMixin<T> {
    @Shadow
    @Final
    private BitStorage storage;

    @Shadow
    @Final
    private Palette<T> palette;

    @Inject(method = "copyFrom", at = @At("HEAD"), cancellable = true)
    private void rattlecore$copyFromFast(Palette<T> oldPalette, BitStorage oldStorage, CallbackInfo ci) {
        if (oldStorage instanceof SimpleBitStorage oldSbs && this.storage instanceof SimpleBitStorage newSbs
                && PaletteOperations.copyFrom(oldPalette, oldSbs, this.palette, newSbs)) {
            ci.cancel();
        }
    }
}
