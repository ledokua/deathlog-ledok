package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.ledok.deathshelperld.platform.Network;
import net.ledok.deathshelperld.platform.Platform;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.GameProfileArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.ledok.deathshelperld.death_info.properties.CoordinatesProperty;
import net.ledok.deathshelperld.death_info.properties.GameTimeProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static net.minecraft.commands.Commands.argument;
import static net.minecraft.commands.Commands.literal;

/**
 * Server-side logging. Active on dedicated servers only — in singleplayer the client keeps the log.
 * Loader glue calls {@link #onServerStarted}, {@link #onServerStopped}, {@link #register} and the
 * {@code handle*} payload handlers (on the server thread).
 */
public final class DeathsHelperLdServer {

    public static final String PERMISSION_LIST = "deathshelper_ld.list";
    public static final String PERMISSION_VIEW = "deathshelper_ld.view";
    public static final String PERMISSION_RESTORE = "deathshelper_ld.restore";
    public static final String PERMISSION_DELETE = "deathshelper_ld.delete";
    public static final List<String> PERMISSIONS = List.of(PERMISSION_LIST, PERMISSION_VIEW, PERMISSION_RESTORE, PERMISSION_DELETE);
    /** Operator level a node falls back to without a permission mod. */
    public static final int DEFAULT_PERMISSION_LEVEL = 4;

    /** Keeps {@link DeathLogPackets.OpenScreen} well below the 1 MiB client-bound payload limit. */
    private static final int MAX_SUMMARY_BYTES = 768 * 1024;
    /** The same bound for one complete entry ({@link DeathLogPackets.DeathInfoData}). */
    private static final int MAX_ENTRY_BYTES = 960 * 1024;

    private static final DynamicCommandExceptionType INVALID_INDEX = new DynamicCommandExceptionType(o -> DeathsHelperText.translatable("deathshelper_ld.command.invalid_index", o));
    private static final DynamicCommandExceptionType NO_PLAYER_FOR_PROFILE = new DynamicCommandExceptionType(o -> DeathsHelperText.translatable("deathshelper_ld.command.not_online", ((GameProfile) o).getName()));
    private static final SimpleCommandExceptionType NO_DEATHS = new SimpleCommandExceptionType(DeathsHelperText.translatable("deathshelper_ld.command.no_deaths"));
    private static final DynamicCommandExceptionType PLAYER_DEAD = new DynamicCommandExceptionType(o -> DeathsHelperText.translatable("deathshelper_ld.command.dead", ((GameProfile) o).getName()));
    private static final SimpleCommandExceptionType NOT_ACTIVE = new SimpleCommandExceptionType(DeathsHelperText.translatable("deathshelper_ld.command.not_active"));
    private static final Dynamic2CommandExceptionType ALREADY_RESTORED = new Dynamic2CommandExceptionType((index, marker) -> DeathsHelperText.translatable("deathshelper_ld.command.already_restored", index, marker));
    private static final SimpleCommandExceptionType NO_CLIENT_MOD = new SimpleCommandExceptionType(DeathsHelperText.translatable("deathshelper_ld.command.no_client_mod"));

    private static @Nullable ServerDeathLogStorage storage;

    private DeathsHelperLdServer() {}

    public static void onServerStarted(MinecraftServer server) {
        if (!server.isDedicatedServer()) return;
        storage = new ServerDeathLogStorage(server);
    }

    public static void onServerStopped(MinecraftServer server) {
        if (storage == null) return;
        storage.close();
        storage = null;
        BaseDeathLogStorage.flush();
    }

    /** From the {@code ServerPlayer#die} mixin, before anything is dropped. */
    public static void onPlayerDeath(ServerPlayer player) {
        if (storage == null) return;
        try {
            storage.store(player.getCombatTracker().getDeathMessage(), player);
        } catch (RuntimeException e) {
            // never let logging break the death itself (it runs inside ServerPlayer.die)
            DeathsHelperLd.LOGGER.error("Could not record the death of {}", player.getName().getString(), e);
        }
    }

    public static boolean hasPermission(ServerPlayer player, String node) {
        return Platform.INSTANCE.hasPermission(player, node, DEFAULT_PERMISSION_LEVEL);
    }

    private static Predicate<CommandSourceStack> requires(String node) {
        return source -> Platform.INSTANCE.hasPermission(source, node, DEFAULT_PERMISSION_LEVEL);
    }

