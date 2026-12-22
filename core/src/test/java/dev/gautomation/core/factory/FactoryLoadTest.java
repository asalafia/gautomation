package dev.gautomation.core.factory;

import dev.gautomation.core.sim.World;
import dev.gautomation.core.sim.WorldState;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Deposit;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Carga: milhares de cadeias mineradora → 8 esteiras → baú espalhadas pelo mapa.
 * O orçamento de um tick a 20/s é 50 ms; o teste exige folga grande.
 */
class FactoryLoadTest {

    @Test
    void thousandsOfEntitiesFitInTheTickBudget() {
        World w = FactoryTest.newWorld();
        int chains = 0;
        int radius = 14;   // chunks
        for (int cy = -radius; cy <= radius; cy++) {
            for (int cx = -radius; cx <= radius; cx++) {
                Chunk c = w.map().chunk(cx, cy);
                for (Deposit d : c.deposits()) {
                    if (!w.buildings().extractableBy("mineradora").contains(d.resource())) continue;
                    chains += tryChain(w, d.x(), d.y());
                    chains += tryChain(w, d.x() - 1, d.y() + 3);
                }
            }
        }
        int entities = w.factory().size();
        assertTrue(entities > 5000, "poucas entidades para um teste de carga: " + entities);

        for (int i = 0; i < 200; i++) w.tick();   // aquece o JIT e enche as esteiras
        int ticks = 400;
        long worst = 0, start = System.nanoTime();
        for (int i = 0; i < ticks; i++) {
            long t0 = System.nanoTime();
            w.tick();
            worst = Math.max(worst, System.nanoTime() - t0);
        }
        double avgMs = (System.nanoTime() - start) / 1e6 / ticks;
        System.out.printf("Carga: %d cadeias, %d entidades: tick médio %.3f ms, pior %.3f ms%n",
                chains, entities, avgMs, worst / 1e6);
        assertTrue(avgMs < 10, "tick médio de " + avgMs + " ms");
    }

    private static int tryChain(World w, int x, int y) {
        if (!w.buildings().check(w.map(), "mineradora", x, y, 1).isOk()) return 0;
        for (int i = 0; i < 8; i++) {
            if (!w.buildings().check(w.map(), "esteira", x + 2 + i, y, 1).isOk()) return 0;
        }
        if (!w.buildings().check(w.map(), "bau", x + 10, y, 0).isOk()) return 0;
        w.place("mineradora", x, y, 1);
        for (int i = 0; i < 8; i++) w.place("esteira", x + 2 + i, y, 1);
        w.place("bau", x + 10, y, 0);
        return 1;
    }
}
