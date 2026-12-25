package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.StackPool;
import net.ledok.deathshelperld.network.DeathLogPackets;
import net.ledok.deathshelperld.platform.Network;
import net.ledok.deathshelperld.platform.Platform;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.builder.RequiredArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.Dynamic2CommandExceptionType;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import net.minecraft.ChatFormatting;
import net.minecraft.Util;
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
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.ComponentUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.io.DataOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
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
    private static final DynamicCommandExceptionType INVALID_ID = new DynamicCommandExceptionType(o -> DeathsHelperText.translatable("deathshelper_ld.command.invalid_id", o));
    private static final Dynamic2CommandExceptionType WRONG_ID = new Dynamic2CommandExceptionType((index, id) -> DeathsHelperText.translatable("deathshelper_ld.command.wrong_id", index, id));
    private static final SimpleCommandExceptionType NO_CLIENT_MOD = new SimpleCommandExceptionType(DeathsHelperText.translatable("deathshelper_ld.command.no_client_mod"));

    /** Entries {@code /deaths list} prints per page (audit L5: each takes about eight chat lines). */
    static final int LIST_PAGE_SIZE = 5;

    /** How often a running server looks for deaths that became too old. */
    private static final long CLEANUP_INTERVAL_MILLIS = 60 * 60 * 1000;

    private static @Nullable ServerDeathLogStorage storage;
    private static ServerConfig config = new ServerConfig(0);
    private static long nextCleanup;
    private static final RequestLimiter LIMITER = new RequestLimiter();

    private DeathsHelperLdServer() {}

    public static void onServerStarted(MinecraftServer server) {
        if (!server.isDedicatedServer()) return;
        storage = new ServerDeathLogStorage(server);
        config = ServerConfig.load(Platform.INSTANCE.configDir().resolve(ServerConfig.FILE));
        nextCleanup = 0;
        cleanUp();
    }

    /** Deletes what is older than the config says: at the start, then with the first use of the log in each hour. */
    private static void cleanUp() {
        if (storage == null || config.keepDays() == 0 || Util.getMillis() < nextCleanup) return;
        nextCleanup = Util.getMillis() + CLEANUP_INTERVAL_MILLIS;
        storage.deleteBefore(LocalDateTime.now().minusDays(config.keepDays()));
    }

    public static void onServerStopped(MinecraftServer server) {
        if (storage == null) return;
        storage.close();
        storage = null;
        LIMITER.clear();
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
        cleanUp();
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
                        .then(profileArgument().executes(context -> executeList(context, null, 1))
                                .then(literal("page")
                                        .then(argument("page", IntegerArgumentType.integer(1))
                                                .executes(context -> executeList(context, null, IntegerArgumentType.getInteger(context, "page")))
                                                .then(argument("search_term", StringArgumentType.greedyString())
                                                        .executes(context -> executeList(context, StringArgumentType.getString(context, "search_term"), IntegerArgumentType.getInteger(context, "page"))))))
                                .then(argument("search_term", StringArgumentType.greedyString())
                                        .executes(context -> executeList(context, StringArgumentType.getString(context, "search_term"), 1)))))
                .then(literal("view").requires(requires(PERMISSION_VIEW))
                        .then(profileArgument().executes(DeathsHelperLdServer::executeView)))
                .then(literal("restore").requires(requires(PERMISSION_RESTORE))
                        .then(profileArgument()
                                .then(argument("index", IntegerArgumentType.integer(0))
                                        .executes(context -> executeRestore(context, index(context), null, false, false))
                                        .then(literal("force").executes(context -> executeRestore(context, index(context), null, false, true)))
                                        .then(addLiteral(DeathsHelperLdServer::index, context -> null))
                                        // the id /deaths list puts in its suggestions (audit L3): refused if the index now means another death
                                        .then(argument("id", StringArgumentType.word())
                                                .executes(context -> executeRestore(context, index(context), id(context), false, false))
                                                .then(literal("force").executes(context -> executeRestore(context, index(context), id(context), false, true)))
                                                .then(addLiteral(DeathsHelperLdServer::index, DeathsHelperLdServer::id))))
                                .then(literal("latest").executes(context -> executeRestore(context, -1, null, false, false))
                                        .then(literal("force").executes(context -> executeRestore(context, -1, null, false, true)))
                                        .then(addLiteral(context -> -1, context -> null)))))
                .then(literal("delete").requires(requires(PERMISSION_DELETE))
                        .then(profileArgument()
                                .then(argument("index", IntegerArgumentType.integer(0))
                                        .executes(context -> executeDelete(context, index(context), null))
                                        .then(argument("id", StringArgumentType.word())
                                                .executes(context -> executeDelete(context, index(context), id(context))))))));
    }

    @FunctionalInterface
    private interface CommandArgument<T> {
        T get(CommandContext<CommandSourceStack> context) throws CommandSyntaxException;
    }

    /** {@code add [force]}: the death's items on top of what the player carries. */
    private static LiteralArgumentBuilder<CommandSourceStack> addLiteral(CommandArgument<Integer> index, CommandArgument<@Nullable Integer> id) {
        return literal("add").executes(context -> executeRestore(context, index.get(context), id.get(context), true, false))
                .then(literal("force").executes(context -> executeRestore(context, index.get(context), id.get(context), true, true)));
    }

    private static int index(CommandContext<CommandSourceStack> context) {
        return IntegerArgumentType.getInteger(context, "index");
    }

    private static int id(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var id = StringArgumentType.getString(context, "id");
        try {
            return parseId(id);
        } catch (NumberFormatException e) {
            throw INVALID_ID.create(id);
        }
    }

    /** The id commands show for an entry: its fingerprint, the same check the GUI payloads make. */
    static String idOf(DeathInfo info) {
        return String.format(Locale.ROOT, "%08x", info.fingerprint());
    }

    static int parseId(String id) {
        return Integer.parseUnsignedInt(id, 16);
    }

    /** Refuses when the entry at {@code index} is no longer the one with {@code expectedId} (null: no id given). */
    private static void checkId(List<DeathInfo> infos, int index, @Nullable Integer expectedId) throws CommandSyntaxException {
        if (expectedId != null && infos.get(index).fingerprint() != expectedId) {
            throw WRONG_ID.create(index, String.format(Locale.ROOT, "%08x", expectedId));
        }
    }

    private static ServerDeathLogStorage activeStorage() throws CommandSyntaxException {
        if (storage == null) throw NOT_ACTIVE.create();
        cleanUp();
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

    private static int executeList(CommandContext<CommandSourceStack> context, @Nullable String filter, int page) throws CommandSyntaxException {
        var profile = getProfile(context);
        return withLog(context, profile.getId(), deathInfoList -> list(context.getSource(), profile, deathInfoList, filter, page));
    }

    /** Which matches a page shows, newest first: page 1 holds the newest {@link #LIST_PAGE_SIZE}. */
    record Page(int number, int count, int from, int to) {
        static Page of(int matches, int requested) {
            int count = Math.max(1, (matches + LIST_PAGE_SIZE - 1) / LIST_PAGE_SIZE);
            int number = Math.min(Math.max(1, requested), count);
            int to = Math.max(0, matches - (number - 1) * LIST_PAGE_SIZE);
            return new Page(number, count, Math.max(0, to - LIST_PAGE_SIZE), to);
        }
    }

    private static void list(CommandSourceStack source, GameProfile profile, List<DeathInfo> deathInfoList, @Nullable String filter, int requestedPage) {
        var query = filter == null ? null : filter.toLowerCase(Locale.ROOT);

        var matches = new ArrayList<Integer>();
        for (int i = 0; i < deathInfoList.size(); i++) {
            if (query == null || deathInfoList.get(i).createSearchString().contains(query)) matches.add(i);
        }
        var page = Page.of(matches.size(), requestedPage);

        for (int i : matches.subList(page.from(), page.to())) {
            DeathInfo deathInfo = deathInfoList.get(i);

            // the real index and the entry's id, so the commands it suggests act on this entry or refuse (audit L3)
            final int index = i;
            final String command = " " + profile.getName() + " " + index + " " + idOf(deathInfo);
            var restore = DeathsHelperText.translatable("deathshelper_ld.command.list.restore").withStyle(style -> style.withColor(ChatFormatting.GREEN)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/deaths restore" + command))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, DeathsHelperText.translatable("deathshelper_ld.command.list.restore.hover"))));
            var delete = DeathsHelperText.translatable("deathshelper_ld.command.list.delete").withStyle(style -> style.withColor(ChatFormatting.RED)
                    .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, "/deaths delete" + command))
                    .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, DeathsHelperText.translatable("deathshelper_ld.command.list.delete.hover"))));

            source.sendSuccess(() -> Component.empty(), false);
            source.sendSuccess(() -> Component.literal("-- ").withStyle(ChatFormatting.GRAY)
                    .append(DeathsHelperText.translatable("deathshelper_ld.command.list.entry", index).withStyle(ChatFormatting.AQUA))
                    .append(Component.literal(" (" + idOf(deathInfo) + ")").withStyle(ChatFormatting.DARK_GRAY))
                    .append(Component.literal(" -- ").withStyle(ChatFormatting.GRAY))
                    .append(restore)
                    .append(Component.literal(" "))
                    .append(delete), false);

            var names = deathInfo.getLeftColumnText();
            var values = deathInfo.getRightColumnText();
            for (int line = 0; line < names.size() && line < values.size(); line++) {
                var name = names.get(line);
                var value = values.get(line);
                source.sendSuccess(() -> name.copy().append(Component.literal(": ")).append(value.copy().withStyle(ChatFormatting.WHITE)), false);
            }
        }

        if (!matches.isEmpty()) source.sendSuccess(() -> Component.empty(), false);
        final int count = matches.size();
        source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.list.found",
                Component.literal(profile.getName()).withStyle(ChatFormatting.AQUA),
                Component.literal(String.valueOf(count)).withStyle(ChatFormatting.AQUA)), false);

        if (page.count() > 1) {
            var line = DeathsHelperText.translatable("deathshelper_ld.command.list.page", page.number(), page.count()).withStyle(ChatFormatting.GRAY);
            var search = filter == null ? "" : " " + filter;
            if (page.number() < page.count()) line.append(" ").append(pageLink("deathshelper_ld.command.list.older", "/deaths list " + profile.getName() + " page " + (page.number() + 1) + search));
            if (page.number() > 1) line.append(" ").append(pageLink("deathshelper_ld.command.list.newer", "/deaths list " + profile.getName() + " page " + (page.number() - 1) + search));
            source.sendSuccess(() -> line, false);
        }
    }

    private static Component pageLink(String key, String command) {
        return DeathsHelperText.translatable(key).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
    }

    private static int executeView(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var player = context.getSource().getPlayerOrException();
        var profile = getProfile(context);
        if (!Network.INSTANCE.canSendToPlayer(player, DeathLogPackets.OpenScreen.TYPE)) throw NO_CLIENT_MOD.create();

        return withLog(context, profile.getId(), infos -> {
            if (player.hasDisconnected()) return;
            Network.INSTANCE.sendToPlayer(player, openScreenPayload(player, profile, infos));
            // Eden_LD leaves views from its moderation screen to this version (it runs this command for them)
            EdenLink.audit(player.server, player, "deaths.view", profile.getId(), profile.getName() + ", entries: " + infos.size());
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
    private static int executeRestore(CommandContext<CommandSourceStack> context, int requestedIndex, @Nullable Integer expectedId, boolean add, boolean force) throws CommandSyntaxException {
        final var targetProfile = getProfile(context);
        final var source = context.getSource();
        return withLog(context, targetProfile.getId(), deathInfoList -> {
            // looked up once the log is loaded: the player may have left or died meanwhile
            final var targetPlayer = playerToRestore(source.getServer(), targetProfile.getId());
            if (targetPlayer == null) throw NO_PLAYER_FOR_PROFILE.create(targetProfile);
            // respawning without keepInventory throws the restored items away again
            if (targetPlayer.isDeadOrDying()) throw PLAYER_DEAD.create(targetProfile);

            final int index = requestedIndex < 0 ? latestDeath(deathInfoList) : requestedIndex;
            if (index < 0) throw NO_DEATHS.create();
            if (index >= deathInfoList.size()) throw INVALID_INDEX.create(index);
            checkId(deathInfoList, index, expectedId);
            final var info = deathInfoList.get(index);
            if (!force && info.isRestored()) throw ALREADY_RESTORED.create(index, info.restoredMarker().orElse(""));
            var grave = settleGrave(info, targetPlayer, add, force, source.getTextName());
            if (grave.refusal() != null) throw new SimpleCommandExceptionType(grave.refusal()).create();
            if (grave.note() != null) source.sendSuccess(grave::note, true);

            var restored = restore(info, index, targetPlayer, source.getPlayer(), source.getTextName(), grave, add, force);
            int snapshot = restored.snapshot();
            if (restored.dropped() > 0) source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.dropped", restored.dropped()).withStyle(ChatFormatting.GOLD), false);
            if (grave.handover().isEmpty()) info.incompleteMarker().ifPresent(missing -> source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.incomplete", missing).withStyle(ChatFormatting.GOLD), false));
            source.sendSuccess(() -> DeathsHelperText.translatable(restoredKey(add, force), index, targetProfile.getName()), true);
            if (snapshot >= 0) source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.snapshot_taken", snapshot), false);
        });
    }

    /** The online player, or null; also null for one who is just leaving, whose items would be lost with the old player object. */
    private static @Nullable ServerPlayer playerToRestore(MinecraftServer server, UUID profile) {
        var player = server.getPlayerList().getPlayer(profile);
        return player == null || player.isRemoved() || player.hasDisconnected() ? null : player;
    }

    private static String restoredKey(boolean add, boolean force) {
        if (add) return force ? "deathshelper_ld.command.added_forced" : "deathshelper_ld.command.added";
        return force ? "deathshelper_ld.command.restored_forced" : "deathshelper_ld.command.restored";
    }

    /** The newest real death: pre-restore snapshots are entries too, but "latest" must never mean one of them. */
    static int latestDeath(List<DeathInfo> infos) {
        for (int i = infos.size() - 1; i >= 0; i--) {
            if (!infos.get(i).isSnapshot()) return i;
        }
        return -1;
    }

    private static int executeDelete(CommandContext<CommandSourceStack> context, int index, @Nullable Integer expectedId) throws CommandSyntaxException {
        final var targetProfile = getProfile(context);
        final var source = context.getSource();
        return withLog(context, targetProfile.getId(), deathInfoList -> {
            if (index >= deathInfoList.size()) throw INVALID_INDEX.create(index);
            checkId(deathInfoList, index, expectedId);
            if (storage == null) throw NOT_ACTIVE.create();

            delete(source.getServer(), deathInfoList.get(index), index, targetProfile.getId(), source.getPlayer(), source.getTextName());
            source.sendSuccess(() -> DeathsHelperText.translatable("deathshelper_ld.command.deleted", index, targetProfile.getName()), true);
        });
    }

    /**
     * What {@link #settleGrave} decided: a refusal (restore must not happen), or an optional note for the staff member and
     * the stacks to give the player on top of the entry, because the emptied grave held them and the entry doesn't.
     * {@code kept}: what the player kept at the death, for a restore that adds.
     */
    private record GraveOutcome(@Nullable Component refusal, @Nullable Component note, List<ItemStack> handover, List<ItemStack> kept) {
        static GraveOutcome refuse(Component why) {
            return new GraveOutcome(why, null, List.of(), List.of());
        }

        static GraveOutcome note(@Nullable Component note, List<ItemStack> kept) {
            return new GraveOutcome(null, note, List.of(), kept);
        }
    }

    /**
     * Deals with the Graves_LD grave made for this death (audit H1), before a restore: an unclaimed grave is emptied so
     * the restore is the only copy, a claimed one refuses the restore unless forced (the player already has the items),
     * a destroyed or missing one lets it through, which is what restores are for. What the grave holds beyond the entry
     * goes to the player as well. Without Graves_LD nothing changes.
     */
    private static GraveOutcome settleGrave(DeathInfo info, ServerPlayer target, boolean add, boolean force, String staffName) {
        var position = info.getProperty(DeathInfo.COORDINATES_KEY).orElse(null) instanceof CoordinatesProperty coordinates ? coordinates.coordinates() : null;
        var dimensionId = info.getProperty(DeathInfo.DIMENSION_KEY).orElse(null) instanceof StringProperty dimension ? ResourceLocation.tryParse(dimension.data()) : null;
        if (position == null || dimensionId == null) return GraveOutcome.note(null, List.of());
        long gameTime = info.getProperty(DeathInfo.GAME_TIME_KEY).orElse(null) instanceof GameTimeProperty time ? time.ticks() : -1;

        var match = GraveLink.find(target.server, target.getUUID(), ResourceKey.create(Registries.DIMENSION, dimensionId), position, gameTime);
        var known = match.graveId() == null ? null : GraveLink.kept(target.server, match.graveId());
        // the player has what they kept; adding a second copy of it must not happen unnoticed
        if (add && !force && known == null && !info.isSnapshot() && match.state() != GraveLink.State.UNAVAILABLE && match.state() != GraveLink.State.CLAIMED) {
            return GraveOutcome.refuse(DeathsHelperText.translatable("deathshelper_ld.command.kept_unknown"));
        }
        var registries = target.server.registryAccess();
        var kept = known == null ? List.<ItemStack>of() : known.stream().map(stack -> StackPool.asSaved(stack, registries)).toList();
        return switch (match.state()) {
            case UNAVAILABLE, NONE, DESTROYED -> GraveOutcome.note(null, kept);
            case CLAIMED -> force
                    ? GraveOutcome.note(DeathsHelperText.translatable("deathshelper_ld.command.grave_claimed_forced"), kept)
                    : GraveOutcome.refuse(DeathsHelperText.translatable("deathshelper_ld.command.grave_claimed"));
            case UNCLAIMED -> emptyGrave(match, position, info, target, kept, staffName);
        };
    }

    private static GraveOutcome emptyGrave(GraveLink.Match match, BlockPos position, DeathInfo info, ServerPlayer target, List<ItemStack> kept, String staffName) {
        var contents = match.graveId() == null ? null : GraveLink.contents(target.server, match.graveId());
        // not even with force: emptying it could delete items nobody has seen; the player can still open it
        if (contents == null) return GraveOutcome.refuse(DeathsHelperText.translatable("deathshelper_ld.command.grave_unreadable"));

        var registries = target.server.registryAccess();
        // what was kept is in the entry but was never in the grave: it doesn't make up for an equal stack in there
        var keptPool = new StackPool(kept);
        var returned = GraveContents.returnedBy(info.copy(registries, registries)).stream().map(keptPool::without).toList();
        var handover = GraveContents.missing(contents, returned, registries);
        if (!GraveLink.consumeForRestore(target.server, match.graveId(), staffName)) {
            return GraveOutcome.refuse(DeathsHelperText.translatable("deathshelper_ld.command.grave_busy"));
        }

        var where = describe(match.gravePos() != null ? match.gravePos() : position);
        var name = target.getName().getString();
        if (handover.isEmpty()) return GraveOutcome.note(DeathsHelperText.translatable("deathshelper_ld.command.grave_emptied", name, where), kept);
        DeathsHelperLd.LOGGER.info("The grave of {} at {} held items that are not in the log entry, giving them to the player: {}", name, where, handover);
        return new GraveOutcome(null, DeathsHelperText.translatable("deathshelper_ld.command.grave_emptied_more", name, where, handover.size()), handover, kept);
    }

    private static String describe(BlockPos pos) {
        return pos.getX() + " " + pos.getY() + " " + pos.getZ();
    }

    /**
     * Restores entry {@code index} from a copy (the logged entry's stacks must never end up in a live inventory) and
     * marks it as restored by {@code by}. First the target's current inventory, XP and accessories are logged as a
     * snapshot entry (audit M1: a restore replaces them), so a mistaken restore can be undone by restoring the snapshot.
     *
     * @param add  on top of what the target carries, instead of replacing it
     * @param staff who does it, null for the console
     * @return the snapshot's index, or -1 if none was taken, and how many stacks were dropped for want of a place
     */
    private static Restored restore(DeathInfo info, int index, ServerPlayer target, @Nullable ServerPlayer staff, String by, GraveOutcome grave, boolean add, boolean force) {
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
        int dropped = 0;
        try {
            var copy = info.copy(registries, registries);
            dropped = add ? copy.add(target, new StackPool(grave.kept())) : copy.restore(target);
        } finally {
            // the grave they were in is already empty: they must reach the player even if a property fails to restore
            dropped += ExtraItemsProperty.give(target, grave.handover());
        }
        if (storage != null) storage.markRestored(info, target.getUUID(), by);

        EdenLink.audit(target.server, staff, "deaths.restore", target.getUUID(), describe(info, index)
                + (add ? "; added to their items" : "; replaced their items") + (force ? "; forced" : "")
                + (snapshot >= 0 ? "; items before it: #" + snapshot : ""));
        return new Restored(snapshot, dropped);
    }

    private record Restored(int snapshot, int dropped) {}

    private static void delete(MinecraftServer server, DeathInfo info, int index, UUID profile, @Nullable ServerPlayer staff, String by) {
        if (storage == null) return;
        storage.delete(info, profile, by);
        EdenLink.audit(server, staff, "deaths.delete", profile, describe(info, index));
    }

    /** An entry for the staff log: "#3 (2026-12-24 18:04:11): Steve fell from a high place". */
    private static String describe(DeathInfo info, int index) {
        return "#" + index + " (" + info.getProperty(DeathInfo.TIME_OF_DEATH_KEY).map(DeathInfoProperty::toSearchableString).orElse("?") + "): "
                + info.getProperty(DeathInfo.DEATH_MESSAGE_KEY).map(DeathInfoProperty::toSearchableString).orElse("");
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

    /**
     * Makes a complete entry small enough to send: extra stacks (places beyond Minecraft's own, there can be a thousand)
     * are left out from the end and counted, so the screen can say so. Only the copy being sent changes; a restore uses
     * the log. False if the entry is too large even without them.
     */
    static boolean fitIntoPacket(CompoundTag entry, long maxBytes) {
        long size = encodedSize(entry);
        if (size <= maxBytes) return true;

        var property = entry.getCompound("properties").getCompound(ExtraItemsProperty.KEY);
        var extra = property.getList(ExtraItemsProperty.ITEMS_TAG, Tag.TAG_COMPOUND);
        int omitted = 0;
        size += 3 + ExtraItemsProperty.OMITTED_TAG.length() + Integer.BYTES;
        while (size > maxBytes && !extra.isEmpty()) {
            // written on its own a compound has a type byte and an empty name (3 bytes) that a list entry has not
            size -= encodedSize((CompoundTag) extra.remove(extra.size() - 1)) - 3;
            omitted++;
        }
        if (omitted > 0) property.putInt(ExtraItemsProperty.OMITTED_TAG, omitted);
        return size <= maxBytes;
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
        cleanUp();
        // audit L2: modified clients could otherwise spam requests (and the log)
        if (!hasPermission(player, node)) {
            if (LIMITER.shouldLog(player.getUUID())) DeathsHelperLd.LOGGER.warn("Received unauthorized {} request from {} (further ones are logged at most once a minute)", action, player.getName().getString());
            return;
        }
        if (!LIMITER.tryAcquire(player.getUUID())) {
            if (LIMITER.shouldLog(player.getUUID())) DeathsHelperLd.LOGGER.warn("Ignoring {} requests from {}: more than {} a second", action, player.getName().getString(), RequestLimiter.PER_SECOND);
            return;
        }
        if (!storage.hasLog(profile)) {
            // no deaths on record: nothing to load (or to cache) for a made-up UUID
            player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.changed"), ChatFormatting.RED));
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
            if (!fitIntoPacket(encoded, MAX_ENTRY_BYTES)) {
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.too_large"), ChatFormatting.RED));
                return;
            }
            Network.INSTANCE.sendToPlayer(player, new DeathLogPackets.DeathInfoData(request.profile(), request.index(), encoded));
        });
    }

    public static void handleRestoreRequest(ServerPlayer player, DeathLogPackets.RestoreRequest request) {
        handleRestore(player, request.profile(), request.index(), request.fingerprint(), false);
    }

    public static void handleAddRequest(ServerPlayer player, DeathLogPackets.AddRequest request) {
        handleRestore(player, request.profile(), request.index(), request.fingerprint(), true);
    }

    private static void handleRestore(ServerPlayer player, UUID profile, int index, int fingerprint, boolean add) {
        requested(player, PERMISSION_RESTORE, profile, index, fingerprint, "restore", info -> {
            var target = playerToRestore(player.server, profile);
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
                player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.already_restored", index, info.restoredMarker().orElse("")), ChatFormatting.RED));
                return;
            }

            // the GUI never forces either: a claimed grave means the player already has the items
            var grave = settleGrave(info, target, add, false, player.getName().getString());
            if (grave.refusal() != null) {
                player.sendSystemMessage(prefixed(grave.refusal().copy(), ChatFormatting.RED));
                return;
            }
            if (grave.note() != null) announce(player, grave.note());

            var restored = restore(info, index, target, player, player.getName().getString(), grave, add, false);
            int snapshot = restored.snapshot();
            if (restored.dropped() > 0) player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.dropped", restored.dropped()), ChatFormatting.GOLD));
            if (grave.handover().isEmpty()) info.incompleteMarker().ifPresent(missing -> player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.incomplete", missing), ChatFormatting.GOLD)));
            announce(player, DeathsHelperText.translatable(restoredKey(add, false), index, target.getName().getString()));
            if (snapshot >= 0) player.sendSystemMessage(prefixed(DeathsHelperText.translatable("deathshelper_ld.command.snapshot_taken", snapshot), ChatFormatting.GRAY));
        });
    }

    public static void handleDeletionRequest(ServerPlayer player, DeathLogPackets.DeletionRequest request) {
        requested(player, PERMISSION_DELETE, request.profile(), request.index(), request.fingerprint(), "delete", info -> {
            if (storage == null) return;
            delete(player.server, info, request.index(), request.profile(), player, player.getName().getString());
            var cache = player.server.getProfileCache();
            var name = cache == null ? request.profile().toString() : cache.get(request.profile()).map(GameProfile::getName).orElse(request.profile().toString());
            announce(player, DeathsHelperText.translatable("deathshelper_ld.command.deleted", request.index(), name));
        });
    }
}
