package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import net.minecraft.core.RegistryAccess;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.junit.jupiter.api.Assertions.*;

/** Audit M2 (off-thread loading, bounded cache) and M3 (soft delete) of the server log. */
class ServerDeathLogStorageTest {

    /** Stands in for the server thread: tasks run only when the test drains it. */
    private static final class MainThread implements java.util.concurrent.Executor {
        final ConcurrentLinkedQueue<Runnable> tasks = new ConcurrentLinkedQueue<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        void drain() {
            BaseDeathLogStorage.flush();
            Runnable task;
            while ((task = tasks.poll()) != null) task.run();
        }
    }

    private static DeathInfo death(String time) {
        var info = new DeathInfo();
        info.setProperty(DeathInfo.TIME_OF_DEATH_KEY, new StringProperty("deathshelper_ld.property.time_of_death", time));
        return info;
    }

    private static int entriesIn(Path file) throws Exception {
        return NbtIo.read(file).getList("Deaths", Tag.TAG_COMPOUND).size();
    }

    @Test
    void loadsOnTheIoThreadAndAnswersEveryoneWaiting(@TempDir Path dir) {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var writer = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        writer.add(profile, death("a"));
        writer.add(profile, death("b"));

        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        var answers = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, answers::add);
        storage.withDeathInfoList(profile, answers::add);
        assertTrue(answers.isEmpty(), "nothing is read on the calling thread");

        main.drain();
        assertEquals(2, answers.size());
        assertSame(answers.get(0), answers.get(1));
        assertEquals(2, answers.get(0).size());

