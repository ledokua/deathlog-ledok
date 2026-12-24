package net.ledok.deathshelperld.death_info;

import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import net.ledok.deathshelperld.death_info.properties.InventoryProperty;
import net.ledok.deathshelperld.death_info.properties.MissingDeathInfoProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.NonNullList;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.*;
import java.util.function.Consumer;

/**
 * One recorded death: an ordered map of named properties, stored as
 * {@code {properties: {<key>: {type: "<type id>", ...fields}}}}.
 */
public class DeathInfo {

    public static final String COORDINATES_KEY = "coordinates";
    public static final String DIMENSION_KEY = "dimension";
    public static final String LOCATION_KEY = "location";
    public static final String SCORE_KEY = "score";
    public static final String DEATH_MESSAGE_KEY = "death_message";
    public static final String TIME_OF_DEATH_KEY = "time_of_death";
    public static final String INVENTORY_KEY = "inventory";
    /**
     * Set once an entry has been restored ({@link #markRestored}): a {@link StringProperty}, so it shows in the info
     * view and in summaries, survives older versions of the mod, and leaves {@link #fingerprint()} unchanged.
     */
    public static final String RESTORED_KEY = "restored";
    /** Set on entries that log a player's inventory before a restore overwrote it (not a death; skipped by "latest"). */
    public static final String SNAPSHOT_KEY = "snapshot";
    /** Set on entries moved to the deleted log: who deleted them and when. */
    public static final String DELETED_KEY = "deleted";
    /** {@link net.ledok.deathshelperld.death_info.properties.GameTimeProperty}: links the entry to the grave made in the same tick. */
    public static final String GAME_TIME_KEY = "game_time";
    /** Set when some carried stacks could not be saved (audit L4): a restore of the entry gives them back only in part. */
    public static final String INCOMPLETE_KEY = "incomplete";

    /** Display and restore order after loading (NBT compounds don't keep insertion order; the inventory is cleared first); other keys follow alphabetically. */
    private static final List<String> KEY_ORDER = List.of(COORDINATES_KEY, DIMENSION_KEY, LOCATION_KEY, SCORE_KEY, DEATH_MESSAGE_KEY, TIME_OF_DEATH_KEY, INCOMPLETE_KEY, SNAPSHOT_KEY, RESTORED_KEY, DELETED_KEY, INVENTORY_KEY, ExtraItemsProperty.KEY, ExtraItemsProperty.CURSOR_KEY);
    private static final Comparator<String> KEY_COMPARATOR = Comparator
            .<String>comparingInt(key -> KEY_ORDER.contains(key) ? KEY_ORDER.indexOf(key) : KEY_ORDER.size())
            .thenComparing(Comparator.naturalOrder());

    private final SequencedMap<String, DeathInfoProperty> properties;
    private final boolean partial;

    public DeathInfo() {
        this(new LinkedHashMap<>(), false);
    }

    private DeathInfo(SequencedMap<String, DeathInfoProperty> properties, boolean partial) {
        this.properties = properties;
        this.partial = partial;
    }

    // -- serialization

    public CompoundTag encode(HolderLookup.Provider registries) {
        return encode(registries, false);
    }

    /** @param summary leave out properties whose type is not {@linkplain DeathInfoPropertyType#includedInSummary() in summaries} */
    public CompoundTag encode(HolderLookup.Provider registries, boolean summary) {
        var propertiesTag = new CompoundTag();
        properties.forEach((key, property) -> {
            if (summary && !property.getType().includedInSummary()) return;
            var tag = encodeProperty(property, registries);
            if (tag != null) propertiesTag.put(key, tag);
        });

        var tag = new CompoundTag();
        tag.put("properties", propertiesTag);
        return tag;
    }

    @SuppressWarnings("unchecked")
    private static <P extends DeathInfoProperty> CompoundTag encodeProperty(P property, HolderLookup.Provider registries) {
        try {
            var type = (DeathInfoPropertyType<P>) property.getType();
            var tag = new CompoundTag();
            tag.putString("type", type.getId().toString());
            var fields = type.encode(property, registries);
            for (var key : fields.getAllKeys()) tag.put(key, Objects.requireNonNull(fields.get(key)));
            return tag;
        } catch (RuntimeException e) {
            DeathsHelperLd.LOGGER.error("Failed to encode death property {}", property.getType().getId(), e);
            return null;
        }
    }

    public static DeathInfo decode(CompoundTag tag, HolderLookup.Provider registries) {
        return decode(tag, registries, false);
    }

    /**
     * Never throws: a property whose type is unknown (its mod was removed) or whose data does not parse is
     * kept verbatim as a {@link MissingDeathInfoProperty}, so saving the log again loses nothing.
     */
    public static DeathInfo decode(CompoundTag tag, HolderLookup.Provider registries, boolean partial) {
        var properties = new LinkedHashMap<String, DeathInfoProperty>();
        var propertiesTag = tag.getCompound("properties");

        for (var key : propertiesTag.getAllKeys().stream().sorted(KEY_COMPARATOR).toList()) {
            if (propertiesTag.getTagType(key) != Tag.TAG_COMPOUND) continue;
            var propertyTag = propertiesTag.getCompound(key);
            var typeId = ResourceLocation.tryParse(propertyTag.getString("type"));
            var type = typeId == null ? null : DeathInfoPropertyTypes.get(typeId);

            if (type == null) {
                properties.put(key, new MissingDeathInfoProperty(typeId, propertyTag));
                continue;
            }

            try {
                var fields = propertyTag.copy();
                fields.remove("type");
                properties.put(key, type.decode(fields, registries));
            } catch (RuntimeException e) {
                DeathsHelperLd.LOGGER.warn("Could not read death property '{}' ({}), keeping it as is: {}", key, typeId, e.getMessage());
                properties.put(key, new MissingDeathInfoProperty(typeId, propertyTag));
            }
        }

        return new DeathInfo(properties, partial);
    }

