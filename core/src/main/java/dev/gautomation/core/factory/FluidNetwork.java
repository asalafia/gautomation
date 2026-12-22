package dev.gautomation.core.factory;

import java.util.List;

/**
 * Tubos e tanques encostados uns nos outros formam uma rede: um só fluido, capacidade somada, e o
 * conteúdo é tratado como um todo (sem pressão nem vazão dentro da rede). Quando a rede está vazia,
 * aceita qualquer fluido. Só a thread do tick usa.
 */
final class FluidNetwork {

    private static final double EPS = 1e-6;

    final List<Pipe> members;
    final double capacity;
    private String fluid;
    private double amount;

    FluidNetwork(List<Pipe> members, String fluid, double amount) {
        this.members = List.copyOf(members);
        this.capacity = members.stream().mapToDouble(Pipe::capacity).sum();
        this.fluid = fluid;
        this.amount = Math.min(amount, capacity);
        if (this.amount < EPS) clear();
    }

    String fluid() {
        return fluid;
    }

    double amount() {
        return amount;
    }

    double space() {
        return capacity - amount;
    }

    /** Fração ocupada (0..1). */
    double fill() {
        return capacity > 0 ? amount / capacity : 0;
    }

    boolean accepts(String f) {
        return fluid == null || fluid.equals(f);
    }

    /** Põe até {@code qty} de {@code f}; devolve quanto coube. */
    double offer(String f, double qty) {
        if (qty <= 0 || !accepts(f)) return 0;
        double put = Math.min(qty, space());
        if (put <= 0) return 0;
        fluid = f;
        amount += put;
        return put;
    }

    /** Tira até {@code qty} de {@code f}; devolve quanto saiu. */
    double take(String f, double qty) {
        if (qty <= 0 || fluid == null || !fluid.equals(f)) return 0;
        double out = Math.min(qty, amount);
        amount -= out;
        if (amount < EPS) clear();
        return out;
    }

    private void clear() {
        amount = 0;
        fluid = null;
    }

    /** Devolve o conteúdo aos tubos, proporcional à capacidade de cada um (para salvar ou refazer a rede). */
    void distribute() {
        for (Pipe p : members) p.hold(fluid, capacity > 0 ? amount * p.capacity() / capacity : 0);
    }
}
