package net.ledok.deathshelperld;

import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public final class DeathsHelperLd {

    public static final String MOD_ID = "deathshelper_ld";
    public static final Logger LOGGER = LoggerFactory.getLogger("DeathsHelper_LD");

    private DeathsHelperLd() {}

    public static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(MOD_ID, path);
    }
}
