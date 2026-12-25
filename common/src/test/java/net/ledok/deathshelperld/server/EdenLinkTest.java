package net.ledok.deathshelperld.server;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The staff log is optional: with Eden_LD each action is one line, and whatever is wrong with it never stops the action. */
class EdenLinkTest {

    /** Eden_LD's EdenModerationApi, as of 1.3.170. */
    public static final class FakeEden {
        static final List<String> lines = new ArrayList<>();
        static boolean broken;

        public static void audit(String modId, MinecraftServer server, ServerPlayer staff, String action, UUID target, String detail) {
            if (broken) throw new IllegalStateException("staff log closed");
            lines.add(modId + ":" + action + " " + target + " " + detail);
        }
    }

    @AfterEach
    void reset() {
        FakeEden.lines.clear();
        FakeEden.broken = false;
        EdenLink.useApi(EdenLink.API_CLASS);
    }

    @Test
    void writesOneLinePerAction() {
        EdenLink.useApi(FakeEden.class.getName());
        var target = UUID.randomUUID();
        EdenLink.audit(null, null, "deaths.view", target, "Steve, entries: 3");
        assertEquals(List.of("deathshelper_ld:deaths.view " + target + " Steve, entries: 3"), FakeEden.lines);
    }

    @Test
    void anAbsentDifferentOrFailingEdenIsNoProblem() {
        for (var api : List.of("does.not.Exist", String.class.getName())) {
            EdenLink.useApi(api);
            assertDoesNotThrow(() -> EdenLink.audit(null, null, "deaths.view", UUID.randomUUID(), ""));
        }
        FakeEden.broken = true;
        EdenLink.useApi(FakeEden.class.getName());
        assertDoesNotThrow(() -> EdenLink.audit(null, null, "deaths.view", UUID.randomUUID(), ""));
    }
}
