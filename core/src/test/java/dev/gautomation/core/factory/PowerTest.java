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

    @Test
    void gasTurbineBurnsMethaneWithoutWater() {
        World w = powered();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("tubulacao", -1, 0, 0),
                new FactoryTest.Piece("turbina_gas", 0, 0, 0),
                new FactoryTest.Piece("poste", 3, 1, 0),
                new FactoryTest.Piece("montadora_1", 4, 0, 0));
        Producer assembler = entity(w, b.get(3), Producer.class);
        Generator turbine = entity(w, b.get(1), Generator.class);
        assertNull(w.factory().setRecipe(b.get(3).id(), "engrenagem"));
        FluidNetwork gas = FluidTest.net(w, b.get(0));
        gas.offer("metano", 100);
        for (int i = 0; i < 2 * Factory.TICKS_PER_SECOND; i++) {
            feedGears(assembler);
            w.tick();
        }
        assertEquals(Status.WORKING, assembler.status());
        assertEquals(150.0 / 2400, turbine.load(), 1e-6);
        // 2 s a 1/16 da carga, 0,4 s de plena carga por unidade (+10%): bem menos de 1 de metano queimado
        assertTrue(turbine.fuelSeconds() > 8, "metano guardado: " + turbine.fuelSeconds() + " s");
    }

    /** Motor e montadora do {@link #steamLayout}, mais um acumulador 2x2 abaixo do motor, na área do poste. */
    static List<Building> storageLayout(World w) {
        return placeLayout(w, 64,
                new FactoryTest.Piece("tubulacao", -1, 0, 0),
                new FactoryTest.Piece("motor_vapor", 0, 0, 0),
                new FactoryTest.Piece("poste", 2, 1, 0),
                new FactoryTest.Piece("montadora_1", 3, 0, 0),
                new FactoryTest.Piece("acumulador", 0, 3, 0));
    }

    @Test
    void accumulatorChargesWithSurplusAndCoversTheShortage() {
        World w = powered();
        List<Building> b = storageLayout(w);
        Accumulator acc = entity(w, b.get(4), Accumulator.class);
        Producer assembler = entity(w, b.get(3), Producer.class);
        assertSame(w.factory().power().of(acc), w.factory().power().of(assembler));
        FluidTest.net(w, b.get(0)).offer("vapor", 100);
        run(w, 2);
        // ninguém consome: o motor carrega o acumulador a 300 kW (o máximo dele)
        assertEquals(Status.CHARGING, acc.status());
        assertEquals(300, acc.flow(), 1e-6);
        assertTrue(acc.stored() > 500 && acc.stored() <= 600, "guardado: " + acc.stored());
        assertEquals(300.0 / 900, entity(w, b.get(1), Generator.class).load(), 1e-6, "o motor gera só para carregar");

        // sem motor, o acumulador sustenta a montadora
        Building motor = b.get(1);
        assertTrue(w.remove(motor.x(), motor.y()).isOk());
        double before = acc.stored();
        assertNull(w.factory().setRecipe(b.get(3).id(), "engrenagem"));
        for (int i = 0; i < Factory.TICKS_PER_SECOND; i++) {
            feedGears(assembler);
            w.tick();
        }
        assertEquals(Status.WORKING, assembler.status());
        assertEquals(Status.DISCHARGING, acc.status());
        assertEquals(-150, acc.flow(), 1e-6);
        assertEquals(1.0, w.factory().power().of(assembler).satisfaction, 1e-9);
        assertTrue(acc.stored() < before - 100, "gastou: " + (before - acc.stored()));
    }

    @Test
    void emptyAccumulatorAloneGivesNoPower() {
        World w = powered();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("poste", 2, 1, 0),
                new FactoryTest.Piece("montadora_1", 3, 0, 0),
                new FactoryTest.Piece("acumulador", 0, 0, 0));
        Producer assembler = entity(w, b.get(1), Producer.class);
        assertNull(w.factory().setRecipe(b.get(1).id(), "engrenagem"));
        feedGears(assembler);
        run(w, 0.5);
        assertEquals(Status.NO_POWER, assembler.status());
        assertEquals(Status.IDLE, entity(w, b.get(2), Accumulator.class).status());
    }

    @Test
    void storedEnergySurvivesSaveAndLoad() {
        World w = powered();
        List<Building> b = storageLayout(w);
        FluidTest.net(w, b.get(0)).offer("vapor", 100);
        run(w, 1);
        double stored = entity(w, b.get(4), Accumulator.class).stored();
        assertTrue(stored > 0);
        World copy = new World(DATA, w.snapshot());
        assertEquals(stored, entity(copy, b.get(4), Accumulator.class).stored(), 1e-6);
    }

    @Test
    void refinedFuelGeneratorIsTheStrongestPerTile() {
        World w = powered();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("tubulacao", -1, 0, 0),
                new FactoryTest.Piece("gerador_combustivel", 0, 0, 0),
                new FactoryTest.Piece("poste", 2, 0, 0),
                new FactoryTest.Piece("montadora_1", 3, 0, 0));
        Producer assembler = entity(w, b.get(3), Producer.class);
        Generator gen = entity(w, b.get(1), Generator.class);
        assertNull(w.factory().setRecipe(b.get(3).id(), "engrenagem"));
        FluidTest.net(w, b.get(0)).offer("combustivel_refinado", 50);
        for (int i = 0; i < Factory.TICKS_PER_SECOND; i++) {
            feedGears(assembler);
            w.tick();
        }
        assertEquals(Status.WORKING, assembler.status());
        assertEquals(150.0 / 3000, gen.load(), 1e-6);
        double perTile = 3000.0 / 4;
        for (String other : List.of("motor_vapor", "turbina_gas")) {
            var m = DATA.machines().get(other);
            assertTrue(perTile > m.power() / (m.width() * m.height()), "mais forte por tile que " + other);
        }
    }

    @Test
    void fusionPlantBurnsCoresBroughtByHandOrBelt() {
        World w = powered();
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("usina_fusao", 0, 0, 0),
                new FactoryTest.Piece("poste", 4, 1, 0),
                new FactoryTest.Piece("montadora_1", 5, 0, 0),
                new FactoryTest.Piece("esteira", 1, 4, 0));   // aponta para o norte, para dentro da usina
        Generator plant = entity(w, b.get(0), Generator.class);
        Producer assembler = entity(w, b.get(2), Producer.class);
        assertNull(w.factory().setRecipe(b.get(2).id(), "engrenagem"));
        feedGears(assembler);
        run(w, 0.2);
        assertEquals(Status.NO_POWER, assembler.status(), "usina sem núcleo");
        assertEquals(Status.NO_FUEL, plant.status());

        assertEquals(1, w.factory().refuel(b.get(0).id(), "nucleo_fusao", 1), "abastecida à mão");
        assertEquals(-1, w.factory().refuel(b.get(0).id(), "carvao", 1), "carvão não serve");
        for (int i = 0; i < Factory.TICKS_PER_SECOND; i++) {
            feedGears(assembler);
            w.tick();
        }
        assertEquals(Status.WORKING, assembler.status());
        assertEquals(150.0 / 30000, plant.load(), 1e-9);
        // 300 s a plena carga (+10% de eficiência): a 1/200 da carga, um núcleo dura horas
        assertTrue(plant.fuelSeconds() > 300, "núcleo guardado: " + plant.fuelSeconds() + " s");

        Belt belt = entity(w, b.get(3), Belt.class);
        assertTrue(belt.insert("nucleo_fusao", null));
        run(w, 2);
        assertEquals(1, plant.fuel().getOrDefault("nucleo_fusao", 0), "o núcleo da esteira entrou na usina");
    }

    /** Lugar livre para construir {@code machine} a partir de (x, y), para leste. */
    private static Building placeNear(World w, String machine, int x, int y) {
        for (int dx = 0; dx < 40; dx++) {
            for (int dy = 0; dy < 40; dy++) {
                var r = w.place(machine, x + dx, y + dy, 0);
                if (r.isOk()) return r.building();
            }
        }
        throw new AssertionError("sem lugar para " + machine);
    }

    /** Subestação (3x3) e, a leste, uma rede de postes com uma montadora; o poste fica na área da subestação. */
    private record Station(Building substation, Building pole, Building assembler) {}

    private static Station station(World w) {
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("subestacao", 0, 0, 0),
                new FactoryTest.Piece("poste", 5, 1, 0), new FactoryTest.Piece("montadora_1", 7, 0, 0));
        return new Station(b.get(0), b.get(1), b.get(2));
    }

    @Test
    void highVoltageCarriesPowerFarAwayThroughSubstations() {
        World w = powered();
        Station far = station(w);
        Producer assembler = entity(w, far.assembler(), Producer.class);
        assertNull(w.factory().setRecipe(far.assembler().id(), "engrenagem"));
        Building src = placeNear(w, "subestacao", far.substation().x() + 180, far.substation().y());
        Building plant = placeNear(w, "usina_fusao", src.x() - 5, src.y());
        Power p = w.factory().power();
        PowerNetwork local = p.of(assembler);
        assertNotSame(p.of(w.factory().entity(src.id())), local.line, "180 tiles: longe demais sem torre");

        placeNear(w, "torre_alta_tensao", far.substation().x() + 90, far.substation().y());
        local = p.of(assembler);
        PowerNetwork line = p.of(w.factory().entity(src.id()));
        assertSame(line, local.line, "a torre do meio liga as duas subestações");
        assertSame(line, p.of(w.factory().entity(plant.id())), "a usina liga direto na subestação");
        assertEquals(3, w.factory().powerLines().nodes().size());
        assertEquals(2, w.factory().powerLines().lines().size(), "três nós, dois cabos");

        assertEquals(1, w.factory().refuel(plant.id(), "nucleo_fusao", 1));
        for (int i = 0; i < Factory.TICKS_PER_SECOND; i++) {
            feedGears(assembler);
            w.tick();
        }
        local = p.of(assembler);
        assertEquals(Status.WORKING, assembler.status());
        assertEquals(1.0, local.satisfaction, 1e-9);
        assertEquals(150, local.imported, 1e-6);
        assertEquals(150, local.line.transferred, 1e-6);
        assertEquals(150.0 / 30000, entity(w, plant, Generator.class).load(), 1e-9, "sem perda na linha");
    }

    @Test
    void copperWiresLimitWhatALocalNetworkGets() {
        World w = powered();
        Station s = station(w);
        Producer assembler = entity(w, s.assembler(), Producer.class);
        Building plant = placeNear(w, "usina_fusao", s.substation().x(), s.substation().y() + 3);
        Power p = w.factory().power();
        assertSame(p.of(w.factory().entity(s.substation().id())), p.of(w.factory().entity(plant.id())));
        w.factory().refuel(plant.id(), "nucleo_fusao", 1);
        for (int i = 0; i < 3; i++) {
            p.draw(assembler, 20_000);
            w.tick();
        }
        PowerNetwork local = p.of(assembler);
        assertEquals(5000, local.supplied, 1e-6, "20 MW pedidos, os fios levam 5");
        assertEquals(0.25, local.satisfaction, 1e-6);
        assertEquals(5000.0 / 30000, entity(w, plant, Generator.class).load(), 1e-9, "o excesso não é gerado");
        // direto na subestação, a mesma máquina recebe tudo
        PowerNetwork line = local.line;
        line.requested += 20_000;
        w.tick();
        assertEquals(20_000, line.supplied, 1e-6);
        assertEquals(1.0, line.satisfaction, 1e-9);
    }

    @Test
    void accumulatorsOfOneNetworkHelpAnotherThroughTheLine() {
        World w = powered();
        Station s = station(w);
        Producer assembler = entity(w, s.assembler(), Producer.class);
        Building acc = placeNear(w, "acumulador", s.substation().x(), s.substation().y() + 3);
        Accumulator a = entity(w, acc, Accumulator.class);
        a.apply(5000.0 * Factory.TICKS_PER_SECOND);   // cheio
        Power p = w.factory().power();
        w.tick();
        p.draw(assembler, 150);
        w.tick();
        PowerNetwork local = p.of(assembler);
        assertSame(p.of(a), local.line);
        assertEquals(1.0, local.satisfaction, 1e-9);
        assertEquals(-150, a.flow(), 1e-6);
        assertEquals(150, local.imported, 1e-6);
    }

    @Test
    void polesDoNotLinkToTowers() {
        World w = powered();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("poste", 0, 0, 0),
                new FactoryTest.Piece("torre_alta_tensao", 2, 0, 0));
        Power p = w.factory().power();
        assertNotSame(p.of(w.factory().entity(b.get(0).id())), p.of(w.factory().entity(b.get(1).id())));
        assertNull(p.of(w.factory().entity(b.get(0).id())).line, "só subestação liga postes à linha");
    }

    @Test
    void wireDrawingNeedsNoElectricity() {
        World w = powered();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("trefiladora", 0, 0, 0));
        Producer mill = entity(w, b.getFirst(), Producer.class);
        assertEquals(1, w.factory().refuel(mill.id(), "carvao", 1));
        mill.insert("placa_cobre", null);
        run(w, 3);
        assertEquals(2, mill.outputs().get("fio_cobre"));
    }
}
