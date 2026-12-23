package dev.gautomation.core.build;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.Recipe;
import dev.gautomation.core.world.Chunk;
import dev.gautomation.core.world.Terrain;
import dev.gautomation.core.world.WorldMap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * As construções do mundo, com índices por tile e por chunk, e as regras de colocação.
 * <p>
 * Não é thread-safe: só a thread do tick usa (via {@code World}).
 * <p>
 * Regras:
 * <ul>
 *   <li>a máquina existe e não é virtual; rotação de 0 a 3;</li>
 *   <li>nenhum tile ocupado, nem sobre o Núcleo Central (tiles -1..1), nem sobre rocha;</li>
 *   <li>máquinas extratoras (que executam alguma receita com {@code resource}) precisam cobrir ao
 *       menos um tile de uma jazida que consigam extrair. A regra sai dos dados: a mineradora executa
 *       "mineracao", e as receitas de mineração dizem de quais recursos.</li>
 * </ul>
 * Ainda não há verificação de pesquisa: toda máquina construível pode ser colocada.
 */
public final class Buildings {

    /** Limite das coordenadas, para as contas de posição nunca transbordarem um int. */
    public static final int MAX_COORD = 1 << 28;
    /** Metade do Núcleo Central: ele ocupa de -CORE_HALF a +CORE_HALF nos dois eixos. */
    public static final int CORE_HALF = 1;

    private final GameData data;
    private final Map<String, Set<String>> extractable;
    private final Map<Long, Building> byId = new LinkedHashMap<>();
    private final Map<Long, Long> tiles = new HashMap<>();
    private final Map<Long, Set<Long>> byChunk = new HashMap<>();
    private long nextId = 1;

    public Buildings(GameData data) {
        this.data = data;
        this.extractable = extractableResources(data);
    }

    /** Máquina → recursos que ela consegue extrair (vazio = não é extratora). */
    public static Map<String, Set<String>> extractableResources(GameData data) {
        Map<String, Set<String>> byCategory = new HashMap<>();
        for (Recipe r : data.recipes().values()) {
            if (r.resource() != null) byCategory.computeIfAbsent(r.category(), k -> new HashSet<>()).add(r.resource());
        }
        Map<String, Set<String>> out = new HashMap<>();
        for (Machine m : data.machines().values()) {
            Set<String> res = new HashSet<>();
            m.categories().forEach(c -> res.addAll(byCategory.getOrDefault(c, Set.of())));
            out.put(m.id(), Set.copyOf(res));
        }
        return Map.copyOf(out);
    }

    /** Recursos que a máquina consegue extrair; vazio se não for extratora ou não existir. */
    public Set<String> extractableBy(String machine) {
        return extractable.getOrDefault(machine, Set.of());
    }

    // ---------- comandos ----------

    /** Confere se dá para colocar, sem alterar nada. Se der, a construção devolvida tem id 0. */
    public BuildResult check(WorldMap map, String machineId, int x, int y, int rotation) {
        Machine m = machineId == null ? null : data.machines().get(machineId);
        if (m == null) return BuildResult.rejected(Rejection.UNKNOWN_MACHINE);
        if (m.virtual()) return BuildResult.rejected(Rejection.NOT_BUILDABLE);
        if (rotation < 0 || rotation > 3) return BuildResult.rejected(Rejection.BAD_ROTATION);
        Building b = new Building(0, m.id(), x, y, rotation);
        int w = b.width(m.width(), m.height()), h = b.height(m.width(), m.height());
        if (Math.abs(x) > MAX_COORD || Math.abs(y) > MAX_COORD) return BuildResult.rejected(Rejection.OUT_OF_BOUNDS);

        if (x <= CORE_HALF && x + w - 1 >= -CORE_HALF && y <= CORE_HALF && y + h - 1 >= -CORE_HALF) {
            return BuildResult.rejected(Rejection.CORE);
        }
        Set<String> canExtract = extractableBy(m.id());
        boolean onDeposit = canExtract.isEmpty();
        for (int ty = y; ty < y + h; ty++) {
            for (int tx = x; tx < x + w; tx++) {
                if (tiles.containsKey(tileKey(tx, ty))) return BuildResult.rejected(Rejection.OCCUPIED);
                Chunk c = map.chunkAtTile(tx, ty);
                int lx = Math.floorMod(tx, Chunk.SIZE), ly = Math.floorMod(ty, Chunk.SIZE);
                if (c.terrainAt(lx, ly) == Terrain.ROCHA) return BuildResult.rejected(Rejection.ROCK);
                if (!onDeposit) {
                    int d = c.depositIndexAt(lx, ly);
                    if (d != Chunk.NO_DEPOSIT && canExtract.contains(c.deposits().get(d).resource())) onDeposit = true;
                }
            }
        }
        if (!onDeposit) return BuildResult.rejected(Rejection.NEEDS_DEPOSIT);
        return BuildResult.ok(b);
    }

    public BuildResult place(WorldMap map, String machineId, int x, int y, int rotation) {
        return place(map, machineId, x, y, rotation, null, null);
    }

