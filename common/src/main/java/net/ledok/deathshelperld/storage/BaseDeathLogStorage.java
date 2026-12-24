package net.ledok.deathshelperld.storage;

import static net.ledok.deathshelperld.DeathsHelperLd.LOGGER;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.SpecialPropertyProvider;
import net.ledok.deathshelperld.death_info.properties.*;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * A log kept on disk: uncompressed NBT {@code {FormatRevision: 1, Deaths: [<DeathInfo>...]}}. Bump
 * {@code FORMAT_REVISION} whenever the stored layout changes; files of another revision are refused and never
 * overwritten.
 */
public abstract class BaseDeathLogStorage {

    private static final int FORMAT_REVISION = 1;
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final int TIME_LENGTH = "yyyy-MM-dd HH:mm:ss".length();

    // One writer thread: saves of the same file land in order, and never two at once.
    private static final ExecutorService IO = Executors.newSingleThreadExecutor(runnable -> {
        var thread = new Thread(runnable, "DeathsHelper IO");
        thread.setDaemon(true);
        return thread;
    });

    private boolean errored = false;

    private final RegistryAccess registries;

    protected BaseDeathLogStorage(RegistryAccess registries) {
        this.registries = registries;
    }

    /**
     * Reads a log file: a missing file is an empty log, an unreadable or incompatible one is {@code null}
     * (logged) — callers must then never save over it.
     */
    protected @Nullable List<DeathInfo> load(Path file) {
        if (!Files.exists(file)) return new ArrayList<>();

        CompoundTag deathNbt;
        try {
            deathNbt = NbtIo.read(file);
        } catch (IOException | RuntimeException e) {
            // damage past the root tag surfaces as ReportedNbtException / NbtAccounterException, not IOException
            LOGGER.error("Failed to read death log {}", file, e);
            return null;
        }

        if (deathNbt == null || deathNbt.getInt("FormatRevision") != FORMAT_REVISION) {
            LOGGER.error("Incompatible death log format in {} (expected revision {})", file, FORMAT_REVISION);
            return null;
        }

        final var list = new ArrayList<DeathInfo>();
        final ListTag infoList = deathNbt.getList("Deaths", Tag.TAG_COMPOUND);
        int unreadableItems = 0;
        for (int i = 0; i < infoList.size(); i++) {
            var info = DeathInfo.decode(infoList.getCompound(i), registries);
            if (info.getProperty(DeathInfo.INVENTORY_KEY).orElse(null) instanceof InventoryProperty inventory) {
                unreadableItems += inventory.unreadableItemCount();
            }
            for (var key : List.of(ExtraItemsProperty.KEY, ExtraItemsProperty.CURSOR_KEY)) {
                if (info.getProperty(key).orElse(null) instanceof ExtraItemsProperty extraItems) unreadableItems += extraItems.unreadableItemCount();
            }
            list.add(info);
        }

        if (unreadableItems > 0) {
            LOGGER.info("{} logged items in {} cannot be read (their mod is not installed, or they could not be saved); they stay in the file untouched", unreadableItems, file.getFileName());
        }
        return list;
    }

    /** Encodes on the calling thread (the list and its stacks belong to it), writes on the IO thread. */
    protected void save(Path file, List<DeathInfo> infos) {
        if (errored) {
            LOGGER.warn("Not saving death log: disk operations are disabled after an earlier error");
            return;
        }

        final ListTag infoList = new ListTag();
        for (var info : infos) infoList.add(info.encode(registries));

        final CompoundTag deathNbt = new CompoundTag();
        deathNbt.put("Deaths", infoList);
        deathNbt.putInt("FormatRevision", FORMAT_REVISION);

        IO.execute(() -> {
            if (!write(file, deathNbt)) onSaveFailed(file);
        });
    }

