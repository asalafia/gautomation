package dev.gautomation.core.factory;

import dev.gautomation.core.build.Building;
import dev.gautomation.core.model.Machine;
import dev.gautomation.core.model.MatterState;

import java.util.ArrayList;
import java.util.List;

/** O lado "vivo" de uma construção: o que ela faz a cada tick. Só a thread do tick usa. */
abstract class Entity {

    final Factory factory;
    final Building building;
    final Machine machine;
    final Dir dir;
    final int width;
    final int height;

    private long cacheVersion = -1;
    private List<Entity> frontCache = List.of();

    Entity(Factory factory, Building building, Machine machine) {
        this.factory = factory;
        this.building = building;
        this.machine = machine;
        this.dir = Dir.of(building.rotation());
        this.width = building.width(machine.width(), machine.height());
        this.height = building.height(machine.width(), machine.height());
    }

    long id() {
        return building.id();
    }

    abstract void tick();

    /** Recebe um item vindo de {@code from} (pode ser null). Devolve false se não couber agora. */
    abstract boolean insert(String item, Entity from);

    abstract BuildingState save();

    abstract void load(BuildingState s);

    /** Construções encostadas na borda da frente, sem repetição, na ordem da borda. */
    final List<Entity> front() {
        if (cacheVersion != factory.topology()) {
            frontCache = edge(dir);
            cacheVersion = factory.topology();
        }
        return frontCache;
    }

    /** Construções encostadas na borda do lado {@code side}, sem repetição, na ordem da borda. Sem cache. */
    final List<Entity> edge(Dir side) {
        List<Entity> out = new ArrayList<>(2);
        int x0, y0, n, sx, sy;
        switch (side) {
            case N -> { x0 = building.x(); y0 = building.y() - 1; n = width; sx = 1; sy = 0; }
            case S -> { x0 = building.x(); y0 = building.y() + height; n = width; sx = 1; sy = 0; }
            case E -> { x0 = building.x() + width; y0 = building.y(); n = height; sx = 0; sy = 1; }
            default -> { x0 = building.x() - 1; y0 = building.y(); n = height; sx = 0; sy = 1; }
        }
        for (int i = 0; i < n; i++) {
            Entity e = factory.at(x0 + i * sx, y0 + i * sy);
            if (e != null && e != this && !out.contains(e)) out.add(e);
        }
        return out;
    }

    /** Lado oposto à frente. */
    final Dir back() {
        return Dir.of(dir.ordinal() + 2);
    }

    /** Se a frente desta construção encosta em {@code other}. */
    final boolean faces(Entity other) {
        return front().contains(other);
    }

    final boolean isSolid(String item) {
        var m = factory.data().materials().get(item);
        return m != null && m.state() == MatterState.SOLID;
    }

    /** Entrega um item a uma das construções da frente, em rodízio a partir de {@code start}. Devolve o índice usado ou -1. */
    final int pushFront(String item, int start) {
        List<Entity> targets = front();
        for (int k = 0; k < targets.size(); k++) {
            int i = (start + k) % targets.size();
            if (targets.get(i).insert(item, this)) return i;
        }
        return -1;
    }
}