    /**
     * A copy that shares nothing mutable with this one: round-trips through NBT, re-resolving
     * registry references against {@code to} (the client's and the integrated server's registries differ).
     */
    public DeathInfo copy(HolderLookup.Provider from, HolderLookup.Provider to) {
        return decode(encode(from), to, partial);
    }

    // -- data

    /** @return how many stacks had no place and were dropped at the player instead */
    public int restore(ServerPlayer player) {
        int dropped = 0;
        for (var property : properties.values()) {
            if (property instanceof RestorableDeathInfoProperty restorable) dropped += restorable.restore(player);
        }
        return dropped;
    }

    /** Like {@link #restore}, but on top of what the player has now, without what they {@code kept} at the death. */
    public int add(ServerPlayer player, StackPool kept) {
        int dropped = 0;
        for (var property : properties.values()) {
            if (property instanceof RestorableDeathInfoProperty restorable) dropped += restorable.add(player, kept);
        }
        return dropped;
    }

    /** Who restored this entry and when ("2026-12-20 18:04:11 by Steve"; earlier restores follow after "; "), if anyone did. */
    public Optional<String> restoredMarker() {
        return getProperty(RESTORED_KEY).map(DeathInfoProperty::toSearchableString).filter(marker -> !marker.isBlank());
    }

    /** True for a pre-restore snapshot rather than a death. */
    public boolean isSnapshot() {
        return getProperty(SNAPSHOT_KEY).isPresent();
    }

    /** The stacks that could not be saved with this entry, if any (audit L4). */
    public Optional<String> incompleteMarker() {
        return getProperty(INCOMPLETE_KEY).map(DeathInfoProperty::toSearchableString).filter(marker -> !marker.isBlank());
    }

    public boolean isRestored() {
        return restoredMarker().isPresent();
    }

    /** Records a restore; a forced repeat keeps the earlier ones after the newest. */
    public void markRestored(String by, String at) {
        var marker = at + " by " + by;
        var previous = restoredMarker();
        setProperty(RESTORED_KEY, new StringProperty("deathshelper_ld.property.restored", previous.map(p -> marker + "; " + p).orElse(marker)));
    }

    public void setProperty(String property, DeathInfoProperty value) {
        this.properties.put(property, value);
    }

    public Optional<DeathInfoProperty> getProperty(String property) {
        return Optional.ofNullable(properties.get(property));
    }

    public SequencedMap<String, DeathInfoProperty> properties() {
        return Collections.unmodifiableSequencedMap(properties);
    }

    /**
     * Identifies an entry across the network (time, message, position), so requests by index can be checked
     * against the entry the requester actually saw.
     */
    public int fingerprint() {
        return Objects.hash(searchable(TIME_OF_DEATH_KEY), searchable(DEATH_MESSAGE_KEY), searchable(COORDINATES_KEY), searchable(DIMENSION_KEY));
    }

    private String searchable(String key) {
        return getProperty(key).map(DeathInfoProperty::toSearchableString).orElse("");
    }

    /** True for summaries sent by a server: the bulky properties (inventory, ...) still have to be fetched. */
    public boolean isPartial() {
        return partial;
    }

    // -- display

    public Component getListName() {
        DeathInfoProperty property = getProperty(TIME_OF_DEATH_KEY).orElse(null);
        return property == null ? DeathsHelperText.translatable("deathshelper_ld.info.time_missing") : property.formatted();
    }

    public Component getTitle() {
        DeathInfoProperty property = getProperty(DEATH_MESSAGE_KEY).orElse(null);
        if (property == null || property.toSearchableString().isBlank()) {
            return DeathsHelperText.translatable("deathshelper_ld.info.death_message_missing");
        }
        return property.formatted();
    }

    public List<Component> getLeftColumnText() {
        final var texts = new ArrayList<Component>();
        iterateDisplayProperties(property -> texts.add(property.getName()));
        return texts;
    }

    public List<Component> getRightColumnText() {
        final var texts = new ArrayList<Component>();
        iterateDisplayProperties(property -> texts.add(property.formatted()));
        return texts;
    }

    public String createSearchString() {
        final StringBuilder builder = new StringBuilder();
        properties.forEach((s, property) -> builder.append(property.toSearchableString()).append('\n'));
        return builder.toString().toLowerCase(Locale.ROOT);
    }

    private void iterateDisplayProperties(Consumer<DeathInfoProperty> callback) {
        properties.forEach((s, property) -> {
            if (!property.getType().displayedInInfoView()) return;

            callback.accept(property);
        });
    }

    public NonNullList<ItemStack> getPlayerArmor() {
        return getProperty(INVENTORY_KEY).orElse(null) instanceof InventoryProperty inventory
                ? inventory.getPlayerArmor()
                : NonNullList.create();
    }

    public NonNullList<ItemStack> getPlayerItems() {
        return getProperty(INVENTORY_KEY).orElse(null) instanceof InventoryProperty inventory
                ? inventory.getPlayerItems()
                : NonNullList.create();
    }
}
