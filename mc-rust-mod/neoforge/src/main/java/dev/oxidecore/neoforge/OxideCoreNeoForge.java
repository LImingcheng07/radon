package dev.oxidecore.neoforge;

import dev.oxidecore.OxideCore;
import net.neoforged.fml.common.Mod;

@Mod(OxideCore.MOD_ID)
public final class OxideCoreNeoForge {
    public OxideCoreNeoForge() {
        OxideCore.init("NeoForge");
    }
}
