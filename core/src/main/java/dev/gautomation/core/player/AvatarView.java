package dev.gautomation.core.player;

import java.util.Map;

/**
 * O personagem como os clientes o veem.
 *
 * @param collecting tile sendo coletado ([x, y]), ou null
 * @param progress   fração da coleta atual (0..1)
 * @param nearCore   se está perto o bastante do Núcleo para entregar e pegar
 * @param version    muda quando a mochila, a capacidade ou a coleta mudam
 */
public record AvatarView(long playerId, String name, double x, double y, boolean online, int[] collecting,
                         double progress, Map<String, Integer> backpack, int carried, int capacity, boolean nearCore,
                         long version) {
}