        // in memory now: answered right away
        var again = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, again::add);
        assertEquals(1, again.size());
    }

    @Test
    void aDeathRecordedWhileLoadingIsNotLost(@TempDir Path dir) throws Exception {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.add(profile, death("old"));
        main.drain();

        var answer = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, answer::add);
        storage.add(profile, death("new")); // the load is queued but has not run
        main.drain();

        assertEquals(2, answer.get(0).size());
        assertEquals(2, entriesIn(storage.file(profile)));
    }

    @Test
    void deleteKeepsTheEntryInTheDeletedLog(@TempDir Path dir) throws Exception {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.add(profile, death("a"));
        storage.add(profile, death("b"));
        var list = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, list::add);
        main.drain();

        storage.delete(list.get(0).get(0), profile, "Admin");
        main.drain();

        assertEquals(1, list.get(0).size());
        assertEquals(1, entriesIn(storage.file(profile)));
        var deleted = storage.deletedFile(profile);
        assertTrue(Files.exists(deleted));
        var kept = NbtIo.read(deleted).getList("Deaths", Tag.TAG_COMPOUND).getCompound(0).getCompound("properties");
        assertEquals("a", kept.getCompound(DeathInfo.TIME_OF_DEATH_KEY).getString("data"));
        assertTrue(kept.getCompound(DeathInfo.DELETED_KEY).getString("data").endsWith(" by Admin"));
        // the deleted log is not mistaken for a player's log
        BaseDeathLogStorage.flush();
        assertEquals(java.util.Set.of(profile), new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, Runnable::run).knownProfiles());
    }

    @Test
    void markRestoredIsSaved(@TempDir Path dir) {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.add(profile, death("a"));
        var list = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, list::add);
        main.drain();

        storage.markRestored(list.get(0).get(0), profile, "Admin");
        main.drain();

        var reread = new ArrayList<List<DeathInfo>>();
        new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main).withDeathInfoList(profile, reread::add);
        main.drain();
        assertTrue(reread.get(0).get(0).isRestored());
    }

    @Test
    void onlyTheMostRecentlyUsedLogsStayInMemory(@TempDir Path dir) {
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        var first = UUID.randomUUID();
        storage.withDeathInfoList(first, infos -> {});
        main.drain();
        for (int i = 0; i < ServerDeathLogStorage.MAX_CACHED; i++) {
            storage.withDeathInfoList(UUID.randomUUID(), infos -> {});
            main.drain();
        }

        var answered = new boolean[1];
        storage.withDeathInfoList(first, infos -> answered[0] = true);
        assertFalse(answered[0], "the oldest log was dropped and is read again");
        main.drain();
        assertTrue(answered[0]);
    }

    @Test
    void anUnreadableLogIsNeverWritten(@TempDir Path dir) throws Exception {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        Files.write(storage.file(profile), new byte[]{10, 0, 0, 1, 2, 3});
        var before = Files.readAllBytes(storage.file(profile));

        var list = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, list::add);
        main.drain();
        assertTrue(list.get(0).isEmpty());

        storage.add(profile, death("new"));
        main.drain();
        assertArrayEquals(before, Files.readAllBytes(storage.file(profile)));
    }

    @Test
    void closeDropsLoadsInFlight(@TempDir Path dir) {
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        var answered = new boolean[1];
        storage.withDeathInfoList(UUID.randomUUID(), infos -> answered[0] = true);
        storage.close();
        main.drain();
        assertFalse(answered[0]);
    }

    @Test
    void latestSkipsSnapshots() {
        var snapshot = death("s");
        snapshot.setProperty(DeathInfo.SNAPSHOT_KEY, new StringProperty("deathshelper_ld.property.snapshot", "x"));
        assertEquals(1, DeathsHelperLdServer.latestDeath(List.of(death("a"), death("b"), snapshot)));
        assertEquals(-1, DeathsHelperLdServer.latestDeath(List.of(snapshot)));
        assertEquals(-1, DeathsHelperLdServer.latestDeath(List.of()));
    }

    private static final java.time.LocalDateTime CUTOFF = java.time.LocalDateTime.of(2026, 12, 22, 12, 0);

    @Test
    void oldDeathsAreDeletedForGood(@TempDir Path dir) throws Exception {
        var cached = UUID.randomUUID();
        var onDisk = UUID.randomUUID();
        var allOld = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        for (var profile : List.of(cached, onDisk)) {
            for (var time : List.of("2026-12-22 11:59:59", "2026-12-22 12:00:00", "no time", "2027-01-01 00:00:00")) storage.add(profile, death(time));
        }
        storage.add(allOld, death("2026-12-01 00:00:00"));
        var list = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(cached, list::add);
        main.drain();
        assertEquals(4, list.get(0).size());

        storage.deleteBefore(CUTOFF);
        assertEquals(3, list.get(0).size(), "in memory right away");
        main.drain();
        assertEquals(3, entriesIn(storage.file(cached)));
        assertEquals(3, entriesIn(storage.file(onDisk)));
        assertFalse(Files.exists(storage.file(allOld)));
        assertFalse(storage.hasLog(allOld));
        assertTrue(storage.hasLog(onDisk));
    }

    /** The log is read before the cleanup reaches the file, and handed out after it. */
    @Test
    void aLogReadDuringTheCleanupHasNoOldDeaths(@TempDir Path dir) throws Exception {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.add(profile, death("2026-12-01 00:00:00"));
        storage.add(profile, death("2026-12-24 00:00:00"));
        var list = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, list::add);
        storage.deleteBefore(CUTOFF);
        main.drain();
        assertEquals(1, list.get(0).size());
        assertEquals(1, entriesIn(storage.file(profile)));
    }

    @Test
    void aDeathDuringTheCleanupKeepsThePlayerKnown(@TempDir Path dir) throws Exception {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.add(profile, death("2026-12-01 00:00:00"));
        storage.deleteBefore(CUTOFF);
        storage.add(profile, death("2026-12-24 00:00:00"));
        main.drain();
        assertTrue(storage.hasLog(profile));
        assertEquals(1, entriesIn(storage.file(profile)));
    }

    @Test
    void deletedEntriesCountFromTheirDeletion(@TempDir Path dir) throws Exception {
        var profile = UUID.randomUUID();
        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.add(profile, death("2026-12-01 00:00:00"));
        var list = new ArrayList<List<DeathInfo>>();
        storage.withDeathInfoList(profile, list::add);
        main.drain();
        storage.delete(list.get(0).get(0), profile, "Admin"); // now
        storage.deleteBefore(CUTOFF);
        main.drain();
        assertEquals(1, entriesIn(storage.deletedFile(profile)));

        storage.deleteBefore(java.time.LocalDateTime.now().plusMinutes(1));
        main.drain();
        assertFalse(Files.exists(storage.deletedFile(profile)));
    }

    @Test
    void filesThatCantBeReadAreNotTouched(@TempDir Path dir) throws Exception {
        var broken = UUID.randomUUID();
        var newer = UUID.randomUUID();
        Files.writeString(dir.resolve(broken + ".dat"), "not nbt");
        var root = new net.minecraft.nbt.CompoundTag();
        root.putInt("FormatRevision", 99);
        NbtIo.write(root, dir.resolve(newer + ".dat"));
        var before = Files.readAllBytes(dir.resolve(newer + ".dat"));

        var main = new MainThread();
        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, main);
        storage.deleteBefore(CUTOFF);
        main.drain();
        assertEquals("not nbt", Files.readString(storage.file(broken)));
        assertArrayEquals(before, Files.readAllBytes(storage.file(newer)));
    }

    @Test
    void theConfigDefaultsToTwoDaysAndABrokenOneDeletesNothing(@TempDir Path dir) throws Exception {
        var file = dir.resolve("config").resolve(ServerConfig.FILE);
        assertEquals(2, ServerConfig.load(file).keepDays());
        assertTrue(Files.readString(file).contains("\"delete_deaths_after_days\": 2"));
        assertEquals(2, ServerConfig.load(file).keepDays());

        for (var text : List.of("{\"delete_deaths_after_days\": 0}", "{\"delete_deaths_after_days\": -1}", "{\"delete_deaths_after_days\": 1.5}",
                "{\"delete_deaths_after_days\": \"soon\"}", "{\"delete_deaths_after_days\": null}", "{delete", "", "[]")) {
            Files.writeString(file, text);
            assertEquals(0, ServerConfig.load(file).keepDays(), text);
            assertEquals(text, Files.readString(file), "left as it is");
        }
        Files.writeString(file, "{\"delete_deaths_after_days\": 14}");
        assertEquals(14, ServerConfig.load(file).keepDays());
    }
}
