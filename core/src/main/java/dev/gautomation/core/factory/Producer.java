package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Deposit;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * Máquina que executa receitas: extratoras (mineradora, bomba) e transformadoras (fornalha, montadora...).
 * <ul>
 *   <li>Extratoras escolhem a receita pela jazida que mais cobrem; a riqueza dela acelera o ciclo.</li>
 *   <li>Transformadoras usam a receita escolhida pelo jogador. Sem receita, a primeira entrada que só
 *       serve para uma receita escolhe sozinha (minério de ferro na fornalha → placa de ferro).</li>
 *   <li>Um ciclo começa quando há todos os insumos e espaço para os produtos; os insumos são
 *       consumidos no início. Os produtos sólidos saem pela frente, um por tick.</li>
 *   <li>Fluidos: os produtos saem para os tubos encostados na frente; os insumos vêm dos tubos
 *       encostados nos outros lados.</li>
 *   <li>Combustível: máquinas com {@code fuel} nos dados só trabalham queimando. Cada unidade dá alguns
 *       segundos de trabalho (mais com o efeito {@code fuel_efficiency}); o combustível chega por esteira
 *       ou pelas mãos do jogador. No sandbox não precisa.</li>
 * </ul>
 */
final class Producer extends Entity {

    /** Ciclos de insumos que a máquina guarda. */
    static final int INPUT_CYCLES = 2;
    /** Produtos que podem se acumular antes de a máquina parar: o maior entre isto e 2 ciclos. */
    static final int MIN_OUTPUT_BUFFER = 10;
    /** Unidades de combustível que a máquina guarda. */
    static final int FUEL_CAP = 20;

    private final boolean extractor;
    private double richness = 1;
    private Recipe recipe;
    private final Map<String, Integer> inputs = new TreeMap<>();
    private final Map<String, Integer> outputs = new TreeMap<>();
    private double progress;
    private boolean running;
    private Status status = Status.NO_RECIPE;
    private int nextTarget;
    private final Map<String, Integer> fuel = new TreeMap<>();
    /** Ticks de trabalho que restam do combustível já queimado. */
    private double burn;

    Producer(Factory f, Building b, Machine m) {
        super(f, b, m);
        Set<String> canExtract = f.buildings().extractableBy(m.id());
        this.extractor = !canExtract.isEmpty();
        if (extractor) chooseDeposit(canExtract);
    }

    /** Construída antes de a receita da jazida ser pesquisada: confere de novo de vez em quando. */
    private void retryDeposit() {
        if (extractor && recipe == null && factory.now() % Factory.TICKS_PER_SECOND == 0) {
            chooseDeposit(factory.buildings().extractableBy(machine.id()));
        }
    }

    /** A jazida com mais tiles sob a máquina define a receita e a riqueza. */
    private void chooseDeposit(Set<String> canExtract) {
        Map<Deposit, Integer> covered = new HashMap<>();
        for (int y = building.y(); y < building.y() + height; y++) {
            for (int x = building.x(); x < building.x() + width; x++) {
                Chunk c = factory.map().chunkAtTile(x, y);
                int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
                if (d == Chunk.NO_DEPOSIT) continue;
                Deposit dep = c.deposits().get(d);
                if (canExtract.contains(dep.resource())) covered.merge(dep, 1, Integer::sum);
            }
        }
        covered.entrySet().stream().max(Map.Entry.comparingByValue()).ifPresent(e -> {
            Deposit dep = e.getKey();
            richness = dep.richness() > 0 ? dep.richness() : 1;
            recipe = factory.data().recipes().values().stream()
                    .filter(r -> dep.resource().equals(r.resource()) && machine.categories().contains(r.category()))
                    .filter(r -> factory.research().recipeUnlocked(r.id()))
                    .findFirst().orElse(null);
        });
    }

    boolean isExtractor() {
        return extractor;
    }

    boolean running() {
        return running;
    }

    Recipe recipe() {
        return recipe;
    }

    Status status() {
        return status;
    }

    /** Duração do ciclo em ticks. */
    double cycleTicks() {
        if (recipe == null) return 1;
        var research = factory.research();
        double bonus = 1 + research.bonus(extractor ? "extraction_speed" : "processing_speed");
        return recipe.time() * Factory.TICKS_PER_SECOND / (machine.speed() * bonus * (extractor ? richness : 1));
    }

    /** Fração do ciclo atual (0..1). */
    double progressFraction() {
        return running ? Math.min(1, progress / cycleTicks()) : 0;
    }

    /** Receitas que esta máquina pode executar por escolha do jogador. */
    List<Recipe> options() {
        if (extractor) return List.of();
        return factory.data().recipes().values().stream()
                .filter(r -> r.resource() == null && machine.categories().contains(r.category()))
                .filter(r -> factory.research().recipeUnlocked(r.id()))
                .toList();
    }

