package dev.rattlecore.fabric;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.rattlecore.client.RattleCoreScreen;

/**
 * Optional Mod Menu integration (loaded only when Mod Menu is installed on Fabric clients).
 */
public final class RattleCoreModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return RattleCoreScreen::new;
    }
}
