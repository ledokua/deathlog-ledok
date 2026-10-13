package net.ledok.deathshelperld.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.client.debug.SmokeHarness;
import net.ledok.deathshelperld.client.gui.DeathLogScreen;
import net.ledok.deathshelperld.client.gui.DeathsHelperConfigScreen;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.CoordinatesProperty;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.ledok.deathshelperld.platform.Platform;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import net.ledok.deathshelperld.storage.DeathLogStorage;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.achievement.StatsScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Client entry points; the loader glue wires them to its events, all on the render thread. Records the
 * player's own deaths into a {@link ClientDeathLogStorage} for the current world or server, and shows server
 * logs opened by operators.
 */
public final class DeathsHelperLdClient {

    public static final KeyMapping OPEN_DEATH_SCREEN = new KeyMapping("key.deathshelper_ld.open_log", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_END, "key.categories.misc");

    private static @Nullable ClientDeathLogStorage storage;

    private DeathsHelperLdClient() {}

    public static void init() {
        DeathsHelperConfig.load();
    }

    public static void onJoin(Minecraft client) {
        // a proxy switching servers joins again without a disconnect: let the last death's save land first
        BaseDeathLogStorage.flush();
        storage = null;
        try {
            storage = new ClientDeathLogStorage(client);
        } catch (RuntimeException e) {
            // an exception here would abort joining the world on NeoForge
            DeathsHelperLd.LOGGER.error("Could not open the death log for this world or server", e);
        }
    }

    public static void onDisconnect() {
        storage = null;
        BaseDeathLogStorage.flush();
    }

    public static void tick(Minecraft client) {
        if (SmokeHarness.ENABLED) SmokeHarness.tick(client);
        while (OPEN_DEATH_SCREEN.consumeClick()) {
            if (client.screen == null) openOwnLog();
        }
    }

    public static @Nullable ClientDeathLogStorage getClientStorage() {
        return storage;
    }

    /** From {@code ClientPacketListenerMixin}: the server told this player they died. */
    public static void onDeath(Component deathMessage) {
        var client = Minecraft.getInstance();
        var storage = DeathsHelperLdClient.storage;
        if (storage == null || client.player == null) return;

        var info = storage.store(deathMessage, client.player);

        var config = DeathsHelperConfig.get();
        if (config.deathCoordinatesInChat) postCoordinates(client, info);
        if (config.screenshotsEnabled) {
            Screenshot.grab(Platform.INSTANCE.gameDir().toFile(), client.getMainRenderTarget(), text -> {
                if (client.player == null) return;
                client.player.displayClientMessage(prefix().append(text.copy().withStyle(ChatFormatting.GRAY)), false);
            });
        }
    }

    private static MutableComponent prefix() {
        return Component.literal("[").withStyle(ChatFormatting.GRAY)
                .append(Component.literal("DeathsHelper").withStyle(ChatFormatting.AQUA))
                .append(Component.literal("] ").withStyle(ChatFormatting.GRAY));
    }

    private static void postCoordinates(Minecraft client, DeathInfo info) {
        if (client.player == null || !(info.getProperty(DeathInfo.COORDINATES_KEY).orElse(null) instanceof CoordinatesProperty coordinates)) return;

        var pos = coordinates.coordinates();
        var dimension = client.player.level().dimension().location();
        var position = Component.literal(pos.getX() + " " + pos.getY() + " " + pos.getZ()).withStyle(style -> style
                .withColor(ChatFormatting.WHITE)
                .withClickEvent(new ClickEvent(ClickEvent.Action.COPY_TO_CLIPBOARD, pos.getX() + " " + pos.getY() + " " + pos.getZ()))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.translatable("chat.copy.click"))));
        client.player.displayClientMessage(prefix().append(Component.translatable("deathshelper_ld.died_at", position, dimension.toString()).withStyle(ChatFormatting.GRAY)), false);
    }

    // -- screens

    public static void openOwnLog() {
        var storage = DeathsHelperLdClient.storage;
        if (storage == null) return;
        Component restoreBlocked = null;
        if (!Minecraft.getInstance().hasSingleplayerServer()) {
            restoreBlocked = Component.translatable("deathshelper_ld.restore_blocked.multiplayer");
        } else if (!ClientDeathLogStorage.canRestore()) {
            restoreBlocked = Component.translatable("deathshelper_ld.restore_blocked.cheats");
        }
        openScreen(storage, restoreBlocked, true);
    }

    public static void openScreen(DeathLogStorage storage, @Nullable Component restoreBlockedReason, boolean canDelete) {
        var client = Minecraft.getInstance();
        client.setScreen(new DeathLogScreen(client.screen, storage, restoreBlockedReason, canDelete));
    }

    public static Screen configScreen(@Nullable Screen parent) {
        return DeathsHelperConfigScreen.create(parent);
    }

    /** A button to the death log for the statistics screen, or null for other screens. */
    public static @Nullable AbstractWidget extraScreenButton(Screen screen) {
        if (!(screen instanceof StatsScreen) || storage == null) return null;
        return Button.builder(Component.translatable("deathshelper_ld.stats_button"), button -> openOwnLog()).size(60, 20).pos(10, 5).build();
    }

    // -- payload handlers (client thread)

    public static void handleOpenScreen(DeathLogPackets.OpenScreen payload) {
        var remote = new RemoteDeathLogStorage(payload);
        openScreen(remote, payload.canRestore() ? null : Component.translatable("deathshelper_ld.restore_blocked.remote"), payload.canDelete());
    }

    public static void handleDeathInfoData(DeathLogPackets.DeathInfoData payload) {
        if (!(Minecraft.getInstance().screen instanceof DeathLogScreen screen)
                || !(screen.storage() instanceof RemoteDeathLogStorage remote)
                || !remote.profileId().equals(payload.profile())) {
            return;
        }

        int listIndex = remote.acceptCompleteInfo(payload.index(), DeathInfo.decode(payload.info(), remote.registries()));
        if (listIndex >= 0) screen.onCompleteInfo(listIndex);
    }
}
