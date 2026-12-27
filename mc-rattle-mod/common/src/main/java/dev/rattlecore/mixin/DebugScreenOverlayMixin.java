package dev.rattlecore.mixin;

import dev.rattlecore.RattleConfig;
import dev.rattlecore.RattleNative;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import java.util.Locale;

/**
 * Adds a single non-intrusive status line to the F3 debug screen confirming that
 * RattleCore's formally verified native engine is active.
 */
@Mixin(DebugScreenOverlay.class)
public abstract class DebugScreenOverlayMixin {
    @Inject(method = "getSystemInformation", at = @At("RETURN"))
    private void rattlecore$appendDebugLine(CallbackInfoReturnable<List<String>> cir) {
        if (!RattleConfig.get().enableDebugHud) {
            return;
        }
        List<String> list = cir.getReturnValue();
        if (list != null) {
            list.add("");
            list.add(String.format(Locale.ROOT,
                    "RattleCore: %s (unpack:%d count:%d copy:%d dlCompact:%d hm:%d wire:%d) [Alt+R]",
                    RattleNative.getStatusSummary(),
                    RattleNative.STAT_UNPACK_CALLS.get(),
                    RattleNative.STAT_HISTOGRAM_CALLS.get(),
                    RattleNative.STAT_COPYFROM_CALLS.get(),
                    RattleNative.STAT_DATALAYER_COMPACT_CALLS.get(),
                    RattleNative.STAT_HEIGHTMAP_SECTIONS.get(),
                    RattleNative.STAT_WIRE_OPS.get()));
        }
    }
}
