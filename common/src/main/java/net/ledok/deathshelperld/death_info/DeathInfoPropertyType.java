package net.ledok.deathshelperld.death_info;

import net.ledok.deathshelperld.DeathsHelperText;
import com.mojang.serialization.MapCodec;
import net.minecraft.ChatFormatting;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;

/**
 * Describes one kind of {@link DeathInfoProperty}: its id (stored as {@code type} next to the property's own
 * fields), its display name and how it is (de)serialized. Register custom types with
 * {@link DeathInfoPropertyTypes#register}.
 */
public abstract class DeathInfoPropertyType<P extends DeathInfoProperty> {

    private final String translationKey;
    private final ResourceLocation id;

    public DeathInfoPropertyType(String translationKey, ResourceLocation id) {
        this.translationKey = translationKey;
        this.id = id;
    }

    public MutableComponent getName() {
        return DeathsHelperText.translatable(translationKey);
    }

    public static Component decorateName(MutableComponent name) {
        return name.withStyle(ChatFormatting.BLUE);
    }

    public ResourceLocation getId() {
        return id;
    }

    public abstract boolean displayedInInfoView();

    /**
     * Whether the property travels with the summary list the server sends when an operator opens a
     * player's log. Bulky properties (inventories, accessory slots) return false and are fetched when the
     * entry is selected.
     */
    public boolean includedInSummary() {
        return true;
    }

    /** Writes the property's fields (without {@code type}, which the caller adds). */
    public abstract CompoundTag encode(P property, HolderLookup.Provider registries);

    /** Reads what {@link #encode} wrote; throws on malformed data (the entry is then kept verbatim). */
    public abstract P decode(CompoundTag tag, HolderLookup.Provider registries);

    /** A type whose fields are described by a {@link MapCodec}, run over registry-aware NBT ops. */
    public abstract static class Codec<P extends DeathInfoProperty> extends DeathInfoPropertyType<P> {

        protected Codec(String translationKey, ResourceLocation id) {
            super(translationKey, id);
        }

        protected abstract MapCodec<P> codec();

        @Override
        public CompoundTag encode(P property, HolderLookup.Provider registries) {
            var encoded = codec().codec().encodeStart(registries.createSerializationContext(NbtOps.INSTANCE), property).getOrThrow();
            return encoded instanceof CompoundTag compound ? compound : new CompoundTag();
        }

        @Override
        public P decode(CompoundTag tag, HolderLookup.Provider registries) {
            return codec().codec().parse(registries.createSerializationContext(NbtOps.INSTANCE), tag).getOrThrow();
        }
    }
}
