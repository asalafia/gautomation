package dev.gautomation.core.player;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Chunks que algum jogador já visitou, compartilhados por todos. Com a névoa ligada, só eles aparecem no
 * mapa. A thread do tick escreve; a API do mapa lê de outras threads, por isso o conjunto é concorrente.
 */
public final class Exploration {

    /** Raio, em chunks, revelado em volta do personagem (e do Núcleo, no início). */
    public static final int RADIUS = 2;

    private final Set<Long> explored = ConcurrentHashMap.newKeySet();

    public static long key(int cx, int cy) {
        return ((long) cx << 32) | (cy & 0xffffffffL);
    }

    public static int cx(long key) {
        return (int) (key >> 32);
    }

    public static int cy(long key) {
        return (int) key;
    }

    public boolean isExplored(int cx, int cy) {
        return explored.contains(key(cx, cy));
    }

    /** Revela o quadrado de raio {@code radius} em volta do chunk; devolve os chunks novos, como [cx, cy, cx, cy...]. */
    public int[] reveal(int cx, int cy, int radius) {
        List<Integer> fresh = new ArrayList<>();
        for (int y = cy - radius; y <= cy + radius; y++) {
            for (int x = cx - radius; x <= cx + radius; x++) {
                if (explored.add(key(x, y))) {
                    fresh.add(x);
                    fresh.add(y);
                }
            }
        }
        return fresh.stream().mapToInt(Integer::intValue).toArray();
    }

    public void addAll(Collection<Long> keys) {
        explored.addAll(keys);
    }

    public void clear() {
        explored.clear();
    }

    public List<Long> save() {
        return explored.stream().sorted().toList();
    }

    public int size() {
        return explored.size();
    }
}
