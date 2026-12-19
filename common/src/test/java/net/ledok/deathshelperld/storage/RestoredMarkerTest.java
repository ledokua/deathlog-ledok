package net.ledok.deathshelperld.storage;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.GameTimeProperty;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.minecraft.core.RegistryAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Audit H1: a restored entry must stay marked, so the server can refuse to duplicate it again. */
class RestoredMarkerTest {

    private static final class TestStorage extends BaseDeathLogStorage {
        TestStorage() {
            super(RegistryAccess.EMPTY);
        }
    }

    private static DeathInfo death() {
        var info = new DeathInfo();
        info.setProperty(DeathInfo.TIME_OF_DEATH_KEY, new StringProperty("deathshelper_ld.property.time_of_death", "2026-12-20 10:00:00"));
        info.setProperty(DeathInfo.DEATH_MESSAGE_KEY, new StringProperty("deathshelper_ld.property.death_message", "Steve fell"));
        return info;
    }

    @Test
    void newDeathIsNotRestored() {
        assertFalse(death().isRestored());
        assertTrue(death().restoredMarker().isEmpty());
    }

    @Test
    void markingKeepsTheFingerprint() {
        // GUI requests are checked against the fingerprint the client saw before the restore
        var info = death();
        int before = info.fingerprint();
        info.markRestored("Admin", "2026-12-20 11:00:00");
        assertTrue(info.isRestored());
        assertEquals("2026-12-20 11:00:00 by Admin", info.restoredMarker().orElseThrow());
        assertEquals(before, info.fingerprint());
    }

    @Test
    void forcedRepeatKeepsEarlierRestores() {
        var info = death();
        info.markRestored("Admin", "2026-12-20 11:00:00");
        info.markRestored("Mod", "2026-12-20 12:00:00");
        assertEquals("2026-12-20 12:00:00 by Mod; 2026-12-20 11:00:00 by Admin", info.restoredMarker().orElseThrow());
    }

    @Test
    void markerSurvivesEncodingAndSummaries() {
        var info = death();
        info.markRestored("Admin", "2026-12-20 11:00:00");
        var registries = RegistryAccess.EMPTY;

        assertTrue(DeathInfo.decode(info.encode(registries), registries).isRestored());
        // the GUI only gets summaries, and must still see the marker
        assertTrue(DeathInfo.decode(info.encode(registries, true), registries, true).isRestored());
        assertTrue(info.copy(registries, registries).isRestored());
    }

    @Test
    void markerSurvivesSaveAndLoad(@TempDir Path dir) {
        var file = dir.resolve("deaths.dat");
        var marked = death();
        marked.markRestored("Admin", "2026-12-20 11:00:00");
        var storage = new TestStorage();
        storage.save(file, List.of(death(), marked));
        BaseDeathLogStorage.flush();

        var loaded = new TestStorage().load(file);
        assertNotNull(loaded);
        assertEquals(2, loaded.size());
        assertFalse(loaded.get(0).isRestored());
        assertEquals("2026-12-20 11:00:00 by Admin", loaded.get(1).restoredMarker().orElseThrow());
    }

    @Test
    void gameTimeRoundTripsAndStaysOutOfSummariesAndFingerprint() {
        var info = death();
        int before = info.fingerprint();
        info.setProperty(DeathInfo.GAME_TIME_KEY, new GameTimeProperty(123_456_789L));
        assertEquals(before, info.fingerprint());
        var registries = RegistryAccess.EMPTY;

        var decoded = DeathInfo.decode(info.encode(registries), registries);
        assertEquals(123_456_789L, ((GameTimeProperty) decoded.getProperty(DeathInfo.GAME_TIME_KEY).orElseThrow()).ticks());
        assertTrue(DeathInfo.decode(info.encode(registries, true), registries, true).getProperty(DeathInfo.GAME_TIME_KEY).isEmpty());
    }
}
