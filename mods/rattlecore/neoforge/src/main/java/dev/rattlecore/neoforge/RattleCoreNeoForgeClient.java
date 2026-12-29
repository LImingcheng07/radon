package dev.rattlecore.neoforge;

import dev.rattlecore.client.RattleCoreScreen;
import net.neoforged.fml.ModContainer;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/**
 * Client-only NeoForge config screen registration (isolated from dedicated servers).
 */
final class RattleCoreNeoForgeClient {
    private RattleCoreNeoForgeClient() {
    }

    static void registerConfigScreen(ModContainer container) {
        container.registerExtensionPoint(
                IConfigScreenFactory.class,
                (modContainer, parent) -> new RattleCoreScreen(parent));
    }
}
