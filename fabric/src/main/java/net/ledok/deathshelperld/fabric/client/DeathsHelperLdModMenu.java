package net.ledok.deathshelperld.fabric.client;

import net.ledok.deathshelperld.client.DeathsHelperLdClient;
import com.terraformersmc.modmenu.api.ConfigScreenFactory;
import com.terraformersmc.modmenu.api.ModMenuApi;

/** Mod Menu's config button; only loaded by Mod Menu through the "modmenu" entrypoint. */
public final class DeathsHelperLdModMenu implements ModMenuApi {
    @Override
    public ConfigScreenFactory<?> getModConfigScreenFactory() {
        return DeathsHelperLdClient::configScreen;
    }
}
