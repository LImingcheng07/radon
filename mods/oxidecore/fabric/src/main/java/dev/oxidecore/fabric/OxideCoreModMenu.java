package dev.oxidecore.fabric;

import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;
import dev.oxidecore.client.OxideCoreScreen;

/**
 * Optional Mod Menu integration (loaded only when Mod Menu is installed on Fabric clients).
 */
public final class OxideCoreModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return OxideCoreScreen::new;
    }
}
