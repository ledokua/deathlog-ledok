package net.ledok.deathshelperld.server;

import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/** The soft link to Graves_LD (audit H1): works through reflection, and degrades to "unavailable" without it. */
class GraveLinkTest {

    private static final ResourceKey<net.minecraft.world.level.Level> DIM = ResourceKey.create(Registries.DIMENSION, ResourceLocation.withDefaultNamespace("overworld"));
    private static final UUID OWNER = UUID.randomUUID();

    @AfterEach
    void reset() {
        GraveLink.useApi(GraveLink.API_CLASS);
    }

    @Test
    void withoutGravesLdEverythingIsUnavailable() {
        GraveLink.useApi("does.not.Exist");
        assertEquals(GraveLink.State.UNAVAILABLE, GraveLink.find(null, OWNER, DIM, BlockPos.ZERO, 5).state());
        assertFalse(GraveLink.consumeForRestore(null, UUID.randomUUID(), "Admin"));
    }

    @Test
    void anApiOfAnotherShapeIsUnavailable() {
        GraveLink.useApi(String.class.getName());
        assertEquals(GraveLink.State.UNAVAILABLE, GraveLink.find(null, OWNER, DIM, BlockPos.ZERO, 5).state());
    }

    @Test
    void statesAndIdsComeThrough() {
        GraveLink.useApi(FakeGraveApi.class.getName());
        var grave = UUID.randomUUID();
        for (var state : FakeGraveApi.State.values()) {
            FakeGraveApi.next = new FakeGraveApi.Match(state, grave, new BlockPos(1, 2, 3));
            var match = GraveLink.find(null, OWNER, DIM, BlockPos.ZERO, 1234L);
            assertEquals(state.name(), match.state().name());
            assertEquals(grave, match.graveId());
            assertEquals(new BlockPos(1, 2, 3), match.gravePos());
        }
        assertEquals(1234L, FakeGraveApi.lastGameTime);

        FakeGraveApi.next = null;
        assertEquals(GraveLink.State.NONE, GraveLink.find(null, OWNER, DIM, BlockPos.ZERO, -1).state());
    }

    @Test
    void consumeReportsTheApisAnswer() {
        GraveLink.useApi(FakeGraveApi.class.getName());
        FakeGraveApi.consumeResult = true;
        assertTrue(GraveLink.consumeForRestore(null, UUID.randomUUID(), "Admin"));
        assertEquals("Admin", FakeGraveApi.lastStaff);
        FakeGraveApi.consumeResult = false;
        assertFalse(GraveLink.consumeForRestore(null, UUID.randomUUID(), "Admin"));
    }
}
