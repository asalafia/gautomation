package dev.gautomation.core.factory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Uma rede elétrica: postes ligados entre si (ou torres e subestações), os geradores, os acumuladores e as
 * máquinas que eles alcançam. Os fios levam no máximo {@link #limit} kW.
 * <p>
 * Redes de postes ligadas à mesma linha de alta tensão trocam energia por ela, até o limite da linha. A cada tick,
 * em {@link #tick(List, double)}:
 * <ol>
 *   <li>os geradores fornecem o que as máquinas da própria rede pediram no tick anterior;</li>
 *   <li>a sobra deles cobre a falta das outras redes da linha;</li>
 *   <li>os acumuladores cobrem o que ainda falta, primeiro na própria rede e depois nas outras;</li>
 *   <li>se ainda falta, as máquinas da rede desaceleram na mesma proporção ({@link #satisfaction});</li>
 *   <li>a sobra dos geradores acelera as esteiras, que nunca tiram energia das máquinas nem dos acumuladores;</li>
 *   <li>o que ainda sobra nos geradores carrega os acumuladores, na mesma ordem.</li>
 * </ol>
 * Só a thread do tick usa.
 */
final class PowerNetwork {

    private static final double EPS = 1e-9;

    final List<Pole> poles;
    final List<Entity> consumers;
    final List<Generator> generators;
    final List<Accumulator> accumulators;
    /** kW que os fios levam no máximo. */
    final double limit;
    /** Rede de torres e subestações. */
    final boolean highVoltage;
    /** Rede de postes: a linha de alta tensão em que está ligada, ou null. */
    PowerNetwork line;
    /** Linha de alta tensão: as redes de postes ligadas a ela. */
    final List<PowerNetwork> locals = new ArrayList<>();

    /** Esteiras na área da rede; o que pediram neste tick, no anterior, o que recebem e a fração do pedido. */
    int belts;
    double beltRequested;
    double beltDemand;
    double beltKw;
    double beltShare;

    /** kW pedidos durante o tick em andamento; vira {@link #demand} no próximo. */
    double requested;
    double demand;
    /** kW que os geradores da rede podem dar agora. */
    double capacity;
    /** kW de geradores ao alcance da rede agora: os dela e a sobra que chega pela linha, dentro do limite dos fios. */
    double offered;
    /** kW que os acumuladores podem dar agora. */
    double reserve;
    /** kW entregues às máquinas. */
    double supplied;
    /** kW líquidos para os acumuladores: positivo carregando, negativo descarregando. */
    double charging;
    /** kW recebidos da linha; negativo, enviados. */
    double imported;
    /** Linha de alta tensão: kW que ela está levando de uma rede para outra. */
    double transferred;
    double satisfaction;

    private double[] avail, out, in;
    /** kW que os acumuladores ainda aceitam no tick. */
    private double room;
    private double generated, discharged, charged;

    PowerNetwork(List<Pole> poles, List<Entity> consumers, List<Generator> generators, List<Accumulator> accumulators) {
        this.poles = List.copyOf(poles);
        this.consumers = List.copyOf(consumers);
        this.generators = List.copyOf(generators);
        this.accumulators = List.copyOf(accumulators);
        double min = Double.MAX_VALUE;
        for (Pole p : poles) if (p.machine.limit() > 0) min = Math.min(min, p.machine.limit());
        this.limit = min;
        this.highVoltage = !poles.isEmpty() && poles.getFirst().highVoltage();
    }

    /** Um tick de redes que trocam energia entre si por uma linha que leva até {@code lineLimit} kW. */
    static void tick(List<PowerNetwork> group, double lineLimit) {
        double total = 0;
        for (PowerNetwork n : group) {
            n.begin();
            total += n.capacity + n.reserve;
        }
        double spare = sum(group, PowerNetwork::surplus);
        for (PowerNetwork n : group) {
            double fromLine = Math.min(lineLimit, spare - n.surplus());
            n.offered = Math.min(n.limit, n.capacity + Math.max(0, fromLine));
        }

        double left = lineLimit;
        // sobra dos geradores → falta das outras redes
        double from = spare, to = sum(group, PowerNetwork::lack);
        double moved = Math.min(left, Math.min(from, to));
        if (moved > EPS) {
            for (PowerNetwork n : group) {
                double give = moved * n.surplus() / from, get = moved * n.lack() / to;
                n.generated += give;
                n.supplied += get;
                n.imported += get - give;
            }
            left -= moved;
        }
        // acumuladores: a própria rede, depois as outras
        for (PowerNetwork n : group) {
            double d = Math.min(n.lack(), n.reserve);
            n.supplied += d;
            n.discharged += d;
        }
        from = sum(group, PowerNetwork::spareReserve);
        to = sum(group, PowerNetwork::lack);
        moved = Math.min(left, Math.min(from, to));
        if (moved > EPS) {
            for (PowerNetwork n : group) {
                double give = moved * n.spareReserve() / from, get = moved * n.lack() / to;
                n.discharged += give;
                n.supplied += get;
                n.imported += get - give;
            }
            left -= moved;
        }
        // esteiras: só a sobra dos geradores, da própria rede e depois das outras
        from = sum(group, PowerNetwork::surplus);
        for (PowerNetwork n : group) {
            double own = n.surplus();
            boolean any = Math.min(n.headroom(), own + Math.min(left, from - own)) > EPS;
            n.beltShare = any ? 1 : 0;   // para quem está vazia agora; com pedido, vale a conta do fim
        }
        for (PowerNetwork n : group) {
            double b = Math.min(n.surplus(), n.beltDemand);
            n.generated += b;
            n.beltKw += b;
        }
        from = sum(group, PowerNetwork::surplus);
        to = sum(group, PowerNetwork::beltLack);
        moved = Math.min(left, Math.min(from, to));
        if (moved > EPS) {
            for (PowerNetwork n : group) {
                double give = moved * n.surplus() / from, get = moved * n.beltLack() / to;
                n.generated += give;
                n.beltKw += get;
                n.imported += get - give;
            }
            left -= moved;
        }
        // o que ainda sobra nos geradores carrega acumuladores: a própria rede, depois as outras
        for (PowerNetwork n : group) {
            double c = Math.min(n.surplus(), n.room);
            n.generated += c;
            n.charged += c;
        }
        from = sum(group, PowerNetwork::surplus);
        to = sum(group, PowerNetwork::spareRoom);
        moved = Math.min(left, Math.min(from, to));
        if (moved > EPS) {
            for (PowerNetwork n : group) {
                double give = moved * n.surplus() / from, get = moved * n.spareRoom() / to;
                n.generated += give;
                n.charged += get;
                n.imported += get - give;
            }
            left -= moved;
        }
        for (PowerNetwork n : group) {
            n.finish(total > EPS);
            n.transferred = lineLimit - left;
        }
    }

    private static double sum(List<PowerNetwork> group, ToDoubleFunction<PowerNetwork> f) {
        double s = 0;
        for (PowerNetwork n : group) s += f.applyAsDouble(n);
        return s;
    }

    /** Lê o que cada peça pode dar ou receber e atende a própria rede com os próprios geradores. */
    private void begin() {
        demand = requested;
        requested = 0;
        beltDemand = beltRequested;
        beltRequested = 0;
        beltKw = 0;
        avail = new double[generators.size()];
        capacity = 0;
        for (int i = 0; i < avail.length; i++) {
            avail[i] = generators.get(i).available();
            capacity += avail[i];
        }
        out = new double[accumulators.size()];
        in = new double[accumulators.size()];
        room = 0;
        reserve = 0;
        for (int i = 0; i < out.length; i++) {
            out[i] = accumulators.get(i).dischargeable();
            in[i] = accumulators.get(i).chargeable();
            reserve += out[i];
            room += in[i];
        }
        supplied = Math.min(Math.min(demand, limit), capacity);
        generated = supplied;
        discharged = 0;
        charged = 0;
        imported = 0;
    }

    /** kW que os fios ainda aguentam: cada kW que entra na rede (gerado, descarregado ou recebido) conta uma vez. */
    private double headroom() {
        return Math.max(0, limit - generated - discharged - Math.max(0, imported));
    }

    private double surplus() {
        return Math.min(Math.max(0, capacity - generated), headroom());
    }

    private double lack() {
        return Math.min(Math.max(0, demand - supplied), headroom());
    }

    private double beltLack() {
        return Math.min(Math.max(0, beltDemand - beltKw), headroom());
    }

    private double spareReserve() {
        return Math.min(Math.max(0, reserve - discharged), headroom());
    }

    private double spareRoom() {
        return Math.min(Math.max(0, room - charged), headroom());
    }

    private void finish(boolean anySource) {
        if (beltDemand > EPS) beltShare = Math.min(1, beltKw / beltDemand);
        if (!anySource) satisfaction = 0;
        else if (demand <= EPS) satisfaction = 1;
        else satisfaction = Math.min(1, supplied / demand);
        for (int i = 0; i < avail.length; i++) {
            generators.get(i).draw(capacity > 0 ? generated * avail[i] / capacity : 0);
        }
        // cada acumulador descarrega ou carrega na proporção do que pode
        for (int i = 0; i < out.length; i++) {
            double kw = 0;
            if (discharged > 0 && reserve > 0) kw -= discharged * out[i] / reserve;
            if (charged > 0 && room > 0) kw += charged * in[i] / room;
            accumulators.get(i).apply(kw);
        }
        charging = charged - discharged;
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
