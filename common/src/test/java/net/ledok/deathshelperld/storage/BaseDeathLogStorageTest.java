package net.ledok.deathshelperld.storage;

import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtIo;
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
