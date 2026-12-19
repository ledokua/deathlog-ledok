package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.LocationProperty;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

import static net.ledok.deathshelperld.DeathsHelperLd.LOGGER;

/**
 * Every player's deaths on a dedicated server, one file per player in {@code <world>/deathshelper_ld/<uuid>.dat}
 * (so they travel with world backups). Files load on first use; one unreadable file only freezes that player's
 * log, never the others.
 */
public class ServerDeathLogStorage extends BaseDeathLogStorage {

    private final Map<UUID, List<DeathInfo>> deathInfos = new HashMap<>();
    private final Set<UUID> unreadable = new HashSet<>();
    private final Path deathLogDir;

    public ServerDeathLogStorage(MinecraftServer server) {
        super(server.registryAccess());
        this.deathLogDir = server.getWorldPath(LevelResource.ROOT).resolve("deathshelper_ld").normalize().toAbsolutePath();

        try {
            Files.createDirectories(deathLogDir);
        } catch (IOException e) {
            raiseError(Component.translatable("deathshelper_ld.error.create_dir"));
            LOGGER.error("Failed to create the death log directory, further disk operations have been disabled", e);
        }
    }

    private Path file(UUID profile) {
        return deathLogDir.resolve(profile + ".dat");
    }

    /**
     * The player's deaths, oldest first (the live list: changes go through {@link #store} / {@link #delete}). The
     * first call for a player reads their file, after waiting for deaths still being appended to it.
     */
    public List<DeathInfo> getDeathInfoList(UUID profile) {
        if (!deathInfos.containsKey(profile)) flush();
        return deathInfos.computeIfAbsent(profile, uuid -> {
            var loaded = load(file(uuid));
            if (loaded != null) return loaded;

            LOGGER.error("Deaths of {} will not be recorded or changed until {} is fixed or removed", uuid, file(uuid));
            unreadable.add(uuid);
            return new ArrayList<>();
        });
    }

    /** UUIDs that have a log file, for command suggestions of offline players. */
    public List<UUID> knownProfiles() {
        var profiles = new ArrayList<UUID>();
        try (var files = Files.list(deathLogDir)) {
            files.forEach(path -> {
                var name = path.getFileName().toString();
                if (!name.endsWith(".dat")) return;
                try {
                    profiles.add(UUID.fromString(name.substring(0, name.length() - 4)));
                } catch (IllegalArgumentException ignored) {}
            });
        } catch (IOException ignored) {}
        return profiles;
    }

    private void save(UUID profile) {
        if (unreadable.contains(profile)) {
            LOGGER.warn("Not saving the deaths of {}: their file could not be read", profile);
            return;
        }
        save(file(profile), getDeathInfoList(profile));
    }

    /** Marks an entry as restored and saves the log, so the same death is not restored twice by mistake. */
    public void markRestored(DeathInfo info, UUID profile, String by) {
        info.markRestored(by, now());
        save(profile);
    }

    public void delete(DeathInfo info, UUID profile) {
        if (getDeathInfoList(profile).remove(info)) save(profile);
    }

    /**
     * Records a death without reading the player's log on the server thread: the new entry is appended to the file on
     * the IO thread (it was a full read, decode and re-encode of every past death: 160 ms on live), and to the list in
     * memory only if it is already loaded.
     */
    public void store(Component deathMessage, Player player) {
        var profile = player.getUUID();
        var deathInfo = capture(deathMessage, player, new LocationProperty("Server", true));
        var loaded = deathInfos.get(profile);
        if (loaded != null) loaded.add(deathInfo);
        if (unreadable.contains(profile)) {
            LOGGER.warn("Not saving the deaths of {}: their file could not be read", profile);
            return;
        }
        append(file(profile), deathInfo);
    }
}
