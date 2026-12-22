package dev.gautomation.core.factory;

import java.util.List;

/**
 * Uma rede elétrica: postes ligados entre si, os geradores, os acumuladores e as máquinas que eles alcançam.
 * A cada tick:
 * <ol>
 *   <li>os geradores fornecem o que as máquinas pediram no tick anterior;</li>
 *   <li>se não dão conta, os acumuladores cobrem a diferença;</li>
 *   <li>se ainda falta, todas as máquinas desaceleram na mesma proporção ({@link #satisfaction});</li>
 *   <li>se sobra potência nos geradores, ela carrega os acumuladores.</li>
 * </ol>
 * Só a thread do tick usa.
 */
final class PowerNetwork {

    final List<Pole> poles;
    final List<Entity> consumers;
    final List<Generator> generators;
    final List<Accumulator> accumulators;

    /** kW pedidos durante o tick em andamento; vira {@link #demand} no próximo. */
    double requested;
    double demand;
    /** kW que os geradores podem dar agora. */
    double capacity;
    /** kW que os acumuladores podem dar agora. */
    double reserve;
    /** kW entregues às máquinas. */
    double supplied;
    /** kW líquidos para os acumuladores: positivo carregando, negativo descarregando. */
    double charging;
    double satisfaction;

    PowerNetwork(List<Pole> poles, List<Entity> consumers, List<Generator> generators, List<Accumulator> accumulators) {
        this.poles = List.copyOf(poles);
        this.consumers = List.copyOf(consumers);
        this.generators = List.copyOf(generators);
        this.accumulators = List.copyOf(accumulators);
    }

    PowerNetwork(List<Pole> poles, List<Entity> consumers, List<Generator> generators) {
        this(poles, consumers, generators, List.of());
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
        double[] out = new double[accumulators.size()];
        double[] in = new double[accumulators.size()];
        double room = 0;
        reserve = 0;
        for (int i = 0; i < out.length; i++) {
            out[i] = accumulators.get(i).dischargeable();
            in[i] = accumulators.get(i).chargeable();
            reserve += out[i];
            room += in[i];
        }

        double fromGenerators = Math.min(demand, capacity);
        double fromAccumulators = Math.min(demand - fromGenerators, reserve);
        supplied = fromGenerators + fromAccumulators;
        double total = capacity + reserve;
        if (total <= 1e-9) satisfaction = 0;
        else if (demand <= 1e-9) satisfaction = 1;
        else satisfaction = Math.min(1, total / demand);

        double charge = Math.min(capacity - fromGenerators, room);
        double generated = fromGenerators + charge;
        for (int i = 0; i < avail.length; i++) {
            generators.get(i).draw(capacity > 0 ? generated * avail[i] / capacity : 0);
        }
        // cada acumulador descarrega ou carrega na proporção do que pode
        for (int i = 0; i < out.length; i++) {
            double kw = 0;
            if (fromAccumulators > 0 && reserve > 0) kw -= fromAccumulators * out[i] / reserve;
            if (charge > 0 && room > 0) kw += charge * in[i] / room;
            accumulators.get(i).apply(kw);
        }
        charging = charge - fromAccumulators;
    }

    double stored() {
        double s = 0;
        for (Accumulator a : accumulators) s += a.stored();
        return s;
    }

    double storage() {
        double s = 0;
        for (Accumulator a : accumulators) s += a.storage();
        return s;
    }
}
