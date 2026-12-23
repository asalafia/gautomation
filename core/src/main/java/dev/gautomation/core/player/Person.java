package dev.gautomation.core.player;

import java.util.Set;

/**
 * Um jogador deste mundo (online ou não) e quem ele deixa mexer nas construções dele.
 *
 * @param trusted ids dos autorizados
 * @param open    se qualquer jogador pode
 */
public record Person(long id, String name, Set<Long> trusted, boolean open) {

    public Person {
        trusted = Set.copyOf(trusted);
    }

    /** Se {@code other} pode mexer nas construções deste jogador. */
    public boolean allows(long other) {
        return other == id || open || trusted.contains(other);
    }
}
