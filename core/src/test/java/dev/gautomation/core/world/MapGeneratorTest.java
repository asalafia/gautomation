package dev.gautomation.core.world;

import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Resource;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MapGeneratorTest {

    private static final GameData DATA = new DataLoader().loadPacks(
            Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("..", "data"));

    @Test
    void sameSeedGivesSameChunk() {
        Chunk a = new MapGenerator(DATA, 123).generate(5, -7);
        Chunk b = new MapGenerator(DATA, 123).generate(5, -7);
        assertArrayEquals(a.terrainBytes(), b.terrainBytes());
        assertArrayEquals(a.depositIndexBytes(), b.depositIndexBytes());
        assertEquals(a.deposits(), b.deposits());
    }

    @Test
    void differentSeedGivesDifferentTerrain() {
        Chunk a = new MapGenerator(DATA, 1).generate(3, 3);
        Chunk b = new MapGenerator(DATA, 2).generate(3, 3);
        assertFalse(java.util.Arrays.equals(a.terrainBytes(), b.terrainBytes()));
    }

    @Test
    void startingAreaHasEveryStarterResourceAndFreeCore() {
        for (long seed = 0; seed < 500; seed++) {
            MapGenerator gen = new MapGenerator(DATA, seed);
            Set<String> found = new HashSet<>();
            for (int cx = -1; cx <= 0; cx++) {
                for (int cy = -1; cy <= 0; cy++) {
                    Chunk c = gen.generate(cx, cy);
                    for (Deposit d : c.deposits()) {
                        found.add(d.resource());
                        boolean isFluid = DATA.materials().get(DATA.resources().get(d.resource()).material()).state()
                                != dev.gautomation.core.model.MatterState.SOLID;
                        if (!isFluid) assertTrue(d.tiles() >= 30, "seed " + seed + ": jazida inicial pequena: " + d);
                    }
                    for (int ly = 0; ly < Chunk.SIZE; ly++) {
                        for (int lx = 0; lx < Chunk.SIZE; lx++) {
                            int wx = cx * Chunk.SIZE + lx, wy = cy * Chunk.SIZE + ly;
                            if (Math.max(Math.abs(wx), Math.abs(wy)) <= MapGenerator.CORE_CLEARANCE) {
                                assertEquals(Chunk.NO_DEPOSIT, c.depositIndexAt(lx, ly), "tile do Núcleo ocupado: " + wx + "," + wy);
                            }
                        }
                    }
                }
            }
            for (Resource r : DATA.resources().values()) {
                if (r.minDistance() == 0) assertTrue(found.contains(r.id()), "seed " + seed + ": falta " + r.id());
            }
            for (int y = -12; y <= 12; y++) {
                for (int x = -12; x <= 12; x++) assertNotEquals(Terrain.ROCHA, gen.terrainAt(x, y), "rocha perto do Núcleo");
            }
        }
    }

    @Test
    void respectsMinDistanceAndEventuallyPlacesFarResources() {
        MapGenerator gen = new MapGenerator(DATA, 99);
        Set<String> far = new HashSet<>();
        for (int cx = -12; cx < 12; cx++) {
            for (int cy = -12; cy < 12; cy++) {
                int d = MapGenerator.distance(cx, cy);
                for (Deposit dep : gen.generate(cx, cy).deposits()) {
                    Resource r = DATA.resources().get(dep.resource());
                    assertTrue(r.minDistance() <= d, dep.resource() + " no chunk " + cx + "," + cy + " (distância " + d + ")");
                    if (r.minDistance() > 0) far.add(r.id());
                    assertTrue(dep.tiles() > 0);
                }
            }
        }
        assertTrue(far.contains("jazida_petroleo") && far.contains("jazida_gas"), "encontrados: " + far);
    }

    @Test
    void depositIndexesMatchDepositList() {
        Chunk c = new MapGenerator(DATA, 7).generate(4, 4);
        int[] counts = new int[c.deposits().size()];
        for (int ly = 0; ly < Chunk.SIZE; ly++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                int i = c.depositIndexAt(lx, ly);
                if (i != Chunk.NO_DEPOSIT) counts[i]++;
            }
        }
        for (int i = 0; i < counts.length; i++) assertEquals(c.deposits().get(i).tiles(), counts[i]);
    }

    @Test
    void distanceRings() {
        assertEquals(0, MapGenerator.distance(0, 0));
        assertEquals(0, MapGenerator.distance(-1, -1));
        assertEquals(1, MapGenerator.distance(1, -2));
        assertEquals(3, MapGenerator.distance(-4, 0));
        assertNotEquals(0, MapGenerator.distance(1, 0));
    }
}
