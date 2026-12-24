package net.ledok.deathshelperld.client;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.StackPool;
import net.ledok.deathshelperld.death_info.properties.LocationProperty;
import net.ledok.deathshelperld.platform.Platform;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import net.ledok.deathshelperld.storage.DeathLogStorage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.storage.LevelResource;
import org.apache.commons.codec.digest.DigestUtils;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static net.ledok.deathshelperld.DeathsHelperLd.LOGGER;

/** The player's own deaths in the current world or server, kept in {@code <game dir>/deathshelper_ld/}. */
public class ClientDeathLogStorage extends BaseDeathLogStorage implements DeathLogStorage {

    private static final SystemToast.SystemToastId ERROR_TOAST = new SystemToast.SystemToastId(10000L);

    private final List<DeathInfo> deathInfos;
    private final Path deathLogFile;
    private final LocationProperty location;
    private volatile boolean saveFailureShown = false;

    public ClientDeathLogStorage(Minecraft client) {
        super(client.getConnection().registryAccess());

        String key;
        var singleplayer = client.getSingleplayerServer();
        if (singleplayer != null) {
            var worldFolder = singleplayer.getWorldPath(LevelResource.ROOT).normalize().getFileName().toString();
            key = "world:" + worldFolder;
            this.location = new LocationProperty(worldFolder, false);
        } else {
            var server = client.getCurrentServer();
            if (server == null) {
                key = "server:unknown";
            } else if (server.isLan() || server.isRealm()) {
                // a LAN world's port changes every time it is opened, a Realm's address may too: their names don't
                key = (server.isLan() ? "lan:" : "realm:") + server.name;
            } else {
                // the address, not the list name: names are the player's own labels and repeat ("Minecraft Server")
                key = "server:" + server.ip;
            }
            this.location = new LocationProperty(server != null ? server.name : "Unknown server", true);
        }

        var deathLogDir = Platform.INSTANCE.gameDir().resolve("deathshelper_ld").toAbsolutePath();
        this.deathLogFile = deathLogDir.resolve("deaths_" + DigestUtils.sha1Hex(key).substring(0, 12) + ".dat");

        try {
            Files.createDirectories(deathLogDir);
        } catch (IOException e) {
            raiseError(Component.translatable("deathshelper_ld.error.create_dir"));
            LOGGER.error("Failed to create the death log directory, further disk operations have been disabled", e);
        }

        var loaded = load(deathLogFile);
        if (loaded == null) {
            raiseError(Component.translatable("deathshelper_ld.error.read_failed", deathLogFile.getFileName().toString()));
            this.deathInfos = new ArrayList<>();
        } else {
            this.deathInfos = loaded;
        }
    }

    @Override
    public List<DeathInfo> getDeathInfoList() {
        return deathInfos;
    }

    @Override
    public void delete(DeathInfo info) {
        if (deathInfos.remove(info)) save(deathLogFile, deathInfos);
    }

    public DeathInfo store(Component deathMessage, Player player) {
        var deathInfo = captureDeath(deathMessage, player, location);
        deathInfos.add(deathInfo);
        // only the new entry is encoded here (audit L5); the file is read and written on the IO thread
        if (!isErrored()) append(deathLogFile, deathInfo);
        return deathInfo;
    }

    /** Restoring needs the integrated server: it runs there directly, no packet involved. */
    public static boolean canRestore() {
        var client = Minecraft.getInstance();
        return client.hasSingleplayerServer() && client.player != null && client.player.hasPermissions(2);
    }

    @Override
    public boolean canAdd() {
        return true;
    }

    @Override
    public void restore(int index, boolean add) {
        var client = Minecraft.getInstance();
        var server = client.getSingleplayerServer();
        if (server == null || client.player == null || index < 0 || index >= deathInfos.size()) return;

        // Encoded here (client registries), decoded there (server registries): the two hold different
        // instances of data-driven entries like enchantments.
        var encoded = deathInfos.get(index).encode(registries());
        var playerId = client.player.getUUID();
        server.execute(() -> {
            var player = server.getPlayerList().getPlayer(playerId);
            if (player == null || !player.hasPermissions(2)) return;
            if (player.isDeadOrDying()) {
                // respawning without keepInventory would throw the restored items away again
                player.sendSystemMessage(Component.translatable("deathshelper_ld.restore_dead").withStyle(ChatFormatting.RED));
                return;
            }

            var info = DeathInfo.decode(encoded, server.registryAccess());
            int dropped = add ? info.add(player, new StackPool(List.of())) : info.restore(player);
            if (dropped > 0) player.sendSystemMessage(Component.translatable("deathshelper_ld.command.dropped", dropped).withStyle(ChatFormatting.GOLD));
            player.sendSystemMessage(Component.translatable(add ? "deathshelper_ld.added_own" : "deathshelper_ld.restored_own").withStyle(ChatFormatting.GRAY));
        });
    }

    @Override
    protected void raiseError(Component reason) {
        super.raiseError(reason);
        showError(reason);
    }

    @Override
    protected void onSaveFailed(Path file) {
        // once per world/server visit; saving stays on, a later save that works catches up
        if (saveFailureShown) return;
        saveFailureShown = true;
        Minecraft.getInstance().execute(() -> showError(Component.translatable("deathshelper_ld.error.save_failed", file.getFileName().toString())));
    }

    private static void showError(Component reason) {
        SystemToast.add(Minecraft.getInstance().getToasts(), ERROR_TOAST, Component.translatable("deathshelper_ld.error.title"), reason);
    }
}