    /**
     * Adds one death to the end of a log file. Only the new entry is encoded on the calling thread; reading the file
     * (raw NBT: nothing is decoded), appending and writing happen on the IO thread, after any save queued before. A
     * file that can't be read or has another revision is left untouched (logged), like {@link #load} callers do.
     */
    protected void append(Path file, DeathInfo info) {
        if (errored) {
            LOGGER.warn("Not saving death log: disk operations are disabled after an earlier error");
            return;
        }

        final CompoundTag entry = info.encode(registries);

        IO.execute(() -> {
            CompoundTag root;
            if (Files.exists(file)) {
                try {
                    root = NbtIo.read(file);
                } catch (IOException | RuntimeException e) {
                    LOGGER.error("Not adding a death to {}: the file could not be read", file, e);
                    return;
                }
                if (root == null || root.getInt("FormatRevision") != FORMAT_REVISION) {
                    LOGGER.error("Not adding a death to {}: incompatible format (expected revision {})", file, FORMAT_REVISION);
                    return;
                }
            } else {
                root = new CompoundTag();
                root.putInt("FormatRevision", FORMAT_REVISION);
            }

            final ListTag deaths = root.getList("Deaths", Tag.TAG_COMPOUND);
            deaths.add(entry);
            root.put("Deaths", deaths);
            if (!write(file, root)) onSaveFailed(file);
        });
    }

    /**
     * Called on the IO thread when a save could not be written. Nothing is lost for good: every save writes the
     * whole list, so the next one that succeeds catches up.
     */
    protected void onSaveFailed(Path file) {}

    private static boolean write(Path file, CompoundTag nbt) {
        try {
            Files.createDirectories(file.getParent());
            var temp = file.resolveSibling(file.getFileName() + ".tmp");
            NbtIo.write(nbt, temp);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOGGER.error("Failed to save death log {}", file, e);
            return false;
        }
        return true;
    }

    /**
     * Reads a log file on the IO thread, after every save and append queued before it (so nothing still being written
     * is missed), and hands the result ({@code null} if unreadable, see {@link #load}) to {@code done} on
     * {@code mainThread}. Decoding happens on the IO thread too: it was a server-thread stall of up to 160 ms on live.
     */
    protected void loadAsync(Path file, Executor mainThread, Consumer<@Nullable List<DeathInfo>> done) {
        IO.execute(() -> {
            List<DeathInfo> loaded;
            try {
                loaded = load(file);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to read death log {}", file, e);
                loaded = null;
            }
            final var result = loaded;
            mainThread.execute(() -> done.accept(result));
        });
    }

    /**
     * When an entry was recorded, or for one in the deleted log when it was deleted; null if it doesn't say (such
     * entries never expire).
     */
    private static @Nullable LocalDateTime recordedAt(String time, String deleted) {
        var text = deleted.isBlank() ? time : deleted;
        try {
            return LocalDateTime.parse(text.substring(0, Math.min(TIME_LENGTH, text.length())), TIME_FORMAT);
        } catch (DateTimeParseException e) {
            return null;
        }
    }

    /** Whether the entry is from before {@code cutoff}. */
    protected static boolean expired(DeathInfo info, LocalDateTime cutoff) {
        var at = recordedAt(info.getProperty(DeathInfo.TIME_OF_DEATH_KEY).map(DeathInfoProperty::toSearchableString).orElse(""),
                info.getProperty(DeathInfo.DELETED_KEY).map(DeathInfoProperty::toSearchableString).orElse(""));
        return at != null && at.isBefore(cutoff);
    }

    private static boolean expired(CompoundTag entry, LocalDateTime cutoff) {
        var properties = entry.getCompound("properties");
        var at = recordedAt(properties.getCompound(DeathInfo.TIME_OF_DEATH_KEY).getString("data"), properties.getCompound(DeathInfo.DELETED_KEY).getString("data"));
        return at != null && at.isBefore(cutoff);
    }

    /**
     * Deletes a file's entries from before {@code cutoff} on the IO thread, after every write queued before (raw NBT:
     * nothing is decoded), and the file itself once it has none left. A file that can't be read or has another
     * revision stays as it is.
     *
     * @param done gets the number of deleted entries, on the IO thread
     */
    protected void deleteBefore(Path file, LocalDateTime cutoff, IntConsumer done) {
        if (errored) return;
        IO.execute(() -> {
            if (!Files.exists(file)) return;
            CompoundTag root;
            try {
                root = NbtIo.read(file);
            } catch (IOException | RuntimeException e) {
                LOGGER.error("Not deleting old deaths from {}: the file could not be read", file, e);
                return;
            }
            if (root == null || root.getInt("FormatRevision") != FORMAT_REVISION) {
                LOGGER.error("Not deleting old deaths from {}: incompatible format (expected revision {})", file, FORMAT_REVISION);
                return;
            }

            var deaths = root.getList("Deaths", Tag.TAG_COMPOUND);
            int before = deaths.size();
            deaths.removeIf(entry -> expired((CompoundTag) entry, cutoff));
            if (deaths.size() == before) return;
            if (deaths.isEmpty()) {
                try {
                    Files.delete(file);
                } catch (IOException e) {
                    LOGGER.error("Could not delete {}, which has only old deaths", file, e);
                    return;
                }
            } else if (!write(file, root)) {
                onSaveFailed(file);
                return;
            }
            done.accept(before - deaths.size());
        });
    }

