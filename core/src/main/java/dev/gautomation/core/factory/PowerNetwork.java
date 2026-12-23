package dev.gautomation.core.factory;

import java.util.ArrayList;
import java.util.List;

/**
 * Uma rede elétrica: postes ligados entre si (ou torres e subestações, ou estações de micro-ondas), os geradores, os
 * acumuladores e as máquinas que eles alcançam. Os fios levam no máximo {@link #limit} kW. Quem reparte a energia
 * entre as redes é {@link PowerGrid}. Só a thread do tick usa.
 */
final class PowerNetwork {

    static final double EPS = 1e-9;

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
    /** Enlace de micro-ondas: só estações, sem máquinas; em {@link #locals} ficam as linhas ligadas a ele. */
    final boolean microwave;
    /** Enlace: fração perdida no caminho. */
    final double loss;
    /** Linha de alta tensão: o enlace de micro-ondas em que está ligada, ou null. */
    PowerNetwork link;
    /** Linha: kW recebidos por micro-ondas; negativo, enviados. */
    double wireless;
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
    /** Linha ou enlace: kW que está levando de uma rede para outra (no enlace, já sem a perda). */
    double transferred;
    double satisfaction;

    private double[] avail, out, in;
    /** kW que os acumuladores ainda aceitam no tick. */
    private double room;
    double generated, discharged, charged;

    PowerNetwork(List<Pole> poles, List<Entity> consumers, List<Generator> generators, List<Accumulator> accumulators) {
        this.poles = List.copyOf(poles);
        this.consumers = List.copyOf(consumers);
        this.generators = List.copyOf(generators);
        this.accumulators = List.copyOf(accumulators);
        double min = Double.MAX_VALUE;
        for (Pole p : poles) if (p.machine.limit() > 0) min = Math.min(min, p.machine.limit());
        this.limit = min;
        this.highVoltage = !poles.isEmpty() && poles.getFirst().highVoltage();
        this.microwave = !poles.isEmpty() && poles.getFirst().microwave();
        this.loss = poles.stream().mapToDouble(p -> p.machine.loss()).max().orElse(0);
    }

    /** Lê o que cada peça pode dar ou receber e atende a própria rede com os próprios geradores. */
    void begin() {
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
        transferred = 0;
        wireless = 0;
    }

    /** kW que os fios ainda aguentam: cada kW que entra na rede (gerado, descarregado ou recebido) conta uma vez. */
    double headroom() {
        return Math.max(0, limit - generated - discharged - Math.max(0, imported));
    }

    double surplus() {
        return Math.min(Math.max(0, capacity - generated), headroom());
    }

    double lack() {
        return Math.min(Math.max(0, demand - supplied), headroom());
    }

    double beltLack() {
        return Math.min(Math.max(0, beltDemand - beltKw), headroom());
    }

    double spareReserve() {
        return Math.min(Math.max(0, reserve - discharged), headroom());
    }

    double spareRoom() {
        return Math.min(Math.max(0, room - charged), headroom());
    }

    void finish(boolean anySource) {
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
