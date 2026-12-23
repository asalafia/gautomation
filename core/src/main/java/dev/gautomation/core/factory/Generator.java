package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;

import java.util.Map;
import java.util.TreeMap;

/**
 * Gerador: queima combustível para fornecer até {@link Machine#power()} kW à rede elétrica dos postes que o
 * alcançam. Só queima na medida do que a rede consome: a meia carga, o combustível dura o dobro.
 * <ul>
 *   <li>Combustível fluido (vapor do motor a vapor) vem dos tubos encostados em qualquer lado.</li>
 *   <li>Combustível sólido chega por esteira ou pelas mãos do jogador, como nas máquinas a combustível.</li>
 *   <li>Cada unidade dá {@code fuel} segundos a plena carga (mais com {@code fuel_efficiency}).</li>
 *   <li>Com {@code coolant}, gasta água na proporção da carga; sem água ele só para, sem dano.</li>
 *   <li>Com {@code waste}, cada unidade queimada deixa um resto, que sai pela frente. Com {@link #WASTE_CAP}
 *       guardados, não queima outra unidade até alguém retirar.</li>
 *   <li>No sandbox fornece a potência toda sem queimar nada.</li>
 * </ul>
 */
final class Generator extends Entity {

    /** Unidades de fluido guardadas dentro do gerador. */
    static final int FLUID_CAP = 20;
    /** Unidades de combustível sólido guardadas. */
    static final int FUEL_CAP = 20;
    static final double FLUID_PER_TICK = 50;
    /** Restos de combustível que cabem no gerador. */
    static final int WASTE_CAP = 10;
    /** Segundos de resfriamento a plena carga guardados. */
    static final double COOLANT_SECONDS = 2;

    private final Map<String, Integer> fuel = new TreeMap<>();
    private final Map<String, Integer> waste = new TreeMap<>();
    private final Map<String, Double> coolant = new TreeMap<>();
    private String fluid;
    private double fluidStock;
    /** Ticks a plena carga que restam do combustível já queimado. */
    private double burn;
    /** Fração da potência usada no último tick. */
    private double load;
    private boolean connected;

    Generator(Factory f, Building b, Machine m) {
        super(f, b, m);
    }

    private boolean free() {
        return factory.research().unlockAll();
    }

    private double ticksPerUnit(String item) {
        Double s = machine.fuel().get(item);
        return s == null ? 0 : s * Factory.TICKS_PER_SECOND * (1 + factory.research().bonus("fuel_efficiency"));
    }

    @Override
    void tick() {
        pullFluid();
        pullCoolant();
        if (!waste.isEmpty()) {
            var e = waste.entrySet().iterator().next();
            if (pushFront(e.getKey(), 0) >= 0) waste.merge(e.getKey(), -1, (a, b) -> a + b == 0 ? null : a + b);
        }
    }

    private void pullCoolant() {
        machine.coolant().forEach((f, rate) -> {
            for (Dir d : Dir.values()) {
                for (Entity e : edge(d)) {
                    double want = rate * COOLANT_SECONDS - coolant.getOrDefault(f, 0.0);
                    if (want <= 1e-9 || !(e instanceof Pipe p)) continue;
                    double got = factory.fluids().of(p).take(f, want);
                    if (got > 0) coolant.merge(f, got, Double::sum);
                }
            }
        });
    }

    /** Fração da carga que o resfriamento guardado aguenta neste tick. */
    private double cooled() {
        double f = 1;
        for (var c : machine.coolant().entrySet()) {
            f = Math.min(f, coolant.getOrDefault(c.getKey(), 0.0) * Factory.TICKS_PER_SECOND / c.getValue());
        }
        return f;
    }

    private boolean wasteFull() {
        return !machine.waste().isEmpty() && waste.values().stream().mapToInt(Integer::intValue).sum() >= WASTE_CAP;
    }

    private void leaveWaste(String burned) {
        String w = machine.waste().get(burned);
        if (w != null) waste.merge(w, 1, Integer::sum);
    }

    private void pullFluid() {
        double want = FLUID_CAP - fluidStock;
        if (want < 1) return;
        for (Dir d : Dir.values()) {
            for (Entity e : edge(d)) {
                if (!(e instanceof Pipe p)) continue;
                FluidNetwork n = factory.fluids().of(p);
                String f = n.fluid();
                if (f == null || !machine.fuel().containsKey(f) || (fluid != null && !fluid.equals(f))) continue;
                double got = n.take(f, Math.min(Math.min(want, FLUID_PER_TICK), n.amount()));
                if (got <= 0) continue;
                fluid = f;
                fluidStock += got;
                want -= got;
                if (want < 1) return;
            }
        }
    }

