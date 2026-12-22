package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

/**
 * Acumulador: guarda até {@link Machine#capacity()} kJ. Carrega com o que os geradores da rede podem dar e
 * ninguém está usando, e descarrega quando eles não dão conta. Carrega e descarrega no máximo a
 * {@link Machine#power()} kW. Quem decide quanto é {@link PowerNetwork}.
 */
final class Accumulator extends Entity {

    private double stored;
    /** kW no último tick: positivo carregando, negativo descarregando. */
    private double flow;

    Accumulator(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    double stored() {
        return stored;
    }

    double storage() {
        return machine.capacity();
    }

    double flow() {
        return flow;
    }

    double fraction() {
        return storage() > 0 ? stored / storage() : 0;
    }

    /** kW que pode dar neste tick. */
    double dischargeable() {
        return Math.min(machine.power(), stored * Factory.TICKS_PER_SECOND);
    }

    /** kW que ainda pode receber neste tick. */
    double chargeable() {
        return Math.min(machine.power(), (storage() - stored) * Factory.TICKS_PER_SECOND);
    }

    /** Aplica o fluxo deste tick (kW; positivo carrega). */
    void apply(double kw) {
        flow = kw;
        stored = Math.max(0, Math.min(storage(), stored + kw / Factory.TICKS_PER_SECOND));
    }

    void disconnect() {
        flow = 0;
    }

    Status status() {
        if (flow > 1e-6) return Status.CHARGING;
        if (flow < -1e-6) return Status.DISCHARGING;
        return Status.IDLE;
    }

    @Override
    void tick() {
    }

    @Override
    boolean insert(String item, Entity from) {
        return false;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, null, null, 0, false, null, null, stored);
    }

    @Override
    void load(BuildingState s) {
        stored = Math.max(0, Math.min(storage(), s.amount()));
    }
}
