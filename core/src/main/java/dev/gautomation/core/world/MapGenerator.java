package dev.gautomation.core.world;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.Material;
import dev.gautomation.core.model.MatterState;
import dev.gautomation.core.model.Resource;
import dev.gautomation.core.player.Exploration;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Gera chunks a partir de uma seed. Determinístico: o mesmo (seed, cx, cy) e os mesmos dados
 * sempre produzem o mesmo chunk, então o mapa não precisa ser salvo — só a seed.
 * <p>
 * Regras:
 * <ul>
 *   <li>Distância de um chunk = anel em volta dos 4 chunks centrais (que têm distância 0).</li>
 *   <li>Os 4 chunks centrais recebem uma jazida de cada recurso com {@code minDistance = 0}.</li>
 *   <li>Os demais recebem de 0 a 3 jazidas, sorteadas por {@code rarity} entre os recursos com
 *       {@code minDistance <= distância}.</li>
 *   <li>Recursos com {@code chance} são sorteados depois, com um gerador próprio e só em tiles livres: não mudam as
 *       demais jazidas. Chunks congelados ({@code frozen}) não os recebem.</li>
 *   <li>Sólidos formam manchas (raio 4–5 na área inicial, 3–6 fora dela); líquidos e gases formam de 1 a 3 poços.</li>
 *   <li>Não há rocha perto do Núcleo Central.</li>
 *   <li>A riqueza cresce com a distância, para valer a pena expandir.</li>
 *   <li>Os tiles em volta do Núcleo Central (origem) ficam livres.</li>
 * </ul>
 */
public final class MapGenerator {

    /** Raio (Chebyshev, em tiles) em volta da origem sem jazidas, reservado ao Núcleo Central. */
    public static final int CORE_CLEARANCE = 4;
    private static final int MAX_DEPOSITS = 127;

    private final long seed;
    private final List<Resource> resources;
    private final List<Resource> starters;
    private final boolean[] fluid;
    /** Chunks (como {@code Exploration.key}) que os jogadores conheciam antes de haver recursos com chance. */
    private final Set<Long> frozen;

    public MapGenerator(GameData data, long seed) {
        this(data, seed, Set.of());
    }

    public MapGenerator(GameData data, long seed, Set<Long> frozen) {
        this.frozen = Set.copyOf(frozen);
        this.seed = seed;
        this.resources = List.copyOf(data.resources().values());
        this.starters = resources.stream().filter(r -> r.minDistance() <= 0 && r.chance() <= 0).toList();
        this.fluid = new boolean[resources.size()];
        for (int i = 0; i < resources.size(); i++) {
            Material m = data.materials().get(resources.get(i).material());
            fluid[i] = m != null && m.state() != MatterState.SOLID;
        }
    }

    /** Distância em chunks da área inicial: 0 para os 4 chunks em volta da origem, 1 para o anel seguinte... */
    public static int distance(int cx, int cy) {
        return Math.max(cx < 0 ? -cx - 1 : cx, cy < 0 ? -cy - 1 : cy);
    }

    public Chunk generate(int cx, int cy) {
        byte[] terrain = new byte[Chunk.SIZE * Chunk.SIZE];
        for (int ly = 0; ly < Chunk.SIZE; ly++) {
            for (int lx = 0; lx < Chunk.SIZE; lx++) {
                terrain[ly * Chunk.SIZE + lx] = (byte) terrainAt(cx * Chunk.SIZE + lx, cy * Chunk.SIZE + ly).ordinal();
            }
        }
        Builder b = new Builder(cx, cy);
        SplittableRandom rng = new SplittableRandom(Noise.hash(seed ^ 0x5EED_D3B0L, cx, cy));
        int d = distance(cx, cy);
        if (d == 0) {
            int slot = (cy + 1) * 2 + (cx + 1);   // os 4 chunks centrais: 0..3
            for (int i = 0; i < starters.size(); i++) {
                if (i % 4 == slot) b.place(starters.get(i), d, rng);
            }
        } else {
            double roll = rng.nextDouble();
            int count = roll < 0.30 ? 0 : roll < 0.70 ? 1 : roll < 0.92 ? 2 : 3;
            for (int i = 0; i < count; i++) {
                Resource r = pick(d, rng);
                if (r != null) b.place(r, d, rng);
            }
        }
        for (Resource r : resources) {
            if (r.chance() <= 0 || d < r.minDistance() || frozen.contains(Exploration.key(cx, cy))) continue;
            SplittableRandom own = new SplittableRandom(Noise.hash(seed ^ (0x9E37_79B9L * r.id().hashCode()), cx, cy));
            if (own.nextDouble() < r.chance()) b.place(r, d, own);
        }
        return new Chunk(cx, cy, terrain, b.depositIndex, b.deposits);
    }