    /** Queima combustível até ter pelo menos um tick a plena carga, se houver. */
    private void refill() {
        while (burn < 1 && !wasteFull()) {
            if (fluid != null && fluidStock >= 1) {
                fluidStock -= 1;
                burn += ticksPerUnit(fluid);
                leaveWaste(fluid);
                if (fluidStock < 1e-9) { fluidStock = 0; fluid = null; }
                continue;
            }
            var it = fuel.entrySet().iterator();
            if (!it.hasNext()) return;
            var e = it.next();
            burn += ticksPerUnit(e.getKey());
            leaveWaste(e.getKey());
            if (e.getValue() == 1) it.remove();
            else e.setValue(e.getValue() - 1);
        }
    }

    /** kW que pode fornecer neste tick. Chamado por {@link Power} uma vez por tick. */
    double available() {
        if (free()) return machine.power();
        double cooled = cooled();
        if (cooled < 1e-9) return 0;
        refill();
        return machine.power() * Math.min(cooled, Math.min(1, burn));
    }

    /** Fornece {@code kw} neste tick (no máximo o que {@link #available} disse). */
    void draw(double kw) {
        load = machine.power() > 0 ? Math.min(1, kw / machine.power()) : 0;
        if (free()) return;
        burn = Math.max(0, burn - load);
        machine.coolant().forEach((f, rate) ->
                coolant.computeIfPresent(f, (k, v) -> Math.max(0, v - load * rate / Factory.TICKS_PER_SECOND)));
    }

    void setConnected(boolean c) {
        connected = c;
        if (!c) load = 0;
    }

    double load() {
        return load;
    }

    Status status() {
        if (!free() && burn < 1e-9 && fluidStock < 1 && fuel.isEmpty()) return Status.NO_FUEL;
        if (!free() && burn < 1 && wasteFull()) return Status.OUTPUT_FULL;
        if (!free() && cooled() < 1e-9) return Status.NO_COOLANT;
        if (!connected || load <= 1e-9) return Status.IDLE;
        return Status.WORKING;
    }

    Map<String, Integer> fuel() {
        return fuel;
    }

    /** Restos de combustível esperando para sair. */
    Map<String, Integer> waste() {
        return waste;
    }

    /** Resfriamento guardado, arredondado para baixo. */
    Map<String, Integer> coolant() {
        Map<String, Integer> out = new TreeMap<>();
        coolant.forEach((k, v) -> { if (v >= 1) out.put(k, (int) Math.floor(v)); });
        return out;
    }

    String fluid() {
        return fluid;
    }

    double fluidStock() {
        return fluidStock;
    }

    /** Segundos a plena carga que o combustível guardado ainda dá. */
    double fuelSeconds() {
        double t = burn;
        if (fluid != null) t += Math.floor(fluidStock) * ticksPerUnit(fluid);
        for (var e : fuel.entrySet()) t += e.getValue() * ticksPerUnit(e.getKey());
        return t / Factory.TICKS_PER_SECOND;
    }

    /** Quantas unidades de {@code item} sólido ainda cabem (0 se não serve). */
    int fuelSpace(String item) {
        if (!machine.fuel().containsKey(item) || !isSolid(item)) return 0;
        int total = fuel.values().stream().mapToInt(Integer::intValue).sum();
        return Math.max(0, FUEL_CAP - total);
    }

    boolean burns(String item) {
        return machine.fuel().containsKey(item) && isSolid(item);
    }

    int addFuel(String item, int qty) {
        int put = Math.min(qty, fuelSpace(item));
        if (put > 0) fuel.merge(item, put, Integer::sum);
        return put;
    }

    @Override
    boolean insert(String item, Entity from) {
        return addFuel(item, 1) == 1;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), null, coolant(), waste, load, false, null, fluid, fluidStock, fuel, burn);
    }

    @Override
    void load(BuildingState s) {
        fluid = s.fluid() != null && machine.fuel().containsKey(s.fluid()) && s.amount() > 0 ? s.fluid() : null;
        fluidStock = fluid == null ? 0 : Math.min(FLUID_CAP, s.amount());
        fuel.clear();
        s.fuel().forEach((k, v) -> { if (burns(k) && v > 0) fuel.put(k, v); });
        burn = s.burn();
        coolant.clear();
        s.inputs().forEach((k, v) -> { if (machine.coolant().containsKey(k) && v > 0) coolant.put(k, (double) v); });
        waste.clear();
        s.outputs().forEach((k, v) -> { if (machine.waste().containsValue(k) && v > 0) waste.put(k, v); });
        load = s.progress();
    }
}
