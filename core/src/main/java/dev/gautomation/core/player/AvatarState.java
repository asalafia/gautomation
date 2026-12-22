package dev.gautomation.core.player;

import java.util.Map;

/**
 * O personagem de um jogador, para o save.
 *
 * @param playerId id da conta do jogador (no servidor)
 * @param name     nome do jogador, para mostrar quando ele não está online
 * @param x        posição do centro, em tiles
 * @param y        posição do centro, em tiles
 * @param backpack itens na mochila
 */
public record AvatarState(long playerId, String name, double x, double y, Map<String, Integer> backpack) {

    public AvatarState {
        backpack = backpack == null ? Map.of() : Map.copyOf(backpack);
    }
}
