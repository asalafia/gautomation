package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import org.junit.jupiter.api.Test;

import java.util.List;

import static dev.gautomation.core.factory.FactoryTest.DATA;
import static dev.gautomation.core.factory.FactoryTest.newWorld;
import static dev.gautomation.core.factory.FactoryTest.placeLayout;
import static dev.gautomation.core.factory.FactoryTest.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FluidTest {

    static FluidNetwork net(World w, Building b) {
        return w.factory().fluids().of((Pipe) w.factory().entity(b.id()));
    }

    @Test
    void connectedPipesAndTankShareOneNetwork() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("tubulacao", 0, 0, 0),
                new FactoryTest.Piece("tubulacao", 1, 0, 0), new FactoryTest.Piece("tanque", 2, 0, 0),
                new FactoryTest.Piece("tubulacao", 6, 0, 0));
        FluidNetwork n = net(w, b.get(0));
        assertSame(n, net(w, b.get(2)));
        assertEquals(3, n.members.size());
        assertEquals(100 + 100 + 5000, n.capacity, 1e-9);
        assertNotSame(n, net(w, b.get(3)), "tubo solto é outra rede");
    }

    @Test
    void extractionPumpFillsPipesThroughItsFront() {
        World w = newWorld();
        Building pump = null;
        outer:
        for (int y = -64; y <= 64; y++) {
            for (int x = -64; x <= 64; x++) {
                if (w.buildings().check(w.map(), "bomba_extracao", x, y, 1).isOk()
                        && w.buildings().check(w.map(), "tubulacao", x + 1, y, 0).isOk()
                        && w.buildings().check(w.map(), "tubulacao", x + 2, y, 0).isOk()
                        && w.buildings().check(w.map(), "tubulacao", x - 1, y, 0).isOk()) {
                    pump = w.place("bomba_extracao", x, y, 1).building();
                    break outer;
                }
            }
        }
        assertNotNull(pump);
        Building front = w.place("tubulacao", pump.x() + 1, pump.y(), 0).building();
        w.place("tubulacao", pump.x() + 2, pump.y(), 0);
        Building behind = w.place("tubulacao", pump.x() - 1, pump.y(), 0).building();
        run(w, 3);
        FluidNetwork n = net(w, front);
        assertEquals("agua", n.fluid());
        assertTrue(n.amount() >= 20, "água nos tubos: " + n.amount());   // 20 por ciclo de 1 s (÷ riqueza)
        assertNull(net(w, behind).fluid(), "atrás da bomba não sai nada");
    }

    @Test
    void boilerTakesWaterFromTheSideAndSendsSteamForward() {
        World w = newWorld();
        // caldeira 2x3 virada para leste ocupa 3x2; tubo de água a oeste, tubo + tanque de vapor a leste
        List<Building> b = placeLayout(w, 64,
                new FactoryTest.Piece("tubulacao", -1, 0, 0),
                new FactoryTest.Piece("caldeira", 0, 0, 1),
                new FactoryTest.Piece("tubulacao", 3, 0, 0),
                new FactoryTest.Piece("tanque", 4, 0, 0));
        FluidNetwork water = net(w, b.get(0));
        water.offer("agua", 100);
        Producer boiler = (Producer) w.factory().entity(b.get(1).id());
        boiler.insert("carvao", null);
        assertEquals("vapor", boiler.recipe().id(), "carvão só serve para a receita de vapor com carvão");

        for (int i = 0; i < 4 * Factory.TICKS_PER_SECOND; i++) {
            boiler.insert("carvao", null);   // guarda só 2: alimenta como uma esteira faria
            w.tick();
        }
        FluidNetwork steam = net(w, b.get(2));
        assertEquals("vapor", steam.fluid());
        assertTrue(steam.amount() >= 30, "vapor: " + steam.amount());
        assertTrue(water.amount() <= 60, "água restante: " + water.amount());
        assertEquals("agua", water.fluid(), "a entrada não recebe vapor");
    }

    @Test
    void machineChoosesRecipeFromPipedFluid() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("tubulacao", -1, 0, 0),
                new FactoryTest.Piece("eletrolisador", 0, 0, 1), new FactoryTest.Piece("tubulacao", 3, 0, 0));
        net(w, b.get(0)).offer("agua", 100);
        run(w, 3);
        Producer p = (Producer) w.factory().entity(b.get(1).id());
        assertEquals("eletrolise_agua", p.recipe().id());
        // hidrogênio e oxigênio disputam o mesmo tubo de saída: fica um, o outro espera
        FluidNetwork out = net(w, b.get(2));
        assertNotNull(out.fluid());
    }

    @Test
    void pumpMovesOneWay() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("tubulacao", 0, 0, 0),
                new FactoryTest.Piece("bomba_tubulacao", 1, 0, 1), new FactoryTest.Piece("tubulacao", 2, 0, 0));
        FluidNetwork back = net(w, b.get(0)), front = net(w, b.get(2));
        front.offer("agua", 50);
        run(w, 1);
        assertEquals(0, back.amount(), 1e-9, "não volta");
        back.offer("agua", 50);
        run(w, 1);
        assertEquals(0, back.amount(), 1e-9);
        assertEquals(100, front.amount(), 1e-9);
        // 200/s: com 100 de espaço já ocupado, nada mais passa
        back.offer("agua", 30);
        run(w, 1);
        assertEquals(30, back.amount(), 1e-9);
    }

    @Test
    void valveEqualizesButNeverFlowsBack() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("tubulacao", 0, 1, 0),
                new FactoryTest.Piece("valvula_retencao", 1, 1, 1), new FactoryTest.Piece("tanque", 2, 0, 0));
        FluidNetwork pipe = net(w, b.get(0)), tank = net(w, b.get(2));
        pipe.offer("agua", 100);
        run(w, 2);
        assertEquals(pipe.fill(), tank.fill(), 1e-6);
        tank.offer("agua", 2000);
        double before = pipe.amount();
        run(w, 2);
        assertEquals(before, pipe.amount(), 1e-9, "a válvula não devolve");
    }

    @Test
    void joiningDifferentFluidsKeepsTheLargerAndRemovingLosesTheShare() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("tubulacao", 0, 0, 0),
                new FactoryTest.Piece("tubulacao", 2, 0, 0));
        net(w, b.get(0)).offer("agua", 80);
        net(w, b.get(1)).offer("vapor", 30);
        Building mid = w.place("tubulacao", b.get(0).x() + 1, b.get(0).y(), 0).building();
        FluidNetwork n = net(w, mid);
        assertEquals("agua", n.fluid());
        assertEquals(80, n.amount(), 1e-9);
        w.remove(mid.x(), mid.y());
        // a água estava dividida por capacidade (3 × 100): sobram 2/3, mas só a do primeiro tubo ficou ligada a ele
        assertEquals(80.0 / 3, net(w, b.get(0)).amount(), 1e-9);
        assertEquals(80.0 / 3, net(w, b.get(1)).amount(), 1e-9);
    }

    @Test
    void fluidsSurviveSaveAndLoad() {
        World w = newWorld();
        List<Building> b = placeLayout(w, 64, new FactoryTest.Piece("tubulacao", 0, 0, 0), new FactoryTest.Piece("tanque", 1, 0, 0));
        net(w, b.get(0)).offer("petroleo", 1234.5);
        WorldState s = w.snapshot();
        World other = new World(DATA, WorldState.newWorld(1));
        other.restore(s);
        FluidNetwork n = net(other, b.get(1));
        assertEquals("petroleo", n.fluid());
        assertEquals(1234.5, n.amount(), 1e-6);
        assertEquals(s.states(), other.snapshot().states());
    }

    @Test
    void oldSaveWithoutFluidsLoads() {
        World w = newWorld();
        placeLayout(w, 64, new FactoryTest.Piece("tubulacao", 0, 0, 0));
        WorldState s = w.snapshot();
        WorldState v4 = new WorldState(4, s.tick(), s.seed(), s.buildings(), s.nextBuildingId(), s.states());
        World other = new World(DATA, v4);
        assertEquals(WorldState.CURRENT_FORMAT, other.snapshot().formatVersion());
    }
}
