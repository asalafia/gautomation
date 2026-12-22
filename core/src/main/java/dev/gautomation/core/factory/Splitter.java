package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Divisor: recebe itens e os distribui entre as construções da frente, alternando.
 * O "Divisor com Prioridade" tenta sempre a primeira saída antes. O filtro ainda não existe:
 * o "Divisor com Filtro" se comporta como o divisor comum.
 */
final class Splitter extends Entity {

    static final int BUFFER = 2;

    private final ArrayDeque<String> buffer = new ArrayDeque<>(BUFFER);
    private final boolean priority;

    java.util.List<String> buffered() {
        return java.util.List.copyOf(buffer);
    }
    private int next;

    Splitter(Factory f, Building b, Machine m) {
        super(f, b, m);
        this.priority = m.id().contains("prioridade");
    }

    @Override
    void tick() {
        if (buffer.isEmpty()) return;
        int used = pushFront(buffer.peekFirst(), priority ? 0 : next);
        if (used >= 0) {
            buffer.pollFirst();
            next = used + 1;
        }
    }

    @Override
    boolean insert(String item, Entity from) {
        if (buffer.size() >= BUFFER || !isSolid(item) || (from != null && faces(from))) return false;
        buffer.addLast(item);
        return true;
    }

    @Override
    BuildingState save() {
        List<BeltItem> items = new ArrayList<>();
        buffer.forEach(i -> items.add(new BeltItem(i, 0)));
        return new BuildingState(id(), null, null, null, next, false, items);
    }

    @Override
    void load(BuildingState s) {
        buffer.clear();
        s.items().stream().limit(BUFFER).forEach(i -> buffer.addLast(i.item()));
        next = (int) s.progress();
    }
}
