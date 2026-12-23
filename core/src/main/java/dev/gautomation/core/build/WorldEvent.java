package dev.gautomation.core.build;

/**
 * Mudança no mundo que os clientes precisam saber. Emitida na thread do tick, em ordem.
 * {@code seq} cresce a cada evento; o cliente usa para não aplicar dados velhos por cima de novos.
 */
public sealed interface WorldEvent {

    long seq();

    record Placed(long seq, Building building) implements WorldEvent {}

    record Removed(long seq, Building building) implements WorldEvent {}

    /** Todas as construções de {@code from} passaram para {@code to} (null = de todos). */
    record OwnerChanged(long seq, long from, Long to) implements WorldEvent {}

    /** O estado inteiro foi trocado (save carregado): o cliente deve buscar tudo de novo. */
    record Reset(long seq) implements WorldEvent {}

    /** Uma pesquisa foi concluída. */
    record Researched(long seq, String tech) implements WorldEvent {}

    /** Uma meta de entrega foi cumprida: o mundo chegou ao nível {@code level}. */
    record GoalReached(long seq, String goal, int level) implements WorldEvent {}

    /** Chunks recém-explorados, como [cx, cy, cx, cy...]: com a névoa, passam a aparecer no mapa. */
    record Explored(long seq, int[] chunks) implements WorldEvent {}
}
