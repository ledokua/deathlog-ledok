package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.LocationProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import static net.ledok.deathshelperld.DeathsHelperLd.LOGGER;

/**
 * Every player's deaths on a dedicated server, one file per player in {@code <world>/deathshelper_ld/<uuid>.dat}
 * (so they travel with world backups). Logs are read on the IO thread when first used (audit M2: never on the server
 * thread, and never waiting for other players' writes), and only the most recently used ones stay in memory. One
 * unreadable file only freezes that player's log, never the others. Deleted entries move to
 * {@code deathshelper_ld/deleted/<uuid>.dat} instead of disappearing (audit M3).
 *
 * <p>Everything here runs on the server thread, except what {@link BaseDeathLogStorage} hands to its IO thread.
 */
public class ServerDeathLogStorage extends BaseDeathLogStorage {

    /** Logs kept decoded in memory (every entry pins its item stacks); the least recently used is dropped. */
    static final int MAX_CACHED = 32;

    private final Map<UUID, List<DeathInfo>> deathInfos = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<UUID, List<DeathInfo>> eldest) {
            return size() > MAX_CACHED;
        }
    };
    /** Logs being read: who waits for them, and deaths recorded meanwhile (appended to the file after the read). */
    private final Map<UUID, Loading> loading = new HashMap<>();
    private final Set<UUID> unreadable = new HashSet<>();
    /** Players with a log file, listed once at start and kept up to date (audit L5: no folder listing per tab key). */
    private final Set<UUID> known = new HashSet<>();
    private final Path deathLogDir;
    private final Executor mainThread;
    /** Entries from before this moment are deleted; null keeps everything. */
    private @Nullable LocalDateTime cutoff;
    /** Players with a death since the last {@link #deleteBefore}: their file is needed even if that one removed it. */
    private final Set<UUID> recordedSince = new HashSet<>();
    private boolean closed;

    private record Loading(List<Consumer<List<DeathInfo>>> waiting, List<DeathInfo> recorded) {}

    public ServerDeathLogStorage(MinecraftServer server) {
        this(server.registryAccess(), server.getWorldPath(LevelResource.ROOT).resolve("deathshelper_ld"), server);
    }

    ServerDeathLogStorage(RegistryAccess registries, Path deathLogDir, Executor mainThread) {
        super(registries);
        this.deathLogDir = deathLogDir.normalize().toAbsolutePath();
        this.mainThread = mainThread;

        try {
            Files.createDirectories(this.deathLogDir);
        } catch (IOException e) {
            raiseError(Component.translatable("deathshelper_ld.error.create_dir"));
            LOGGER.error("Failed to create the death log directory, further disk operations have been disabled", e);
        }
        known.addAll(listProfiles(this.deathLogDir));
    }

    Path file(UUID profile) {
        return deathLogDir.resolve(profile + ".dat");
    }

    Path deletedFile(UUID profile) {
        return deathLogDir.resolve("deleted").resolve(profile + ".dat");
    }

    /** Stops handing out logs: loads still in flight when the server stops are dropped. */
    public void close() {
        closed = true;
        loading.clear();
        deathInfos.clear();
    }

    /**
     * Runs {@code action} with the player's deaths, oldest first (the live list: changes go through {@link #store},
     * {@link #delete} and friends), on the server thread: right away when the log is in memory, otherwise once the IO
     * thread has read it.
     */
    public void withDeathInfoList(UUID profile, Consumer<List<DeathInfo>> action) {
        if (closed) return;
        var cached = deathInfos.get(profile);
        if (cached != null) {
            action.accept(cached);
            return;
        }

        var pending = loading.get(profile);
        if (pending != null) {
            pending.waiting().add(action);
            return;
        }

        var load = new Loading(new ArrayList<>(List.of(action)), new ArrayList<>());
        loading.put(profile, load);
        loadAsync(file(profile), mainThread, result -> {
            if (closed || loading.get(profile) != load) return;
            loading.remove(profile);

            List<DeathInfo> list;
            if (result != null && cutoff != null) result.removeIf(info -> expired(info, cutoff)); // read before a cleanup
            if (result == null) {
                LOGGER.error("Deaths of {} will not be recorded or changed until {} is fixed or removed", profile, file(profile));
                unreadable.add(profile);
                list = new ArrayList<>();
            } else {
                list = result;
            }
            list.addAll(load.recorded());
            deathInfos.put(profile, list);

            for (var waiting : load.waiting()) {
                try {
                    waiting.accept(list);
                } catch (RuntimeException e) {
                    LOGGER.error("A death log request for {} failed", profile, e);
                }
            }
        });
    }

    /** The log if it is in memory, for changes that follow a {@link #withDeathInfoList} in the same tick. */
    private @Nullable List<DeathInfo> loaded(UUID profile) {
        return deathInfos.get(profile);
    }

    /** Index of the newest entry of a loaded log, or -1. */
    public int indexOfNewest(UUID profile) {
        var list = loaded(profile);
        return list == null ? -1 : list.size() - 1;
    }

    /** UUIDs that have a log file, for command suggestions of offline players. */
    public Set<UUID> knownProfiles() {
        return Collections.unmodifiableSet(known);
    }

    /**
     * Whether the player has deaths on record (or their log is in use), without touching the disk: requests for anyone
     * else are answered without loading an empty log into the cache (audit L2).
     */
    public boolean hasLog(UUID profile) {
        return known.contains(profile) || deathInfos.containsKey(profile) || loading.containsKey(profile);
    }

    private static List<UUID> listProfiles(Path dir) {
        var profiles = new ArrayList<UUID>();
        try (var files = Files.list(dir)) {
            files.forEach(path -> {
                var name = path.getFileName().toString();
                if (!name.endsWith(".dat")) return;
                try {
                    profiles.add(UUID.fromString(name.substring(0, name.length() - 4)));
                } catch (IllegalArgumentException ignored) {}
            });
        } catch (IOException e) {
            LOGGER.warn("Could not list the death logs in {}", dir, e);
        }
        return profiles;
    }

    private void save(UUID profile, List<DeathInfo> list) {
        if (unreadable.contains(profile)) {
            LOGGER.warn("Not saving the deaths of {}: their file could not be read", profile);
            return;
        }
        save(file(profile), list);
    }

    /**
     * Deletes every player's entries from before {@code cutoff} for good, those in {@code deleted/} too (they count from
     * their deletion). Files are read and rewritten on the IO thread; what is in memory changes right away.
     */
    public void deleteBefore(LocalDateTime cutoff) {
        this.cutoff = cutoff;
        recordedSince.clear();
        deathInfos.values().forEach(list -> list.removeIf(info -> expired(info, cutoff)));

        for (var profile : List.copyOf(known)) {
            var file = file(profile);
            deleteBefore(file, cutoff, count -> {
                LOGGER.info("Deleted {} deaths of {} from before {}", count, profile, cutoff.withNano(0));
                if (Files.exists(file)) return;
                mainThread.execute(() -> {
                    if (!recordedSince.contains(profile)) known.remove(profile);
                });
            });
        }
        var deletedDir = deletedFile(new UUID(0, 0)).getParent();
        if (!Files.isDirectory(deletedDir)) return;
        for (var profile : listProfiles(deletedDir)) {
            deleteBefore(deletedFile(profile), cutoff, count -> LOGGER.info("Deleted {} entries of {} from the deleted log", count, profile));
        }
    }

    /** Marks an entry as restored and saves the log, so the same death is not restored twice by mistake. */
    public void markRestored(DeathInfo info, UUID profile, String by) {
        info.markRestored(by, now());
        var list = loaded(profile);
        if (list != null && list.contains(info)) save(profile, list);
    }

    /**
     * Removes an entry from the player's log. It is not lost: marked with who deleted it and when, it is appended to
     * the player's file in {@code deleted/} first.
     */
    public void delete(DeathInfo info, UUID profile, String by) {
        var list = loaded(profile);
        if (list == null || !list.remove(info)) return;

        info.setProperty(DeathInfo.DELETED_KEY, new StringProperty("deathshelper_ld.property.deleted", now() + " by " + by));
        append(deletedFile(profile), info);
        save(profile, list);
    }

    /**
     * Records a death without reading the player's log on the server thread: the new entry is appended to the file on
     * the IO thread, and to the list in memory if it is loaded (or being loaded).
     */
    public void store(Component deathMessage, Player player) {
        add(player.getUUID(), captureDeath(deathMessage, player, new LocationProperty("Server", true)));
    }

    /**
     * Logs what the player carries right now, before a restore overwrites it (audit M1): the snapshot is an ordinary
     * entry (restorable, so a mistaken restore can be undone), marked so {@code latest} skips it.
     */
    public DeathInfo snapshot(Player player, String message, String marker) {
        var info = capture(Component.literal(message), player, new LocationProperty("Server", true));
        info.setProperty(DeathInfo.SNAPSHOT_KEY, new StringProperty("deathshelper_ld.property.snapshot", marker));
        add(player.getUUID(), info);
        return info;
    }

    void add(UUID profile, DeathInfo info) {
        known.add(profile);
        recordedSince.add(profile);
        var list = deathInfos.get(profile);
        if (list != null) {
            list.add(info);
        } else {
            var load = loading.get(profile);
            if (load != null) load.recorded().add(info);
        }

        if (unreadable.contains(profile)) {
            LOGGER.warn("Not saving the deaths of {}: their file could not be read", profile);
            return;
        }
        append(file(profile), info);
    }
}
