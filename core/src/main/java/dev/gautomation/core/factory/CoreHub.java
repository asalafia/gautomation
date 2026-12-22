package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.build.Buildings;
import dev.gautomation.core.model.Machine;

import java.util.List;

/**
 * O Núcleo Central (3x3 na origem) como parte da fábrica: recebe qualquer item sólido de esteiras e
 * máquinas encostadas, e puxa fluido dos tubos encostados, tudo para o estoque comum da pesquisa.
 * Não é uma construção do save: existe sempre.
 */
final class CoreHub extends Entity {

    static final Machine MACHINE = new Machine("nucleo_central", "Núcleo Central", "pesquisa", 1, List.of(), 1,
            true, true, 2 * Buildings.CORE_HALF + 1, 2 * Buildings.CORE_HALF + 1, null, 0, null, null);
    static final Building BUILDING = new Building(0, MACHINE.id(), -Buildings.CORE_HALF, -Buildings.CORE_HALF, 0);
    /** Fluido puxado por tick de cada rede encostada. */
    static final int FLUID_PER_TICK = 100;

    CoreHub(Factory f) {
        super(f, BUILDING, MACHINE);
    }

    static boolean covers(int x, int y) {
        return Math.abs(x) <= Buildings.CORE_HALF && Math.abs(y) <= Buildings.CORE_HALF;
    }

    @Override
    void tick() {
        for (Dir d : Dir.values()) {
            for (Entity e : edge(d)) {
                if (!(e instanceof Pipe p)) continue;
                FluidNetwork n = factory.fluids().of(p);
                if (n.fluid() == null) continue;
                String f = n.fluid();
                int qty = (int) Math.min(FLUID_PER_TICK, Math.floor(n.amount()));
                if (qty > 0) n.take(f, factory.research().store(f, qty));
            }
        }
    }

    @Override
    boolean insert(String item, Entity from) {
        return isSolid(item) && factory.research().store(item, 1) == 1;
    }

    @Override
    BuildingState save() {
        throw new UnsupportedOperationException("o Núcleo não vai para o save das construções");
    }

    @Override
    void load(BuildingState s) {
    }
}
