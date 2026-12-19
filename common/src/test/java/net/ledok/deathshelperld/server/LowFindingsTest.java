package net.ledok.deathshelperld.server;

import net.ledok.deathshelperld.death_info.DeathInfo;
import net.ledok.deathshelperld.death_info.properties.StringProperty;
import net.ledok.deathshelperld.storage.BaseDeathLogStorage;
import net.minecraft.core.RegistryAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

/** Audit L2 (request limits, no cache for unknown players), L3 (entry ids) and L5 (paging, known players). */
class LowFindingsTest {

    private static DeathInfo death(String time) {
        var info = new DeathInfo();
        info.setProperty(DeathInfo.TIME_OF_DEATH_KEY, new StringProperty("deathshelper_ld.property.time_of_death", time));
        return info;
    }

    @Test
    void limiterAllowsABurstThenRefills() {
        var now = new AtomicLong();
        var limiter = new RequestLimiter(now::get);
        var player = UUID.randomUUID();
        for (int i = 0; i < RequestLimiter.BURST; i++) assertTrue(limiter.tryAcquire(player), "request " + i);
        assertFalse(limiter.tryAcquire(player));
        assertTrue(limiter.tryAcquire(UUID.randomUUID()), "other players have their own allowance");

        now.addAndGet(1_000_000_000L / RequestLimiter.PER_SECOND);
        assertTrue(limiter.tryAcquire(player));
        assertFalse(limiter.tryAcquire(player));

        now.addAndGet(60_000_000_000L);
        for (int i = 0; i < RequestLimiter.BURST; i++) assertTrue(limiter.tryAcquire(player));
        assertFalse(limiter.tryAcquire(player), "never more than the burst");
    }

    @Test
    void refusalsAreLoggedOnceAMinute() {
        var now = new AtomicLong(5);
        var limiter = new RequestLimiter(now::get);
        var player = UUID.randomUUID();
        assertTrue(limiter.shouldLog(player));
        assertFalse(limiter.shouldLog(player));
        now.addAndGet(RequestLimiter.LOG_INTERVAL_NANOS - 1);
        assertFalse(limiter.shouldLog(player));
        now.addAndGet(1);
        assertTrue(limiter.shouldLog(player));
    }

    @Test
    void idsRoundTripAndDifferBetweenEntries() {
        var a = death("2026-12-19 10:00:00");
        var b = death("2026-12-19 10:00:01");
        assertEquals(8, DeathsHelperLdServer.idOf(a).length());
        assertEquals(a.fingerprint(), DeathsHelperLdServer.parseId(DeathsHelperLdServer.idOf(a)));
        assertNotEquals(DeathsHelperLdServer.idOf(a), DeathsHelperLdServer.idOf(b));
        // a negative fingerprint still parses back
        assertEquals(-1, DeathsHelperLdServer.parseId("ffffffff"));
        assertThrows(NumberFormatException.class, () -> DeathsHelperLdServer.parseId("force!"));
    }

    @Test
    void pagesShowTheNewestFirst() {
        int size = DeathsHelperLdServer.LIST_PAGE_SIZE;
        assertEquals(new DeathsHelperLdServer.Page(1, 1, 0, 0), DeathsHelperLdServer.Page.of(0, 1));
        assertEquals(new DeathsHelperLdServer.Page(1, 1, 0, 3), DeathsHelperLdServer.Page.of(3, 1));
        assertEquals(new DeathsHelperLdServer.Page(1, 3, 2 * size + 2 - size, 2 * size + 2), DeathsHelperLdServer.Page.of(2 * size + 2, 1));
        assertEquals(new DeathsHelperLdServer.Page(3, 3, 0, 2), DeathsHelperLdServer.Page.of(2 * size + 2, 3));
        assertEquals(new DeathsHelperLdServer.Page(3, 3, 0, 2), DeathsHelperLdServer.Page.of(2 * size + 2, 99), "past the end: the last page");
        assertEquals(new DeathsHelperLdServer.Page(1, 1, 0, size), DeathsHelperLdServer.Page.of(size, 2));
    }

    @Test
    void knownPlayersComeFromTheFolderAndNewDeaths(@TempDir Path dir) {
        var old = UUID.randomUUID();
        var writer = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, Runnable::run);
        writer.add(old, death("a"));
        BaseDeathLogStorage.flush();

        var storage = new ServerDeathLogStorage(RegistryAccess.EMPTY, dir, Runnable::run);
        assertTrue(storage.knownProfiles().contains(old), "listed once at start");
        assertTrue(storage.hasLog(old));

        var stranger = UUID.randomUUID();
        assertFalse(storage.hasLog(stranger), "a made-up UUID loads nothing");

        var fresh = UUID.randomUUID();
        storage.add(fresh, death("b"));
        assertTrue(storage.hasLog(fresh));
        assertTrue(storage.knownProfiles().contains(fresh), "no new folder listing needed");
    }
}
