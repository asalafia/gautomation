package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.research.ResearchState;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.gautomation.core.factory.FactoryTest.DATA;
import static dev.gautomation.core.factory.FactoryTest.SEED;
import static dev.gautomation.core.factory.FactoryTest.placeLayout;
import static dev.gautomation.core.factory.FactoryTest.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PowerTest {

    /** Sem sandbox (a energia conta), com toda a pesquisa feita e material de sobra no Núcleo. */
    static World powered() {
        World w = new World(DATA, WorldState.newWorld(SEED));
        WorldState s = w.snapshot();
        w.restore(new WorldState(s.formatVersion(), s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states(),
                ResearchState.allDone(), s.avatars(), s.explored()));
        for (String m : DATA.materials().keySet()) w.research().store(m, 100_000);
        return w;
    }

    /** Motor (2x3, a oeste) com tubo de vapor atrás, poste no meio e montadora (3x3) a leste. */
    static List<Building> steamLayout(World w) {
        return placeLayout(w, 64,
                new FactoryTest.Piece("tubulacao", -1, 0, 0),
                new FactoryTest.Piece("motor_vapor", 0, 0, 0),
                new FactoryTest.Piece("poste", 2, 1, 0),
                new FactoryTest.Piece("montadora_1", 3, 0, 0));
    }

    static <T> T entity(World w, Building b, Class<T> type) {
        return type.cast(w.factory().entity(b.id()));
    }

    static void feedGears(Producer p) {
        for (int i = 0; i < 4; i++) p.insert("placa_ferro", null);
    }

    @Test
    void steamMotorPowersAnAssemblerThroughAPole() {
        World w = powered();
        List<Building> b = steamLayout(w);
        Producer assembler = entity(w, b.get(3), Producer.class);
        Generator motor = entity(w, b.get(1), Generator.class);
        assertNull(w.factory().setRecipe(b.get(3).id(), "engrenagem"));
        feedGears(assembler);
        run(w, 0.5);
        assertEquals(Status.NO_POWER, assembler.status(), "motor sem vapor");
        assertEquals(Status.NO_FUEL, motor.status());

        FluidNetwork steam = FluidTest.net(w, b.get(0));
        steam.offer("vapor", 100);
        for (int i = 0; i < 4 * Factory.TICKS_PER_SECOND; i++) {
            feedGears(assembler);
            w.tick();
        }
        assertEquals(Status.WORKING, assembler.status());
        assertEquals(Status.WORKING, motor.status());
        assertEquals(150.0 / 900, motor.load(), 1e-6, "a montadora pede 150 kW de 900");
        PowerNetwork n = w.factory().power().of(assembler);
        assertNotNull(n);
        assertSame(n, w.factory().power().of(motor));
        assertEquals(1.0, n.satisfaction, 1e-9);
        // 4 s a 1/6 da carga, 0,1 s de plena carga por unidade (+10% de eficiência): uns 6 de vapor
        double used = 100 - steam.amount() - motor.fluidStock();
        assertTrue(used > 4 && used < 8, "vapor gasto: " + used);
        assertTrue(assembler.outputs().getOrDefault("engrenagem", 0) >= 2, "engrenagens: " + assembler.outputs());
    }

    @Test
    void machineOutOfReachHasNoPower() {
        World w = powered();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("poste", 0, 0, 0),
                new FactoryTest.Piece("montadora_1", 6, 0, 0));
        Producer assembler = entity(w, b.get(1), Producer.class);
        assertNull(w.factory().power().of(assembler), "a montadora começa a 6 tiles e o poste alcança 2");
        assertNull(w.factory().setRecipe(b.get(1).id(), "engrenagem"));
        feedGears(assembler);
        run(w, 1);
        assertEquals(Status.NO_POWER, assembler.status());
        assertEquals(4, assembler.inputs().get("placa_ferro"), "sem energia o ciclo nem começa");
    }

    @Test
    void sandboxNeedsNoPower() {
        World w = FactoryTest.newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("montadora_1", 0, 0, 0));
        Producer assembler = entity(w, b.getFirst(), Producer.class);
        assertNull(w.factory().setRecipe(b.getFirst().id(), "engrenagem"));
        feedGears(assembler);
        run(w, 0.5);
        assertEquals(Status.WORKING, assembler.status());
    }

    @Test
    void polesLinkOnlyWithinWireReach() {
        World w = powered();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("poste", 0, 0, 0),
                new FactoryTest.Piece("poste", 7, 0, 0),
                new FactoryTest.Piece("poste", 15, 0, 0));
        Power p = w.factory().power();
        PowerNetwork first = p.of(w.factory().entity(b.get(0).id()));
        assertSame(first, p.of(w.factory().entity(b.get(1).id())), "7 tiles: dentro do alcance de 7,5");
        assertNotSame(first, p.of(w.factory().entity(b.get(2).id())), "8 tiles: fora");
        assertEquals(2, first.poles.size());

        assertTrue(w.place("poste", b.get(0).x() + 11, b.get(0).y(), 0).isOk());
        assertEquals(1, p.networks().size(), "o poste do meio junta as redes");
    }

    @Test
    void shortageSlowsEveryMachineInProportion() {
        World w = powered();
        List<Building> b = steamLayout(w);
        Producer assembler = entity(w, b.get(3), Producer.class);
        FluidNetwork steam = FluidTest.net(w, b.get(0));
        steam.offer("vapor", 100);
        Power p = w.factory().power();
        w.tick();
        // alguém pede 1800 kW além da montadora: a rede só tem 900
        assertNull(w.factory().setRecipe(b.get(3).id(), "engrenagem"));
        for (int i = 0; i < 10; i++) {
            p.draw(assembler, 1800);
            feedGears(assembler);
            w.tick();
        }
        PowerNetwork n = p.of(assembler);
        assertEquals(900.0 / (1800 + 150), n.satisfaction, 1e-6);
        assertEquals(Status.WORKING, assembler.status(), "devagar, mas trabalhando");
        assertEquals(1.0, entity(w, b.get(1), Generator.class).load(), 1e-9);
    }

    @Test
    void generatorFuelSurvivesSaveAndLoad() {
        World w = powered();
        List<Building> b = steamLayout(w);
        FluidTest.net(w, b.get(0)).offer("vapor", 100);
        run(w, 0.2);
        Generator before = entity(w, b.get(1), Generator.class);
        assertEquals("vapor", before.fluid());
        double stock = before.fluidStock();
        assertTrue(stock > 0);

        WorldState snap = w.snapshot();
        World copy = new World(DATA, snap);
        Generator after = entity(copy, b.get(1), Generator.class);
        assertEquals("vapor", after.fluid());
        assertEquals(stock, after.fluidStock(), 1e-9);
        assertEquals(-1, copy.factory().refuel(b.get(1).id(), "carvao", 1), "o motor a vapor não queima carvão");
    }
}
