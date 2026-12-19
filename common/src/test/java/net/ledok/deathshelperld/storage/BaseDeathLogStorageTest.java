package net.ledok.deathshelperld.storage;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.*;

class BaseDeathLogStorageTest {

    private static final class TestStorage extends BaseDeathLogStorage {
        TestStorage() {
            super(RegistryAccess.EMPTY);
        }
    }

    private static Path writeLog(Path dir, int revision) throws Exception {
        var root = new CompoundTag();
        root.putInt("FormatRevision", revision);
        root.put("Deaths", new ListTag());
        // some padding so a truncation lands inside the compound, past the root tag
        root.putString("padding", "x".repeat(64));
        var file = dir.resolve("deaths.dat");
        NbtIo.write(root, file);
        return file;
    }

    @Test
    void missingFileIsAnEmptyLog(@TempDir Path dir) {
        var list = new TestStorage().load(dir.resolve("nothing.dat"));
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    @Test
    void validFileLoads(@TempDir Path dir) throws Exception {
        var list = new TestStorage().load(writeLog(dir, 1));
        assertNotNull(list);
        assertTrue(list.isEmpty());
    }

    @Test
    void otherRevisionIsRefused(@TempDir Path dir) throws Exception {
        assertNull(new TestStorage().load(writeLog(dir, 99)));
    }

    @Test
    void appendCreatesAMissingLog(@TempDir Path dir) throws Exception {
        var file = dir.resolve("new.dat");
        new TestStorage().append(file, new DeathInfo());
        BaseDeathLogStorage.flush();

        var root = NbtIo.read(file);
        assertEquals(1, root.getInt("FormatRevision"));
        assertEquals(1, root.getList("Deaths", Tag.TAG_COMPOUND).size());
        assertEquals(1, new TestStorage().load(file).size());
    }

    @Test
    void appendAddsAtTheEndAndKeepsTheRest(@TempDir Path dir) throws Exception {
        var file = writeLog(dir, 1);
        var root = NbtIo.read(file);
        var deaths = new ListTag();
        var old = new CompoundTag();
        old.putString("marker", "first");
        deaths.add(old);
        root.put("Deaths", deaths);
        NbtIo.write(root, file);

        var storage = new TestStorage();
        storage.append(file, new DeathInfo());
        storage.append(file, new DeathInfo());
        BaseDeathLogStorage.flush();

        var after = NbtIo.read(file);
        var afterDeaths = after.getList("Deaths", Tag.TAG_COMPOUND);
        assertEquals(3, afterDeaths.size());
        assertEquals("first", afterDeaths.getCompound(0).getString("marker"));
        assertEquals("x".repeat(64), after.getString("padding"));
    }

    @Test
    void appendNeverTouchesAnIncompatibleLog(@TempDir Path dir) throws Exception {
        var file = writeLog(dir, 99);
        var before = Files.readAllBytes(file);
        new TestStorage().append(file, new DeathInfo());
        BaseDeathLogStorage.flush();
        assertArrayEquals(before, Files.readAllBytes(file));
    }

    @Test
    void appendNeverTouchesAnUnreadableLog(@TempDir Path dir) throws Exception {
        var file = writeLog(dir, 1);
        var bytes = Files.readAllBytes(file);
        var damaged = Arrays.copyOf(bytes, bytes.length / 2);
        Files.write(file, damaged);
        new TestStorage().append(file, new DeathInfo());
        BaseDeathLogStorage.flush();
        assertArrayEquals(damaged, Files.readAllBytes(file));
    }

    /** Damage past the root tag surfaces as an unchecked ReportedNbtException in 1.21.1, not an IOException. */
    @Test
    void truncatedFileIsUnreadableNotAnException(@TempDir Path dir) throws Exception {
        var file = writeLog(dir, 1);
        var bytes = Files.readAllBytes(file);
        Files.write(file, Arrays.copyOf(bytes, bytes.length / 2));

        // the premise: vanilla throws unchecked here, which a plain catch (IOException) would let escape
        assertThrows(RuntimeException.class, () -> NbtIo.read(file));
        assertNull(assertDoesNotThrow(() -> new TestStorage().load(file)));
    }
}
