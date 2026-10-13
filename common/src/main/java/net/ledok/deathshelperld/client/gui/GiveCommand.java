package net.ledok.deathshelperld.client.gui;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.TypedDataComponent;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.NbtOps;
import net.minecraft.world.item.ItemStack;

import java.util.stream.Collectors;
import java.util.stream.Stream;

final class GiveCommand {

    private GiveCommand() {}

    /**
     * {@code /give <player> <item>[<components>] [count]}: the stack's component patch as SNBT, removed
     * default components as {@code !id}.
     */
    static String of(ItemStack stack, String player, HolderLookup.Provider registries) {
        var command = new StringBuilder("/give ").append(player).append(' ')
                .append(BuiltInRegistries.ITEM.getKey(stack.getItem()));

        var ops = registries.createSerializationContext(NbtOps.INSTANCE);
        var components = stack.getComponentsPatch().entrySet().stream().flatMap(entry -> {
            var type = entry.getKey();
            var typeId = BuiltInRegistries.DATA_COMPONENT_TYPE.getKey(type);
            if (typeId == null || type.isTransient()) return Stream.<String>empty();

            var value = entry.getValue();
            if (value.isEmpty()) return Stream.of("!" + typeId);

            return TypedDataComponent.createUnchecked(type, value.get()).encodeValue(ops).result().stream()
                    .map(tag -> typeId + "=" + tag);
        }).collect(Collectors.joining(","));

        if (!components.isEmpty()) command.append('[').append(components).append(']');
        if (stack.getCount() > 1) command.append(' ').append(stack.getCount());
        return command.toString();
    }
}
