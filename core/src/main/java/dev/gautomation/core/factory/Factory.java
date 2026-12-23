package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.build.Buildings;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.research.Research;
import dev.gautomation.core.world.WorldMap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A fábrica em funcionamento: uma entidade por construção que faz algo (produtoras, esteiras,
 * divisores, armazenamento, tubos, tanques, bombas, válvulas e laboratórios), mais o Núcleo Central,
 * que recebe itens e fluidos para a pesquisa.
 * <p>
 * O tempo do jogo é contado em ticks de {@link #TICKS_PER_SECOND}; se o servidor rodar a outra
 * taxa, o jogo inteiro fica mais rápido ou mais lento. Só a thread do tick usa esta classe.
 */
public final class Factory {

    public static final int TICKS_PER_SECOND = 20;

    private final GameData data;
    private final Buildings buildings;
    private final WorldMap map;
    private final Research research;
    private final CoreHub core;
    private final Map<Long, Entity> entities = new LinkedHashMap<>();
    private final Fluids fluids = new Fluids(this);
    private final Power power = new Power(this);
    private long topology;
    private long now;

    public Factory(GameData data, Buildings buildings, WorldMap map, Research research) {
        this.data = data;
        this.buildings = buildings;
        this.map = map;
        this.research = research;
        this.core = new CoreHub(this);
        for (Building b : buildings.all()) add(b);
    }

    GameData data() {
        return data;
    }

    Research research() {
        return research;
    }

    Buildings buildings() {
        return buildings;
    }

    WorldMap map() {
        return map;
    }

    /** Muda a cada construção colocada ou removida; as entidades usam para refazer o cache de vizinhos. */
    long topology() {
        return topology;
    }

    /** Número do tick da fábrica em andamento. */
    long now() {
        return now;
    }

    Entity at(int x, int y) {
        Building b = buildings.at(x, y);
        if (b == null) return CoreHub.covers(x, y) ? core : null;
        return entities.get(b.id());
    }

    Fluids fluids() {
        return fluids;
    }

    Power power() {
        return power;
    }

    /** As linhas de alta tensão, para desenhar. O objeto só muda quando as redes são refeitas. */
    public PowerLines powerLines() {
        return power.lines();
    }

    java.util.Collection<Entity> entities() {
        return entities.values();
    }

    Entity entity(long id) {
        return entities.get(id);
    }

    public int size() {
        return entities.size();
    }

    // ---------- ciclo de vida ----------

    public void add(Building b) {
        topology++;
        Machine m = data.machines().get(b.machine());
        Entity e = create(b, m);
        if (e != null) entities.put(b.id(), e);
    }

    private Entity create(Building b, Machine m) {
        if (m == null || m.virtual()) return null;
        String role = m.role();
        if ("belt".equals(role)) return new Belt(this, b, m);
        if ("splitter".equals(role)) return new Splitter(this, b, m);
        if ("storage".equals(role)) return new Storage(this, b, m);
        if ("pipe".equals(role) || "tank".equals(role)) return new Pipe(this, b, m);
        if ("pump".equals(role) || "valve".equals(role)) return new FluidMover(this, b, m);
        if ("lab".equals(role)) return new Lab(this, b, m);
        if ("generator".equals(role)) return new Generator(this, b, m);
        if (m.isPole() || m.isHighVoltage() || m.isMicrowave()) return new Pole(this, b, m);
        if ("accumulator".equals(role)) return new Accumulator(this, b, m);
        if (role == null && !m.categories().isEmpty()) return new Producer(this, b, m);
        return null;
    }

    public void remove(Building b) {
        topology++;
        entities.remove(b.id());
    }

    public void tick() {
        now++;
        power.tick();
        for (Entity e : entities.values()) e.tick();
        core.tick();
    }

    // ---------- comandos ----------

    /** Resultado de {@link #setRecipe}: null se deu certo, ou o motivo da recusa. */
    public enum RecipeProblem {
        NOT_A_PRODUCER("Essa construção não usa receita"),
        EXTRACTOR("Extratoras escolhem a receita pela jazida"),
        NOT_ALLOWED("Essa máquina não executa essa receita"),
        NOT_A_FILTER("Essa construção não tem filtro"),
        NOT_SOLID("O filtro só aceita itens sólidos"),
        NOT_OWNER("Essa construção é de outro jogador, que não deu permissão a você");

        private final String message;

        RecipeProblem(String message) {
            this.message = message;
        }

        public String message() {
            return message;
        }
    }

    /** Escolhe a receita de uma produtora (null limpa). */
    public RecipeProblem setRecipe(long id, String recipeId) {
        if (!(entities.get(id) instanceof Producer p)) return RecipeProblem.NOT_A_PRODUCER;
        if (p.isExtractor()) return RecipeProblem.EXTRACTOR;
        Recipe r = recipeId == null ? null : data.recipes().get(recipeId);
        if (recipeId != null && (r == null || !p.options().contains(r))) return RecipeProblem.NOT_ALLOWED;
        if (!Objects.equals(p.recipe(), r)) p.setRecipe(r);
        return null;
    }

    /** Escolhe o item do divisor com filtro (null tira o filtro). */
    public RecipeProblem setFilter(long id, String item) {
        if (!(entities.get(id) instanceof Splitter s) || !s.filtering()) return RecipeProblem.NOT_A_FILTER;
        if (item != null && !s.isSolid(item)) return RecipeProblem.NOT_SOLID;
        s.setFilter(item);
        return null;
    }

    // ---------- leitura ----------

    /** Estado das construções da lista, para os clientes. */
    public FactoryView view(long tick, List<Building> inRegion) {
        List<FactoryView.MachineView> machines = new ArrayList<>();
        List<FactoryView.BeltView> belts = new ArrayList<>();
        List<FactoryView.StorageView> storages = new ArrayList<>();
        List<FactoryView.PipeView> pipes = new ArrayList<>();
        for (Building b : inRegion) {
            switch (entities.get(b.id())) {
                case Producer p -> machines.add(new FactoryView.MachineView(b.id(), p.status(), p.progressFraction(),
                        p.recipe() == null ? null : p.recipe().id()));
                case Belt belt -> belts.add(new FactoryView.BeltView(b.id(), belt.speedPerTick(), belt.items()));
                case Splitter s -> { }
                case Generator g -> machines.add(new FactoryView.MachineView(b.id(), g.status(), g.load(), null));
                case Accumulator a -> machines.add(new FactoryView.MachineView(b.id(), a.status(), a.fraction(), null));
                case Storage s -> storages.add(new FactoryView.StorageView(b.id(), s.total(), s.machine.capacity()));
                case Pipe p -> {
                    FluidNetwork n = fluids.of(p);
                    pipes.add(new FactoryView.PipeView(b.id(), n.fluid(), n.fill()));
                }
                case null -> { }
                default -> { }
            }
        }
        return new FactoryView(tick, machines, belts, storages, pipes);
    }

    /** Detalhes de uma construção, ou null se ela não existir. */
    public FactoryView.Inspect inspect(long id) {
        Building b = buildings.get(id);
        if (b == null) return null;
        Machine m = data.machines().get(b.machine());
        Entity e = entities.get(id);
        if (e instanceof Producer p) {
            boolean burns = p.burnsFuel();
            return new FactoryView.Inspect(id, m.id(), "producer", p.status(), p.recipe() == null ? null : p.recipe().id(),
                    p.options().stream().map(Recipe::id).toList(), Map.copyOf(p.inputs()), Map.copyOf(p.outputs()),
                    p.progressFraction(), p.cycleTicks() / TICKS_PER_SECOND, List.of(), 0, null, 0, 0, 0,
                    burns ? List.copyOf(m.fuel().keySet()) : List.of(), burns ? Map.copyOf(p.fuel()) : Map.of(),
                    burns ? Math.round(p.fuelSeconds() * 10) / 10.0 : 0, powerInfo(e));
        }
        if (e instanceof Generator g) {
            return new FactoryView.Inspect(id, m.id(), "generator", g.status(), null, List.of(), g.coolant(), Map.copyOf(g.waste()),
                    g.load(), 0, List.of(), Generator.FLUID_CAP, g.fluid(), Math.round(g.fluidStock() * 10) / 10.0, 0, 0,
                    List.copyOf(m.fuel().keySet()), Map.copyOf(g.fuel()), Math.round(g.fuelSeconds() * 10) / 10.0,
                    powerInfo(e));
        }
        if (e instanceof Splitter s) {
            return new FactoryView.Inspect(id, m.id(), s.filtering() ? "filter" : "splitter", null, s.filter(), List.of(),
                    Map.of(), Map.of(), 0, 0, s.buffered().stream().map(i -> new BeltItem(i, 0)).toList(), 0, null, 0, 0, 0);
        }
        if (e instanceof Accumulator a) {
            return new FactoryView.Inspect(id, m.id(), "accumulator", a.status(), null, List.of(), Map.of(), Map.of(),
                    a.fraction(), 0, List.of(), m.capacity(), null, Math.round(a.stored()), 0, 0,
                    List.of(), Map.of(), 0, powerInfo(e));
        }
        if (e instanceof Pole) {
            return new FactoryView.Inspect(id, m.id(), m.role(), null, null, List.of(), Map.of(), Map.of(), 0, 0, List.of(), 0,
                    null, 0, 0, 0, List.of(), Map.of(), 0, powerInfo(e));
        }
        if (e instanceof Storage s) {
            return new FactoryView.Inspect(id, m.id(), "storage", null, null, List.of(), Map.copyOf(s.contents()), Map.of(),
                    0, 0, List.of(), m.capacity(), null, 0, 0, 0);
        }
        if (e instanceof Pipe p) {
            FluidNetwork n = fluids.of(p);
            return new FactoryView.Inspect(id, m.id(), m.role(), null, null, List.of(), Map.of(), Map.of(), 0, 0, List.of(),
                    (int) n.capacity, n.fluid(), n.amount(), n.members.size(), 0);
        }
        if (e instanceof Lab lab) {
            return new FactoryView.Inspect(id, m.id(), "lab", null, research.current(), List.of(), Map.of(), Map.of(),
                    0, 0, List.of(), lab.received(), null, 0, 0, 0);
        }
        if (e instanceof FluidMover f) {
            FluidNetwork from = f.from();
            String fluid = from == null ? null : from.fluid();
            return new FactoryView.Inspect(id, m.id(), m.role(), null, null, List.of(), Map.of(), Map.of(), 0, 0, List.of(),
                    0, fluid, 0, 0, f.flow());
        }
        if (e instanceof Belt belt) {
            return new FactoryView.Inspect(id, m.id(), m.role(), null, null, List.of(), Map.of(), Map.of(), belt.powered(), 0,
                    belt.items(), 0, null, 0, 0, belt.speedPerTick() * TICKS_PER_SECOND, List.of(), Map.of(), 0, powerInfo(e));
        }
        if (e != null) {
            BuildingState st = e.save();
            return new FactoryView.Inspect(id, m.id(), m.role(), null, null, List.of(), Map.of(), Map.of(), 0, 0, st.items(), 0,
                    null, 0, 0, 0);
        }
        return new FactoryView.Inspect(id, m.id(), "inert", null, null, List.of(), Map.of(), Map.of(), 0, 0, List.of(), 0,
                null, 0, 0, 0);
    }

    private FactoryView.PowerInfo powerInfo(Entity e) {
        boolean grid = e instanceof Generator || e instanceof Pole || e instanceof Accumulator || e.machine.isBoostable();
        if (!grid && !(e.machine.usesPower() && !research.unlockAll())) return null;
        PowerNetwork n = power.of(e);
        double kw = e.machine.power();
        double load = e instanceof Generator g ? g.load() : 0;
        double flow = e instanceof Accumulator a ? a.flow() : 0;
        if (n == null) return new FactoryView.PowerInfo(kw, false, 0, load, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0,
                0, false, false, 0, 0, 0, 0, false, 0, 0);
        return new FactoryView.PowerInfo(kw, true, round(n.satisfaction), round(load), round(n.offered), round(n.demand),
                round(n.supplied), n.poles.size(), n.consumers.size(), n.generators.size(), round(n.reserve),
                round(n.charging), Math.round(n.stored()), n.storage(), n.accumulators.size(), round(flow),
                n.limit == Double.MAX_VALUE ? 0 : n.limit, n.highVoltage, n.line != null,
                round(n.highVoltage || n.microwave ? n.transferred : n.imported), n.locals.size(),
                n.belts, round(n.beltKw), n.microwave, round(n.wireless), n.microwave ? n.loss : 0);
    }

    private static double round(double v) {
        return Math.round(v * 100) / 100.0;
    }

    /**
     * Itens sólidos guardados numa construção, para devolver ao jogador que a remove: insumos, produtos e
     * combustível das máquinas (e os insumos do ciclo em andamento, que ainda não viraram produto), o
     * conteúdo de baús, e os itens em esteiras e divisores. Fluidos se perdem.
     */
    public Map<String, Integer> salvage(long id) {
        Map<String, Integer> out = new java.util.TreeMap<>();
        Entity e = entities.get(id);
        java.util.function.BiConsumer<String, Integer> add = (k, v) -> {
            if (v != null && v > 0 && e.isSolid(k)) out.merge(k, v, Integer::sum);
        };
        switch (e) {
            case Producer p -> {
                p.inputs().forEach(add);
                p.outputs().forEach(add);
                p.fuel().forEach(add);
                if (p.running() && p.recipe() != null) p.recipe().inputs().forEach(add);
            }
            case Storage s -> s.contents().forEach(add);
            case Belt b -> b.items().forEach(i -> add.accept(i.item(), 1));
            case Splitter s -> s.buffered().forEach(i -> add.accept(i, 1));
            case Generator g -> {
                g.fuel().forEach(add);
                g.waste().forEach(add);
            }
            case null -> { }
            default -> { }
        }
        return out;
    }

    /** Máximo levado ao Núcleo por pedido. */
    public static final int TAKE_LIMIT = 100;

    /**
     * Leva ao Núcleo os produtos sólidos de uma máquina ou o conteúdo de um armazém, até {@link #TAKE_LIMIT}
     * (o jogador carregando à mão). Devolve quanto foi levado, ou -1 se a construção não guarda itens.
     */
    public int takeToCore(long id) {
        return take(id, TAKE_LIMIT, research::store);
    }

    /**
     * Abastece uma máquina a combustível. Devolve quanto coube, ou -1 se a construção não queima {@code item}.
     */
    public int refuel(long id, String item, int qty) {
        if (entities.get(id) instanceof Generator g) return g.burns(item) ? g.addFuel(item, qty) : -1;
        if (!(entities.get(id) instanceof Producer p) || !p.burnsFuel() || !machineBurns(p, item)) return -1;
        return p.addFuel(item, qty);
    }

    private static boolean machineBurns(Producer p, String item) {
        return p.machine.fuel().containsKey(item);
    }

    /**
     * Tira os produtos sólidos de uma máquina, ou o conteúdo de um armazém, até {@code limit}, entregando a
     * {@code sink} (item, quantidade → quanto coube). Devolve quanto saiu, ou -1 se a construção não guarda itens.
     */
    public int take(long id, int limit, java.util.function.BiFunction<String, Integer, Integer> sink) {
        Entity e = entities.get(id);
        java.util.Map<String, Integer> from;
        if (e instanceof Producer p) from = p.outputs();
        else if (e instanceof Storage s) from = s.contents();
        else if (e instanceof Generator g && !g.machine.waste().isEmpty()) from = g.waste();
        else return -1;
        int moved = 0;
        for (var it = from.entrySet().iterator(); it.hasNext() && moved < limit; ) {
            var entry = it.next();
            if (!e.isSolid(entry.getKey())) continue;
            int put = sink.apply(entry.getKey(), Math.min(entry.getValue(), limit - moved));
            if (put == 0) continue;
            moved += put;
            if (put == entry.getValue()) it.remove();
            else entry.setValue(entry.getValue() - put);
        }
        if (e instanceof Storage s) s.recount();
        return moved;
    }

    // ---------- save ----------

    public List<BuildingState> save() {
        fluids.sync();
        List<BuildingState> out = new ArrayList<>(entities.size());
        for (Entity e : entities.values()) out.add(e.save());
        return out;
    }

    public void load(List<BuildingState> states) {
        for (BuildingState s : states) {
            Entity e = entities.get(s.id());
            if (e != null) e.load(s);
        }
        fluids.forget();
    }
}
