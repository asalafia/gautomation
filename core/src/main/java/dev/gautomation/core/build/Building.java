package dev.gautomation.core.build;

/**
 * Uma máquina colocada no mapa. É o que vai para o save.
 *
 * @param x        canto superior esquerdo, em tiles
 * @param y        canto superior esquerdo, em tiles
 * @param rotation 0 = norte, 1 = leste, 2 = sul, 3 = oeste. Em 1 e 3 a largura e a altura da máquina trocam.
 * @param paid     o que foi pago ao construir, e que volta ao remover. Vazio no sandbox; null em saves de
 *                 antes deste campo (aí volta o custo atual da máquina)
 * @param owner    id do jogador que construiu; null = de todos (saves anteriores ao formato 11)
 */
public record Building(long id, String machine, int x, int y, int rotation, java.util.Map<String, Integer> paid,
                       Long owner) {

    public Building {
        if (paid != null) paid = java.util.Map.copyOf(paid);
    }

    public Building(long id, String machine, int x, int y, int rotation, java.util.Map<String, Integer> paid) {
        this(id, machine, x, y, rotation, paid, null);
    }

    public Building(long id, String machine, int x, int y, int rotation) {
        this(id, machine, x, y, rotation, null, null);
    }

    public Building withPaid(java.util.Map<String, Integer> cost) {
        return new Building(id, machine, x, y, rotation, cost, owner);
    }

    public Building withOwner(Long newOwner) {
        return new Building(id, machine, x, y, rotation, paid, newOwner);
    }

    /** Largura ocupada no mapa, já considerando a rotação. */
    public int width(int machineWidth, int machineHeight) {
        return rotation % 2 == 0 ? machineWidth : machineHeight;
    }

    /** Altura ocupada no mapa, já considerando a rotação. */
    public int height(int machineWidth, int machineHeight) {
        return rotation % 2 == 0 ? machineHeight : machineWidth;
    }
}
