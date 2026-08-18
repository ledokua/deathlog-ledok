package com.glisco.deathlog.death_info.properties;

import com.glisco.deathlog.client.DeathInfo;
import com.glisco.deathlog.death_info.DeathInfoPropertyType;
import com.glisco.deathlog.death_info.RestorableDeathInfoProperty;
import dev.emi.trinkets.api.TrinketsApi;
import io.wispforest.endec.StructEndec;
import io.wispforest.endec.impl.StructEndecBuilder;
import io.wispforest.owo.serialization.RegistriesAttribute;
import io.wispforest.owo.serialization.format.nbt.NbtEndec;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.ContainerHelper;
import net.minecraft.world.item.ItemStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.core.HolderLookup;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.core.NonNullList;
import org.jetbrains.annotations.Nullable;

public class TrinketComponentProperty implements RestorableDeathInfoProperty {

    public static final StructEndec<TrinketComponentProperty> ENDEC = StructEndecBuilder.of(
            NbtEndec.COMPOUND.xmapWithContext(
                    (ctx, nbt) -> new NbtWithRegistries(nbt, ctx.getAttributeValue(RegistriesAttribute.REGISTRIES).registryManager()),
                    (ctx, nbt) -> nbt.nbt
            ).fieldOf("component_nbt", s -> new NbtWithRegistries(s.componentNbt, null)),
            TrinketComponentProperty::new
    );

    private final CompoundTag componentNbt;
    private final NonNullList<ItemStack> trinkets;

    private TrinketComponentProperty(NbtWithRegistries nbt) {
        this.componentNbt = nbt.nbt;

        this.trinkets = NonNullList.withSize(nbt.nbt.getList("Items", Tag.TAG_COMPOUND).size(), ItemStack.EMPTY);
        ContainerHelper.loadAllItems(nbt.nbt, this.trinkets, nbt.registries);
    }

    @Override
    public DeathInfoPropertyType<?> getType() {
        return Type.INSTANCE;
    }

    @Override
    public Component formatted() {
        return Component.translatable("deathlog.deathinfoproperty.trinket_component.value", trinkets.size());
    }

    @Override
    public String toSearchableString() {
        StringBuilder builder = new StringBuilder();
        trinkets.forEach(stack -> builder.append(stack.getHoverName().getString()));
        return builder.toString();
    }

    @Override
    public void restore(ServerPlayer player) {
        TrinketsApi.getTrinketComponent(player).get().readFromNbt(this.componentNbt, player.registryAccess());
    }

    public static void apply(DeathInfo info, Player player) {
        final var trinketComponent = TrinketsApi.getTrinketComponent(player).get();

        var nbt = new CompoundTag();
        trinketComponent.writeToNbt(nbt, player.registryAccess());

        info.setProperty("trinket_component", new TrinketComponentProperty(new NbtWithRegistries(nbt, player.registryAccess())));
    }

    private record NbtWithRegistries(CompoundTag nbt, @Nullable HolderLookup.Provider registries) {}

    public static class Type extends DeathInfoPropertyType<TrinketComponentProperty> {

        public static final Type INSTANCE = new Type();

        private Type() {
            super("deathlog.deathinfoproperty.trinket_component", ResourceLocation.fromNamespaceAndPath("deathlog", "trinkets"));
        }

        @Override
        public boolean displayedInInfoView() {
            return true;
        }

        @Override
        public StructEndec<TrinketComponentProperty> endec() {
            return TrinketComponentProperty.ENDEC;
        }
    }
}
