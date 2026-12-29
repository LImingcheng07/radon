package dev.oxidecore.fabric;

import dev.oxidecore.OxideCore;
import net.fabricmc.api.ModInitializer;

public final class OxideCoreFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        OxideCore.init("Fabric");
    }
}
