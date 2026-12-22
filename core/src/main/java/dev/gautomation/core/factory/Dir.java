package dev.gautomation.core.factory;

/** Direção da frente de uma construção, pela rotação: 0 = norte, 1 = leste, 2 = sul, 3 = oeste. */
public enum Dir {
    N(0, -1), E(1, 0), S(0, 1), W(-1, 0);

    public final int dx;
    public final int dy;

    Dir(int dx, int dy) {
        this.dx = dx;
        this.dy = dy;
    }

    public static Dir of(int rotation) {
        return values()[Math.floorMod(rotation, 4)];
    }
}
