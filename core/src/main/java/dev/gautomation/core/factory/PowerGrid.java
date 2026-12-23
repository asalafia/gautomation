package dev.gautomation.core.factory;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

/**
 * Redes que trocam energia entre si: as de postes por uma linha de alta tensão, e as linhas por um enlace de
 * micro-ondas, que perde uma parte no caminho. A cada tick:
 * <ol>
 *   <li>a sobra dos geradores cobre a falta das máquinas;</li>
 *   <li>os acumuladores cobrem o que ainda falta; se não basta, as máquinas da rede desaceleram na mesma proporção;</li>
 *   <li>a sobra dos geradores acelera as esteiras, que nunca tiram energia das máquinas nem dos acumuladores;</li>
 *   <li>o que ainda sobra nos geradores carrega os acumuladores.</li>
 * </ol>
 * Cada passo acontece primeiro dentro da própria rede, depois pela linha e por último por micro-ondas, respeitando
 * o limite dos postes, da linha e do enlace.
 */
final class PowerGrid {

    /** De onde a energia sai e para onde vai em cada passo. */
    private enum Flow {
        MACHINES(PowerNetwork::surplus, PowerNetwork::lack),
        RESERVES(PowerNetwork::spareReserve, PowerNetwork::lack),
        BELTS(PowerNetwork::surplus, PowerNetwork::beltLack),
        CHARGING(PowerNetwork::surplus, PowerNetwork::spareRoom);

        final ToDoubleFunction<PowerNetwork> from, to;

        Flow(ToDoubleFunction<PowerNetwork> from, ToDoubleFunction<PowerNetwork> to) {
            this.from = from;
            this.to = to;
        }

        void give(PowerNetwork n, double kw) {
            if (this == RESERVES) n.discharged += kw;
            else n.generated += kw;
        }

        void take(PowerNetwork n, double kw) {
            switch (this) {
                case MACHINES, RESERVES -> n.supplied += kw;
                case BELTS -> n.beltKw += kw;
                case CHARGING -> n.charged += kw;
            }
        }
    }

    /** Uma linha com as redes ligadas a ela, ou uma rede de postes sozinha ({@code line} null). */
    private static final class Group {
        final PowerNetwork line;
        final List<PowerNetwork> members = new ArrayList<>();
        /** kW que a linha ainda aguenta neste tick. */
        double left;

        Group(PowerNetwork n) {
            line = n.highVoltage ? n : null;
            members.addAll(n.locals);
            members.add(n);
        }

        double sum(ToDoubleFunction<PowerNetwork> f) {
            double s = 0;
            for (PowerNetwork n : members) s += f.applyAsDouble(n);
            return s;
        }
    }

    private final List<Group> groups = new ArrayList<>();
    private final PowerNetwork link;
    /** kW entregues que o enlace ainda aguenta neste tick. */
    private double linkLeft;

    /** Uma rede de postes sozinha, uma linha, ou um enlace de micro-ondas com as linhas dele. */
    PowerGrid(PowerNetwork root) {
        link = root.microwave ? root : null;
        for (PowerNetwork n : root.microwave ? root.locals : List.of(root)) groups.add(new Group(n));
    }

    void tick() {
        double sources = 0;
        for (Group g : groups) {
            g.left = g.line == null ? 0 : g.line.limit;
            for (PowerNetwork n : g.members) {
                n.begin();
                sources += n.capacity + n.reserve;
            }
        }
        linkLeft = 0;
        if (link != null) {
            link.begin();
            linkLeft = link.limit;
        }
        for (Group g : groups) {
            for (PowerNetwork n : g.members) n.offered = Math.min(n.limit, n.capacity + reachable(g, n));
        }
        run(Flow.MACHINES);
        run(Flow.RESERVES);
        // para esteiras vazias agora; com pedido, vale a conta do fim
        for (Group g : groups) {
            for (PowerNetwork n : g.members) {
                n.beltShare = Math.min(n.headroom(), n.surplus() + reachable(g, n)) > PowerNetwork.EPS ? 1 : 0;
            }
        }
        run(Flow.BELTS);
        run(Flow.CHARGING);
        for (Group g : groups) {
            for (PowerNetwork n : g.members) n.finish(sources > PowerNetwork.EPS);
            if (g.line != null) g.line.transferred = g.line.limit - g.left;
        }
        if (link != null) {
            link.finish(sources > PowerNetwork.EPS);
            link.transferred = link.limit - linkLeft;
        }
    }

    /** kW de geradores com sobra que chegariam a {@code n} pela linha e por micro-ondas. */
    private double reachable(Group g, PowerNetwork n) {
        double kw = g.sum(PowerNetwork::surplus) - n.surplus();
        if (link != null) {
            double far = 0;
            for (Group o : groups) if (o != g) far += Math.min(o.left, o.sum(PowerNetwork::surplus));
            kw += Math.min(linkLeft, far * (1 - link.loss));
        }
        return Math.max(0, Math.min(g.left, kw));
    }

    private void run(Flow f) {
        for (Group g : groups) {
            for (PowerNetwork n : g.members) {
                double kw = Math.min(f.from.applyAsDouble(n), f.to.applyAsDouble(n));
                if (kw <= 0) continue;
                f.give(n, kw);
                f.take(n, kw);
            }
            double from = g.sum(f.from), to = g.sum(f.to), moved = Math.min(g.left, Math.min(from, to));
            if (moved <= PowerNetwork.EPS) continue;
            for (PowerNetwork n : g.members) {
                double give = moved * f.from.applyAsDouble(n) / from, take = moved * f.to.applyAsDouble(n) / to;
                f.give(n, give);
                f.take(n, take);
                n.imported += take - give;
            }
            g.left -= moved;
        }
        if (link != null && linkLeft > PowerNetwork.EPS) overLink(f);
    }

    /** Entre linhas: depois da troca dentro de cada uma, só sobra ou só falta em cada linha. */
    private void overLink(Flow f) {
        int n = groups.size();
        double[] from = new double[n], to = new double[n];
        double sent = 0, wanted = 0;
        for (int i = 0; i < n; i++) {
            Group g = groups.get(i);
            from[i] = Math.min(g.left, g.sum(f.from));
            to[i] = Math.min(g.left, g.sum(f.to));
            if (from[i] > PowerNetwork.EPS) to[i] = 0;
            sent += from[i];
            wanted += to[i];
        }
        double keep = 1 - link.loss;
        double arrives = Math.min(linkLeft, Math.min(sent * keep, wanted));
        if (arrives <= PowerNetwork.EPS) return;
        double leaves = arrives / keep;
        for (int i = 0; i < n; i++) {
            Group g = groups.get(i);
            double give = leaves * from[i] / sent, take = arrives * to[i] / wanted;
            share(g, f.from, give, (net, kw) -> {
                f.give(net, kw);
                net.imported -= kw;
            });
            share(g, f.to, take, (net, kw) -> {
                f.take(net, kw);
                net.imported += kw;
            });
            g.left -= give + take;
            g.line.wireless += take - give;
        }
        linkLeft -= arrives;
    }

    private interface Move {
        void apply(PowerNetwork n, double kw);
    }

    /** Reparte {@code kw} entre as redes do grupo na proporção de {@code weight}. */
    private static void share(Group g, ToDoubleFunction<PowerNetwork> weight, double kw, Move move) {
        if (kw <= 0) return;
        double total = g.sum(weight);
        for (PowerNetwork n : g.members) move.apply(n, kw * weight.applyAsDouble(n) / total);
    }
}
