package net.ledok.deathshelperld.client;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.ledok.deathshelperld.platform.Platform;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static net.ledok.deathshelperld.DeathsHelperLd.LOGGER;

/** Client options, stored in {@code config/deathshelper_ld.json}. */
public final class DeathsHelperConfig {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static DeathsHelperConfig instance = new DeathsHelperConfig();

    /** Take a screenshot when you die. */
    public boolean screenshotsEnabled = false;
    /** Post the death position to chat (only you see it). */
    public boolean deathCoordinatesInChat = false;
    /** List the most recent death first in the death log screen. */
    public boolean newestFirst = true;

    public static DeathsHelperConfig get() {
        return instance;
    }

    private static Path file() {
        return Platform.INSTANCE.configDir().resolve("deathshelper_ld.json");
    }

    public static void load() {
        var file = file();
        if (!Files.exists(file)) {
            save();
            return;
        }

        try (var reader = Files.newBufferedReader(file)) {
            var loaded = GSON.fromJson(reader, DeathsHelperConfig.class);
            if (loaded != null) instance = loaded;
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("Could not read {}, using defaults", file, e);
        }
    }

    public static void save() {
        var file = file();
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, GSON.toJson(instance));
        } catch (IOException e) {
            LOGGER.warn("Could not write {}", file, e);
        }
    }
}
