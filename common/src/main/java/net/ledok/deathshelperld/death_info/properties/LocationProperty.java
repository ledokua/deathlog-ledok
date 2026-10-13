package net.ledok.deathshelperld.death_info.properties;

import net.minecraft.ChatFormatting;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.chat.Component;

public class LocationProperty implements DeathInfoProperty {

    private static final MapCodec<LocationProperty> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("location").forGetter(s -> s.location),
            Codec.BOOL.fieldOf("multiplayer").forGetter(s -> s.multiplayer)
    ).apply(instance, LocationProperty::new));

    private final String location;
    private final boolean multiplayer;

    public LocationProperty(String location, boolean multiplayer) {
        this.location = location;
        this.multiplayer = multiplayer;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return DeathsHelperText.translatable(
                "deathshelper_ld.property.location.value",
                Component.literal(location).withStyle(ChatFormatting.WHITE),
                DeathsHelperText.translatable(multiplayer ? "deathshelper_ld.property.location.multiplayer" : "deathshelper_ld.property.location.singleplayer")
        ).withStyle(ChatFormatting.GRAY);
    }

    @Override
    public String toSearchableString() {
        return location;
    }

    public static class Type extends DeathInfoPropertyType.Codec<LocationProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.location", DeathsHelperLd.id("location"));
        }

        @Override
        public boolean displayedInInfoView() {
            return true;
        }

        @Override
        protected MapCodec<LocationProperty> codec() {
            return CODEC;
        }
    }
}
