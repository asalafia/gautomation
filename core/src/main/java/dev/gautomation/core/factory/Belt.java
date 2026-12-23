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
    /** Tick em que cada item entrou: nele o item já andou (na esteira anterior) e não anda de novo. */
    private final long[] entered = new long[MAX_ITEMS];
    private int count;
    /** Último tick em que esta esteira rodou. */
    private long ticked = -1;
    /** Fração da energia pedida que a rede está dando (0 = velocidade normal, 1 = bônus inteiro). */
    private double powered;

    Belt(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    /** Tiles por tick, com o bônus de esteiras pesquisado e o da energia. */
    double speedPerTick() {
        return BASE_SPEED * machine.speed() * (1 + factory.research().bonus("belt_speed"))
                * (1 + machine.boost() * powered) / Factory.TICKS_PER_SECOND;
    }

    double powered() {
        return powered;
    }

    @Override
    void tick() {
        // vazia não gasta energia
        if (machine.isBoostable()) powered = factory.power().drawOptional(this, count > 0 ? machine.power() : 0);
        ticked = factory.now();
        double step = speedPerTick();
        int i = 0;
        while (i < count) {
            double to = entered[i] == factory.now() ? pos[i] : pos[i] + step;
            if (i > 0) {
                pos[i] = Math.max(pos[i], Math.min(to, pos[i - 1] - SPACING));
            } else if (to >= 1.0 && deliver(items[0], to - 1.0)) {
                removeFirst();
                continue;   // o seguinte passa a ser o da frente
            } else {
                pos[0] = Math.max(pos[0], Math.min(to, 1.0));
            }
            i++;
        }
    }

    /** Passa o item para o que está na frente; {@code over} é o quanto ele já andou além da saída. */
    private boolean deliver(String item, double over) {
        Entity target = Tunnels.isTunnel(this) && Tunnels.isEntrance(this) ? Tunnels.peer(this) : null;
        if (target == null) {
            List<Entity> f = front();
            target = f.isEmpty() ? null : f.getFirst();
        }
        if (target instanceof Belt b) return b.insertAt(item, this, over);
        return target != null && target.insert(item, this);
    }

    /**
     * Onde o último item vai estar no fim deste tick, no mínimo: se a esteira ainda não rodou, ele ainda vai andar.
     * Sem isso, a vazão dependeria da ordem em que as esteiras foram construídas. Vazia: infinito.
     */
    private double lastPosition() {
        if (count == 0) return Double.MAX_VALUE;
        if (ticked == factory.now()) return pos[count - 1];
        double step = speedPerTick(), limit = 1.0, p = 0;
        for (int i = 0; i < count; i++) {
            p = Math.max(pos[i], Math.min(entered[i] == factory.now() ? pos[i] : pos[i] + step, limit));
            limit = p - SPACING;
        }
        return p;
    }

    private void removeFirst() {
        System.arraycopy(items, 1, items, 0, count - 1);
        System.arraycopy(pos, 1, pos, 0, count - 1);
        System.arraycopy(entered, 1, entered, 0, count - 1);
        items[--count] = null;
    }

    @Override
    boolean insert(String item, Entity from) {
        return insertAt(item, from, 0);
    }

    private boolean insertAt(String item, Entity from, double at) {
        double last = lastPosition();
        if (count == MAX_ITEMS || last < SPACING) return false;
        if (from != null && faces(from)) return false;
        if (!isSolid(item)) return false;
        items[count] = item;
        // rápido o bastante para atravessar esta esteira inteira no mesmo tick (só se ela estiver vazia)
        if (count == 0 && at >= 1.0 && deliver(item, at - 1.0)) return true;
        pos[count] = Math.max(0, Math.min(at, count == 0 ? 1.0 : last - SPACING));
        entered[count] = factory.now();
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
            entered[count] = -1;
            count++;
        });
    }
}
