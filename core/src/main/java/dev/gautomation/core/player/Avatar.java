package dev.gautomation.core.player;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * O personagem de um jogador: anda pelo mapa, coleta à mão, carrega itens na mochila e constrói perto de si.
 * Existe mesmo com o jogador offline (fica parado onde estava). Só a thread do tick usa.
 */
public final class Avatar {

    /** Meio lado do corpo do personagem, em tiles, para as colisões. */
    public static final double RADIUS = 0.3;

    /** Velocidade, em tiles por segundo. */
    public static final double SPEED = 6.0;
    /** Distância máxima até o tile coletado à mão. */
    public static final double COLLECT_REACH = 2.5;
    /** Distância máxima até a construção que ele coloca, remove, abastece ou esvazia. */
    public static final double BUILD_REACH = 10;
    /** Distância máxima até a borda do Núcleo para entregar e pegar itens. */
    public static final double CORE_REACH = 4;
    /** Itens que cabem na mochila sem pesquisa ({@code backpack_capacity} aumenta). */
    public static final int BASE_CAPACITY = 100;

    final long playerId;
    String name;
    double x, y;
    /** Direção pedida pelo jogador, de -1 a 1 em cada eixo. */
    double dx, dy;
    final Map<String, Integer> backpack = new TreeMap<>();
    /** Quem pode mexer nas construções dele. */
    final Set<Long> trusted = new TreeSet<>();
    /** Se qualquer jogador pode. */
    boolean open;
    /** Conexões abertas do jogador (abas); 0 = offline. */
    int sessions;
    int[] collecting;
    double collectTicks;
    long version;
    int lastChunkX = Integer.MIN_VALUE, lastChunkY = Integer.MIN_VALUE;

    Avatar(long playerId, String name, double x, double y) {
        this.playerId = playerId;
        this.name = name;
        this.x = x;
        this.y = y;
    }

    int carried() {
        return backpack.values().stream().mapToInt(Integer::intValue).sum();
    }

    /** Põe na mochila até a capacidade; devolve quanto coube. */
    int put(String item, int qty, int capacity) {
        int n = Math.max(0, Math.min(qty, capacity - carried()));
        if (n > 0) {
            backpack.merge(item, n, Integer::sum);
            version++;
        }
        return n;
    }

    /** Tira da mochila até o que tiver; devolve quanto saiu. */
    int remove(String item, int qty) {
        int have = backpack.getOrDefault(item, 0);
        int n = Math.max(0, Math.min(qty, have));
        if (n == 0) return 0;
        if (n == have) backpack.remove(item);
        else backpack.put(item, have - n);
        version++;
        return n;
    }

    /** Distância do centro do personagem até o retângulo de tiles [rx, rx+w) x [ry, ry+h). */
    double distanceTo(int rx, int ry, int w, int h) {
        double ddx = Math.max(Math.max(rx - x, 0), x - (rx + w));
        double ddy = Math.max(Math.max(ry - y, 0), y - (ry + h));
        return Math.hypot(ddx, ddy);
    }

    AvatarState save() {
        return new AvatarState(playerId, name, x, y, backpack, List.copyOf(trusted), open);
    }
}
