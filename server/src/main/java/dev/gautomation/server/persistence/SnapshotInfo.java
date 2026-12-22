package dev.gautomation.server.persistence;

import java.time.OffsetDateTime;

/** Metadados de um snapshot salvo (sem o estado em si). */
public record SnapshotInfo(long id, OffsetDateTime createdAt, String reason, long tick, int formatVersion, String packs) {
}