    /** Troca a receita. Insumos que a nova não usa e o ciclo em andamento são perdidos; os produtos ficam. */
    void setRecipe(Recipe r) {
        recipe = r;
        inputs.keySet().removeIf(k -> r == null || !r.inputs().containsKey(k));
        running = false;
        progress = 0;
    }

    private static int inputCap(int need) {
        return Math.max(2, need * INPUT_CYCLES);
    }

    private static int outputCap(int amount) {
        return Math.max(MIN_OUTPUT_BUFFER, amount * 2);
    }

    // ---------- fluidos ----------
    // A frente (a seta) é a saída: produtos fluidos vão para os tubos encostados nela. Os outros três
    // lados são entradas: insumos fluidos vêm dos tubos encostados neles. Assim a saída nunca suja a entrada.

    private long portsVersion = -1;
    private List<Pipe> outPipes = List.of();
    private List<Pipe> inPipes = List.of();

    private void refreshPorts() {
        if (portsVersion == factory.topology()) return;
        List<Pipe> out = new java.util.ArrayList<>(), in = new java.util.ArrayList<>();
        for (Dir d : Dir.values()) {
            for (Entity e : d == dir ? front() : edge(d)) if (e instanceof Pipe p) (d == dir ? out : in).add(p);
        }
        outPipes = out;
        inPipes = in;
        portsVersion = factory.topology();
    }

    /** Redes distintas encostadas nos tubos da lista. */
    private List<FluidNetwork> networks(List<Pipe> pipes) {
        List<FluidNetwork> out = new java.util.ArrayList<>(pipes.size());
        for (Pipe p : pipes) {
            FluidNetwork n = factory.fluids().of(p);
            if (!out.contains(n)) out.add(n);
        }
        return out;
    }

    private void pushFluids() {
        if (outputs.isEmpty()) return;
        refreshPorts();
        if (outPipes.isEmpty()) return;
        for (FluidNetwork n : networks(outPipes)) {
            for (var it = outputs.entrySet().iterator(); it.hasNext(); ) {
                var e = it.next();
                if (isSolid(e.getKey())) continue;
                int qty = (int) Math.min(e.getValue(), Math.floor(n.accepts(e.getKey()) ? n.space() : 0));
                if (qty <= 0) continue;
                n.offer(e.getKey(), qty);
                if (qty == e.getValue()) it.remove();
                else e.setValue(e.getValue() - qty);
            }
        }
    }

    private void pullFluids() {
        if (extractor) return;
        refreshPorts();
        if (inPipes.isEmpty()) return;
        List<FluidNetwork> sources = networks(inPipes);
        if (recipe == null) {
            // como nos sólidos: um fluido que só uma receita usa escolhe a receita
            for (FluidNetwork n : sources) {
                if (n.fluid() == null) continue;
                List<Recipe> using = options().stream().filter(r -> r.inputs().containsKey(n.fluid())).toList();
                if (using.size() == 1) {
                    setRecipe(using.getFirst());
                    break;
                }
            }
            if (recipe == null) return;
        }
        for (var need : recipe.inputs().entrySet()) {
            String f = need.getKey();
            if (isSolid(f)) continue;
            for (FluidNetwork n : sources) {
                int want = inputCap(need.getValue()) - inputs.getOrDefault(f, 0);
                if (want <= 0) break;
                if (!f.equals(n.fluid())) continue;
                int qty = (int) Math.min(want, Math.floor(n.amount()));
                if (qty <= 0) continue;
                n.take(f, qty);
                inputs.merge(f, qty, Integer::sum);
            }
        }
    }

    // ---------- energia ----------

    /** Precisa da rede elétrica para trabalhar (no sandbox, não). */
    boolean needsPower() {
        return machine.usesPower() && !factory.research().unlockAll();
    }

    // ---------- combustível ----------

    boolean burnsFuel() {
        return !machine.fuel().isEmpty() && !factory.research().unlockAll();
    }

    Map<String, Integer> fuel() {
        return fuel;
    }

    /** Quantas unidades de {@code item} ainda cabem como combustível (0 se não serve). */
    int fuelSpace(String item) {
        if (machine.fuel().isEmpty() || !machine.fuel().containsKey(item)) return 0;
        int total = fuel.values().stream().mapToInt(Integer::intValue).sum();
        return Math.max(0, FUEL_CAP - total);
    }

    /** Põe combustível; devolve quanto coube. */
    int addFuel(String item, int qty) {
        int put = Math.min(qty, fuelSpace(item));
        if (put > 0) fuel.merge(item, put, Integer::sum);
        return put;
    }

    /** Segundos de trabalho que o combustível guardado ainda dá. */
    double fuelSeconds() {
        double mult = 1 + factory.research().bonus("fuel_efficiency");
        double s = burn / Factory.TICKS_PER_SECOND;
        for (var e : fuel.entrySet()) s += e.getValue() * machine.fuel().getOrDefault(e.getKey(), 0.0) * mult;
        return s;
    }

