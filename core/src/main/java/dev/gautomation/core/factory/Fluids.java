package dev.gautomation.core.factory;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * As redes de fluido da fábrica. São refeitas quando algo é construído ou removido: antes, cada rede
 * devolve o conteúdo aos seus tubos; depois, cada rede nova soma o que os tubos dela guardam.
 * Se tubos com fluidos diferentes forem ligados, fica o fluido em maior quantidade e o resto se perde.
 */
final class Fluids {

    private final Factory factory;
    private long version = -1;
    private List<FluidNetwork> networks = List.of();

    Fluids(Factory factory) {
        this.factory = factory;
    }

    /** A rede de um tubo, refazendo as redes se a fábrica mudou. */
    FluidNetwork of(Pipe p) {
        refresh();
        return p.network;
    }

    List<FluidNetwork> networks() {
        refresh();
        return networks;
    }

    /** Esquece as redes sem devolver o conteúdo: os tubos acabaram de ser carregados de um save. */
    void forget() {
        networks = List.of();
        version = -1;
    }

    /** Passa o conteúdo das redes para os tubos (antes de salvar). */
    void sync() {
        refresh();
        networks.forEach(FluidNetwork::distribute);
    }

    private void refresh() {
        if (version == factory.topology()) return;
        networks.forEach(FluidNetwork::distribute);
        List<FluidNetwork> out = new ArrayList<>();
        Set<Pipe> seen = new HashSet<>();
        for (Entity e : factory.entities()) {
            if (!(e instanceof Pipe start) || seen.contains(start)) continue;
            List<Pipe> members = new ArrayList<>();
            ArrayDeque<Pipe> queue = new ArrayDeque<>();
            queue.add(start);
            seen.add(start);
            while (!queue.isEmpty()) {
                Pipe p = queue.poll();
                members.add(p);
                for (Dir d : Dir.values()) {
                    for (Entity n : p.edge(d)) {
                        if (n instanceof Pipe q && seen.add(q)) queue.add(q);
                    }
                }
                if (Tunnels.peer(p) instanceof Pipe q && seen.add(q)) queue.add(q);   // tubo subterrâneo
            }
            Map<String, Double> totals = new TreeMap<>();
            for (Pipe p : members) {
                if (p.heldFluid() != null) totals.merge(p.heldFluid(), p.heldAmount(), Double::sum);
            }
            String fluid = null;
            double amount = 0;
            for (var t : totals.entrySet()) {
                if (t.getValue() > amount) {
                    fluid = t.getKey();
                    amount = t.getValue();
                }
            }
            FluidNetwork n = new FluidNetwork(members, fluid, amount);
            members.forEach(p -> p.network = n);
            out.add(n);
        }
        networks = out;
        version = factory.topology();
    }
}
