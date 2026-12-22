package dev.gautomation.core.factory;

import java.util.List;

/**
 * Uma rede elétrica: postes ligados entre si, os geradores e as máquinas que eles alcançam. A cada tick os
 * geradores fornecem o que as máquinas pediram no tick anterior; se não dá para todas, todas desaceleram na
 * mesma proporção ({@link #satisfaction}). Só a thread do tick usa.
 */
final class PowerNetwork {

    final List<Pole> poles;
    final List<Entity> consumers;
    final List<Generator> generators;

    /** kW pedidos durante o tick em andamento; vira {@link #demand} no próximo. */
    double requested;
    double demand;
    double capacity;
    double supplied;
    double satisfaction;

    PowerNetwork(List<Pole> poles, List<Entity> consumers, List<Generator> generators) {
        this.poles = List.copyOf(poles);
        this.consumers = List.copyOf(consumers);
        this.generators = List.copyOf(generators);
    }

    void tick() {
        demand = requested;
        requested = 0;
        double[] avail = new double[generators.size()];
        capacity = 0;
        for (int i = 0; i < avail.length; i++) {
            avail[i] = generators.get(i).available();
            capacity += avail[i];
        }
        if (capacity <= 1e-9) satisfaction = 0;
        else if (demand <= 1e-9) satisfaction = 1;
        else satisfaction = Math.min(1, capacity / demand);
        supplied = Math.min(demand, capacity);
        for (int i = 0; i < avail.length; i++) {
            generators.get(i).draw(capacity > 0 ? supplied * avail[i] / capacity : 0);
        }
    }
}
