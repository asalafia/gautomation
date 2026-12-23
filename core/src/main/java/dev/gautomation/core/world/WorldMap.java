package dev.gautomation.core.world;

import dev.gautomation.core.model.GameData;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * O mapa de um mundo: gera chunks sob demanda e guarda os mais usados em cache.
 * Seguro para várias threads; os chunks são imutáveis.
 */
public final class WorldMap {

    private static final int CACHE_CHUNKS = 4096;

    private final long seed;
    private final MapGenerator generator;
    private final Map<Long, Chunk> cache = Collections.synchronizedMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Chunk> eldest) {
            return size() > CACHE_CHUNKS;
        }
    });

    private final Set<Long> frozen;

    public WorldMap(GameData data, long seed) {
        this(data, seed, Set.of());
    }

    /** @param frozen chunks que ficam como eram antes dos recursos com {@code chance} */
    public WorldMap(GameData data, long seed, Set<Long> frozen) {
        this.seed = seed;
        this.frozen = Set.copyOf(frozen);
        this.generator = new MapGenerator(data, seed, this.frozen);
    }

    public Set<Long> frozen() {
        return frozen;
    }

    public long seed() {
        return seed;
    }

    public Chunk chunk(int cx, int cy) {
        long key = ((long) cx << 32) | (cy & 0xFFFFFFFFL);
        return cache.computeIfAbsent(key, k -> generator.generate(cx, cy));
    }

    /** Chunk que contém o tile global (x, y). */
    public Chunk chunkAtTile(int x, int y) {
        return chunk(Math.floorDiv(x, Chunk.SIZE), Math.floorDiv(y, Chunk.SIZE));
    }
}
