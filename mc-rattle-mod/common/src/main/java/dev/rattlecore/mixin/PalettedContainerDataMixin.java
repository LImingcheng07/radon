package dev.rattlecore.mixin;

import dev.rattlecore.RattleNative;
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

import java.util.Arrays;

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
        if (!RattleNative.isAvailable()) {
            return;
        }
        if (!(oldStorage instanceof SimpleBitStorage oldSbs) || !(this.storage instanceof SimpleBitStorage newSbs)) {
            return;
        }
        int size = oldSbs.getSize();
        int oldBits = oldSbs.getBits();
        int newBits = newSbs.getBits();
        if (size < 64 || size != newSbs.getSize() || oldBits < 1 || oldBits > 8 || newBits < oldBits || newBits > 32) {
            return;
        }

        int[] unpacked = new int[size];
        if (!RattleNative.unpackBitStorage(oldSbs.getRaw(), oldBits, 64 / oldBits, unpacked, size)) {
            return;
        }

        int[] remap = new int[1 << oldBits];
        Arrays.fill(remap, -1);
        long maxNewId = (newBits == 32) ? 0xFFFFFFFFL : ((1L << newBits) - 1L);
        for (int i = 0; i < size; i++) {
            int oldId = unpacked[i];
            int mapped = remap[oldId];
            if (mapped < 0) {
                mapped = this.palette.idFor(oldPalette.valueFor(oldId));
                if (mapped < 0 || Integer.toUnsignedLong(mapped) > maxNewId) {
                    return; // Fall back to vanilla if a custom palette resized unexpectedly
                }
                remap[oldId] = mapped;
            }
            unpacked[i] = mapped;
        }

        int rc = RattleNative.packGeneric(unpacked, size, newBits, 64 / newBits, newSbs.getRaw());
        if (rc == 0) {
            RattleNative.STAT_COPYFROM_CALLS.incrementAndGet();
            ci.cancel();
        }
    }
}