    // -- commands

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(literal("deaths")
                .requires(source -> PERMISSIONS.stream().anyMatch(node -> requires(node).test(source)))
                .then(literal("list").requires(requires(PERMISSION_LIST))
                        .then(profileArgument().executes(context -> executeList(context, null))
                                .then(argument("search_term", StringArgumentType.greedyString())
                                        .executes(context -> executeList(context, StringArgumentType.getString(context, "search_term"))))))
                .then(literal("view").requires(requires(PERMISSION_VIEW))
                        .then(profileArgument().executes(DeathsHelperLdServer::executeView)))
                .then(literal("restore").requires(requires(PERMISSION_RESTORE))
                        .then(profileArgument()
                                .then(argument("index", IntegerArgumentType.integer(0))
                                        .executes(context -> executeRestore(context, IntegerArgumentType.getInteger(context, "index"), false))
                                        .then(literal("force").executes(context -> executeRestore(context, IntegerArgumentType.getInteger(context, "index"), true))))
                                .then(literal("latest").executes(context -> executeRestore(context, -1, false))
                                        .then(literal("force").executes(context -> executeRestore(context, -1, true))))))
                .then(literal("delete").requires(requires(PERMISSION_DELETE))
                        .then(profileArgument()
                                .then(argument("index", IntegerArgumentType.integer(0))
                                        .executes(context -> executeDelete(context, IntegerArgumentType.getInteger(context, "index")))))));
    }

    private static ServerDeathLogStorage activeStorage() throws CommandSyntaxException {
        if (storage == null) throw NOT_ACTIVE.create();
        return storage;
    }

    /** A command step that needs the player's log; throwing reports the error to whoever ran the command. */
    @FunctionalInterface
    private interface LogAction {
        void run(List<DeathInfo> infos) throws CommandSyntaxException;
    }

    /**
     * Runs {@code action} once the player's log is loaded (audit M2: logs are read on the IO thread, so a command on a
     * log that is not in memory finishes a moment later). Commands therefore always report 1.
     */
    private static int withLog(CommandContext<CommandSourceStack> context, UUID profile, LogAction action) throws CommandSyntaxException {
        var source = context.getSource();
        activeStorage().withDeathInfoList(profile, infos -> {
            try {
                action.run(infos);
            } catch (CommandSyntaxException e) {
                source.sendFailure(ComponentUtils.fromMessage(e.getRawMessage()));
            }
        });
        return 1;
    }

    private static int executeList(CommandContext<CommandSourceStack> context, @Nullable String filter) throws CommandSyntaxException {
        var profile = getProfile(context);
        return withLog(context, profile.getId(), deathInfoList -> list(context.getSource(), profile, deathInfoList, filter));
    }

    private static void list(CommandSourceStack source, GameProfile profile, List<DeathInfo> deathInfoList, @Nullable String filter) {
        var query = filter == null ? null : filter.toLowerCase(Locale.ROOT);

        int shown = 0;
        for (int i = 0; i < deathInfoList.size(); i++) {
            DeathInfo deathInfo = deathInfoList.get(i);
            if (query != null && !deathInfo.createSearchString().contains(query)) continue;
            shown++;

            // the real index, so the restore/delete commands it suggests act on this entry even when filtered
            final int index = i;
            var restore = DeathsHelperText.translatable("deathshelper_ld.command.list.restore").withStyle(style -> style.withColor(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/deaths restore " + profile.getName() + " " + index))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, DeathsHelperText.translatable("deathshelper_ld.command.list.restore.hover"))));

            source.sendSuccess(() -> Component.empty(), false);
            source.sendSuccess(() -> Component.literal("-- ").withStyle(ChatFormatting.GRAY)
                    .append(DeathsHelperText.translatable("deathshelper_ld.command.list.entry", index).withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(" -- ").withStyle(ChatFormatting.GRAY))
                    .append(restore), false);

            var names = deathInfo.getLeftColumnText();
            var values = deathInfo.getRightColumnText();
            for (int line = 0; line < names.size() && line < values.size(); line++) {
                var name = names.get(line);
                var value = values.get(line);
                source.sendSuccess(() -> name.copy().append(Component.literal(": ")).append(value.copy().withStyle(ChatFormatting.WHITE)), false);
            }
        }

        if (shown > 0) source.sendSuccess(() -> Component.empty(), false);
        final int count = shown;
        source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.list.found",
                Component.literal(profile.getName()).withStyle(ChatFormatting.AQUA),
                Component.literal(String.valueOf(count)).withStyle(ChatFormatting.AQUA)), false);
    }

    private static int executeView(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var profile = getProfile(context);
        if (!Network.INSTANCE.canSendToPlayer(player, DeathLogPackets.OpenScreen.TYPE)) throw NO_CLIENT_MOD.create();

        return withLog(context, profile.getId(), infos -> {
            if (!player.hasDisconnected()) Network.INSTANCE.sendToPlayer(player, openScreenPayload(player, profile, infos));
        });
    }

    private static DeathLogPackets.OpenScreen openScreenPayload(ServerPlayer viewer, GameProfile profile, List<DeathInfo> infos) {
        var registries = viewer.server.registryAccess();
        var summaries = new ArrayList<CompoundTag>();
        long bytes = 0;
        int firstIndex = infos.size();
        for (int i = infos.size() - 1; i >= 0; i--) {
            var summary = infos.get(i).encode(registries, true);
            bytes += summary.sizeInBytes();
            if (bytes > MAX_SUMMARY_BYTES) break;
            summaries.add(summary);
            firstIndex = i;
        }

        return new DeathLogPackets.OpenScreen(
                profile.getId(),
                profile.getName(),
                viewer.server.getPlayerList().getPlayer(profile.getId()) != null && hasPermission(viewer, PERMISSION_RESTORE),
                hasPermission(viewer, PERMISSION_DELETE),
                firstIndex,
                summaries.reversed()
        );
    }

    /**
     * The log copies the items that also go into the player's grave (or drop), so every restore of the same entry
     * creates another full set: a restored entry is refused again unless {@code force} is given.
     */
    private static int executeRestore(CommandContext<CommandSourceStack> context, int requestedIndex, boolean force) throws CommandSyntaxException {
        final var targetProfile = getProfile(context);
        final var source = context.getSource();
        return withLog(context, targetProfile.getId(), deathInfoList -> {
            // looked up once the log is loaded: the player may have left or died meanwhile
            final var targetPlayer = source.getServer().getPlayerList().getPlayer(targetProfile.getId());
            if (targetPlayer == null) throw NO_PLAYER_FOR_PROFILE.create(targetProfile);
            // respawning without keepInventory throws the restored items away again
            if (targetPlayer.isDeadOrDying()) throw PLAYER_DEAD.create(targetProfile);

            final int index = requestedIndex < 0 ? latestDeath(deathInfoList) : requestedIndex;
            if (index < 0) throw NO_DEATHS.create();
            if (index >= deathInfoList.size()) throw INVALID_INDEX.create(index);
            final var info = deathInfoList.get(index);
            if (!force && info.isRestored()) throw ALREADY_RESTORED.create(index, info.restoredMarker().orElse(""));
            var grave = settleGrave(info, targetPlayer, force, source.getTextName());
            if (grave.refusal() != null) throw new SimpleCommandExceptionType(grave.refusal()).create();
            if (grave.note() != null) source.sendSuccess(grave::note, true);

            int snapshot = restore(info, index, targetPlayer, source.getTextName());
            source.sendSuccess(() -> DeathsHelperText.translatable(force ? "deathshelper_ld.command.restored_forced" : "deathshelper_ld.command.restored", index, targetProfile.getName()), true);
            if (snapshot >= 0) source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.snapshot_taken", snapshot), false);
        });
    }

    /** The newest real death: pre-restore snapshots are entries too, but "latest" must never mean one of them. */
    static int latestDeath(List<DeathInfo> infos) {
        for (int i = infos.size() - 1; i >= 0; i--) {
            if (!infos.get(i).isSnapshot()) return i;
        }
        return -1;
    }

    private static int executeDelete(CommandContext<CommandSourceStack> context, int index) throws CommandSyntaxException {
        final var targetProfile = getProfile(context);
        final var source = context.getSource();
        return withLog(context, targetProfile.getId(), deathInfoList -> {
            if (index >= deathInfoList.size()) throw INVALID_INDEX.create(index);
            if (storage == null) throw NOT_ACTIVE.create();

            storage.delete(deathInfoList.get(index), targetProfile.getId(), source.getTextName());
            source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.deleted", index, targetProfile.getName()), true);
        });
    }

    /** What {@link #settleGrave} decided: a refusal (restore must not happen), or an optional note for the staff member. */
    private record GraveOutcome(@Nullable Component refusal, @Nullable Component note) {
        static final GraveOutcome PROCEED = new GraveOutcome(null, null);
    }

    /**
     * Deals with the Graves_LD grave made for this death (audit H1), before a restore: an unclaimed grave is emptied so
     * the restore is the only copy, a claimed one refuses the restore unless forced (the player already has the items),
     * a destroyed or missing one lets it through, which is what restores are for. Without Graves_LD nothing changes.
     */
    private static GraveOutcome settleGrave(DeathInfo info, ServerPlayer target, boolean force, String staffName) {
        var position = info.getProperty(DeathInfo.COORDINATES_KEY).orElse(null) instanceof CoordinatesProperty coordinates ? coordinates.coordinates() : null;
        var dimensionId = info.getProperty(DeathInfo.DIMENSION_KEY).orElse(null) instanceof StringProperty dimension ? ResourceLocation.tryParse(dimension.data()) : null;
        if (position == null || dimensionId == null) return GraveOutcome.PROCEED;
        long gameTime = info.getProperty(DeathInfo.GAME_TIME_KEY).orElse(null) instanceof GameTimeProperty time ? time.ticks() : -1;

        var match = GraveLink.find(target.server, target.getUUID(), ResourceKey.create(Registries.DIMENSION, dimensionId), position, gameTime);
        return switch (match.state()) {
            case UNAVAILABLE, NONE, DESTROYED -> GraveOutcome.PROCEED;
            case CLAIMED -> force
                    ? new GraveOutcome(null, DeathsHelperText.translatable("deathshelper_ld.command.grave_claimed_forced"))
                    : new GraveOutcome(DeathsHelperText.translatable("deathshelper_ld.command.grave_claimed"), null);
            case UNCLAIMED -> match.graveId() != null && GraveLink.consumeForRestore(target.server, match.graveId(), staffName)
                    ? new GraveOutcome(null, DeathsHelperText.translatable("deathshelper_ld.command.grave_emptied", target.getName().getString(), describe(match.gravePos() != null ? match.gravePos() : position)))
                    : new GraveOutcome(DeathsHelperText.translatable("deathshelper_ld.command.grave_busy"), null);
        };
    }

    private static String describe(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    /**
     * Restores entry {@code index} from a copy (the logged entry's stacks must never end up in a live inventory) and
     * marks it as restored by {@code by}. First the target's current inventory, XP and accessories are logged as a
     * snapshot entry (audit M1: a restore replaces them), so a mistaken restore can be undone by restoring the snapshot.
     *
     * @return the snapshot's index, or -1 if none was taken
     */
    private static int restore(DeathInfo info, int index, ServerPlayer target, String by) {
        int snapshot = -1;
        if (storage != null) {
            try {
                var message = DeathsHelperText.translatable("deathshelper_ld.snapshot.message", index, by).getString();
                storage.snapshot(target, message, BaseDeathLogStorage.now() + " by " + by);
                snapshot = storage.indexOfNewest(target.getUUID());
            } catch (RuntimeException e) {
                DeathsHelperLd.LOGGER.error("Could not log the inventory of {} before a restore", target.getName().getString(), e);
            }
        }

        var registries = target.server.registryAccess();
        info.copy(registries, registries).restore(target);
        if (storage != null) storage.markRestored(info, target.getUUID(), by);
        return snapshot;
    }

    private static GameProfile getProfile(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var profiles = GameProfileArgument.getGameProfiles(context, "player");
        if (profiles.size() != 1) throw EntityArgument.ERROR_NOT_SINGLE_PLAYER.create();
        return profiles.iterator().next();
    }

    private static RequiredArgumentBuilder<CommandSourceStack, GameProfileArgument.Result> profileArgument() {
        return argument("player", GameProfileArgument.gameProfile()).suggests((context, builder) -> {
            var server = context.getSource().getServer();
            var online = server.getPlayerList().getPlayers().stream().map(player -> player.getGameProfile().getName());
            // players who are offline but have deaths on record, by their cached name
            var cache = server.getProfileCache();
            var offline = storage == null || cache == null ? Stream.<String>empty() : storage.knownProfiles().stream()
                    .map(cache::get)
                    .flatMap(Optional::stream)
                    .map(GameProfile::getName);
            return SharedSuggestionProvider.suggest(Stream.concat(online, offline).distinct(), builder);
        });
    }

    private static Component prefixed(MutableComponent message, ChatFormatting color) {
        return Component.literal("[DeathsHelper] ").withStyle(ChatFormatting.GRAY).append(message.withStyle(color));
    }

    /** Exact NBT size on the wire, for the client-bound payload limit. */
    private static long encodedSize(CompoundTag tag) {
        var counter = new CountingOutputStream();
        try (var out = new DataOutputStream(counter)) {
            NbtIo.write(tag, out);
        } catch (IOException e) {
            return Long.MAX_VALUE;
        }
        return counter.count;
    }

    private static final class CountingOutputStream extends OutputStream {
        long count;

        @Override
        public void write(int b) {
            count++;
        }

        @Override
        public void write(byte[] b, int off, int len) {
            count += len;
        }
    }

    // -- payload handlers (server thread)

    /**
     * Checks the permission, then (once the log is loaded) that entry {@code index} is still the one the requester saw,
     * and hands it to {@code then} on the server thread.
     */
    private static void requested(ServerPlayer player, String node, UUID profile, int index, int fingerprint, String action, Consumer<DeathInfo> then) {
        if (storage == null) return;
        if (!hasPermission(player, node)) {
            DeathsHelperLd.LOGGER.warn("Received unauthorized {} request from {}", action, player.getName().getString());
            return;
        }

        storage.withDeathInfoList(profile, infos -> {
            if (player.hasDisconnected()) return;
            if (index < 0 || index >= infos.size() || infos.get(index).fingerprint() != fingerprint) {
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.changed"), ChatFormatting.RED));
                return;
            }
            then.accept(infos.get(index));
        });
    }

    /** Tells the staff member and, like a command (audit M3), every operator and the server log. */
    private static void announce(ServerPlayer staff, Component message) {
        staff.createCommandSourceStack().sendSuccess(() -> message, true);
    }

    public static void handleInfoRequest(ServerPlayer player, DeathLogPackets.InfoRequest request) {
        requested(player, PERMISSION_VIEW, request.profile(), request.index(), request.fingerprint(), "info", info -> {
            var encoded = info.encode(player.server.registryAccess());
            if (encodedSize(encoded) > MAX_ENTRY_BYTES) {
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.too_large"), ChatFormatting.RED));
                return;
            }
            Network.INSTANCE.sendToPlayer(player, new DeathLogPackets.DeathInfoData(request.profile(), request.index(), encoded));
        });
    }

    public static void handleRestoreRequest(ServerPlayer player, DeathLogPackets.RestoreRequest request) {
        requested(player, PERMISSION_RESTORE, request.profile(), request.index(), request.fingerprint(), "restore", info -> {
            var target = player.server.getPlayerList().getPlayer(request.profile());
            if (target == null) {
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.target_offline"), ChatFormatting.RED));
                return;
            }
            if (target.isDeadOrDying()) {
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.dead", target.getName().getString()), ChatFormatting.RED));
                return;
            }

            if (info.isRestored()) {
                // the GUI never forces: a repeat restore duplicates items, staff who really mean it use the command
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.already_restored", request.index(), info.restoredMarker().orElse("")), ChatFormatting.RED));
                return;
            }

            // the GUI never forces either: a claimed grave means the player already has the items
            var grave = settleGrave(info, target, false, player.getName().getString());
            if (grave.refusal() != null) {
                player.sendSystemMessage(prefixed(grave.refusal().copy(), ChatFormatting.RED));
                return;
            }
            if (grave.note() != null) announce(player, grave.note());

            int snapshot = restore(info, request.index(), target, player.getName().getString());
            announce(player, DeathsHelperText.translatable("deathshelper_ld.command.restored", request.index(), target.getName().getString()));
            if (snapshot >= 0) player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.snapshot_taken", snapshot), ChatFormatting.GRAY));
        });
    }

    public static void handleDeletionRequest(ServerPlayer player, DeathLogPackets.DeletionRequest request) {
        requested(player, PERMISSION_DELETE, request.profile(), request.index(), request.fingerprint(), "delete", info -> {
            if (storage == null) return;
            storage.delete(info, request.profile(), player.getName().getString());
            var cache = player.server.getProfileCache();
            var name = cache == null ? request.profile().toString() : cache.get(request.profile()).map(GameProfile::getName).orElse(request.profile().toString());
            announce(player, DeathsHelperText.translatable("deathshelper_ld.command.deleted", request.index(), name));
        });
    }
}
