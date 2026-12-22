package dev.gautomation.core.build;

/**
 * Uma máquina colocada no mapa. É o que vai para o save.
 *
 * @param x        canto superior esquerdo, em tiles
 * @param y        canto superior esquerdo, em tiles
 * @param rotation 0 = norte, 1 = leste, 2 = sul, 3 = oeste. Em 1 e 3 a largura e a altura da máquina trocam.
 */
public record Building(long id, String machine, int x, int y, int rotation) {

    /** Largura ocupada no mapa, já considerando a rotação. */
    public int width(int machineWidth, int machineHeight) {
        return rotation % 2 == 0 ? machineWidth : machineHeight;
    }

    /** Altura ocupada no mapa, já considerando a rotação. */
    public int height(int machineWidth, int machineHeight) {
        return rotation % 2 == 0 ? machineHeight : machineWidth;
    }
}