    Terrain terrainAt(int x, int y) {
        // sem rocha perto do Núcleo Central; ela volta aos poucos até 48 tiles de distância
        double spawn = Math.max(0, 1 - Math.hypot(x, y) / 48);
        double rock = Noise.fbm(seed + 17, x, y, 90, 2) - 0.5 * spawn;
        if (rock > 0.68) return Terrain.ROCHA;
        double v = Noise.fbm(seed, x, y, 40, 3);
        if (v < 0.36) return Terrain.AREIA;
        if (v < 0.56) return Terrain.GRAMA;
        return Terrain.CAMPO;
    }

    private Resource pick(int d, SplittableRandom rng) {
        double total = 0;
        for (Resource r : resources) if (competes(r, d)) total += r.rarity();
        if (total <= 0) return null;
        double x = rng.nextDouble() * total;
        for (Resource r : resources) {
            if (competes(r, d)) {
                x -= r.rarity();
                if (x < 0) return r;
            }
        }
        return null;
    }

    private static boolean competes(Resource r, int d) {
        return r.minDistance() <= d && r.rarity() > 0 && r.chance() <= 0;
    }

    private final class Builder {
        final int cx, cy;
        final byte[] depositIndex = new byte[Chunk.SIZE * Chunk.SIZE];
        final List<Deposit> deposits = new ArrayList<>();

        Builder(int cx, int cy) {
            this.cx = cx;
            this.cy = cy;
            Arrays.fill(depositIndex, (byte) Chunk.NO_DEPOSIT);
        }

        void place(Resource r, int d, SplittableRandom rng) {
            if (deposits.size() >= MAX_DEPOSITS) return;
            boolean isFluid = fluid[resources.indexOf(r)];
            // as jazidas iniciais são generosas: o começo do jogo depende delas
            int radius = isFluid ? 2 : d == 0 ? 4 + rng.nextInt(2) : 3 + rng.nextInt(4);
            // centro dentro do chunk, num tile livre e longe do Núcleo Central
            int lx = 0, ly = 0;
            boolean found = false;
            for (int attempt = 0; attempt < 40 && !found; attempt++) {
                lx = radius + rng.nextInt(Chunk.SIZE - 2 * radius);
                ly = radius + rng.nextInt(Chunk.SIZE - 2 * radius);
                int wx = cx * Chunk.SIZE + lx, wy = cy * Chunk.SIZE + ly;
                found = Math.max(Math.abs(wx), Math.abs(wy)) > CORE_CLEARANCE + radius + 2
                        && depositIndex[ly * Chunk.SIZE + lx] == Chunk.NO_DEPOSIT;
            }
            if (!found) return;
            double richness = Math.round((1 + 0.15 * d) * (0.8 + 0.4 * rng.nextDouble()) * 100) / 100.0;
            int index = deposits.size();
            int count = 0;
            if (isFluid) {
                count += mark(lx, ly, index);   // o primeiro poço fica no centro, que está livre
                int extra = rng.nextInt(3);
                for (int w = 0; w < extra; w++) {
                    count += mark(lx + rng.nextInt(-2, 3), ly + rng.nextInt(-2, 3), index);
                }
            } else {
                long edgeSeed = seed ^ (31L * index + 7);
                for (int dy = -radius; dy <= radius; dy++) {
                    for (int dx = -radius; dx <= radius; dx++) {
                        int wx = cx * Chunk.SIZE + lx + dx, wy = cy * Chunk.SIZE + ly + dy;
                        double edge = radius * radius * (0.55 + 0.6 * Noise.unit(edgeSeed, wx, wy));
                        if (dx * dx + dy * dy <= edge) count += mark(lx + dx, ly + dy, index);
                    }
                }
            }
            if (count > 0) {
                deposits.add(new Deposit(r.id(), cx * Chunk.SIZE + lx, cy * Chunk.SIZE + ly, count, richness));
            }
        }

        /** Marca o tile se estiver livre, dentro do chunk e fora da área do Núcleo. Devolve 1 se marcou. */
        int mark(int lx, int ly, int index) {
            if (lx < 0 || ly < 0 || lx >= Chunk.SIZE || ly >= Chunk.SIZE) return 0;
            int wx = cx * Chunk.SIZE + lx, wy = cy * Chunk.SIZE + ly;
            if (Math.max(Math.abs(wx), Math.abs(wy)) <= CORE_CLEARANCE) return 0;
            int i = ly * Chunk.SIZE + lx;
            if (depositIndex[i] != Chunk.NO_DEPOSIT) return 0;
            depositIndex[i] = (byte) index;
            return 1;
        }
    }
}
