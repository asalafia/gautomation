package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

/**
 * Nó de rede elétrica: poste, torre de alta tensão, subestação ou estação de micro-ondas. Liga-se aos nós do mesmo tipo de rede a até
 * {@link Machine#wire()} tiles; postes e subestações abastecem as máquinas que têm algum tile a até
 * {@link Machine#supply()} tiles deles. Quem calcula a rede é {@link Power}; o nó em si não faz nada.
 */
final class Pole extends Entity {

    Pole(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    /** Torre ou subestação. */
    boolean highVoltage() {
        return machine.isHighVoltage();
    }

    boolean microwave() {
        return machine.isMicrowave();
    }

    /** Se abastece uma área: as torres só transportam. */
    boolean supplies() {
        return !"tower".equals(machine.role()) && !machine.isMicrowave();
    }

    /** Centro, em tiles. */
    double cx() {
        return building.x() + width / 2.0;
    }

    double cy() {
        return building.y() + height / 2.0;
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
        return new BuildingState(id(), null, null, null, 0, false, null);
    }

    @Override
    void load(BuildingState s) {
    }
}
