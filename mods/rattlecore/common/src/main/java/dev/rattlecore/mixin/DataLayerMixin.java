package dev.rattlecore.mixin;

import dev.rattlecore.RattleConfig;
import dev.rattlecore.RattleNative;
import net.minecraft.world.level.chunk.DataLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(DataLayer.class)
public abstract class DataLayerMixin {
    @Shadow
    protected byte[] data;

    @Inject(method = "copy", at = @At("HEAD"), cancellable = true)
    private void rattlecore$copyUniformLayer(CallbackInfoReturnable<DataLayer> cir) {
        if (!RattleConfig.get().enableDataLayerCopy) return;
        byte[] bytes = this.data;
        if (bytes == null || bytes.length != 2048) return;

        byte b0 = bytes[0];
        int lo = b0 & 0x0F;
        int hi = (b0 >>> 4) & 0x0F;
        if (lo == hi && RattleNative.areBytesAllEqual(bytes, b0)) {
            RattleNative.STAT_DATALAYER_COMPACT_CALLS.incrementAndGet();
            cir.setReturnValue(new DataLayer(lo));
        }
    }
}
