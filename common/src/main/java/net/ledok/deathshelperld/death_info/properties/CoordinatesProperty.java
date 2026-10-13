package net.ledok.deathshelperld.death_info.properties;

import net.minecraft.ChatFormatting;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;

public class CoordinatesProperty implements DeathInfoProperty {

    private static final MapCodec<CoordinatesProperty> CODEC = BlockPos.CODEC.fieldOf("coordinates").xmap(CoordinatesProperty::new, CoordinatesProperty::coordinates);

    private final BlockPos coordinates;

    public CoordinatesProperty(BlockPos coordinates) {
        this.coordinates = coordinates;
    }

    public BlockPos coordinates() {
        return coordinates;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return DeathsHelperText.translatable("deathshelper_ld.property.coordinates.value",
                Component.literal(String.valueOf(coordinates.getX())).withStyle(ChatFormatting.RED),
                Component.literal(String.valueOf(coordinates.getY())).withStyle(ChatFormatting.GREEN),
                Component.literal(String.valueOf(coordinates.getZ())).withStyle(ChatFormatting.AQUA));
    }

    @Override
    public String toSearchableString() {
        return coordinates.getX() + " " + coordinates.getY() + " " + coordinates.getZ();
    }

    public static class Type extends DeathInfoPropertyType.Codec<CoordinatesProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.coordinates", DeathsHelperLd.id("coordinates"));
        }

        @Override
        public boolean displayedInInfoView() {
            return true;
        }

        @Override
        protected MapCodec<CoordinatesProperty> codec() {
            return CODEC;
        }
    }
}
