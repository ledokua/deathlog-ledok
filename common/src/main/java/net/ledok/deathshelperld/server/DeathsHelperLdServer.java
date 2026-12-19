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

    private static int executeList(CommandContext<CommandSourceStack> context, @Nullable String filter) throws CommandSyntaxException {
        var profile = getProfile(context);
        var deathInfoList = activeStorage().getDeathInfoList(profile.getId());
        var source = context.getSource();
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

        return shown;
    }

    private static int executeView(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var profile = getProfile(context);
        if (!Network.INSTANCE.canSendToPlayer(player, DeathLogPackets.OpenScreen.TYPE)) throw NO_CLIENT_MOD.create();

        Network.INSTANCE.sendToPlayer(player, openScreenPayload(player, profile, activeStorage().getDeathInfoList(profile.getId())));
        return 1;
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
        final var deathInfoList = activeStorage().getDeathInfoList(targetProfile.getId());

        final var targetPlayer = context.getSource().getServer().getPlayerList().getPlayer(targetProfile.getId());
        if (targetPlayer == null) throw NO_PLAYER_FOR_PROFILE.create(targetProfile);
        // respawning without keepInventory throws the restored items away again
        if (targetPlayer.isDeadOrDying()) throw PLAYER_DEAD.create(targetProfile);

        if (deathInfoList.isEmpty()) throw NO_DEATHS.create();
        final int index = requestedIndex < 0 ? deathInfoList.size() - 1 : requestedIndex;
        if (index >= deathInfoList.size()) throw INVALID_INDEX.create(index);
        final var info = deathInfoList.get(index);
        if (!force && info.isRestored()) throw ALREADY_RESTORED.create(index, info.restoredMarker().orElse(""));
        var grave = settleGrave(info, targetPlayer, force, context.getSource().getTextName());
        if (grave.refusal() != null) throw new SimpleCommandExceptionType(grave.refusal()).create();
        if (grave.note() != null) context.getSource().sendSuccess(grave::note, true);

        restore(info, targetPlayer, context.getSource().getTextName());
        context.getSource().sendSuccess(() -> DeathsHelperText.translatable(force ? "deathshelper_ld.command.restored_forced" : "deathshelper_ld.command.restored", index, targetProfile.getName()), true);
        return 1;
    }

    private static int executeDelete(CommandContext<CommandSourceStack> context, int index) throws CommandSyntaxException {
        final var targetProfile = getProfile(context);
        final var storage = activeStorage();
        final var deathInfoList = storage.getDeathInfoList(targetProfile.getId());
        if (index >= deathInfoList.size()) throw INVALID_INDEX.create(index);

        storage.delete(deathInfoList.get(index), targetProfile.getId());
        context.getSource().sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.deleted", index, targetProfile.getName()), true);
        return 1;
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
     * Restores from a copy (the logged entry's stacks must never end up in a live inventory), then marks the entry as
     * restored by {@code by}.
     */
    private static void restore(DeathInfo info, ServerPlayer target, String by) {
        var registries = target.server.registryAccess();
        info.copy(registries, registries).restore(target);
        if (storage != null) storage.markRestored(info, target.getUUID(), by);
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

    private static @Nullable DeathInfo requested(ServerPlayer player, String node, UUID profile, int index, int fingerprint, String action) {
        if (storage == null) return null;
        if (!hasPermission(player, node)) {
            DeathsHelperLd.LOGGER.warn("Received unauthorized {} request from {}", action, player.getName().getString());
            return null;
        }

        var infos = storage.getDeathInfoList(profile);
        if (index < 0 || index >= infos.size() || infos.get(index).fingerprint() != fingerprint) {
            player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.changed"), ChatFormatting.RED));
            return null;
        }
        return infos.get(index);
    }

    public static void handleInfoRequest(ServerPlayer player, DeathLogPackets.InfoRequest request) {
        var info = requested(player, PERMISSION_VIEW, request.profile(), request.index(), request.fingerprint(), "info");
        if (info == null) return;
        var encoded = info.encode(player.server.registryAccess());
        if (encodedSize(encoded) > MAX_ENTRY_BYTES) {
            player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.too_large"), ChatFormatting.RED));
            return;
        }
        Network.INSTANCE.sendToPlayer(player, new DeathLogPackets.DeathInfoData(request.profile(), request.index(), encoded));
    }

    public static void handleRestoreRequest(ServerPlayer player, DeathLogPackets.RestoreRequest request) {
        var info = requested(player, PERMISSION_RESTORE, request.profile(), request.index(), request.fingerprint(), "restore");
        if (info == null) return;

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
        if (grave.note() != null) player.sendSystemMessage(prefixed(grave.note().copy(), ChatFormatting.GRAY));

        restore(info, target, player.getName().getString());
        player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.restored", request.index(), target.getName().getString()), ChatFormatting.GRAY));
        DeathsHelperLd.LOGGER.info("{} restored death #{} of {}", player.getName().getString(), request.index(), target.getName().getString());
    }

    public static void handleDeletionRequest(ServerPlayer player, DeathLogPackets.DeletionRequest request) {
        var info = requested(player, PERMISSION_DELETE, request.profile(), request.index(), request.fingerprint(), "delete");
        if (info == null || storage == null) return;

        storage.delete(info, request.profile());
        var cache = player.server.getProfileCache();
        var name = cache == null ? request.profile().toString() : cache.get(request.profile()).map(GameProfile::getName).orElse(request.profile().toString());
        DeathsHelperLd.LOGGER.info("{} deleted death #{} of {}", player.getName().getString(), request.index(), name);
    }
}
