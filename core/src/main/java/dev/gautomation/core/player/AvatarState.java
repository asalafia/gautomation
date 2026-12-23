package dev.gautomation.core.player;

import java.util.List;
import java.util.Map;

/**
 * O personagem de um jogador, para o save.
 *
 * @param playerId id da conta do jogador (no servidor)
 * @param name     nome do jogador, para mostrar quando ele não está online
 * @param x        posição do centro, em tiles
 * @param y        posição do centro, em tiles
 * @param backpack itens na mochila
 * @param trusted  ids dos jogadores que podem mexer nas construções dele
 * @param open     se qualquer jogador pode. Objeto, e não {@code boolean}: saves antigos não têm o campo
 */
public record AvatarState(long playerId, String name, double x, double y, Map<String, Integer> backpack,
                          List<Long> trusted, Boolean open) {

    public AvatarState {
        backpack = backpack == null ? Map.of() : Map.copyOf(backpack);
        trusted = trusted == null ? List.of() : List.copyOf(trusted);
        if (open == null) open = false;
    }

    public AvatarState(long playerId, String name, double x, double y, Map<String, Integer> backpack) {
        this(playerId, name, x, y, backpack, null, null);
    }
}
