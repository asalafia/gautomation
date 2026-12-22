package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

import java.util.ArrayList;
import java.util.List;

/**
 * Esteira de uma faixa. Os itens andam da entrada (0) para a saída (1) e mantêm distância mínima;
 * na saída, passam para o que estiver na frente. Esteiras aceitam itens de trás e dos lados, nunca
 * da construção para a qual apontam (seria uma esteira de frente para a outra).
 * <p>
 * Esteira subterrânea ({@code tunnel} > 0): a entrada de um túnel entrega na saída, por baixo do que houver
 * entre as duas ({@link Tunnels}); sozinha, funciona como esteira comum.
 */
final class Belt extends Entity {

    static final double SPACING = 0.25;
    /** Tiles por segundo na velocidade 1. */
    static final double BASE_SPEED = 2.0;
    static final int MAX_ITEMS = 5;

    private final String[] items = new String[MAX_ITEMS];
    private final double[] pos = new double[MAX_ITEMS];   // índice 0 = mais à frente
    private int count;
    Belt(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    /** Tiles por tick, com o bônus de esteiras pesquisado. */
    double speedPerTick() {
        return BASE_SPEED * machine.speed() * (1 + factory.research().bonus("belt_speed")) / Factory.TICKS_PER_SECOND;
    }

    @Override
    void tick() {
        double step = speedPerTick();
        for (int i = 0; i < count; i++) {
            double limit = i == 0 ? 1.0 : pos[i - 1] - SPACING;
            pos[i] = Math.max(pos[i], Math.min(pos[i] + step, limit));
        }
        if (count > 0 && pos[0] >= 1.0) {
            Entity target = Tunnels.isTunnel(this) && Tunnels.isEntrance(this) ? Tunnels.peer(this) : null;
            if (target == null) {
                List<Entity> f = front();
                target = f.isEmpty() ? null : f.getFirst();
            }
            if (target != null && target.insert(items[0], this)) removeFirst();
        }
    }

    private void removeFirst() {
        System.arraycopy(items, 1, items, 0, count - 1);
        System.arraycopy(pos, 1, pos, 0, count - 1);
        items[--count] = null;
    }

    @Override
    boolean insert(String item, Entity from) {
        if (count == MAX_ITEMS || (count > 0 && pos[count - 1] < SPACING)) return false;
        if (from != null && faces(from)) return false;
        if (!isSolid(item)) return false;
        items[count] = item;
        pos[count] = 0;
        count++;
        return true;
    }

    List<BeltItem> items() {
        List<BeltItem> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(new BeltItem(items[i], pos[i]));
        return out;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, null, null, 0, false, items());
    }

    @Override
    void load(BuildingState s) {
        count = 0;
        // ordena da frente para trás e respeita o limite
        s.items().stream().sorted((a, b) -> Double.compare(b.pos(), a.pos())).limit(MAX_ITEMS).forEach(it -> {
            items[count] = it.item();
            pos[count] = Math.max(0, Math.min(1, it.pos()));
            count++;
        });
    }
}