    /** Waits (briefly) for queued saves; called when a world or server shuts down. */
    public static void flush() {
        try {
            IO.submit(() -> {}).get(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            LOGGER.warn("Timed out waiting for death log saves to finish", e);
        }
    }

    /** The current time as entries store it ({@link DeathInfo#TIME_OF_DEATH_KEY}, restore markers). */
    public static String now() {
        return LocalDateTime.now().format(TIME_FORMAT);
    }

    /** A death: what the player carries, and the stack on their cursor, which Minecraft drops when they respawn. */
    protected DeathInfo captureDeath(Component deathMessage, Player player, LocationProperty location) {
        var info = capture(deathMessage, player, location);
        var held = player.containerMenu.getCarried();
        if (!held.isEmpty()) {
            info.setProperty(ExtraItemsProperty.CURSOR_KEY, ExtraItemsProperty.cursor(held));
            markUnsaveable(info);
        }
        return info;
    }

    /** The properties every entry gets, plus those of {@link SpecialPropertyProvider}s. */
    protected DeathInfo capture(Component deathMessage, Player player, LocationProperty location) {
        final DeathInfo deathInfo = new DeathInfo();

        deathInfo.setProperty(DeathInfo.INVENTORY_KEY, new InventoryProperty(player.getInventory()));
        var extraItems = new ExtraItemsProperty(player.getInventory());
        if (!extraItems.isEmpty()) deathInfo.setProperty(ExtraItemsProperty.KEY, extraItems);

        deathInfo.setProperty(DeathInfo.COORDINATES_KEY, new CoordinatesProperty(player.blockPosition()));
        deathInfo.setProperty(DeathInfo.DIMENSION_KEY, new StringProperty("deathshelper_ld.property.dimension", player.level().dimension().location().toString()));
        deathInfo.setProperty(DeathInfo.LOCATION_KEY, location);
        deathInfo.setProperty(DeathInfo.SCORE_KEY, new ScoreProperty(player.getScore(), player.experienceLevel, player.experienceProgress, player.totalExperience));
        deathInfo.setProperty(DeathInfo.DEATH_MESSAGE_KEY, new StringProperty("deathshelper_ld.property.death_message", deathMessage.getString()));
        deathInfo.setProperty(DeathInfo.GAME_TIME_KEY, new GameTimeProperty(player.level().getGameTime()));
        deathInfo.setProperty(DeathInfo.TIME_OF_DEATH_KEY, new StringProperty("deathshelper_ld.property.time_of_death", now()));

        SpecialPropertyProvider.apply(deathInfo, player);
        markUnsaveable(deathInfo);

        return deathInfo;
    }

    /**
     * Audit L4: a stack that cannot be saved would come back as an empty slot. Such entries get an
     * {@link DeathInfo#INCOMPLETE_KEY} line naming those stacks, so staff see before a restore that it is not complete.
     */
    void markUnsaveable(DeathInfo deathInfo) {
        var stacks = new ArrayList<net.minecraft.world.item.ItemStack>();
        deathInfo.properties().forEach((key, property) -> {
            if (property instanceof InventoryProperty inventory) stacks.addAll(inventory.allStacks());
            else if (property instanceof net.ledok.deathshelperld.death_info.ItemListProperty items) stacks.addAll(items.displayedItems());
        });
        var unsaveable = InventoryProperty.unsaveable(stacks, registries);
        if (unsaveable.isEmpty()) return;
        LOGGER.warn("{} stacks of this death cannot be saved and will be missing from a restore: {}", unsaveable.size(), unsaveable);
        deathInfo.setProperty(DeathInfo.INCOMPLETE_KEY, new StringProperty("deathshelper_ld.property.incomplete", String.join(", ", unsaveable)));
    }

    public boolean isErrored() {
        return errored;
    }

    /** Stops all disk access for this log (an unreadable file must never be overwritten). */
    protected void raiseError(Component reason) {
        this.errored = true;
    }

    public RegistryAccess registries() {
        return this.registries;
    }
}
