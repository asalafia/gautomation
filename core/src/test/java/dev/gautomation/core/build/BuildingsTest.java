package dev.gautomation.core.build;

import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Terrain;
import dev.gautomation.core.world.WorldMap;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildingsTest {

    private static final GameData DATA = new DataLoader().loadPacks(
            Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("..", "data"));
    private static final long SEED = 20261218L;

    private final List<WorldEvent> events = new ArrayList<>();

    private World newWorld() {
        World w = new World(DATA, WorldState.newWorld(SEED));
        w.setUnlockAll(true);
        w.setListener(events::add);
        return w;
    }

    // ---------- achar lugares no mapa ----------

    private static Terrain terrain(WorldMap m, int x, int y) {
        return m.chunkAtTile(x, y).terrainAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
    }

    private static String resource(WorldMap m, int x, int y) {
        Chunk c = m.chunkAtTile(x, y);
        int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
        return d == Chunk.NO_DEPOSIT ? null : c.deposits().get(d).resource();
    }

    /** Canto de um retângulo w x h só de terreno livre, sem jazida, longe do núcleo. */
    private static int[] freeArea(WorldMap m, int w, int h) {
        for (int y = 6; y < 200; y++) {
            for (int x = 6; x < 200; x++) {
                boolean ok = true;
                for (int ty = y; ty < y + h && ok; ty++) {
                    for (int tx = x; tx < x + w && ok; tx++) {
                        ok = terrain(m, tx, ty) != Terrain.ROCHA && resource(m, tx, ty) == null;
                    }
                }
                if (ok) return new int[]{x, y};
            }
        }
        throw new AssertionError("sem área livre");
    }

    private static int[] find(WorldMap m, int radius, java.util.function.BiPredicate<Integer, Integer> p) {
        for (int y = -radius; y <= radius; y++) {
            for (int x = -radius; x <= radius; x++) if (p.test(x, y)) return new int[]{x, y};
        }
        throw new AssertionError("não encontrado");
    }

    // ---------- testes ----------

    @Test
    void placeAndRemoveEmitEventsInOrder() {
        World w = newWorld();
        int[] p = freeArea(w.map(), 2, 2);
        BuildResult r = w.place("fornalha", p[0], p[1], 0);
        assertTrue(r.isOk(), () -> "recusada: " + r.rejection());
        assertEquals(1, r.building().id());
        assertEquals(r.building(), w.buildings().at(p[0] + 1, p[1] + 1));
        assertNull(w.buildings().at(p[0] + 2, p[1]));

        BuildResult removed = w.remove(p[0] + 1, p[1]);
        assertTrue(removed.isOk());
        assertEquals(0, w.buildings().size());
        assertEquals(Rejection.NOTHING_HERE, w.remove(p[0], p[1]).rejection());

        // o evento 1 (Reset da criação do mundo) saiu antes do ouvinte existir
        assertEquals(2, events.size());
        assertInstanceOf(WorldEvent.Placed.class, events.get(0));
        assertInstanceOf(WorldEvent.Removed.class, events.get(1));
        assertEquals(List.of(2L, 3L), events.stream().map(WorldEvent::seq).toList());
    }

    @Test
    void rejectsOverlapCoreRockAndBadInput() {
        World w = newWorld();
        int[] p = freeArea(w.map(), 3, 3);
        assertTrue(w.place("fornalha", p[0], p[1], 0).isOk());
        assertEquals(Rejection.OCCUPIED, w.place("fornalha", p[0] + 1, p[1] + 1, 0).rejection());
        assertEquals(Rejection.CORE, w.place("bau", 1, -1, 0).rejection());
        assertEquals(Rejection.CORE, w.place("fornalha", -2, -2, 0).rejection());   // 2x2 encosta no tile -1,-1
        assertTrue(w.place("bau", -2, -2, 0).isOk());                               // 1x1 ao lado do núcleo
        assertEquals(Rejection.UNKNOWN_MACHINE, w.place("nada", p[0], p[1], 0).rejection());
        assertEquals(Rejection.NOT_BUILDABLE, w.place("coleta_manual", p[0], p[1], 0).rejection());
        assertEquals(Rejection.BAD_ROTATION, w.place("bau", p[0] + 5, p[1], 4).rejection());
        assertEquals(Rejection.OUT_OF_BOUNDS, w.place("bau", Integer.MAX_VALUE, 0, 0).rejection());

        int[] rock = find(w.map(), 400, (x, y) -> terrain(w.map(), x, y) == Terrain.ROCHA);
        assertEquals(Rejection.ROCK, w.place("bau", rock[0], rock[1], 0).rejection());
    }

    @Test
    void extractorsNeedAMatchingDeposit() {
        World w = newWorld();
        WorldMap m = w.map();
        assertEquals(Set.of("jazida_ferro", "jazida_cobre", "jazida_carvao"), w.buildings().extractableBy("mineradora"));
        assertEquals(Set.of(), w.buildings().extractableBy("fornalha"));

        int[] free = freeArea(m, 2, 2);
        assertEquals(Rejection.NEEDS_DEPOSIT, w.place("mineradora", free[0], free[1], 0).rejection());

        int[] iron = find(m, 64, (x, y) -> "jazida_ferro".equals(resource(m, x, y)) && w.buildings().at(x, y) == null
                && w.buildings().check(m, "mineradora", x, y, 0).isOk());
        assertTrue(w.place("mineradora", iron[0], iron[1], 0).isOk());

        int[] water = find(m, 64, (x, y) -> "poco_agua".equals(resource(m, x, y)));
        assertEquals(Rejection.NEEDS_DEPOSIT, w.place("mineradora", water[0], water[1], 0).rejection());
        BuildResult pump = w.place("bomba_extracao", water[0], water[1], 0);
        assertTrue(pump.isOk(), () -> "recusada: " + pump.rejection());
    }

    @Test
    void rotationSwapsFootprint() {
        World w = newWorld();
        int[] p = freeArea(w.map(), 3, 3);
        Building b = w.place("divisor", p[0], p[1], 1).building();   // 2x1 virado = 1x2
        assertNotNull(b);
        assertEquals(b, w.buildings().at(p[0], p[1] + 1));
        assertNull(w.buildings().at(p[0] + 1, p[1]));
    }

    @Test
    void buildingsSurviveSnapshotAndRestore() {
        World w = newWorld();
        int[] p = freeArea(w.map(), 4, 2);
        w.place("fornalha", p[0], p[1], 0);
        w.place("fornalha", p[0] + 2, p[1], 2);
        w.remove(p[0], p[1]);
        WorldState s = w.snapshot();
        assertEquals(1, s.buildings().size());
        assertEquals(3, s.nextBuildingId());

        World other = new World(DATA, WorldState.newWorld(1));
        other.setUnlockAll(true);
        other.restore(s);
        assertEquals(s.buildings(), List.copyOf(other.buildings().all()));
        assertEquals(3, other.place("bau", p[0], p[1], 0).building().id());   // ids não se repetem
    }

    @Test
    void restoreDropsUnknownAndOverlapping() {
        List<Building> saved = List.of(
                new Building(1, "fornalha", 10, 10, 0),
                new Building(2, "maquina_removida", 20, 20, 0),
                new Building(3, "bau", 11, 11, 0));    // dentro da fornalha
        List<String> warnings = new ArrayList<>();
        Buildings b = Buildings.restore(DATA, saved, 1, warnings::add);
        assertEquals(1, b.size());
        assertEquals(2, warnings.size());
        assertEquals(2, b.nextId());   // acima do maior id mantido
    }

    @Test
    void queriesByChunkIncludeBuildingsCrossingTheBorder() {
        World w = newWorld();
        // procura um lugar livre 2x2 que cruze a borda de chunk x = 32
        int[] p = find(w.map(), 200, (x, y) -> x == 31 && w.buildings().check(w.map(), "fornalha", x, y, 0).isOk());
        Building b = w.place("fornalha", p[0], p[1], 0).building();
        int cy = Math.floorDiv(p[1], Chunk.SIZE);
        assertEquals(List.of(b), w.buildingsInChunks(0, cy, 0, cy));
        assertEquals(List.of(b), w.buildingsInChunks(1, cy, 1, cy));
        assertEquals(List.of(b), w.buildingsInChunks(0, cy - 1, 1, cy + 1));
    }
}
