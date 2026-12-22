package dev.gautomation.core.sim;

import dev.gautomation.core.model.GameData;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorldTest {

    private final GameData empty = new GameData(List.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of());

    @Test
    void commandsRunAtStartOfNextTick() {
        World w = new World(empty, WorldState.newWorld(1));
        AtomicLong seen = new AtomicLong(-1);
        w.enqueue(x -> seen.set(x.currentTick()));
        assertEquals(-1, seen.get());
        w.tick();
        assertEquals(0, seen.get());
        assertEquals(1, w.currentTick());
    }

    @Test
    void snapshotAndRestore() {
        World w = new World(empty, new WorldState(WorldState.CURRENT_FORMAT, 500, 42));
        w.tick();
        WorldState s = w.snapshot();
        assertEquals(501, s.tick());
        assertEquals(42, s.seed());
        assertEquals(java.util.List.of(), s.buildings());
        // mundo novo: o entorno do Núcleo começa explorado (dois quadrados de 5x5 chunks em volta do centro)
        assertEquals(34, s.explored().size());

        World other = new World(empty, WorldState.newWorld(7));
        other.enqueue(x -> x.restore(s));
        other.tick();
        assertEquals(502, other.currentTick());
        assertEquals(42, other.map().seed());
    }

    @Test
    void mapIsKeptWhenSeedDoesNotChange() {
        World w = new World(empty, WorldState.newWorld(5));
        var map = w.map();
        w.restore(new WorldState(WorldState.CURRENT_FORMAT, 10, 5));
        assertSame(map, w.map());
        w.restore(new WorldState(WorldState.CURRENT_FORMAT, 10, 6));
        assertNotSame(map, w.map());
    }

    @Test
    void upgradesFormat1ByAddingSeed() {
        World w = new World(empty, new WorldState(1, 84, 0));
        assertEquals(84, w.currentTick());
        assertEquals(WorldState.CURRENT_FORMAT, w.snapshot().formatVersion());
    }

    @Test
    void upgradesFormat2WithoutBuildings() {
        World w = new World(empty, new WorldState(2, 30, 99));
        WorldState s = w.snapshot();
        assertEquals(WorldState.CURRENT_FORMAT, s.formatVersion());
        assertEquals(99, s.seed());
        assertEquals(List.of(), s.buildings());
    }

    @Test
    void rejectsUnknownFormat() {
        assertThrows(IllegalArgumentException.class, () -> new World(empty, new WorldState(999, 0, 0)));
    }
}
