package dev.gautomation.core.sim;

import dev.gautomation.core.build.BuildResult;
import dev.gautomation.core.build.Building;
import dev.gautomation.core.build.Buildings;
import dev.gautomation.core.build.Rejection;
import dev.gautomation.core.build.WorldEvent;
import dev.gautomation.core.factory.Factory;
import dev.gautomation.core.factory.FactoryView;
import dev.gautomation.core.goal.Goals;
import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.player.AvatarProblem;
import dev.gautomation.core.player.AvatarState;
import dev.gautomation.core.player.AvatarView;
import dev.gautomation.core.player.Avatars;
import dev.gautomation.core.player.Exploration;
import dev.gautomation.core.player.Outcome;
import dev.gautomation.core.research.Research;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Deposit;
import dev.gautomation.core.world.WorldMap;

import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Estado autoritativo do mundo: tick, mapa, construções, o funcionamento delas ({@link Factory}), a
 * pesquisa ({@link Research}), os personagens dos jogadores ({@link Avatars}) e a névoa ({@link Exploration}).
 * <p>
 * Só a thread do {@link TickLoop} altera o mundo. Outras threads (WebSocket, API) usam
 * {@link #enqueue} ou {@link #call}: o comando roda no início do próximo tick, sem concorrência
 * com a simulação. As mudanças saem como {@link WorldEvent} para o ouvinte, na mesma thread.
 */
public final class World {

    private static final System.Logger LOG = System.getLogger(World.class.getName());

    private final GameData data;
    private final Queue<Consumer<World>> commands = new ConcurrentLinkedQueue<>();
    private volatile long tick;
    private volatile WorldMap map;
    private Buildings buildings;
    private Factory factory;
    private Research research;
    private Goals goals;
    private final Avatars avatars = new Avatars(this);
    private final Exploration exploration = new Exploration();
    private volatile boolean fog = true;
    private boolean unlockAll;
    private long eventSeq;
    private volatile Consumer<WorldEvent> listener = e -> {};

    public World(GameData data, WorldState state) {
        this.data = data;
        restore(state);
    }

    /** Agenda um comando para rodar na thread do tick. Pode ser chamado de qualquer thread. */
    public void enqueue(Consumer<World> command) {
        commands.add(command);
    }

    /** Roda uma função na thread do tick e entrega o resultado. Pode ser chamado de qualquer thread. */
    public <T> CompletableFuture<T> call(Function<World, T> query) {
        CompletableFuture<T> f = new CompletableFuture<>();
        enqueue(w -> {
            try {
                f.complete(query.apply(w));
            } catch (RuntimeException e) {
                f.completeExceptionally(e);
                throw e;
            }
        });
        return f;
    }

    /** Quem recebe os eventos (chamado na thread do tick; não deve bloquear). */
    public void setListener(Consumer<WorldEvent> listener) {
        this.listener = listener == null ? e -> {} : listener;
    }

    public void tick() {
        Consumer<World> c;
        while ((c = commands.poll()) != null) {
            try {
                c.accept(this);
            } catch (RuntimeException e) {
                LOG.log(System.Logger.Level.ERROR, "Comando falhou no tick " + tick, e);
            }
        }
        int[] explored = avatars.tick(exploration);
        if (explored.length > 0) emit(new WorldEvent.Explored(++eventSeq, explored));
        factory.tick();
        for (String tech : research.tick()) emit(new WorldEvent.Researched(++eventSeq, tech));
        tick++;
    }

    // ---------- construção (thread do tick) ----------

    /**
     * Constrói, se a máquina foi pesquisada, o lugar serve e o Núcleo tem o custo dela (que é descontado).
     * No modo sandbox, construir é de graça.
     */
    public BuildResult place(String machine, int x, int y, int rotation) {
        if (data.machines().containsKey(machine) && !research.machineUnlocked(machine)) {
            return BuildResult.rejected(Rejection.LOCKED);
        }
        BuildResult check = buildings.check(map, machine, x, y, rotation);
        if (!check.isOk()) return check;
        Map<String, Integer> cost = buildCost(machine);
        if (!research.missing(cost).isEmpty()) return BuildResult.rejected(Rejection.TOO_EXPENSIVE);
        Machine m = data.machines().get(machine);
        Building probe = new Building(0, machine, x, y, rotation);
        if (avatars.blocks(machine) && avatars.anyIn(x, y, probe.width(m.width(), m.height()), probe.height(m.width(), m.height()))) {
            return BuildResult.rejected(Rejection.AVATAR_IN_THE_WAY);
        }
        BuildResult r = buildings.place(map, machine, x, y, rotation, cost, null);
        if (!r.isOk()) return r;
        research.spend(cost);
        factory.add(r.building());
        emit(new WorldEvent.Placed(++eventSeq, r.building()));
        return r;
    }

    /**
     * Constrói pelo personagem do jogador: além das regras de {@link #place(String, int, int, int)}, o lugar
     * precisa estar ao alcance dele e o custo sai da mochila. No sandbox não há custo nem limite de alcance.
     */
    public BuildResult place(long playerId, String machine, int x, int y, int rotation) {
        if (!avatars.exists(playerId)) return BuildResult.rejected(Rejection.NO_AVATAR);
        if (data.machines().containsKey(machine) && !research.machineUnlocked(machine)) {
            return BuildResult.rejected(Rejection.LOCKED);
        }
        BuildResult check = buildings.check(map, machine, x, y, rotation);
        if (!check.isOk()) return check;
        Machine m = data.machines().get(machine);
        Building probe = new Building(0, machine, x, y, rotation);
        if (!unlockAll && !avatars.inReach(playerId, x, y, probe.width(m.width(), m.height()), probe.height(m.width(), m.height()))) {
            return BuildResult.rejected(Rejection.OUT_OF_REACH);
        }
        Map<String, Integer> cost = buildCost(machine);
        if (!avatars.missing(playerId, cost).isEmpty()) return BuildResult.rejected(Rejection.TOO_EXPENSIVE);
        int w = probe.width(m.width(), m.height()), h = probe.height(m.width(), m.height());
        if (avatars.blocks(machine) && avatars.anyIn(x, y, w, h)) return BuildResult.rejected(Rejection.AVATAR_IN_THE_WAY);
        BuildResult r = buildings.place(map, machine, x, y, rotation, cost, playerId);
        if (!r.isOk()) return r;
        avatars.pay(playerId, cost);
        factory.add(r.building());
        emit(new WorldEvent.Placed(++eventSeq, r.building()));
        return r;
    }

    /**
     * Remove pelo personagem: precisa estar ao alcance, e ter permissão do dono se for de outro jogador. O que foi pago e o que estava guardado na construção
     * voltam para a mochila; o que não couber vai para o Núcleo.
     */
    public BuildResult remove(long playerId, int x, int y) {
        return remove(playerId, false, x, y);
    }

    /** O mesmo, com {@code admin} dispensando a permissão do dono (mas não o alcance). */
    public BuildResult remove(long playerId, boolean admin, int x, int y) {
        if (!avatars.exists(playerId)) return BuildResult.rejected(Rejection.NO_AVATAR);
        Building b = buildings.at(x, y);
        if (b == null) return BuildResult.rejected(Rejection.NOTHING_HERE);
        if (!admin && !avatars.mayEdit(playerId, b)) return BuildResult.rejected(Rejection.NOT_OWNER);
        Machine m = data.machines().get(b.machine());
        int w = m == null ? 1 : b.width(m.width(), m.height()), h = m == null ? 1 : b.height(m.width(), m.height());
        if (!unlockAll && !avatars.inReach(playerId, b.x(), b.y(), w, h)) return BuildResult.rejected(Rejection.OUT_OF_REACH);
        Map<String, Integer> back = returned(b);
        BuildResult r = buildings.remove(x, y);
        if (!r.isOk()) return r;
        factory.remove(r.building());
        avatars.refund(playerId, back);
        emit(new WorldEvent.Removed(++eventSeq, r.building()));
        return r;
    }

    /** Remove e devolve ao Núcleo (o que couber) o que foi pago e o que estava guardado na construção. */
    public BuildResult remove(int x, int y) {
        Building b = buildings.at(x, y);
        Map<String, Integer> back = b == null ? Map.of() : returned(b);
        BuildResult r = buildings.remove(x, y);
        if (!r.isOk()) return r;
        factory.remove(r.building());
        research.refund(back);
        emit(new WorldEvent.Removed(++eventSeq, r.building()));
        return r;
    }

    /** O que volta ao remover: o que foi pago (ou o custo atual, em saves antigos) mais o conteúdo. */
    private Map<String, Integer> returned(Building b) {
        Map<String, Integer> back = new java.util.TreeMap<>(b.paid() != null ? b.paid() : buildCost(b.machine()));
        factory.salvage(b.id()).forEach((k, v) -> back.merge(k, v, Integer::sum));
        return back;
    }

    /** O que construir a máquina custa agora: o custo dos dados, ou nada no modo sandbox. */
    public Map<String, Integer> buildCost(String machine) {
        Machine m = data.machines().get(machine);
        return m == null || unlockAll ? Map.of() : m.cost();
    }

    /**
     * Passa todas as construções de um jogador para outro, ou para todos ({@code to} null). Devolve quantas, ou -1
     * se {@code to} não está neste mundo ou é o próprio {@code from}. É ação de administração.
     */
    public int transferBuildings(long from, Long to) {
        if (to != null && (to == from || !avatars.exists(to))) return -1;
        int n = buildings.transfer(from, to);
        if (n > 0) emit(new WorldEvent.OwnerChanged(++eventSeq, from, to));
        return n;
    }

    /** Construções que encostam no retângulo de chunks. Thread do tick. */
    public List<Building> buildingsInChunks(int cx0, int cy0, int cx1, int cy1) {
        return buildings.inChunks(cx0, cy0, cx1, cy1);
    }

    /** Escolhe a receita de uma máquina. Null se deu certo, ou o motivo da recusa. Thread do tick. */
    public Factory.RecipeProblem setRecipe(long buildingId, String recipe) {
        return factory.setRecipe(buildingId, recipe);
    }

    public Factory.RecipeProblem setFilter(long buildingId, String item) {
        return factory.setFilter(buildingId, item);
    }

    /** Escolhe a receita pelo jogador: numa construção de outro, precisa da permissão do dono ou ser administrador. */
    public Factory.RecipeProblem setRecipe(long playerId, boolean admin, long buildingId, String recipe) {
        return mayEdit(playerId, admin, buildingId) ? setRecipe(buildingId, recipe) : Factory.RecipeProblem.NOT_OWNER;
    }

    public Factory.RecipeProblem setFilter(long playerId, boolean admin, long buildingId, String item) {
        return mayEdit(playerId, admin, buildingId) ? setFilter(buildingId, item) : Factory.RecipeProblem.NOT_OWNER;
    }

    private boolean mayEdit(long playerId, boolean admin, long buildingId) {
        Building b = buildings.get(buildingId);
        return admin || b == null || avatars.mayEdit(playerId, b);
    }

    /** Funcionamento das construções que encostam no retângulo de chunks. Thread do tick. */
    public FactoryView view(int cx0, int cy0, int cx1, int cy1) {
        return factory.view(tick, buildings.inChunks(cx0, cy0, cx1, cy1));
    }

    /** Detalhes de uma construção, ou null. Thread do tick. */
    public FactoryView.Inspect inspect(long buildingId) {
        return factory.inspect(buildingId);
    }

    // ---------- pesquisa (thread do tick) ----------

    public Research research() {
        return research;
    }

    /** Modo sandbox: tudo liberado sem pesquisar. Vale também depois de carregar um save. */
    public void setUnlockAll(boolean on) {
        unlockAll = on;
        research.setUnlockAll(on);
    }

    /** Escolhe a pesquisa atual (null pausa). Null se deu certo, ou o motivo da recusa. */
    public Research.Problem startResearch(String tech) {
        return research.start(tech);
    }

    public Goals goals() {
        return goals;
    }

    /** Entrega à meta em andamento o que ela pede e o Núcleo tem. */
    public Goals.Delivery deliverGoal() {
        Goals.Delivery d = goals.deliver();
        if (d.completed() != null) emit(new WorldEvent.GoalReached(++eventSeq, d.completed(), goals.level()));
        return d;
    }

    /**
     * Coleta à mão no tile: se houver jazida com receita de coleta manual liberada, os produtos vão para
     * o Núcleo. Devolve o que foi coletado, ou null se não há o que coletar.
     */
    public java.util.Map<String, Integer> collect(int x, int y) {
        Chunk c = map.chunkAtTile(x, y);
        int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
        if (d == Chunk.NO_DEPOSIT) return null;
        Deposit dep = c.deposits().get(d);
        for (Recipe r : data.recipes().values()) {
            if (!"coleta_manual".equals(r.category()) || !dep.resource().equals(r.resource())) continue;
            if (!research.recipeUnlocked(r.id())) continue;
            java.util.Map<String, Integer> got = new java.util.TreeMap<>();
            r.outputs().forEach((k, v) -> {
                int put = research.store(k, v);
                if (put > 0) got.put(k, put);
            });
            return got;
        }
        return null;
    }

    // ---------- personagens (thread do tick) ----------

    /** O jogador abriu uma conexão: o personagem dele aparece (e é criado, na primeira vez). */
    public AvatarView join(long playerId, String name) {
        AvatarView v = avatars.join(playerId, name);
        // o chunk onde ele está fica explorado já, sem esperar o próximo tick
        int[] fresh = exploration.reveal(Math.floorDiv((int) Math.floor(v.x()), Chunk.SIZE),
                Math.floorDiv((int) Math.floor(v.y()), Chunk.SIZE), Exploration.RADIUS);
        if (fresh.length > 0) emit(new WorldEvent.Explored(++eventSeq, fresh));
        return v;
    }

    public void leave(long playerId) {
        avatars.leave(playerId);
    }

    /** Direção em que o jogador quer andar (-1 a 1 em cada eixo; 0, 0 para). */
    public void move(long playerId, double dx, double dy) {
        avatars.move(playerId, dx, dy);
    }

    public AvatarProblem startCollect(long playerId, int x, int y) {
        return avatars.startCollect(playerId, x, y);
    }

    public void stopCollect(long playerId) {
        avatars.stopCollect(playerId);
    }

    public Outcome deposit(long playerId) {
        return avatars.deposit(playerId);
    }

    public Outcome withdraw(long playerId, String item, int qty) {
        return avatars.withdraw(playerId, item, qty);
    }

    public Outcome takeToBackpack(long playerId, long buildingId) {
        return avatars.take(playerId, buildingId);
    }

    public Outcome refuel(long playerId, long buildingId, String item, int qty) {
        return avatars.refuel(playerId, buildingId, item, qty);
    }

    public Avatars avatars() {
        return avatars;
    }

    public AvatarView avatar(long playerId) {
        return avatars.view(playerId);
    }

    // ---------- névoa ----------

    /** Liga ou desliga a névoa: desligada, o mapa inteiro aparece (a exploração continua sendo registrada). */
    public void setFog(boolean on) {
        fog = on;
    }

    public boolean fog() {
        return fog;
    }

    /** Se o chunk aparece para os jogadores. Pode ser chamado de qualquer thread. */
    public boolean isVisible(int cx, int cy) {
        return !fog || exploration.isExplored(cx, cy);
    }

    public Exploration exploration() {
        return exploration;
    }

    /** Leva ao Núcleo os produtos de uma máquina ou o conteúdo de um armazém. -1 se não guarda itens. */
    public int takeToCore(long buildingId) {
        return factory.takeToCore(buildingId);
    }

    public Factory factory() {
        return factory;
    }

    public Buildings buildings() {
        return buildings;
    }

    /** Número do último evento emitido. Thread do tick. */
    public long eventSeq() {
        return eventSeq;
    }

    // ---------- save ----------

    /** Cópia do estado atual. Chame na thread do tick (ou com o loop parado) para ter um estado consistente. */
    public WorldState snapshot() {
        return new WorldState(WorldState.CURRENT_FORMAT, tick, map.seed(), List.copyOf(buildings.all()), buildings.nextId(),
                factory.save(), research.save(), avatars.save(), exploration.save(), goals.save(),
                List.copyOf(map.frozen()));
    }

    /** Substitui o estado atual, convertendo formatos antigos. Mesma regra de thread de {@link #snapshot()}. */
    public void restore(WorldState state) {
        WorldState s = WorldState.upgrade(state);
        exploration.clear();
        if (s.explored() != null) {
            exploration.addAll(s.explored());
        } else {
            // mundo novo ou save antigo: o entorno do Núcleo e de cada construção já está explorado
            exploration.reveal(0, 0, Exploration.RADIUS);
            exploration.reveal(-1, -1, Exploration.RADIUS);
            for (Building b : s.buildings()) {
                exploration.reveal(Math.floorDiv(b.x(), Chunk.SIZE), Math.floorDiv(b.y(), Chunk.SIZE), 1);
            }
        }
        for (AvatarState a : s.avatars()) {
            exploration.reveal(Math.floorDiv((int) Math.floor(a.x()), Chunk.SIZE),
                    Math.floorDiv((int) Math.floor(a.y()), Chunk.SIZE), Exploration.RADIUS);
        }
        // o mapa que os jogadores já conhecem não ganha jazidas novas debaixo das fábricas
        Set<Long> frozen = Set.copyOf(WorldState.predatesExtraResources(state) ? exploration.save() : s.frozen());
        if (map == null || map.seed() != s.seed() || !map.frozen().equals(frozen)) map = new WorldMap(data, s.seed(), frozen);
        buildings = Buildings.restore(data, s.buildings(), s.nextBuildingId(),
                msg -> LOG.log(System.Logger.Level.WARNING, msg));
        research = new Research(data, s.research());
        research.setUnlockAll(unlockAll);
        goals = new Goals(data, s.goals(), research);
        factory = new Factory(data, buildings, map, research);
        factory.load(s.states());
        avatars.load(s.avatars());
        for (AvatarView v : avatars.views()) {
            exploration.reveal(Math.floorDiv((int) Math.floor(v.x()), Chunk.SIZE),
                    Math.floorDiv((int) Math.floor(v.y()), Chunk.SIZE), Exploration.RADIUS);
        }
        this.tick = s.tick();
        emit(new WorldEvent.Reset(++eventSeq));
    }

    private void emit(WorldEvent e) {
        try {
            listener.accept(e);
        } catch (RuntimeException ex) {
            LOG.log(System.Logger.Level.ERROR, "Ouvinte de eventos falhou", ex);
        }
    }

    // ---------- leitura de qualquer thread ----------

    /** O mapa atual. Pode ser lido de qualquer thread; muda de objeto quando um save com outra seed é carregado. */
    public WorldMap map() {
        return map;
    }

    public long currentTick() {
        return tick;
    }

    public GameData data() {
        return data;
    }
}