    /** Coloca, guardando na construção o que foi pago por ela ({@link Building#paid}) e de quem ela é (null = de todos). */
    public BuildResult place(WorldMap map, String machineId, int x, int y, int rotation, java.util.Map<String, Integer> paid,
                             Long owner) {
        BuildResult r = check(map, machineId, x, y, rotation);
        if (!r.isOk()) return r;
        Building b = r.building();
        b = new Building(nextId++, b.machine(), b.x(), b.y(), b.rotation(), paid, owner);
        add(b);
        return BuildResult.ok(b);
    }

    /** Remove a construção que cobre o tile (x, y). */
    public BuildResult remove(int x, int y) {
        Long id = tiles.get(tileKey(x, y));
        if (id == null) return BuildResult.rejected(Rejection.NOTHING_HERE);
        Building b = byId.remove(id);
        forEachTile(b, (tx, ty) -> tiles.remove(tileKey(tx, ty)));
        for (long ck : chunksOf(b)) {
            Set<Long> s = byChunk.get(ck);
            s.remove(id);
            if (s.isEmpty()) byChunk.remove(ck);
        }
        return BuildResult.ok(b);
    }

    /** Passa todas as construções de um jogador para outro (null = de todos). Devolve quantas. */
    public int transfer(long from, Long to) {
        int n = 0;
        for (var e : byId.entrySet()) {
            Long owner = e.getValue().owner();
            if (owner == null || owner != from) continue;
            e.setValue(e.getValue().withOwner(to));
            n++;
        }
        return n;
    }

    // ---------- consultas ----------

    /** A construção que cobre o tile, ou null. */
    public Building at(int x, int y) {
        Long id = tiles.get(tileKey(x, y));
        return id == null ? null : byId.get(id);
    }

    /** Construções que encostam no retângulo de chunks [cx0..cx1] x [cy0..cy1], sem repetição. */
    public List<Building> inChunks(int cx0, int cy0, int cx1, int cy1) {
        Set<Long> ids = new LinkedHashSet<>();
        for (int cy = cy0; cy <= cy1; cy++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                ids.addAll(byChunk.getOrDefault(chunkKey(cx, cy), Set.of()));
            }
        }
        List<Building> out = new ArrayList<>(ids.size());
        ids.forEach(id -> out.add(byId.get(id)));
        return out;
    }

    /** A construção com esse id, ou null. */
    public Building get(long id) {
        return byId.get(id);
    }

    public Collection<Building> all() {
        return Collections.unmodifiableCollection(byId.values());
    }

    public int size() {
        return byId.size();
    }

    public long nextId() {
        return nextId;
    }

    // ---------- save ----------

    /**
     * Reconstrói a partir de um save. Construções de máquinas que não existem mais ou que se
     * sobrepõem a outras são descartadas, com aviso. As regras de terreno não são reaplicadas:
     * o que foi construído continua de pé mesmo que o gerador de mapa mude.
     */
    public static Buildings restore(GameData data, List<Building> saved, long nextId, Consumer<String> warn) {
        Buildings out = new Buildings(data);
        long maxId = 0;
        for (Building b : saved) {
            Machine m = data.machines().get(b.machine());
            if (m == null || m.virtual() || b.rotation() < 0 || b.rotation() > 3 || out.byId.containsKey(b.id())) {
                warn.accept("Construção #" + b.id() + " (" + b.machine() + ") descartada: máquina inexistente ou dados inválidos");
                continue;
            }
            boolean[] clash = {false};
            out.forEachTile(b, (tx, ty) -> clash[0] |= out.tiles.containsKey(tileKey(tx, ty)));
            if (clash[0]) {
                warn.accept("Construção #" + b.id() + " (" + b.machine() + ") descartada: sobrepõe outra");
                continue;
            }
            out.add(b);
            maxId = Math.max(maxId, b.id());
        }
        out.nextId = Math.max(nextId, maxId + 1);
        return out;
    }

    // ---------- interno ----------

    private void add(Building b) {
        byId.put(b.id(), b);
        forEachTile(b, (tx, ty) -> tiles.put(tileKey(tx, ty), b.id()));
        for (long ck : chunksOf(b)) byChunk.computeIfAbsent(ck, k -> new HashSet<>()).add(b.id());
    }

    private interface TileVisitor {
        void visit(int x, int y);
    }

    private void forEachTile(Building b, TileVisitor v) {
        Machine m = data.machines().get(b.machine());
        int w = b.width(m.width(), m.height()), h = b.height(m.width(), m.height());
        for (int ty = b.y(); ty < b.y() + h; ty++) {
            for (int tx = b.x(); tx < b.x() + w; tx++) v.visit(tx, ty);
        }
    }

    private List<Long> chunksOf(Building b) {
        Machine m = data.machines().get(b.machine());
        int w = b.width(m.width(), m.height()), h = b.height(m.width(), m.height());
        int cx0 = Math.floorDiv(b.x(), Chunk.SIZE), cx1 = Math.floorDiv(b.x() + w - 1, Chunk.SIZE);
        int cy0 = Math.floorDiv(b.y(), Chunk.SIZE), cy1 = Math.floorDiv(b.y() + h - 1, Chunk.SIZE);
        List<Long> out = new ArrayList<>(4);
        for (int cy = cy0; cy <= cy1; cy++) {
            for (int cx = cx0; cx <= cx1; cx++) out.add(chunkKey(cx, cy));
        }
        return out;
    }

    private static long tileKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    private static long chunkKey(int cx, int cy) {
        return ((long) cx << 32) | (cy & 0xFFFFFFFFL);
    }
}
