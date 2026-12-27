package dev.oxidecore.neoforge;

import dev.oxidecore.OxideCore;
import dev.oxidecore.OxideLoaderHooks;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.event.EventHooks;

@Mod(OxideCore.MOD_ID)
public final class OxideCoreNeoForge {
    public OxideCoreNeoForge() {
        OxideLoaderHooks.registerNeoForgeHooks(
                EventHooks::onExplosionDetonate,
                EventHooks::getExplosionKnockback,
                (level, pos, state, fluid, explosion) -> Math.max(
                        state.getExplosionResistance(level, pos, explosion),
                        fluid.getExplosionResistance(level, pos, explosion))
        );
        OxideCore.init("NeoForge");
    }
}
