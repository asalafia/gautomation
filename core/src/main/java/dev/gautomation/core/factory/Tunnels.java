package dev.gautomation.core.factory;

/**
 * Emparelha as peças subterrâneas (esteira e tubo com {@code tunnel} > 0). Duas peças da mesma máquina,
 * viradas para o mesmo lado e alinhadas nessa direção, a no máximo {@code tunnel} tiles de distância entre
 * elas, formam um túnel: a de trás é a entrada, a da frente a saída. O que fica entre as duas não importa.
 * Numa fila de várias peças, elas se emparelham de duas em duas a partir da de trás (1ª com 2ª, 3ª com 4ª).
 */
final class Tunnels {

    private Tunnels() {
    }

    static boolean isTunnel(Entity e) {
        return e != null && e.machine.tunnel() > 0;
    }

    /** A próxima peça da fila na direção {@code step} (1 = para a frente, -1 = para trás), ou null. */
    private static Entity neighbour(Entity e, int step) {
        int dx = new int[]{0, 1, 0, -1}[e.dir.ordinal()] * step, dy = new int[]{-1, 0, 1, 0}[e.dir.ordinal()] * step;
        for (int k = 1; k <= e.machine.tunnel() + 1; k++) {
            Entity o = e.factory.at(e.building.x() + dx * k, e.building.y() + dy * k);
            if (o != null && o != e && o.machine == e.machine && o.dir == e.dir) return o;
        }
        return null;
    }

    /** Se é a entrada de um túnel (a de trás do par). */
    static boolean isEntrance(Entity e) {
        if (!isTunnel(e)) return false;
        int behind = 0;
        for (Entity b = neighbour(e, -1); b != null && behind < 1000; b = neighbour(b, -1)) behind++;
        return behind % 2 == 0 && neighbour(e, 1) != null;
    }

    /** A outra ponta do túnel, ou null se a peça está sozinha. */
    static Entity peer(Entity e) {
        if (!isTunnel(e)) return null;
        if (isEntrance(e)) return neighbour(e, 1);
        Entity back = neighbour(e, -1);
        return back != null && isEntrance(back) ? back : null;
    }
}
