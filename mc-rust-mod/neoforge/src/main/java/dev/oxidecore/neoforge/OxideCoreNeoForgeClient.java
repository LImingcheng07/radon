package dev.oxidecore.neoforge;

import dev.oxidecore.client.OxideCoreScreen;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Client-only NeoForge config screen registration (isolated from dedicated servers).
 */
final class OxideCoreNeoForgeClient {
    private OxideCoreNeoForgeClient() {
    }

    static void registerConfigScreen(ModContainer container) {
        container.registerExtensionPoint(
                IConfigScreenFactory.class,
                (modContainer, parent) -> new OxideCoreScreen(parent));
    }
}
