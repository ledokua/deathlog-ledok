package net.ledok.deathshelperld.death_info.properties;

import net.minecraft.ChatFormatting;
import net.ledok.deathshelperld.DeathsHelperText;
import net.ledok.deathshelperld.DeathsHelperLd;
import net.ledok.deathshelperld.death_info.DeathInfoPropertyType;
import net.ledok.deathshelperld.death_info.RestorableDeathInfoProperty;
import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public class ScoreProperty implements RestorableDeathInfoProperty {

    private static final MapCodec<ScoreProperty> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.INT.fieldOf("score").forGetter(s -> s.score),
            Codec.INT.fieldOf("levels").forGetter(s -> s.levels),
            Codec.FLOAT.fieldOf("progress").forGetter(s -> s.progress),
            Codec.INT.fieldOf("xp").forGetter(s -> s.xp)
    ).apply(instance, ScoreProperty::new));

    private final int score;
    private final int levels;
    private final float progress;

    private final int xp;

    public ScoreProperty(int score, int level, float progress, int xp) {
        this.score = score;
        this.levels = level;
        this.progress = progress;
        this.xp = xp;
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return DeathsHelperText.translatable(
                "deathshelper_ld.property.score.value",
                Component.literal(String.valueOf(score)).withStyle(ChatFormatting.WHITE), levels, xp
        ).withStyle(ChatFormatting.GRAY);
    }

    @Override
    public String toSearchableString() {
        return xp + " " + levels;
    }

    @Override
    public int restore(ServerPlayer player) {
        // setExperienceLevels resyncs the bar; total experience is what vanilla's score is computed from
        player.experienceProgress = progress;
        player.totalExperience = xp;
        player.setScore(score);
        player.setExperienceLevels(levels);
        return 0;
    }

    public static class Type extends DeathInfoPropertyType.Codec<ScoreProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathshelper_ld.property.score", DeathsHelperLd.id("score"));
        }

        @Override
        public boolean displayedInInfoView() {
            return true;
        }

        @Override
        protected MapCodec<ScoreProperty> codec() {
            return CODEC;
        }
    }
}
