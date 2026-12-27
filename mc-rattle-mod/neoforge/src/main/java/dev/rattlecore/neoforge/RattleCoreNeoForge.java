package dev.rattlecore.neoforge;

import dev.rattlecore.RattleCore;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;

@Mod(RattleCore.MOD_ID)
public final class RattleCoreNeoForge {
    public RattleCoreNeoForge(ModContainer container) {
        RattleCore.init("NeoForge");
        if (FMLEnvironment.dist == Dist.CLIENT) {
            RattleCoreNeoForgeClient.registerConfigScreen(container);
        }
    }
}
