package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

/**
 * Bomba ou válvula de retenção: liga a rede de trás à rede da frente, só nesse sentido.
 * <ul>
 *   <li>A bomba empurra até {@link #PUMP_RATE} unidades por segundo (vezes a velocidade), mesmo para
 *       uma rede mais cheia.</li>
 *   <li>A válvula só deixa passar enquanto a frente está proporcionalmente menos cheia que a traseira,
 *       e nunca de volta.</li>
 * </ul>
 * Por ficarem entre as redes, bombas e válvulas também as separam: cada lado pode ter um fluido.
 */
final class FluidMover extends Entity {

    /** Unidades por segundo na velocidade 1. */
    static final double PUMP_RATE = 200;

    private final boolean valve;
    private final double perTick;
    /** Média móvel do que passou, em unidades por segundo, para a inspeção. */
    private double flow;

    FluidMover(Factory f, Building b, Machine m) {
        super(f, b, m);
        this.valve = "valve".equals(m.role());
        this.perTick = PUMP_RATE * m.speed() / Factory.TICKS_PER_SECOND;
    }

    double flow() {
        return flow;
    }

    FluidNetwork from() {
        return networkOn(edge(back()));
    }

    FluidNetwork to() {
        return networkOn(front());
    }

    private FluidNetwork networkOn(java.util.List<Entity> side) {
        for (Entity e : side) if (e instanceof Pipe p) return factory.fluids().of(p);
        return null;
    }

    @Override
    void tick() {
        double moved = move();
        flow = flow * 0.9 + moved * Factory.TICKS_PER_SECOND * 0.1;
        if (flow < 1e-3) flow = 0;
    }

    private double move() {
        FluidNetwork from = from(), to = to();
        if (from == null || to == null || from == to || from.fluid() == null) return 0;
        String f = from.fluid();
        if (!to.accepts(f)) return 0;
        double qty = Math.min(perTick * (1 + factory.research().bonus("pipe_throughput")), from.amount());
        if (valve) {
            // o que iguala as frações: (a - x)/A = (b + x)/B
            double equalize = (from.amount() * to.capacity - to.amount() * from.capacity) / (from.capacity + to.capacity);
            qty = Math.min(qty, equalize);
        }
        if (qty <= 0) return 0;
        double moved = to.offer(f, qty);
        from.take(f, moved);
        return moved;
    }

    @Override
    boolean insert(String item, Entity from) {
        return false;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, null, null, 0, false, null);
    }

    @Override
    void load(BuildingState s) {
    }
}
