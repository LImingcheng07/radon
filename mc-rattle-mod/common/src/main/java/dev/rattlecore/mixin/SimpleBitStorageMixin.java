package dev.rattlecore.mixin;

import dev.rattlecore.BitStorageOperations;
import dev.rattlecore.RattleConfig;
import dev.rattlecore.RattleNative;
import net.minecraft.util.SimpleBitStorage;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.function.IntConsumer;

/**
 * Accelerates {@link SimpleBitStorage#unpack(int[])} and {@link SimpleBitStorage#getAll(IntConsumer)}
 * for 1..8-bit chunk storages (4,096 block states per chunk section) using RattleCore's bit-exact
 * native AVX2/Rattle kernels.
 *
 * Uses non-invasive HEAD injections so Sodium, Iris, Lithium, and all other mods compose cleanly.
 */
@Mixin(SimpleBitStorage.class)
public abstract class SimpleBitStorageMixin {
    @Shadow
    @Final
    private long[] data;

    @Shadow
    @Final
    private int bits;

    @Shadow
    @Final
    private int size;

    @Shadow
    @Final
    private int valuesPerLong;

    @Inject(method = "unpack", at = @At("HEAD"), cancellable = true)
    private void rattlecore$unpackFast(int[] array, CallbackInfo ci) {
        if (RattleConfig.get().enableBitStorageUnpack
                && array != null && array.length >= this.size && this.size >= 64
                && this.bits >= 1 && this.bits <= 8) {
            if (RattleNative.unpackBitStorage(this.data, this.bits, this.valuesPerLong, array, this.size)) {
                ci.cancel();
            }
        }
    }

    @Inject(method = "getAll", at = @At("HEAD"), cancellable = true)
    private void rattlecore$getAllFast(IntConsumer consumer, CallbackInfo ci) {
        if (BitStorageOperations.getAll(this.data, this.bits, this.size, this.valuesPerLong, consumer)) {
            ci.cancel();
        }
    }
}
