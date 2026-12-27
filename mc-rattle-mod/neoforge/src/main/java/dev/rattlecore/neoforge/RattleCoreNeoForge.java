package dev.rattlecore.neoforge;

import dev.rattlecore.RattleCore;
import net.neoforged.fml.common.Mod;

@Mod(RattleCore.MOD_ID)
public final class RattleCoreNeoForge {
    public RattleCoreNeoForge() {
        RattleCore.init("NeoForge");
    }
}
