package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.ExtraItemsProperty;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** A backpack of a thousand stacks can pass the packet limit: the screen then gets fewer stacks, not nothing. */
class PacketFitTest {

    private static CompoundTag entry(int extraStacks, int itemBytes) {
        var extra = new ListTag();
        for (int i = 0; i < extraStacks; i++) {
            var stack = new CompoundTag();
            stack.putString("id", "minecraft:stone");
            stack.putString("data", "x".repeat(itemBytes));
            extra.add(stack);
        }
        var inventory = new CompoundTag();
        inventory.put("items", new ListTag());
        var properties = new CompoundTag();
        if (extraStacks > 0) {
            var property = new CompoundTag();
            property.put(ExtraItemsProperty.ITEMS_TAG, extra);
            properties.put(ExtraItemsProperty.KEY, property);
        }
        properties.put(DeathInfo.INVENTORY_KEY, inventory);
        properties.putString("other", "y".repeat(500));
        var entry = new CompoundTag();
        entry.put("properties", properties);
        return entry;
    }

    private static int size(CompoundTag tag) throws Exception {
        var bytes = new ByteArrayOutputStream();
        NbtIo.write(tag, new DataOutputStream(bytes));
        return bytes.size();
    }

    @Test
    void smallEntriesAreSentUnchanged() {
        var entry = entry(20, 100);
        assertTrue(DeathsHelperLdServer.fitIntoPacket(entry, 960 * 1024));
        assertEquals(entry(20, 100), entry);
    }

    @Test
    void extraStacksAreLeftOutAndCounted() throws Exception {
        var entry = entry(1000, 2000);
        int max = 960 * 1024;
        assertTrue(DeathsHelperLdServer.fitIntoPacket(entry, max));

        int size = size(entry);
        assertTrue(size <= max && size > max - 2100, "as many as fit: " + size);
        var property = entry.getCompound("properties").getCompound(ExtraItemsProperty.KEY);
        int left = property.getList(ExtraItemsProperty.ITEMS_TAG, Tag.TAG_COMPOUND).size();
        assertTrue(left > 0);
        assertEquals(1000, left + property.getInt(ExtraItemsProperty.OMITTED_TAG));
    }

    @Test
    void tooLargeWithoutExtraStacksIsRefused() {
        assertFalse(DeathsHelperLdServer.fitIntoPacket(entry(0, 0), 400));
        assertFalse(DeathsHelperLdServer.fitIntoPacket(entry(5, 100), 400));
    }
}
