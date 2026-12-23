package dev.gautomation.core.player;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.build.Buildings;
import dev.gautomation.core.factory.Factory;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.sim.World;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Deposit;
import dev.gautomation.core.world.Terrain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * Os personagens do mundo: movimento, coleta à mão, mochila e as trocas com o Núcleo e as construções.
 * <ul>
 *   <li>O personagem tem um corpo de {@link Avatar#RADIUS} tile e não atravessa rocha, máquinas nem o Núcleo;
 *       passa por cima de esteiras e divisores. Se uma construção acabar em cima dele (saves antigos), ele
 *       consegue sair. Não se constrói uma máquina sobre um personagem.</li>
 *   <li>Coletar à mão leva o tempo da receita de coleta (menos com {@code extraction_speed}) e continua
 *       enquanto o jogador segura, o tile estiver ao alcance e houver espaço na mochila.</li>
 *   <li>A mochila tem capacidade em itens ({@link Avatar#BASE_CAPACITY}, mais com {@code backpack_capacity}).</li>
 *   <li>Perto do Núcleo, entrega a mochila e pega do estoque comum.</li>
 *   <li>Por onde ele anda, os chunks em volta ficam explorados (névoa).</li>
 * </ul>
 * Só a thread do tick usa esta classe.
 */
public final class Avatars {

    private final World world;
    private final Map<Long, Avatar> avatars = new LinkedHashMap<>();
    private long peopleVersion;

    public Avatars(World world) {
        this.world = world;
    }

    // ---------- entrar e sair ----------

    /** O jogador abriu uma conexão: cria o personagem ao lado do Núcleo se ainda não existe. */
    public AvatarView join(long playerId, String name) {
        Avatar a = avatars.computeIfAbsent(playerId, id -> {
            double[] p = spawnPoint();
            peopleVersion++;
            return new Avatar(id, name, p[0], p[1]);
        });
        if (!name.equals(a.name)) peopleVersion++;
        a.name = name;
        a.sessions++;
        a.version++;
        return view(a);
    }

    /** O jogador fechou uma conexão. Sem nenhuma aberta, o personagem para onde está. */
    public void leave(long playerId) {
        Avatar a = avatars.get(playerId);
        if (a == null) return;
        a.sessions = Math.max(0, a.sessions - 1);
        if (a.sessions == 0) {
            a.dx = a.dy = 0;
            a.collecting = null;
            a.version++;
        }
    }

    /** Ponto livre (sem rocha) logo ao sul do Núcleo. */
    double[] spawnPoint() {
        for (int r = 0; r < 20; r++) {
            for (int dx = -r; dx <= r; dx++) {
                int tx = dx, ty = Buildings.CORE_HALF + 2 + r;
                if (free(tx + 0.5, ty + 0.5)) return new double[]{tx + 0.5, ty + 0.5};
            }
        }
        return new double[]{0.5, Buildings.CORE_HALF + 2.5};
    }

    // ---------- comandos ----------

    public void move(long playerId, double dx, double dy) {
        Avatar a = avatars.get(playerId);
        if (a == null) return;
        a.dx = clamp(dx);
        a.dy = clamp(dy);
    }

    private static double clamp(double v) {
        return Double.isFinite(v) ? Math.max(-1, Math.min(1, v)) : 0;
    }

    /** Começa a coletar à mão no tile (continua até {@link #stopCollect}). Null se deu certo. */
    public AvatarProblem startCollect(long playerId, int x, int y) {
        Avatar a = avatars.get(playerId);
        if (a == null) return AvatarProblem.NO_AVATAR;
        if (manualRecipe(x, y) == null) return AvatarProblem.NOTHING_TO_COLLECT;
        if (a.distanceTo(x, y, 1, 1) > Avatar.COLLECT_REACH) return AvatarProblem.TOO_FAR;
        if (a.carried() >= capacity()) return AvatarProblem.BACKPACK_FULL;
        if (a.collecting == null || a.collecting[0] != x || a.collecting[1] != y) {
            a.collecting = new int[]{x, y};
            a.collectTicks = 0;
            a.version++;
        }
        return null;
    }

    public void stopCollect(long playerId) {
        Avatar a = avatars.get(playerId);
        if (a == null || a.collecting == null) return;
        a.collecting = null;
        a.collectTicks = 0;
        a.version++;
    }

    /** Entrega a mochila inteira ao Núcleo (o que couber). */
    public Outcome deposit(long playerId) {
        Avatar a = avatars.get(playerId);
        if (a == null) return Outcome.fail(AvatarProblem.NO_AVATAR);
        if (!nearCore(a)) return Outcome.fail(AvatarProblem.FAR_FROM_CORE);
        int moved = 0;
        for (var e : new ArrayList<>(a.backpack.entrySet())) {
            int put = world.research().store(e.getKey(), e.getValue());
            a.remove(e.getKey(), put);
            moved += put;
        }
        if (moved == 0 && a.carried() > 0) return Outcome.fail(AvatarProblem.CORE_FULL);
        return Outcome.ok(moved);
    }

    /** Pega do estoque do Núcleo para a mochila. */
    public Outcome withdraw(long playerId, String item, int qty) {
        Avatar a = avatars.get(playerId);
        if (a == null) return Outcome.fail(AvatarProblem.NO_AVATAR);
        if (!nearCore(a)) return Outcome.fail(AvatarProblem.FAR_FROM_CORE);
        int have = world.research().stock().getOrDefault(item, 0);
        if (have == 0 || qty <= 0) return Outcome.fail(AvatarProblem.NOT_IN_CORE);
        int want = Math.min(Math.min(qty, have), capacity() - a.carried());
        if (want <= 0) return Outcome.fail(AvatarProblem.BACKPACK_FULL);
        world.research().spend(Map.of(item, want));
        a.put(item, want, capacity());
        return Outcome.ok(want);
    }

    /** Pega para a mochila os produtos de uma máquina ou o conteúdo de um armazém ao alcance. */
    public Outcome take(long playerId, long buildingId) {
        Avatar a = avatars.get(playerId);
        if (a == null) return Outcome.fail(AvatarProblem.NO_AVATAR);
        Building b = world.buildings().get(buildingId);
        if (b == null) return Outcome.fail(AvatarProblem.NOTHING_TO_TAKE);
        if (!inReach(a, b)) return Outcome.fail(AvatarProblem.TOO_FAR);
        int space = capacity() - a.carried();
        if (space <= 0) return Outcome.fail(AvatarProblem.BACKPACK_FULL);
        int n = world.factory().take(buildingId, space, (item, qty) -> a.put(item, qty, capacity()));
        return n < 0 ? Outcome.fail(AvatarProblem.NOTHING_TO_TAKE) : Outcome.ok(n);
    }

    /** Põe combustível da mochila numa máquina ao alcance. */
    public Outcome refuel(long playerId, long buildingId, String item, int qty) {
        Avatar a = avatars.get(playerId);
        if (a == null) return Outcome.fail(AvatarProblem.NO_AVATAR);
        Building b = world.buildings().get(buildingId);
        if (b == null) return Outcome.fail(AvatarProblem.NOT_FUEL);
        if (!inReach(a, b)) return Outcome.fail(AvatarProblem.TOO_FAR);
        if (world.factory().refuel(buildingId, item, 0) < 0) return Outcome.fail(AvatarProblem.NOT_FUEL);
        int have = a.backpack.getOrDefault(item, 0);
        if (have == 0) return Outcome.fail(AvatarProblem.NOT_IN_BACKPACK);
        int put = world.factory().refuel(buildingId, item, Math.min(have, Math.max(1, qty)));
        if (put < 0) return Outcome.fail(AvatarProblem.NOT_FUEL);
        if (put == 0) return Outcome.fail(AvatarProblem.FUEL_FULL);
        a.remove(item, put);
        return Outcome.ok(put);
    }

    /** Coloca o personagem num ponto (administração e testes). */
    public boolean teleport(long playerId, double x, double y) {
        Avatar a = avatars.get(playerId);
        if (a == null) return false;
        a.x = x;
        a.y = y;
        return true;
    }

    /** Dá itens ao personagem, até a capacidade (administração e testes). */
    public int give(long playerId, String item, int qty) {
        Avatar a = avatars.get(playerId);
        return a == null ? 0 : a.put(item, qty, capacity());
    }

    // ---------- permissões ----------

    /** Se o jogador pode remover e configurar a construção: é dele, não tem dono ou o dono autorizou. */
    public boolean mayEdit(long playerId, Building b) {
        if (b.owner() == null || b.owner() == playerId) return true;
        Avatar owner = avatars.get(b.owner());
        return owner != null && (owner.open || owner.trusted.contains(playerId));
    }

    /** Autoriza (ou deixa de autorizar) outro jogador deste mundo. Falso se um dos dois não existe. */
    public boolean trust(long playerId, long other, boolean on) {
        Avatar a = avatars.get(playerId);
        if (a == null || playerId == other || !avatars.containsKey(other)) return false;
        if (on ? a.trusted.add(other) : a.trusted.remove(other)) peopleVersion++;
        return true;
    }

    /** Autoriza todos os jogadores, inclusive os que ainda vão entrar; desligado, volta a valer a lista. */
    public boolean trustAll(long playerId, boolean on) {
        Avatar a = avatars.get(playerId);
        if (a == null) return false;
        if (a.open != on) peopleVersion++;
        a.open = on;
        return true;
    }

    /** Todos os jogadores deste mundo, com as permissões que deram. */
    public List<Person> people() {
        return avatars.values().stream().map(a -> new Person(a.playerId, a.name, a.trusted, a.open)).toList();
    }

    /** Muda quando {@link #people()} muda. */
    public long peopleVersion() {
        return peopleVersion;
    }

    // ---------- regras usadas pela construção ----------

    public boolean exists(long playerId) {
        return avatars.containsKey(playerId);
    }

    /** Se o retângulo está ao alcance de construção do personagem. */
    public boolean inReach(long playerId, int x, int y, int w, int h) {
        Avatar a = avatars.get(playerId);
        return a != null && a.distanceTo(x, y, w, h) <= Avatar.BUILD_REACH;
    }

    private boolean inReach(Avatar a, Building b) {
        Machine m = world.data().machines().get(b.machine());
        int w = m == null ? 1 : b.width(m.width(), m.height()), h = m == null ? 1 : b.height(m.width(), m.height());
        return a.distanceTo(b.x(), b.y(), w, h) <= Avatar.BUILD_REACH;
    }

    /** O que falta na mochila para pagar {@code cost} (vazio se dá). */
    public Map<String, Integer> missing(long playerId, Map<String, Integer> cost) {
        Avatar a = avatars.get(playerId);
        Map<String, Integer> out = new java.util.TreeMap<>();
        cost.forEach((k, v) -> {
            int lack = v - (a == null ? 0 : a.backpack.getOrDefault(k, 0));
            if (lack > 0) out.put(k, lack);
        });
        return out;
    }

    public void pay(long playerId, Map<String, Integer> cost) {
        Avatar a = avatars.get(playerId);
        if (!missing(playerId, cost).isEmpty()) throw new IllegalStateException("mochila sem " + cost);
        cost.forEach(a::remove);
    }

    /** Devolve à mochila o que couber; o resto vai para o Núcleo. */
    public void refund(long playerId, Map<String, Integer> cost) {
        Avatar a = avatars.get(playerId);
        cost.forEach((k, v) -> {
            int put = a == null ? 0 : a.put(k, v, capacity());
            if (put < v) world.research().store(k, v - put);
        });
    }

    public int capacity() {
        return (int) Math.round(Avatar.BASE_CAPACITY * (1 + world.research().bonus("backpack_capacity")));
    }

    // ---------- simulação ----------

    /** Um tick: anda, coleta e explora. Devolve os chunks recém-explorados ([cx, cy, ...]). */
    public int[] tick(Exploration exploration) {
        List<int[]> revealed = new ArrayList<>();
        double step = Avatar.SPEED / Factory.TICKS_PER_SECOND;
        for (Avatar a : avatars.values()) {
            if (a.dx != 0 || a.dy != 0) {
                double len = Math.hypot(a.dx, a.dy);
                double mx = a.dx / Math.max(1, len) * step, my = a.dy / Math.max(1, len) * step;
                boolean stuck = !free(a.x, a.y);
                if (stuck || free(a.x + mx, a.y)) a.x += mx;   // um eixo de cada vez: desliza junto aos obstáculos
                if (stuck || free(a.x, a.y + my)) a.y += my;
            }
            if (a.collecting != null) collectTick(a);
            int cx = Math.floorDiv((int) Math.floor(a.x), Chunk.SIZE), cy = Math.floorDiv((int) Math.floor(a.y), Chunk.SIZE);
            if (cx != a.lastChunkX || cy != a.lastChunkY) {
                a.lastChunkX = cx;
                a.lastChunkY = cy;
                int[] fresh = exploration.reveal(cx, cy, Exploration.RADIUS);
                if (fresh.length > 0) revealed.add(fresh);
            }
        }
        return revealed.stream().flatMapToInt(IntStream::of).toArray();
    }

    private void collectTick(Avatar a) {
        int x = a.collecting[0], y = a.collecting[1];
        Recipe r = manualRecipe(x, y);
        if (r == null || a.distanceTo(x, y, 1, 1) > Avatar.COLLECT_REACH || a.carried() >= capacity()) {
            a.collecting = null;
            a.collectTicks = 0;
            a.version++;
            return;
        }
        a.collectTicks += 1 + world.research().bonus("extraction_speed");
        double need = r.time() * Factory.TICKS_PER_SECOND;
        if (a.collectTicks >= need) {
            a.collectTicks -= need;
            r.outputs().forEach((k, v) -> a.put(k, v, capacity()));
        }
    }

    /** Receita de coleta manual liberada para a jazida do tile, ou null. */
    Recipe manualRecipe(int x, int y) {
        Chunk c = world.map().chunkAtTile(x, y);
        int d = c.depositIndexAt(Math.floorMod(x, Chunk.SIZE), Math.floorMod(y, Chunk.SIZE));
        if (d == Chunk.NO_DEPOSIT) return null;
        Deposit dep = c.deposits().get(d);
        for (Recipe r : world.data().recipes().values()) {
            if ("coleta_manual".equals(r.category()) && dep.resource().equals(r.resource())
                    && world.research().recipeUnlocked(r.id())) return r;
        }
        return null;
    }

    /** Se o corpo do personagem cabe com o centro em (x, y). */
    private boolean free(double x, double y) {
        double r = Avatar.RADIUS;
        int x0 = (int) Math.floor(x - r), x1 = (int) Math.floor(x + r);
        int y0 = (int) Math.floor(y - r), y1 = (int) Math.floor(y + r);
        for (int ty = y0; ty <= y1; ty++) {
            for (int tx = x0; tx <= x1; tx++) if (!walkableTile(tx, ty)) return false;
        }
        return true;
    }

    private boolean walkableTile(int tx, int ty) {
        Chunk c = world.map().chunkAtTile(tx, ty);
        if (c.terrainAt(Math.floorMod(tx, Chunk.SIZE), Math.floorMod(ty, Chunk.SIZE)) == Terrain.ROCHA) return false;
        if (Math.abs(tx) <= Buildings.CORE_HALF && Math.abs(ty) <= Buildings.CORE_HALF) return false;
        var b = world.buildings().at(tx, ty);
        return b == null || !blocks(b.machine());
    }

    /** Se a construção barra o personagem: tudo menos esteiras e divisores. */
    public boolean blocks(String machine) {
        var m = world.data().machines().get(machine);
        return m != null && !"belt".equals(m.role()) && !"splitter".equals(m.role());
    }

    /** Se algum personagem encosta no retângulo de tiles. */
    public boolean anyIn(int x, int y, int w, int h) {
        double r = Avatar.RADIUS;
        for (Avatar a : avatars.values()) {
            if (a.x + r > x && a.x - r < x + w && a.y + r > y && a.y - r < y + h) return true;
        }
        return false;
    }

    private static boolean nearCore(Avatar a) {
        int s = 2 * Buildings.CORE_HALF + 1;
        return a.distanceTo(-Buildings.CORE_HALF, -Buildings.CORE_HALF, s, s) <= Avatar.CORE_REACH;
    }

    // ---------- leitura ----------

    public AvatarView view(long playerId) {
        Avatar a = avatars.get(playerId);
        return a == null ? null : view(a);
    }

    public List<AvatarView> views() {
        return avatars.values().stream().map(this::view).toList();
    }

    private AvatarView view(Avatar a) {
        double progress = 0;
        if (a.collecting != null) {
            Recipe r = manualRecipe(a.collecting[0], a.collecting[1]);
            if (r != null) progress = Math.min(1, a.collectTicks / (r.time() * Factory.TICKS_PER_SECOND));
        }
        return new AvatarView(a.playerId, a.name, a.x, a.y, a.sessions > 0,
                a.collecting == null ? null : a.collecting.clone(), progress, Map.copyOf(a.backpack), a.carried(),
                capacity(), nearCore(a), a.version);
    }

    // ---------- save ----------

    public List<AvatarState> save() {
        return avatars.values().stream().map(Avatar::save).toList();
    }

    /** Troca os personagens pelos do save; quem está online continua online (e ganha um, se o save não tinha). */
    public void load(Collection<AvatarState> states) {
        Map<Long, Avatar> online = new LinkedHashMap<>();
        for (Avatar a : avatars.values()) if (a.sessions > 0) online.put(a.playerId, a);
        avatars.clear();
        for (AvatarState s : states) {
            Avatar a = new Avatar(s.playerId(), s.name(), s.x(), s.y());
            s.backpack().forEach((k, v) -> { if (v > 0 && world.data().materials().containsKey(k)) a.backpack.put(k, v); });
            a.trusted.addAll(s.trusted());
            a.open = s.open();
            avatars.put(a.playerId, a);
        }
        peopleVersion++;
        online.forEach((id, old) -> {
            Avatar a = avatars.computeIfAbsent(id, k -> {
                double[] p = spawnPoint();
                Avatar fresh = new Avatar(k, old.name, p[0], p[1]);
                fresh.trusted.addAll(old.trusted);
                fresh.open = old.open;
                return fresh;
            });
            a.sessions = old.sessions;
            a.version = old.version + 1;
        });
    }
}
