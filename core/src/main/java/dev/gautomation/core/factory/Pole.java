package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

/**
 * Poste elétrico: liga-se aos postes a até {@link Machine#wire()} tiles e abastece as máquinas que têm algum
 * tile a até {@link Machine#supply()} tiles dele. Quem calcula a rede é {@link Power}; o poste em si não faz nada.
 */
final class Pole extends Entity {

    Pole(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    /** Centro do poste, em tiles. */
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
