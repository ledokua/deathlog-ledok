package net.ledok.deathshelperld;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Translatable text with the mod's English as fallback, for text a dedicated server sends (property names
 * and values in {@code /deaths list}): servers have no mod language files loaded, and players without the
 * mod would otherwise read raw keys.
 */
public final class DeathsHelperText {

    private static final Map<String, String> FALLBACKS = loadFallbacks();

    private DeathsHelperText() {}

    public static MutableComponent translatable(String key, Object... args) {
        var fallback = FALLBACKS.get(key);
        return fallback == null ? Component.translatable(key, args) : Component.translatableWithFallback(key, fallback, args);
    }

    private static Map<String, String> loadFallbacks() {
        var fallbacks = new HashMap<String, String>();
        try (var stream = DeathsHelperText.class.getResourceAsStream("/assets/deathshelper_ld/lang/en_us.json")) {
            if (stream == null) return fallbacks;
            JsonObject json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            json.entrySet().forEach(entry -> {
                if (entry.getValue().isJsonPrimitive()) fallbacks.put(entry.getKey(), entry.getValue().getAsString());
            });
        } catch (Exception e) {
            DeathsHelperLd.LOGGER.warn("Could not read the English language file", e);
        }
        return fallbacks;
    }
}
