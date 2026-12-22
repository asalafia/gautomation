package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Divisor: recebe itens e os distribui entre as construções da frente, alternando.
 * <ul>
 *   <li>O "Divisor com Prioridade" tenta sempre a primeira saída antes.</li>
 *   <li>O "Divisor com Filtro" manda o item escolhido só pela saída da esquerda (olhando na direção da
 *       seta) e o resto só pela da direita. Sem filtro escolhido, divide como o comum.</li>
 * </ul>
 */
final class Splitter extends Entity {

    static final int BUFFER = 2;

    private final ArrayDeque<String> buffer = new ArrayDeque<>(BUFFER);
    private final boolean priority;
    private final boolean filtering;
    private String filter;
    private int next;

    Splitter(Factory f, Building b, Machine m) {
        super(f, b, m);
        this.priority = m.id().contains("prioridade");
        this.filtering = m.id().contains("filtro");
    }

    boolean filtering() {
        return filtering;
    }

    String filter() {
        return filter;
    }

    void setFilter(String item) {
        filter = item;
    }

    List<String> buffered() {
        return List.copyOf(buffer);
    }

    /** As construções nos dois tiles da frente: [esquerda, direita] olhando na direção da seta. */
    private Entity[] sides() {
        int x0, y0, sx, sy;
        switch (dir) {
            case N -> { x0 = building.x(); y0 = building.y() - 1; sx = 1; sy = 0; }
            case E -> { x0 = building.x() + width; y0 = building.y(); sx = 0; sy = 1; }
            case S -> { x0 = building.x() + width - 1; y0 = building.y() + height; sx = -1; sy = 0; }
            default -> { x0 = building.x() - 1; y0 = building.y() + height - 1; sx = 0; sy = -1; }
        }
        int n = dir == Dir.N || dir == Dir.S ? width : height;
        return new Entity[]{factory.at(x0, y0), factory.at(x0 + (n - 1) * sx, y0 + (n - 1) * sy)};
    }

    @Override
    void tick() {
        if (buffer.isEmpty()) return;
        String item = buffer.peekFirst();
        if (filtering && filter != null) {
            Entity target = sides()[item.equals(filter) ? 0 : 1];
            if (target != null && target != this && target.insert(item, this)) buffer.pollFirst();
            return;
        }
        int used = pushFront(item, priority ? 0 : next);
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
        return new BuildingState(id(), filter, null, null, next, false, items);
    }

    @Override
    void load(BuildingState s) {
        buffer.clear();
        s.items().stream().limit(BUFFER).forEach(i -> buffer.addLast(i.item()));
        next = (int) s.progress();
        filter = filtering && s.recipe() != null && isSolid(s.recipe()) ? s.recipe() : null;
    }
}
