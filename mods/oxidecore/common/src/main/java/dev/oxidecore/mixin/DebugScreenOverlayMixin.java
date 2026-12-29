package dev.oxidecore.mixin;

import dev.oxidecore.OxideConfig;
import dev.oxidecore.OxideNative;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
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
            String tag = OxideNative.isV02Available() ? "Rust" : (OxideNative.isAvailable() ? "RustBase" : "Java");
            long reg = OxideNative.STAT_REGION_INFLATE_CALLS.get() + OxideNative.STAT_REGION_DEFLATE_CALLS.get();
            list.add(String.format(Locale.ROOT,
                    "OxideCore [枫璇] %s: exp:%s/%s ns:%s reg:%s nbt:%s [Alt+O]",
                    tag,
                    oxidecore$fmt(OxideNative.STAT_EXPLOSIONS_ACCEL.get()),
                    oxidecore$fmt(OxideNative.STAT_EXPLOSION_EXPOSURES_ACCEL.get()),
                    oxidecore$fmt(OxideNative.STAT_NOISE_BATCH_POINTS.get()),
                    oxidecore$fmt(reg),
                    oxidecore$fmt(OxideNative.STAT_NBT_GZIP_OPS.get())));
        }
    }

    @Unique
    private static String oxidecore$fmt(long v) {
        if (v >= 1_000_000L) return String.format(Locale.ROOT, "%.1fM", v / 1_000_000.0);
        if (v >= 10_000L) return String.format(Locale.ROOT, "%.1fk", v / 1_000.0);
        return Long.toString(v);
    }
}
