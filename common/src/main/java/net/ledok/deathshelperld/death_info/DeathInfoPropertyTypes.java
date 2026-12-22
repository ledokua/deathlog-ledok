package net.ledok.deathshelperld.death_info;

import net.ledok.deathshelperld.death_info.properties.*;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.LinkedHashMap;
import java.util.Map;

/** The known property types by id. Types of mods that are not installed load as {@link MissingDeathInfoProperty}. */
public final class DeathInfoPropertyTypes {

    private static final Map<ResourceLocation, DeathInfoPropertyType<?>> TYPES = new LinkedHashMap<>();

    public static final DeathInfoPropertyType<?> INVENTORY = register(InventoryProperty.Type.INSTANCE);
    public static final DeathInfoPropertyType<?> EXTRA_ITEMS = register(ExtraItemsProperty.Type.INSTANCE);
    public static final DeathInfoPropertyType<?> COORDINATES = register(CoordinatesProperty.Type.INSTANCE);
    public static final DeathInfoPropertyType<?> LOCATION = register(LocationProperty.Type.INSTANCE);
    public static final DeathInfoPropertyType<?> SCORE = register(ScoreProperty.Type.INSTANCE);
    public static final DeathInfoPropertyType<?> STRING = register(StringProperty.Type.INSTANCE);
    public static final DeathInfoPropertyType<?> GAME_TIME = register(GameTimeProperty.Type.INSTANCE);

    private DeathInfoPropertyTypes() {}

    public static synchronized <T extends DeathInfoPropertyType<?>> T register(T type) {
        var previous = TYPES.putIfAbsent(type.getId(), type);
        if (previous != null && previous != type) {
            throw new IllegalStateException("Duplicate death property type " + type.getId());
        }
        return type;
    }

    public static synchronized @Nullable DeathInfoPropertyType<?> get(ResourceLocation id) {
        return TYPES.get(id);
    }
}
