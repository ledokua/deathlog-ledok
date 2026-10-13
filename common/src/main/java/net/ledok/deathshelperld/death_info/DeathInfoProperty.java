package net.ledok.deathshelperld.death_info;

import net.minecraft.network.chat.Component;

public interface DeathInfoProperty {

    default Component getName() {
        return DeathInfoPropertyType.decorateName(getType().getName());
    }

    DeathInfoPropertyType<?> getType();

    /** The value as shown in the info view and in {@code /deaths list}; only called when the type is displayed. */
    Component formatted();

    /** Text the death list search matches against; never null. */
    String toSearchableString();
}
