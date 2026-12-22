package dev.gautomation.core.world;

import java.util.List;

/**
 * Um setor de {@value #SIZE}x{@value #SIZE} tiles. Imutável: os arrays nunca saem sem cópia.
 * O tile local (lx, ly) corresponde ao tile global (cx * SIZE + lx, cy * SIZE + ly).
 */
public final class Chunk {

    public static final int SIZE = 32;
    public static final int NO_DEPOSIT = -1;

    private final int cx;
    private final int cy;
    private final byte[] terrain;
    private final byte[] depositIndex;
    private final List<Deposit> deposits;

    Chunk(int cx, int cy, byte[] terrain, byte[] depositIndex, List<Deposit> deposits) {
        this.cx = cx;
        this.cy = cy;
        this.terrain = terrain;
        this.depositIndex = depositIndex;
        this.deposits = List.copyOf(deposits);
    }

    public int cx() { return cx; }
    public int cy() { return cy; }
    public List<Deposit> deposits() { return deposits; }

    public Terrain terrainAt(int lx, int ly) {
        return Terrain.of(terrain[ly * SIZE + lx]);
    }

    /** Índice em {@link #deposits()} ou {@link #NO_DEPOSIT}. */
    public int depositIndexAt(int lx, int ly) {
        return depositIndex[ly * SIZE + lx];
    }

    /** Terreno por tile (ordinal de {@link Terrain}), linha a linha. Cópia. */
    public byte[] terrainBytes() {
        return terrain.clone();
    }

    /** Índice da jazida por tile ({@link #NO_DEPOSIT} = nenhuma), linha a linha. Cópia. */
    public byte[] depositIndexBytes() {
        return depositIndex.clone();
    }
}
