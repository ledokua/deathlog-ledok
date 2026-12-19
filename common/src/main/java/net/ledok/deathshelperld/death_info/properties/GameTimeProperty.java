package net.ledok.deathshelperld.death_info.properties;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.minecraft.network.chat.Component;

/**
 * The world's game time (ticks) at the death. Not shown: it identifies the grave Graves_LD made in the same tick, so a
 * restore can deal with it.
 */
public class GameTimeProperty implements DeathInfoProperty {

    private static final MapCodec<GameTimeProperty> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.LONG.fieldOf("ticks").forGetter(GameTimeProperty::ticks)
    ).apply(instance, GameTimeProperty::new));

    private final long ticks;

    public GameTimeProperty(long ticks) {
        this.ticks = ticks;
    }

    public long ticks() {
        return ticks;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return Component.literal(String.valueOf(ticks));
    }

    @Override
    public String toSearchableString() {
        return "";
    }

    @Override
    public Component getName() {
        return DeathInfoPropertyType.decorateName(DeathsHelperText.translatable("deathshelper_ld.property.game_time"));
    }

    public static class Type extends DeathInfoPropertyType.Codec<GameTimeProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.game_time", DeathsHelperLd.id("game_time"));
        }

        @Override
        public boolean displayedInInfoView() {
            return false;
        }

        @Override
        public boolean includedInSummary() {
            return false;
        }

        @Override
        protected MapCodec<GameTimeProperty> codec() {
            return CODEC;
        }
    }
}
