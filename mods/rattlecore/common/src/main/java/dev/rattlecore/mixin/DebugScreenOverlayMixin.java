package dev.rattlecore.mixin;

import dev.rattlecore.RattleConfig;
import dev.rattlecore.RattleNative;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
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
            String tag = RattleNative.isAvailable()
                    ? (RattleNative.hasAvx2() ? "AVX2" : "Scalar")
                    : "Java";
            list.add(String.format(Locale.ROOT,
                    "RattleCore [枫璇] %s: unp:%s cp:%s hm:%s w:%s [Alt+R]",
                    tag,
                    rattlecore$fmt(RattleNative.STAT_UNPACK_CALLS.get()),
                    rattlecore$fmt(RattleNative.STAT_COPYFROM_CALLS.get()),
                    rattlecore$fmt(RattleNative.STAT_HEIGHTMAP_SECTIONS.get()),
                    rattlecore$fmt(RattleNative.STAT_WIRE_OPS.get())));
        }
    }

    @Unique
    private static String rattlecore$fmt(long v) {
        if (v >= 1_000_000L) return String.format(Locale.ROOT, "%.1fM", v / 1_000_000.0);
        if (v >= 10_000L) return String.format(Locale.ROOT, "%.1fk", v / 1_000.0);
        return Long.toString(v);
    }
}
