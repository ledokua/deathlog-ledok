package net.ledok.deathshelperld.server;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static net.ledok.deathshelperld.DeathsHelperLd.LOGGER;

/**
 * Options of a dedicated server, stored in {@code config/deathshelper_ld-server.json}.
 *
 * @param keepDays death records older than this many days are deleted for good; 0 keeps them forever
 */
record ServerConfig(int keepDays) {

    static final String FILE = "deathshelper_ld-server.json";
    static final String KEEP_DAYS = "delete_deaths_after_days";
    static final int DEFAULT_KEEP_DAYS = 2;

    /** Writes the defaults if there is no file. One that can't be read deletes nothing: the owner may have meant to keep more. */
    static ServerConfig load(Path file) {
        if (!Files.exists(file)) {
            var json = new JsonObject();
            json.addProperty(KEEP_DAYS, DEFAULT_KEEP_DAYS);
            try {
                Files.createDirectories(file.getParent());
                Files.writeString(file, new GsonBuilder().setPrettyPrinting().create().toJson(json));
            } catch (IOException e) {
                LOGGER.warn("Could not write {}", file, e);
            }
            return new ServerConfig(DEFAULT_KEEP_DAYS);
        }

        try {
            var json = JsonParser.parseString(Files.readString(file)).getAsJsonObject();
            int days = json.has(KEEP_DAYS) ? json.get(KEEP_DAYS).getAsBigDecimal().intValueExact() : DEFAULT_KEEP_DAYS;
            if (days < 0) throw new IllegalArgumentException(KEEP_DAYS + " is negative");
            return new ServerConfig(days);
        } catch (IOException | RuntimeException e) {
            LOGGER.error("Could not read {}; no death records are deleted until it is fixed and the server restarted", file, e);
            return new ServerConfig(0);
        }
    }
}
