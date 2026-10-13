package net.ledok.deathshelperld.death_info.properties;

import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * A property that could not be read — its type belongs to a mod that is not installed, or its data did not
 * parse. The stored tag (including {@code type}) is kept as is and written back unchanged.
 */
public class MissingDeathInfoProperty implements DeathInfoProperty {

    private static final ResourceLocation UNKNOWN = DeathsHelperLd.id("unknown");

    private final Type type;
    private final CompoundTag data;

    public MissingDeathInfoProperty(@Nullable ResourceLocation typeId, CompoundTag data) {
        this.type = new Type(typeId == null ? UNKNOWN : typeId);
        this.data = data;
    }

    public CompoundTag data() {
        return data;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return this.type;
    }

    @Override
    public Component formatted() {
        return Component.empty();
    }

    @Override
    public String toSearchableString() {
        return "";
    }

    public static class Type extends DeathInfoPropertyType<MissingDeathInfoProperty> {

        public Type(ResourceLocation id) {
            super("deathshelper_ld.property.missing", id);
        }

        @Override
        public boolean displayedInInfoView() {
            return false;
        }

        @Override
        public CompoundTag encode(MissingDeathInfoProperty property, HolderLookup.Provider registries) {
            var fields = property.data.copy();
            fields.remove("type");
            return fields;
        }

        /** Never registered, so never asked to decode: DeathInfo builds these from the raw tag itself. */
        @Override
        public MissingDeathInfoProperty decode(CompoundTag tag, HolderLookup.Provider registries) {
            throw new UnsupportedOperationException("placeholder type " + getId());
        }
    }
}
