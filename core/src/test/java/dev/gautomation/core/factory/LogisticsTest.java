package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.sim.World;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static dev.gautomation.core.factory.FactoryTest.DATA;
import static dev.gautomation.core.factory.FactoryTest.newWorld;
import static dev.gautomation.core.factory.FactoryTest.placeLayout;
import static dev.gautomation.core.factory.FactoryTest.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LogisticsTest {

    static Map<String, Integer> chest(World w, Building b) {
        return ((Storage) w.factory().entity(b.id())).contents();
    }

    /** Passa itens ao divisor como uma esteira faria, alternando os dois tipos. */
    static void feed(World w, Splitter s, int pairs) {
        for (int i = 0; i < pairs * 2; ) {
            if (s.insert(i % 2 == 0 ? "placa_ferro" : "minerio_ferro", null)) i++;
            w.tick();
        }
        run(w, 1);
    }

    @Test
    void filterSendsTheChosenItemLeftAndTheRestRight() {
        World w = newWorld();
        // divisor 2x1 virado para o norte; à esquerda (oeste) e à direita (leste) da frente, um baú cada
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("divisor_filtro", 0, 1, 0),
                new FactoryTest.Piece("bau", 0, 0, 0),
                new FactoryTest.Piece("bau", 1, 0, 0));
        Splitter s = (Splitter) w.factory().entity(b.get(0).id());
        assertNull(w.setFilter(b.get(0).id(), "placa_ferro"));
        feed(w, s, 5);
        assertEquals(Map.of("placa_ferro", 5), chest(w, b.get(1)));
        assertEquals(Map.of("minerio_ferro", 5), chest(w, b.get(2)));

        assertEquals(Factory.RecipeProblem.NOT_SOLID, w.setFilter(b.get(0).id(), "agua"));
        assertEquals(Factory.RecipeProblem.NOT_A_FILTER, w.setFilter(b.get(1).id(), "placa_ferro"));
    }

    @Test
    void leftDependsOnTheArrow() {
        World w = newWorld();
        // virado para o sul, a esquerda de quem olha para o sul é o leste
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("divisor_filtro", 0, 0, 2),
                new FactoryTest.Piece("bau", 0, 1, 0),
                new FactoryTest.Piece("bau", 1, 1, 0));
        Splitter s = (Splitter) w.factory().entity(b.get(0).id());
        assertNull(w.setFilter(b.get(0).id(), "placa_ferro"));
        feed(w, s, 3);
        assertEquals(Map.of("placa_ferro", 3), chest(w, b.get(2)), "leste = esquerda");
        assertEquals(Map.of("minerio_ferro", 3), chest(w, b.get(1)));
    }

    @Test
    void withoutFilterItSplitsLikeTheCommonOne() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("divisor_filtro", 0, 1, 0),
                new FactoryTest.Piece("bau", 0, 0, 0),
                new FactoryTest.Piece("bau", 1, 0, 0));
        feed(w, (Splitter) w.factory().entity(b.get(0).id()), 4);
        int left = chest(w, b.get(1)).values().stream().mapToInt(Integer::intValue).sum();
        int right = chest(w, b.get(2)).values().stream().mapToInt(Integer::intValue).sum();
        assertEquals(8, left + right);
        assertTrue(left > 0 && right > 0, left + " / " + right);
    }

    @Test
    void filterSurvivesSaveAndLoad() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("divisor_filtro", 0, 0, 0));
        w.setFilter(b.getFirst().id(), "circuito");
        World copy = new World(DATA, w.snapshot());
        copy.setUnlockAll(true);
        assertEquals("circuito", ((Splitter) copy.factory().entity(b.getFirst().id())).filter());
    }

    @Test
    void undergroundBeltPassesUnderAFurnace() {
        World w = newWorld();
        // entrada e saída viradas para leste, 4 tiles entre elas, uma fornalha 2x2 no meio e um baú depois
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("esteira_subterranea", 0, 0, 1),
                new FactoryTest.Piece("fornalha", 2, 0, 0),
                new FactoryTest.Piece("esteira_subterranea", 5, 0, 1),
                new FactoryTest.Piece("bau", 6, 0, 0));
        Belt in = (Belt) w.factory().entity(b.get(0).id());
        Belt out = (Belt) w.factory().entity(b.get(2).id());
        assertTrue(Tunnels.isEntrance(in));
        assertSame(out, Tunnels.peer(in));
        assertSame(in, Tunnels.peer(out));
        for (int i = 0; i < 3; ) {
            if (in.insert("placa_cobre", null)) i++;
            w.tick();
        }
        run(w, 3);
        assertEquals(Map.of("placa_cobre", 3), chest(w, b.get(3)));
        assertEquals(Map.of(), ((Producer) w.factory().entity(b.get(1).id())).inputs(), "nada entrou na fornalha");
    }

    @Test
    void tunnelsPairTwoByTwoAndHaveAMaximumLength() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("esteira_subterranea", 0, 0, 1),
                new FactoryTest.Piece("esteira_subterranea", 3, 0, 1),
                new FactoryTest.Piece("esteira_subterranea", 6, 0, 1),
                new FactoryTest.Piece("esteira_subterranea", 9, 0, 1),
                new FactoryTest.Piece("esteira_subterranea", 20, 0, 1));
        Entity[] e = b.stream().map(x -> w.factory().entity(x.id())).toArray(Entity[]::new);
        assertSame(e[1], Tunnels.peer(e[0]));
        assertSame(e[3], Tunnels.peer(e[2]), "3ª com 4ª");
        assertNull(Tunnels.peer(e[4]), "11 tiles depois: longe demais (máximo 5 por baixo)");
    }

    @Test
    void undergroundPipeJoinsBothEndsIntoOneNetwork() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("tubulacao_subterranea", 0, 0, 1),
                new FactoryTest.Piece("tanque", 2, -1, 0),
                new FactoryTest.Piece("tubulacao_subterranea", 7, 0, 1),
                new FactoryTest.Piece("tubulacao", 8, 0, 0));
        FluidNetwork n = FluidTest.net(w, b.get(0));
        assertSame(n, FluidTest.net(w, b.get(2)));
        assertSame(n, FluidTest.net(w, b.get(3)), "o tubo comum encostado na saída também");
        assertNotSame(n, FluidTest.net(w, b.get(1)), "o tanque no meio fica de fora");
        n.offer("agua", 150);
        assertEquals(300, n.capacity, 1e-9);
    }
}
