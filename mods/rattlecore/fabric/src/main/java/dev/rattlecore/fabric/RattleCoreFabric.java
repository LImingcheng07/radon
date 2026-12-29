package dev.rattlecore.fabric;

import dev.rattlecore.RattleCore;
import net.fabricmc.api.ModInitializer;

public final class RattleCoreFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        RattleCore.init("Fabric");
    }
}
