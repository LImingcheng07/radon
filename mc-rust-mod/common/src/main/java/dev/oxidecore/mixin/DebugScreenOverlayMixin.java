package dev.oxidecore.mixin;

import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideNative;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Locale;

/**
 * Appends a single concise OxideCore status and telemetry line to the F3 debug screen.
 */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugScreenOverlayMixin {
    @Inject(method = "getSystemInformation", at = @At("RETURN"))
    private void oxidecore$appendDebugLine(CallbackInfoReturnable<List<String>> cir) {
        if (!OxideConfig.get().enableDebugHud) {
            return;
        }
        List<String> list = cir.getReturnValue();
        if (list != null) {
            list.add(String.format(Locale.ROOT,
                    "OxideCore: %s (zlib:%d/%d aes:%dKB region:%d/%d mip:%d exp:%d/%d noise:%d nbt:%d) [Alt+O]",
                    OxideNative.getStatusSummary(),
                    OxideNative.STAT_ZLIB_INFLATE_CALLS.get(),
                    OxideNative.STAT_ZLIB_DEFLATE_CALLS.get(),
                    OxideNative.STAT_AES_BYTES.get() / 1024L,
                    OxideNative.STAT_REGION_INFLATE_CALLS.get(),
                    OxideNative.STAT_REGION_DEFLATE_CALLS.get(),
                    OxideNative.STAT_MIPMAP_LEVELS.get(),
                    OxideNative.STAT_EXPLOSIONS_ACCEL.get(),
                    OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.get(),
                    OxideNative.STAT_NOISE_BATCH_POINTS.get(),
                    OxideNative.STAT_NBT_GZIP_OPS.get()));
        }
    }
}