    /** Garante combustível queimando para o próximo tick; false se acabou. */
    private boolean ensureBurning() {
        if (!burnsFuel() || burn > 0) return true;
        for (var it = fuel.entrySet().iterator(); it.hasNext(); ) {
            var e = it.next();
            Double seconds = machine.fuel().get(e.getKey());
            if (seconds == null) continue;
            burn += seconds * Factory.TICKS_PER_SECOND * (1 + factory.research().bonus("fuel_efficiency"));
            if (e.getValue() == 1) it.remove();
            else e.setValue(e.getValue() - 1);
            return true;
        }
        return false;
    }

    @Override
    void tick() {
        retryDeposit();
        pushOutput();
        pushFluids();
        pullFluids();
        if (recipe == null) {
            status = Status.NO_RECIPE;
            return;
        }
        if (!running) {
            for (var o : recipe.outputs().entrySet()) {
                if (outputs.getOrDefault(o.getKey(), 0) + o.getValue() > outputCap(o.getValue())) {
                    status = Status.OUTPUT_FULL;
                    return;
                }
            }
            // sem energia vem antes de "esperando insumos": é o que o jogador precisa resolver primeiro
            if (needsPower() && factory.power().satisfaction(this) <= 0) {
                status = Status.NO_POWER;
                return;
            }
            for (var i : recipe.inputs().entrySet()) {
                if (inputs.getOrDefault(i.getKey(), 0) < i.getValue()) {
                    status = Status.NO_INPUT;
                    return;
                }
            }
            if (!ensureBurning()) {
                status = Status.NO_FUEL;
                return;
            }
            recipe.inputs().forEach((k, v) -> inputs.merge(k, -v, Integer::sum));
            inputs.values().removeIf(v -> v <= 0);
            running = true;
        }
        if (!ensureBurning()) {
            status = Status.NO_FUEL;
            return;
        }
        double speed = 1;
        if (needsPower()) {
            speed = factory.power().draw(this, machine.power());
            if (speed <= 0) {
                status = Status.NO_POWER;
                return;
            }
        }
        if (burnsFuel()) burn = Math.max(0, burn - 1);
        status = Status.WORKING;
        progress += speed;
        double cycle = cycleTicks();
        if (progress >= cycle) {
            recipe.outputs().forEach((k, v) -> outputs.merge(k, v, Integer::sum));
            progress -= cycle;   // a sobra conta para o próximo ciclo
            running = false;
        }
    }

    /** Um produto sólido por tick sai pela frente, alternando entre os produtos e entre os destinos. */
    private void pushOutput() {
        if (outputs.isEmpty()) return;
        for (var e : outputs.entrySet()) {
            String item = e.getKey();
            if (e.getValue() <= 0 || !isSolid(item)) continue;
            int used = pushFront(item, nextTarget);
            if (used >= 0) {
                nextTarget = used + 1;
                if (e.getValue() == 1) outputs.remove(item);
                else e.setValue(e.getValue() - 1);
                return;
            }
        }
    }

    @Override
    boolean insert(String item, Entity from) {
        // combustível que a receita não usa vai para o espaço de combustível (esteira abastecendo)
        if (fuelSpace(item) > 0 && (recipe == null || !recipe.inputs().containsKey(item))) {
            fuel.merge(item, 1, Integer::sum);
            return true;
        }
        if (extractor) return false;
        if (recipe == null) {
            List<Recipe> using = options().stream().filter(r -> r.inputs().containsKey(item)).toList();
            if (using.isEmpty()) return false;
            if (using.size() == 1) {
                setRecipe(using.getFirst());
            } else {
                // ainda não dá para saber a receita: guarda se todas as candidatas usam o item
                int cap = using.stream().mapToInt(r -> inputCap(r.inputs().get(item))).max().orElse(0);
                if (inputs.getOrDefault(item, 0) >= cap) return false;
                inputs.merge(item, 1, Integer::sum);
                return true;
            }
        }
        Integer need = recipe.inputs().get(item);
        if (need == null || inputs.getOrDefault(item, 0) >= inputCap(need)) return false;
        inputs.merge(item, 1, Integer::sum);
        return true;
    }

    Map<String, Integer> inputs() {
        return inputs;
    }

    Map<String, Integer> outputs() {
        return outputs;
    }

    @Override
    BuildingState save() {
        return new BuildingState(id(), extractor || recipe == null ? null : recipe.id(), inputs, outputs,
                progress, running, null, null, 0.0, fuel, burn);
    }

    @Override
    void load(BuildingState s) {
        if (!extractor) recipe = s.recipe() == null ? null : factory.data().recipes().get(s.recipe());
        if (recipe != null && !options().contains(recipe) && !extractor) recipe = null;
        inputs.clear();
        inputs.putAll(s.inputs());
        outputs.clear();
        outputs.putAll(s.outputs());
        progress = s.progress();
        running = s.running() && recipe != null;
        fuel.clear();
        s.fuel().forEach((k, v) -> { if (machine.fuel().containsKey(k) && v > 0) fuel.put(k, v); });
        burn = s.burn();
    }

}
