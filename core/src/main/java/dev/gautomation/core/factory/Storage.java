package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

import java.util.Map;
import java.util.TreeMap;

/** Baú ou armazém: recebe itens sólidos até a capacidade. Ainda não devolve itens (falta o jogador ou um insersor). */
final class Storage extends Entity {

    private final Map<String, Integer> contents = new TreeMap<>();
    private int total;

    Storage(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    @Override
    void tick() {
    }

    @Override
    boolean insert(String item, Entity from) {
        if (total >= machine.capacity() || !isSolid(item)) return false;
        contents.merge(item, 1, Integer::sum);
        total++;
        return true;
    }

    /** Refaz o total depois de mexer em {@link #contents()} por fora. */
    void recount() {
        total = contents.values().stream().mapToInt(Integer::intValue).sum();
    }

    int total() {
        return total;
    }

    Map<String, Integer> contents() {
        return contents;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, contents, null, 0, false, null);
    }

    @Override
    void load(BuildingState s) {
        contents.clear();
        total = 0;
        s.inputs().forEach((k, v) -> {
            int n = Math.max(0, Math.min(v, machine.capacity() - total));
            if (n > 0) {
                contents.put(k, n);
                total += n;
            }
        });
    }
}
