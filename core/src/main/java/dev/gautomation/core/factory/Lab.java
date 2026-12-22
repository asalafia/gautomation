package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

/**
 * Laboratório: entrega direto na pesquisa atual o que ela ainda precisa. Aceita itens sólidos de
 * esteiras e máquinas encostadas e puxa fluidos dos tubos encostados, em qualquer lado. O que a
 * pesquisa não precisa é recusado (a esteira para), em vez de ir para o Núcleo.
 */
final class Lab extends Entity {

    static final int FLUID_PER_TICK = 50;
    private int received;

    Lab(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    /** Total de itens e unidades de fluido entregues por este laboratório. */
    int received() {
        return received;
    }

    @Override
    void tick() {
        var research = factory.research();
        if (research.current() == null) return;
        for (Dir d : Dir.values()) {
            for (Entity e : edge(d)) {
                if (!(e instanceof Pipe p)) continue;
                FluidNetwork n = factory.fluids().of(p);
                if (n.fluid() == null) continue;
                String f = n.fluid();
                int qty = (int) Math.min(Math.min(FLUID_PER_TICK, research.needs(f)), Math.floor(n.amount()));
                if (qty <= 0) continue;
                int got = research.deliver(f, qty);
                n.take(f, got);
                received += got;
            }
        }
    }

    @Override
    boolean insert(String item, Entity from) {
        if (!isSolid(item) || factory.research().deliver(item, 1) != 1) return false;
        received++;
        return true;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, null, null, received, false, null);
    }

    @Override
    void load(BuildingState s) {
        received = (int) s.progress();
    }
}
