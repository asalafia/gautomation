package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.data.DataLoader;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FactoryTest {

    static final GameData DATA = new DataLoader().loadPacks(
            Files.isDirectory(Path.of("data")) ? Path.of("data") : Path.of("..", "data"));
    static final long SEED = 20261218L;

    /** Uma peça de um arranjo: máquina, deslocamento a partir da origem e rotação. */
    record Piece(String machine, int dx, int dy, int rotation) {}

    /** Acha uma origem onde todas as peças cabem e as coloca. Devolve as construções na ordem das peças. */
    static List<Building> placeLayout(World w, int radius, Piece... pieces) {
        for (int y = -radius; y <= radius; y++) {
            for (int x = -radius; x <= radius; x++) {
                boolean ok = true;
                for (Piece p : pieces) {
                    if (!w.buildings().check(w.map(), p.machine(), x + p.dx(), y + p.dy(), p.rotation()).isOk()) {
                        ok = false;
                        break;
                    }
                }
                if (!ok) continue;
                List<Building> out = new ArrayList<>();
                for (Piece p : pieces) {
                    var r = w.place(p.machine(), x + p.dx(), y + p.dy(), p.rotation());
                    assertTrue(r.isOk(), () -> "peça recusada: " + p + " " + r.rejection());
                    out.add(r.building());
                }
                return out;
            }
        }
        throw new AssertionError("arranjo não coube no mapa");
    }

    static void run(World w, double seconds) {
        for (int i = 0; i < seconds * Factory.TICKS_PER_SECOND; i++) w.tick();
    }

    static World newWorld() {
        World w = new World(DATA, WorldState.newWorld(SEED));
        w.setUnlockAll(true);   // estes testes são da simulação, não da pesquisa
        return w;
    }

    @Test
    void minerFeedsChestThroughBelts() {
        World w = newWorld();
        // mineradora 2x2 virada para leste, 4 esteiras para leste, baú
        List<Building> b = placeLayout(w, 64,
                new Piece("mineradora", 0, 0, 1),
                new Piece("esteira", 2, 0, 1), new Piece("esteira", 3, 0, 1),
                new Piece("esteira", 4, 0, 1), new Piece("esteira", 5, 0, 1),
                new Piece("bau", 6, 0, 0));
        Producer miner = (Producer) w.factory().entity(b.getFirst().id());
        assertNotNull(miner.recipe(), "a mineradora devia escolher a receita pela jazida");
        String ore = miner.recipe().outputs().keySet().iterator().next();

        boolean[] seen = new boolean[4];
        for (int t = 0; t < 30 * Factory.TICKS_PER_SECOND; t++) {
            w.tick();
            for (int i = 0; i < 4; i++) seen[i] |= !((Belt) w.factory().entity(b.get(1 + i).id())).items().isEmpty();
        }
        Storage chest = (Storage) w.factory().entity(b.getLast().id());
        // 1 minério/s × riqueza; com a travessia das esteiras, pelo menos uns 15 em 30 s
        assertTrue(chest.total() >= 15, "baú com " + chest.total());
        assertEquals(chest.total(), chest.contents().get(ore));
        assertEquals(Status.WORKING, miner.status());
        assertTrue(seen[0] && seen[1] && seen[2] && seen[3], "todas as esteiras deviam ter carregado itens");
    }

    @Test
    void furnaceChoosesRecipeAndSmelts() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new Piece("fornalha", 0, 0, 1), new Piece("bau", 2, 0, 0));
        Producer furnace = (Producer) w.factory().entity(b.get(0).id());

        // carvão serve para duas receitas: fica guardado, sem escolher
        assertTrue(furnace.insert("carvao", null));
        assertNull(furnace.recipe());
        assertFalse(furnace.insert("engrenagem", null));
        // minério de ferro só serve para placa de ferro: escolhe sozinha e mantém o carvão
        assertTrue(furnace.insert("minerio_ferro", null));
        assertEquals("placa_ferro", furnace.recipe().id());
        assertEquals(1, furnace.inputs().get("carvao"));

        // alimenta por 30 s; ciclo de 3 s → ~10 placas
        for (int i = 0; i < 30 * Factory.TICKS_PER_SECOND; i++) {
            furnace.insert("minerio_ferro", null);
            furnace.insert("carvao", null);
            w.tick();
        }
        Storage chest = (Storage) w.factory().entity(b.get(1).id());
        int plates = chest.contents().getOrDefault("placa_ferro", 0);
        assertTrue(plates >= 9 && plates <= 10, "placas: " + plates);
    }

    @Test
    void furnaceWaitsForCoal() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new Piece("fornalha", 0, 0, 1));
        Producer furnace = (Producer) w.factory().entity(b.getFirst().id());
        furnace.insert("minerio_ferro", null);
        run(w, 5);
        assertEquals(Status.NO_INPUT, furnace.status());
        assertTrue(furnace.outputs().isEmpty());
    }

    @Test
    void beltsRespectSpacingAndRefuseHeadOn() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new Piece("esteira", 0, 0, 1), new Piece("esteira", 1, 0, 3));
        Belt east = (Belt) w.factory().entity(b.get(0).id());
        Belt west = (Belt) w.factory().entity(b.get(1).id());
        assertTrue(east.insert("minerio_ferro", null));
        assertFalse(east.insert("minerio_ferro", null), "sem espaço na entrada");
        assertFalse(east.insert("agua", null), "fluido não vai em esteira");
        assertFalse(west.insert("minerio_ferro", east), "esteiras de frente uma para a outra");
        run(w, 2);
        assertEquals(1, east.items().size());
        assertEquals(1.0, east.items().getFirst().pos(), 1e-9);   // parado na ponta
    }

    @Test
    void splitterAlternatesBetweenOutputs() {
        World w = newWorld();
        // divisor 2x1 virado para leste ocupa 1x2; um baú na frente de cada metade
        List<Building> b = placeLayout(w, 64, new Piece("divisor", 0, 0, 1), new Piece("bau", 1, 0, 0), new Piece("bau", 1, 1, 0));
        Splitter s = (Splitter) w.factory().entity(b.get(0).id());
        for (int i = 0; i < 20; i++) {
            s.insert("placa_ferro", null);
            w.tick();
        }
        run(w, 1);
        assertEquals(10, ((Storage) w.factory().entity(b.get(1).id())).total());
        assertEquals(10, ((Storage) w.factory().entity(b.get(2).id())).total());
    }

    @Test
    void setRecipeRules() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new Piece("mineradora", 0, 0, 1), new Piece("montadora_1", 3, 0, 0),
                new Piece("esteira", 7, 0, 0));
        long miner = b.get(0).id(), assembler = b.get(1).id(), belt = b.get(2).id();
        assertEquals(Factory.RecipeProblem.EXTRACTOR, w.setRecipe(miner, "engrenagem"));
        assertEquals(Factory.RecipeProblem.NOT_A_PRODUCER, w.setRecipe(belt, "engrenagem"));
        assertEquals(Factory.RecipeProblem.NOT_ALLOWED, w.setRecipe(assembler, "placa_ferro"));
        assertNull(w.setRecipe(assembler, "circuito"));
        Producer p = (Producer) w.factory().entity(assembler);
        p.insert("placa_ferro", null);
        p.insert("fio_cobre", null);
        assertNull(w.setRecipe(assembler, "engrenagem"));
        assertEquals(java.util.Map.of("placa_ferro", 1), p.inputs());   // fio de cobre não serve: descartado
    }

    @Test
    void pumpFillsUpWithoutPipes() {
        World w = newWorld();
        int[] water = null;
        outer:
        for (int y = -64; y <= 64; y++) {
            for (int x = -64; x <= 64; x++) {
                if (w.buildings().check(w.map(), "bomba_extracao", x, y, 0).isOk()) {
                    water = new int[]{x, y};
                    break outer;
                }
            }
        }
        assertNotNull(water);
        Building pump = w.place("bomba_extracao", water[0], water[1], 0).building();
        run(w, 10);
        Producer p = (Producer) w.factory().entity(pump.id());
        assertEquals(Status.OUTPUT_FULL, p.status());
        assertTrue(p.outputs().get("agua") >= 20);
    }

    @Test
    void stateSurvivesSaveAndLoad() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64,
                new Piece("mineradora", 0, 0, 1),
                new Piece("esteira", 2, 0, 1), new Piece("esteira", 3, 0, 1), new Piece("bau", 4, 0, 0));
        run(w, 7.3);
        WorldState s = w.snapshot();
        assertEquals(WorldState.CURRENT_FORMAT, s.formatVersion());

        World other = new World(DATA, WorldState.newWorld(1));
        other.setUnlockAll(true);
        other.restore(s);
        assertEquals(s.states(), other.snapshot().states());
        // as duas continuam iguais depois de rodar
        run(w, 5);
        run(other, 5);
        assertEquals(w.snapshot().states(), other.snapshot().states());
        assertTrue(((Storage) other.factory().entity(b.getLast().id())).total() > 0);
    }

    @Test
    void sawmillCutsWoodOnForestsOnly() {
        World w = newWorld();
        w.setUnlockAll(true);
        Building saw = null;
        for (int y = -64; y <= 64 && saw == null; y++) {
            for (int x = -64; x <= 64 && saw == null; x++) saw = w.place("serraria", x, y, 0).building();
        }
        assertNotNull(saw, "há floresta perto do Núcleo");
        assertEquals(java.util.Set.of("floresta"), w.buildings().extractableBy("serraria"));
        run(w, 30);
        var view = w.inspect(saw.id());
        assertEquals("serrar_madeira", view.recipe());
        assertTrue(view.outputs().get("madeira") >= 5, "madeira: " + view.outputs());
    }
}
