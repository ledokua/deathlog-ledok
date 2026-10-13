package net.ledok.deathshelperld.death_info.properties;

import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoProperty;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.chat.Component;

public class StringProperty implements DeathInfoProperty {

    private static final MapCodec<StringProperty> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.STRING.fieldOf("translation_key").forGetter(s -> s.translationKey),
            Codec.STRING.fieldOf("data").forGetter(s -> s.data)
    ).apply(instance, StringProperty::new));

    private final String translationKey;
    private final String data;

    public StringProperty(String translationKey, String data) {
        this.translationKey = translationKey;
        this.data = data;
    }

    public String data() {
        return data;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return Component.literal(data);
    }

    @Override
    public String toSearchableString() {
        return data;
    }

    @Override
    public Component getName() {
        return DeathInfoPropertyType.decorateName(DeathsHelperText.translatable(translationKey));
    }

    public static class Type extends DeathInfoPropertyType.Codec<StringProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.string", DeathsHelperLd.id("string"));
        }

        @Override
        public boolean displayedInInfoView() {
            return true;
        }

        @Override
        protected MapCodec<StringProperty> codec() {
            return CODEC;
        }
    }
}
