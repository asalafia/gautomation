package dev.gautomation.core.factory;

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
 *   <li>Torres e subestações se ligam da mesma forma, só entre si, em linhas de alta tensão. Uma subestação
 *       liga direto na linha o que está na área dela, e também as redes de postes que têm um poste ali.</li>
 *   <li>Estações de micro-ondas se ligam entre si, sem fio, e cada uma leva a linha da subestação que a alcança.</li>
 * </ul>
 */
final class Power {

    private final Factory factory;
    private long version = -1;
    private List<PowerNetwork> networks = List.of();
    private Map<Entity, PowerNetwork> attached = Map.of();
    private List<PowerGrid> grids = List.of();
    private PowerLines lines = PowerLines.NONE;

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
        for (PowerGrid g : grids) g.tick();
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

    /**
     * Uma esteira pede {@code kw} para andar mais rápido (0 = não pede agora). Só recebe o que sobra nos geradores.
     * Devolve a fração que a rede consegue dar (0 = sem sobra, ou fora de qualquer rede).
     */
    double drawOptional(Entity e, double kw) {
        PowerNetwork n = of(e);
        if (n == null) return 0;
        n.beltRequested += kw;
        return n.beltShare;
    }

    /** Fração que a rede da máquina daria agora, sem pedir nada. */
    double satisfaction(Entity e) {
        PowerNetwork n = of(e);
        return n == null ? 0 : n.satisfaction;
    }

    /** As linhas de alta tensão, para desenhar. */
    PowerLines lines() {
        refresh();
        return lines;
    }

    private void refresh() {
        if (version == factory.topology()) return;
        List<Pole> low = new ArrayList<>(), high = new ArrayList<>(), wireless = new ArrayList<>();
        for (Entity e : factory.entities()) if (e instanceof Pole p) (p.microwave() ? wireless : p.highVoltage() ? high : low).add(p);
        List<PowerNetwork> out = new ArrayList<>();
        Map<Entity, PowerNetwork> map = new IdentityHashMap<>();
        List<PowerLines.Line> cables = new ArrayList<>();
        for (List<Pole> members : components(wireless, cables)) out.add(network(members, map));
        // a alta tensão primeiro: o que está na área de uma subestação liga direto nela, sem passar pelos fios
        for (List<Pole> members : components(high, cables)) out.add(network(members, map));
        for (List<Pole> members : components(low, null)) out.add(network(members, map));
        for (PowerNetwork n : out) {
            if (!n.highVoltage) continue;
            for (Pole p : n.poles) {
                if (!p.supplies()) continue;
                for (Entity e : area(p)) {
                    if (!(e instanceof Pole q) || q.highVoltage()) continue;
                    PowerNetwork local = map.get(q);
                    if (local.microwave) {   // a estação leva a linha inteira para o enlace
                        if (n.link == null) {
                            n.link = local;
                            local.locals.add(n);
                        }
                        continue;
                    }
                    if (local.line != null) continue;
                    local.line = n;
                    n.locals.add(local);
                }
            }
        }
        for (Entity e : factory.entities()) {
            if (e instanceof Generator g) g.setConnected(map.containsKey(g));
            if (e instanceof Accumulator a && !map.containsKey(a)) a.disconnect();
        }
        List<PowerGrid> roots = new ArrayList<>();
        for (PowerNetwork n : out) if (n.line == null && n.link == null) roots.add(new PowerGrid(n));
        grids = roots;
        List<PowerLines.Node> nodes = new ArrayList<>();
        for (List<Pole> list : List.of(high, wireless)) {
            for (Pole p : list) nodes.add(new PowerLines.Node(p.cx(), p.cy(), p.machine.wire(), p.microwave()));
        }
        lines = nodes.isEmpty() ? PowerLines.NONE : new PowerLines(List.copyOf(nodes), List.copyOf(cables));
        networks = out;
        attached = map;
        version = factory.topology();
    }

    /** A rede desses nós, com o que eles abastecem e ainda não está em outra. */
    private PowerNetwork network(List<Pole> members, Map<Entity, PowerNetwork> map) {
        List<Entity> consumers = new ArrayList<>();
        List<Generator> generators = new ArrayList<>();
        List<Accumulator> accumulators = new ArrayList<>();
        int belts = 0;
        LinkedHashSet<Entity> reached = new LinkedHashSet<>();
        for (Pole p : members) {
            if (!p.supplies()) continue;
            for (Entity e : area(p)) {
                if (map.containsKey(e) || !reached.add(e)) continue;
                if (e instanceof Generator g) generators.add(g);
                else if (e instanceof Accumulator a) accumulators.add(a);
                else if (e.machine.usesPower()) consumers.add(e);
                else if (e.machine.isBoostable()) belts++;
                else reached.remove(e);
            }
        }
        PowerNetwork n = new PowerNetwork(members, consumers, generators, accumulators);
        n.belts = belts;
        for (Pole p : members) map.put(p, n);
        for (Entity e : reached) map.put(e, n);
        return n;
    }

    /** Construções com algum tile na área que o nó abastece. */
    private Set<Entity> area(Pole p) {
        Set<Entity> found = new LinkedHashSet<>();
        int r = p.machine.supply();
        for (int y = p.building.y() - r; y < p.building.y() + p.height + r; y++) {
            for (int x = p.building.x() - r; x < p.building.x() + p.width + r; x++) {
                Entity e = factory.at(x, y);
                if (e != null && e != p) found.add(e);
            }
        }
        return found;
    }

    /**
     * Grupos de nós ligados entre si. Com {@code cables}, junta nele a árvore de cabos mais curta de cada grupo
     * (Prim).
     */
    private static List<List<Pole>> components(List<Pole> poles, List<PowerLines.Line> cables) {
        List<List<Pole>> out = new ArrayList<>();
        int n = poles.size();
        boolean[] done = new boolean[n];
        for (int start = 0; start < n; start++) {
            if (done[start]) continue;
            List<Pole> members = new ArrayList<>();
            double[] best = new double[n];
            int[] parent = new int[n];
            java.util.Arrays.fill(best, Double.MAX_VALUE);
            java.util.Arrays.fill(parent, -1);
            int next = start;
            while (next >= 0) {
                Pole p = poles.get(next);
                done[next] = true;
                members.add(p);
                if (cables != null && parent[next] >= 0) {
                    Pole q = poles.get(parent[next]);
                    cables.add(new PowerLines.Line(q.cx(), q.cy(), p.cx(), p.cy(), p.microwave()));
                }
                int from = next;
                next = -1;
                for (int i = 0; i < n; i++) {
                    if (done[i]) continue;
                    Pole q = poles.get(i);
                    if (linked(p, q)) {
                        double d = Math.hypot(p.cx() - q.cx(), p.cy() - q.cy());
                        if (d < best[i]) {
                            best[i] = d;
                            parent[i] = from;
                        }
                    }
                    if (best[i] < Double.MAX_VALUE && (next < 0 || best[i] < best[next])) next = i;
                }
            }
            out.add(members);
        }
        return out;
    }

    private static boolean linked(Pole a, Pole b) {
        double reach = Math.min(a.machine.wire(), b.machine.wire());
        double dx = a.cx() - b.cx(), dy = a.cy() - b.cy();
        return dx * dx + dy * dy <= reach * reach + 1e-9;
    }
}
