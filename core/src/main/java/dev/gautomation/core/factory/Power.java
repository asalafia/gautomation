package dev.gautomation.core.factory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * As redes elétricas da fábrica, refeitas quando algo é construído ou removido.
 * <ul>
 *   <li>Dois postes se ligam se a distância entre os centros for no máximo o menor dos dois alcances
 *       ({@code wire}).</li>
 *   <li>Um poste abastece um quadrado de raio {@code supply} em volta dele; geradores, acumuladores e máquinas
 *       que usam energia com algum tile ali ficam na rede dele. Uma máquina alcançada por duas redes fica na primeira.</li>
 * </ul>
 */
final class Power {

    private final Factory factory;
    private long version = -1;
    private List<PowerNetwork> networks = List.of();
    private Map<Entity, PowerNetwork> attached = Map.of();

    Power(Factory factory) {
        this.factory = factory;
    }

    List<PowerNetwork> networks() {
        refresh();
        return networks;
    }

    /** A rede de uma construção (poste, gerador ou máquina que usa energia), ou null. */
    PowerNetwork of(Entity e) {
        refresh();
        return attached.get(e);
    }

    /** Distribui a energia deste tick, com o que foi pedido no anterior. Roda antes das entidades. */
    void tick() {
        refresh();
        for (PowerNetwork n : networks) n.tick();
    }

    /**
     * Uma máquina pede {@code kw} para trabalhar este tick. Devolve a fração que a rede consegue dar agora
     * (0 = sem energia, ou fora de qualquer rede).
     */
    double draw(Entity e, double kw) {
        PowerNetwork n = of(e);
        if (n == null) return 0;
        n.requested += kw;
        return n.satisfaction;
    }

    /** Fração que a rede da máquina daria agora, sem pedir nada. */
    double satisfaction(Entity e) {
        PowerNetwork n = of(e);
        return n == null ? 0 : n.satisfaction;
    }

    private void refresh() {
        if (version == factory.topology()) return;
        List<Pole> poles = new ArrayList<>();
        for (Entity e : factory.entities()) if (e instanceof Pole p) poles.add(p);
        Set<Pole> seen = new LinkedHashSet<>();
        List<PowerNetwork> out = new ArrayList<>();
        Map<Entity, PowerNetwork> map = new IdentityHashMap<>();
        Set<Generator> stillConnected = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
        for (Pole start : poles) {
            if (!seen.add(start)) continue;
            List<Pole> members = new ArrayList<>();
            ArrayDeque<Pole> queue = new ArrayDeque<>();
            queue.add(start);
            while (!queue.isEmpty()) {
                Pole p = queue.poll();
                members.add(p);
                for (Pole q : poles) {
                    if (!seen.contains(q) && linked(p, q)) {
                        seen.add(q);
                        queue.add(q);
                    }
                }
            }
            LinkedHashSet<Entity> reached = new LinkedHashSet<>();
            for (Pole p : members) {
                int r = p.machine.supply();
                int x0 = p.building.x() - r, y0 = p.building.y() - r;
                int x1 = p.building.x() + p.width - 1 + r, y1 = p.building.y() + p.height - 1 + r;
                for (int y = y0; y <= y1; y++) {
                    for (int x = x0; x <= x1; x++) {
                        Entity e = factory.at(x, y);
                        if (e == null || map.containsKey(e)) continue;
                        if (e instanceof Generator || e instanceof Accumulator || e.machine.usesPower()) reached.add(e);
                    }
                }
            }
            List<Entity> consumers = new ArrayList<>();
            List<Generator> generators = new ArrayList<>();
            List<Accumulator> accumulators = new ArrayList<>();
            for (Entity e : reached) {
                if (e instanceof Generator g) generators.add(g);
                else if (e instanceof Accumulator a) accumulators.add(a);
                else consumers.add(e);
            }
            PowerNetwork n = new PowerNetwork(members, consumers, generators, accumulators);
            for (Pole p : members) map.put(p, n);
            for (Entity e : reached) map.put(e, n);
            generators.forEach(g -> { g.setConnected(true); stillConnected.add(g); });
            out.add(n);
        }
        for (Entity e : factory.entities()) {
            if (e instanceof Generator g && !stillConnected.contains(g)) g.setConnected(false);
            if (e instanceof Accumulator a && !map.containsKey(a)) a.disconnect();
        }
        networks = out;
        attached = map;
        version = factory.topology();
    }

    private static boolean linked(Pole a, Pole b) {
        double reach = Math.min(a.machine.wire(), b.machine.wire());
        double dx = a.cx() - b.cx(), dy = a.cy() - b.cy();
        return dx * dx + dy * dy <= reach * reach + 1e-9;
    }
}
