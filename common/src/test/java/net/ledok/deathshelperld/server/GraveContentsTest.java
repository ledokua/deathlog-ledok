package net.ledok.deathshelperld.server;

import net.minecraft.SharedConstants;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** A restore empties the grave: what the grave holds and the entry lacks must be found, and only that. */
class GraveContentsTest {

    private static HolderLookup.Provider registries;

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        registries = RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY);
    }

    @AfterEach
    void reset() {
        GraveLink.useApi(GraveLink.API_CLASS);
    }

    private static ItemStack stack(Item item, int count) {
        return new ItemStack(item, count);
    }

    private static ItemStack named(String name) {
        var stack = new ItemStack(Items.IRON_SWORD);
        stack.set(DataComponents.CUSTOM_NAME, Component.literal(name));
        return stack;
    }

    private static void assertMissing(List<ItemStack> expected, List<ItemStack> grave, List<ItemStack> returned) {
        var missing = GraveContents.missing(grave, returned, registries);
        assertEquals(expected.size(), missing.size(), missing.toString());
        for (int i = 0; i < expected.size(); i++) assertTrue(ItemStack.matches(expected.get(i), missing.get(i)), missing.toString());
    }

    @Test
    void aCompleteEntryLeavesNothing() {
        var items = List.of(stack(Items.STONE, 64), named("a"), stack(Items.STONE, 3), ItemStack.EMPTY);
        assertMissing(List.of(), items.stream().filter(s -> !s.isEmpty()).toList(), items);
        assertMissing(List.of(), List.of(stack(Items.STONE, 5)), List.of(stack(Items.STONE, 5), named("kept on death")));
    }

    @Test
    void onlyWhatTheEntryLacksIsFound() {
        assertMissing(List.of(stack(Items.STONE, 10), named("b")),
                List.of(stack(Items.STONE, 64), stack(Items.STONE, 10), named("a"), named("b")),
                List.of(stack(Items.STONE, 64), named("a")));
        assertMissing(List.of(stack(Items.STONE, 4)), List.of(stack(Items.STONE, 64)), List.of(stack(Items.STONE, 30), stack(Items.STONE, 30)));
    }

    /** The log could not save them (audit L4); handed over in stacks that can be. */
    @Test
    void oversizedStacksAreSplit() {
        assertMissing(List.of(stack(Items.STONE, 64), stack(Items.STONE, 36)), List.of(stack(Items.STONE, 100)), List.of());
    }

    @Test
    void contentsAreReadWithoutKeptItemsAndAsCopies() {
        GraveLink.useApi(FakeGraveApi.class.getName(), FakeGraves.class.getName());
        var inGrave = stack(Items.STONE, 5);
        FakeGraves.INSTANCE.items = List.of(new FakeGraves.Item(inGrave, FakeGraves.Rule.PUT_IN_GRAVE),
                new FakeGraves.Item(named("soulbound"), FakeGraves.Rule.KEEP), new FakeGraves.Item(ItemStack.EMPTY, FakeGraves.Rule.PUT_IN_GRAVE));
        FakeGraves.INSTANCE.otherSlots = List.of(named("ring"));

        var contents = GraveLink.contents(null, UUID.randomUUID());
        assertNotNull(contents);
        assertEquals(2, contents.size());
        inGrave.setCount(0); // what emptying the grave may do to it
        assertEquals(5, contents.get(0).getCount());
        assertTrue(ItemStack.matches(named("ring"), contents.get(1)));
    }

    /** Up to Graves_LD 1.0.6 its record of them changes while the player uses them. */
    @Test
    void keptItemsAreUnknownWithoutTheApiMethod() {
        GraveLink.useApi(FakeGraveApi.class.getName(), FakeGraves.class.getName());
        FakeGraves.INSTANCE.items = List.of(new FakeGraves.Item(named("soulbound"), FakeGraves.Rule.KEEP));
        FakeGraves.INSTANCE.otherSlots = List.of();
        assertNull(GraveLink.kept(null, UUID.randomUUID()));
    }

    @Test
    void theApiMethodsArePreferred() {
        GraveLink.useApi(NewerGraveApi.class.getName(), "not.read");
        NewerGraveApi.inGrave = List.of(stack(Items.STONE, 3));
        assertEquals(3, GraveLink.contents(null, UUID.randomUUID()).get(0).getCount());
        assertTrue(ItemStack.matches(named("soulbound"), GraveLink.kept(null, UUID.randomUUID()).get(0)));
    }

    /** The API says null for a grave without items as well as for an unknown one. */
    @Test
    void aGraveWithoutItemsIsNotUnreadable() {
        NewerGraveApi.inGrave = null;
        FakeGraves.INSTANCE.items = List.of();
        FakeGraves.INSTANCE.otherSlots = List.of();
        GraveLink.useApi(NewerGraveApi.class.getName(), FakeGraves.class.getName());
        assertEquals(List.of(), GraveLink.contents(null, UUID.randomUUID()));
        GraveLink.useApi(NewerGraveApi.class.getName(), "does.not.Exist");
        assertNull(GraveLink.contents(null, UUID.randomUUID()));
    }

    /** Graves_LD 1.0.7's GraveRestoreApi. */
    public static final class NewerGraveApi {
        static List<ItemStack> inGrave;

        public static List<ItemStack> graveItems(net.minecraft.server.MinecraftServer server, UUID graveId) {
            return inGrave;
        }

        public static List<ItemStack> keptItems(net.minecraft.server.MinecraftServer server, UUID graveId) {
            return List.of(named("soulbound"));
        }
    }

    @Test
    void unreadableContentsAreNotAnEmptyGrave() {
        GraveLink.useApi(FakeGraveApi.class.getName(), "does.not.Exist");
        assertNull(GraveLink.contents(null, UUID.randomUUID()));
        GraveLink.useApi(FakeGraveApi.class.getName(), String.class.getName());
        assertNull(GraveLink.contents(null, UUID.randomUUID()));
    }
}
