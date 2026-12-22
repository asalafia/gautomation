package dev.gautomation.server.persistence;

import dev.gautomation.core.sim.WorldState;

public record StoredSnapshot(SnapshotInfo info, WorldState state) {
}
