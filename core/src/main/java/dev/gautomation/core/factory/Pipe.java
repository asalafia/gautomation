package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

/**
 * Tubo ou tanque: guarda fluido como parte de uma {@link FluidNetwork}. Enquanto a rede existe, o
 * conteúdo é dela; aqui fica só a parte de cada peça, usada para salvar e para refazer as redes.
 * A tubulação subterrânea também se liga à outra ponta do túnel ({@link Tunnels}).
 */
final class Pipe extends Entity {

    private String fluid;
    private double amount;
    FluidNetwork network;

    Pipe(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    int capacity() {
        return machine.capacity();
    }

    boolean isTank() {
        return "tank".equals(machine.role());
    }

    String heldFluid() {
        return fluid;
    }

    double heldAmount() {
        return amount;
    }

    void hold(String fluid, double amount) {
        this.amount = Math.max(0, Math.min(amount, capacity()));
        this.fluid = this.amount > 0 ? fluid : null;
    }

    @Override
    void tick() {
    }

    @Override
    boolean insert(String item, Entity from) {
        return false;   // itens sólidos não entram em tubos
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, null, null, 0, false, null, fluid, amount);
    }

    @Override
    void load(BuildingState s) {
        hold(s.fluid(), s.amount());
    }
}
