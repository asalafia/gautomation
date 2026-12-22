package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.build.Rejection;
import dev.gautomation.core.build.WorldEvent;
import dev.gautomation.core.research.Research;
import dev.gautomation.core.research.ResearchState;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.core.world.Chunk;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static dev.gautomation.core.factory.FactoryTest.DATA;
import static dev.gautomation.core.factory.FactoryTest.SEED;
import static dev.gautomation.core.factory.FactoryTest.placeLayout;
import static dev.gautomation.core.factory.FactoryTest.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResearchTest {

    /** Mundo de verdade, sem sandbox. */
    static World fresh() {
        World w = new World(DATA, WorldState.newWorld(SEED));
        w.tick();   // a coleta manual (sem custo) conclui sozinha
        return w;
    }

    /** Um tile de jazida do recurso pedido, perto da origem. */
    static int[] depositTile(World w, String resource) {
        for (int r = 2; r < 200; r++) {
            for (int y = -r; y <= r; y++) {
                for (int x = -r; x <= r; x++) {
                    if (Math.max(Math.abs(x), Math.abs(y)) != r) continue;
                    Chunk c = w.map().chunkAtTile(x, y);
                    int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
                    if (d != Chunk.NO_DEPOSIT && c.deposits().get(d).resource().equals(resource)) return new int[]{x, y};
                }
            }
        }
        throw new AssertionError("sem jazida de " + resource);
    }

    @Test
    void prerequisitesAddedLaterCountAsDone() {
        // um save de quando a Usinagem não pedia Energia a Vapor
        Research r = new Research(DATA, new ResearchState(List.of("usinagem"), null, null, null));
        assertTrue(r.completed().contains("energia_vapor"), r.completed().toString());
        assertTrue(r.completed().contains("vapor"));
        assertTrue(r.completed().contains("coleta_manual"));
        assertFalse(r.completed().contains("eletronica"), "só o que vem antes");
    }

    @Test
    void newWorldOnlyHasManualCollection() {
        World w = fresh();
        assertEquals(java.util.Set.of("coleta_manual"), w.research().completed());
        int[] iron = depositTile(w, "jazida_ferro");
        assertEquals(Rejection.LOCKED, w.place("mineradora", iron[0], iron[1], 0).rejection());
        assertEquals(Rejection.LOCKED, w.place("esteira", 40, 40, 0).rejection());
        assertTrue(w.research().recipeUnlocked("coletar_ferro"));
        assertFalse(w.research().recipeUnlocked("placa_ferro"));
    }

    @Test
    void collectingByHandPaysForTheMinerResearch() {
        World w = fresh();
        List<WorldEvent> events = new ArrayList<>();
        w.setListener(events::add);
        int[] iron = depositTile(w, "jazida_ferro"), wood = depositTile(w, "floresta");
        for (int i = 0; i < 25; i++) assertEquals(Map.of("minerio_ferro", 1), w.collect(iron[0], iron[1]));
        for (int i = 0; i < 9; i++) w.collect(wood[0], wood[1]);
        assertNull(w.collect(1000, 1000 + 7), "sem jazida não há o que coletar");

        assertNull(w.startResearch("mineracao_basica"));
        w.tick();
        assertEquals("mineracao_basica", w.research().current(), "falta 1 madeira");
        assertEquals(Map.of("minerio_ferro", 20, "madeira", 9), w.research().progress().get("mineracao_basica"));
        assertEquals(Map.of("minerio_ferro", 5), w.research().stock());

        w.collect(wood[0], wood[1]);
        w.tick();
        assertTrue(w.research().completed().contains("mineracao_basica"));
        assertNull(w.research().current());
        assertTrue(events.stream().anyMatch(e -> e instanceof WorldEvent.Researched r && r.tech().equals("mineracao_basica")));

        // a mineradora custa 10 minérios de ferro e 5 madeiras, pagos com o estoque do Núcleo
        assertEquals(Rejection.TOO_EXPENSIVE, w.place("mineradora", iron[0], iron[1], 0).rejection());
        for (int i = 0; i < 5; i++) w.collect(iron[0], iron[1]);
        for (int i = 0; i < 5; i++) w.collect(wood[0], wood[1]);
        assertTrue(w.place("mineradora", iron[0], iron[1], 0).isOk());
        assertEquals(Map.of(), w.research().stock());
    }

    @Test
    void buildingCostsAreChargedAndRefunded() {
        World w = fresh();
        w.restore(withEverythingResearched(w));   // pesquisa pronta, mas sem sandbox: construir custa
        int[] spot = freeTile(w);
        assertEquals(Map.of("madeira", 8), w.buildCost("bau"));

        // sem estoque: recusa, e nada muda no mapa
        assertEquals(Rejection.TOO_EXPENSIVE, w.place("bau", spot[0], spot[1], 0).rejection());
        assertTrue(w.buildings().all().isEmpty());

        // lugar ruim vem antes do custo: a recusa diz o problema certo
        assertEquals(Rejection.CORE, w.place("bau", 0, 0, 0).rejection());

        w.research().store("madeira", 10);
        long before = w.research().version();
        assertTrue(w.place("bau", spot[0], spot[1], 0).isOk());
        assertEquals(Map.of("madeira", 2), w.research().stock());
        assertTrue(w.research().version() > before, "o estoque mudou: os jogadores precisam saber");
        assertEquals(Map.of("madeira", 6), w.research().missing(w.buildCost("bau")));

        assertTrue(w.remove(spot[0], spot[1]).isOk());
        assertEquals(Map.of("madeira", 10), w.research().stock(), "remover devolve o custo");

        w.setUnlockAll(true);
        assertEquals(Map.of(), w.buildCost("bau"), "no sandbox construir é de graça");
        w.research().store("madeira", 0);
        assertTrue(w.place("bau", spot[0], spot[1], 0).isOk());
        assertEquals(Map.of("madeira", 10), w.research().stock());
    }

    /** O estado de {@code w} com toda a pesquisa concluída. */
    private static WorldState withEverythingResearched(World w) {
        WorldState s = w.snapshot();
        return new WorldState(s.formatVersion(), s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(),
                new ResearchState(List.of(ResearchState.ALL), null, Map.of(), Map.of()));
    }

    /** Um tile livre de rocha e jazida, fora do Núcleo. */
    private static int[] freeTile(World w) {
        for (int y = 10; y < 200; y++) {
            for (int x = 10; x < 200; x++) {
                if (w.buildings().check(w.map(), "bau", x, y, 0).isOk()) return new int[]{x, y};
            }
        }
        throw new AssertionError("sem lugar livre");
    }

    @Test
    void startRules() {
        World w = fresh();
        assertEquals(Research.Problem.UNKNOWN, w.startResearch("nada"));
        assertEquals(Research.Problem.DONE, w.startResearch("coleta_manual"));
        assertEquals(Research.Problem.LOCKED, w.startResearch("esteiras_1"));   // requer a mineradora
        assertNull(w.startResearch("fundicao"));
        assertNull(w.startResearch(null));
        assertNull(w.research().current());
    }

    @Test
    void beltsAndPipesDeliverIntoTheCore() {
        World w = FactoryTest.newWorld();
        // procura um lado livre do Núcleo: esteira apontando para ele e, ao lado, um tubo encostado
        Building belt = null, pipe = null;
        int[][] spots = {{2, 0, 3, 2, 1}, {-2, 0, 1, -2, 1}, {0, 2, 0, 1, 2}, {0, -2, 2, 1, -2}};
        for (int[] s : spots) {
            if (w.buildings().check(w.map(), "esteira", s[0], s[1], s[2]).isOk()
                    && w.buildings().check(w.map(), "tubulacao", s[3], s[4], 0).isOk()) {
                belt = w.place("esteira", s[0], s[1], s[2]).building();
                pipe = w.place("tubulacao", s[3], s[4], 0).building();
                break;
            }
        }
        assertNotNull(belt, "nenhum lado do Núcleo livre");
        ((Belt) w.factory().entity(belt.id())).insert("placa_ferro", null);
        w.factory().fluids().of((Pipe) w.factory().entity(pipe.id())).offer("agua", 80);
        run(w, 2);
        assertEquals(1, w.research().stock().get("placa_ferro"));
        assertEquals(80, w.research().stock().get("agua"));
    }

    @Test
    void labTakesOnlyWhatTheResearchNeeds() {
        World w = FactoryTest.newWorld();
        w.tick();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("laboratorio", 0, 0, 0));
        Lab lab = (Lab) w.factory().entity(b.getFirst().id());
        assertFalse(lab.insert("minerio_ferro", null), "sem pesquisa, nada");
        assertNull(w.startResearch("fundicao"));   // 15 minério de ferro + 15 carvão
        for (int i = 0; i < 15; i++) assertTrue(lab.insert("minerio_ferro", null));
        assertFalse(lab.insert("minerio_ferro", null), "já tem o suficiente");
        assertFalse(lab.insert("madeira", null), "não faz parte do custo");
        for (int i = 0; i < 15; i++) assertTrue(lab.insert("carvao", null));
        w.tick();
        assertTrue(w.research().completed().contains("fundicao"));
        assertEquals(30, lab.received());
    }

    @Test
    void takingProductsCarriesThemToTheCore() {
        World w = FactoryTest.newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("mineradora", 0, 0, 1));
        run(w, 6);
        Producer miner = (Producer) w.factory().entity(b.getFirst().id());
        String ore = miner.recipe().outputs().keySet().iterator().next();
        int waiting = miner.outputs().get(ore);
        assertEquals(waiting, w.takeToCore(miner.id()));
        assertEquals(waiting, w.research().stock().get(ore));
        assertTrue(miner.outputs().isEmpty());
    }

    @Test
    void effectsSpeedUpMachines() {
        World w = FactoryTest.newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("mineradora", 0, 0, 1), new FactoryTest.Piece("esteira", 3, 0, 1));
        double before = ((Producer) w.factory().entity(b.get(0).id())).cycleTicks();
        double belt = ((Belt) w.factory().entity(b.get(1).id())).speedPerTick();

        WorldState s = w.snapshot();
        WorldState upgraded = new WorldState(s.formatVersion(), s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(),
                new ResearchState(List.of("coleta_manual", "mineracao_basica", "extracao_1", "esteiras_2"), null, null, null));
        World other = new World(DATA, upgraded);
        assertEquals(before / 1.25, ((Producer) other.factory().entity(b.get(0).id())).cycleTicks(), 1e-9);
        assertEquals(belt * 1.5, ((Belt) other.factory().entity(b.get(1).id())).speedPerTick(), 1e-12);
    }

    @Test
    void researchSurvivesSaveAndOldSavesGetEverything() {
        World w = fresh();
        int[] iron = depositTile(w, "jazida_ferro");
        for (int i = 0; i < 7; i++) w.collect(iron[0], iron[1]);
        w.startResearch("fundicao");
        w.tick();
        WorldState s = w.snapshot();
        World other = new World(DATA, WorldState.newWorld(1));
        other.restore(s);
        assertEquals("fundicao", other.research().current());
        assertEquals(Map.of("minerio_ferro", 7), other.research().progress().get("fundicao"));
        assertEquals(s.research(), other.snapshot().research());

        WorldState v5 = new WorldState(5, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states());
        World legacy = new World(DATA, v5);
        assertEquals(DATA.techs().keySet(), legacy.research().completed());
        assertTrue(legacy.research().machineUnlocked("reator_fusao"));
    }
}
