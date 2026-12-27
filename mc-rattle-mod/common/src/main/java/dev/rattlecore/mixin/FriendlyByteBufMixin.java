package dev.rattlecore.mixin;

import dev.rattlecore.RattleConfig;
import dev.rattlecore.WireCodecOperations;
import net.minecraft.network.FriendlyByteBuf;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Accelerates bulk {@link FriendlyByteBuf} {@code long[]} and {@code VarInt[]} codecs
 * using native AVX2/Rattle kernels while preserving 100% vanilla exception and boundary behavior.
 */
@Mixin(FriendlyByteBuf.class)
public abstract class FriendlyByteBufMixin {
    @Inject(method = "writeLongArray", at = @At("HEAD"), cancellable = true)
    private void rattlecore$writeLongArrayFast(long[] array, CallbackInfoReturnable<FriendlyByteBuf> cir) {
        if (!RattleConfig.get().enableWireCodec) return;
        FriendlyByteBuf self = (FriendlyByteBuf) (Object) this;
        if (WireCodecOperations.writeLongArray(self, array)) {
            cir.setReturnValue(self);
        }
    }

    @Inject(method = "readLongArray([JI)[J", at = @At("HEAD"), cancellable = true)
    private void rattlecore$readLongArrayFast(long[] buffer, int maxSize, CallbackInfoReturnable<long[]> cir) {
        if (!RattleConfig.get().enableWireCodec) return;
        long[] res = WireCodecOperations.readLongArray((FriendlyByteBuf) (Object) this, buffer, maxSize);
        if (res != null) {
            cir.setReturnValue(res);
        }
    }

    @Inject(method = "writeVarIntArray", at = @At("HEAD"), cancellable = true)
    private void rattlecore$writeVarIntArrayFast(int[] array, CallbackInfoReturnable<FriendlyByteBuf> cir) {
        if (!RattleConfig.get().enableWireCodec) return;
        FriendlyByteBuf self = (FriendlyByteBuf) (Object) this;
        if (WireCodecOperations.writeVarIntArray(self, array)) {
            cir.setReturnValue(self);
        }
    }

    @Inject(method = "readVarIntArray(I)[I", at = @At("HEAD"), cancellable = true)
    private void rattlecore$readVarIntArrayFast(int maxSize, CallbackInfoReturnable<int[]> cir) {
        if (!RattleConfig.get().enableWireCodec) return;
        int[] res = WireCodecOperations.readVarIntArray((FriendlyByteBuf) (Object) this, maxSize);
        if (res != null) {
            cir.setReturnValue(res);
        }
    }
}
