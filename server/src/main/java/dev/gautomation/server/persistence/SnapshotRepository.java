package dev.gautomation.server.persistence;

import dev.gautomation.core.model.GameData;
import dev.gautomation.core.model.PackManifest;
import dev.gautomation.core.sim.WorldState;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.json.JsonMapper;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

@Repository
public class SnapshotRepository {

    private static final String INFO_COLUMNS = "id, created_at, reason, tick, format_version, packs";

    private static final RowMapper<SnapshotInfo> INFO = (rs, n) -> new SnapshotInfo(
            rs.getLong("id"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getString("reason"),
            rs.getLong("tick"),
            rs.getInt("format_version"),
            rs.getString("packs"));

    private final JdbcClient jdbc;
    private final JsonMapper json;

    public SnapshotRepository(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Identifica os packs carregados, para detectar saves feitos com outros dados. */
    public static String packsOf(GameData data) {
        return data.packs().stream().map(p -> p.id() + "@" + p.version()).collect(Collectors.joining(","));
    }

    public SnapshotInfo insert(WorldState state, String reason, String packs) {
        OffsetDateTime now = OffsetDateTime.now();
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO world_snapshot (created_at, reason, tick, format_version, packs, state)
                        VALUES (:createdAt, :reason, :tick, :format, :packs, :state)""")
                .param("createdAt", now)
                .param("reason", reason)
                .param("tick", state.tick())
                .param("format", state.formatVersion())
                .param("packs", packs)
                .param("state", json.writeValueAsString(state))
                .update(key, "id");
        return new SnapshotInfo(key.getKey().longValue(), now, reason, state.tick(), state.formatVersion(), packs);
    }

    public Optional<StoredSnapshot> latest() {
        return jdbc.sql("SELECT " + INFO_COLUMNS + ", state FROM world_snapshot ORDER BY id DESC LIMIT 1")
                .query(this::stored).optional();
    }

    public Optional<StoredSnapshot> find(long id) {
        return jdbc.sql("SELECT " + INFO_COLUMNS + ", state FROM world_snapshot WHERE id = :id")
                .param("id", id).query(this::stored).optional();
    }

    public List<SnapshotInfo> list(int limit) {
        return jdbc.sql("SELECT " + INFO_COLUMNS + " FROM world_snapshot ORDER BY id DESC LIMIT :limit")
                .param("limit", limit).query(INFO).list();
    }

    /** Apaga os snapshots automáticos mais antigos, mantendo os {@code keep} mais recentes. Saves manuais ficam. */
    public int pruneAuto(int keep) {
        return jdbc.sql("""
                        DELETE FROM world_snapshot
                        WHERE reason = 'auto'
                          AND id NOT IN (SELECT id FROM world_snapshot WHERE reason = 'auto' ORDER BY id DESC LIMIT :keep)""")
                .param("keep", keep).update();
    }

    private StoredSnapshot stored(java.sql.ResultSet rs, int n) throws java.sql.SQLException {
        return new StoredSnapshot(INFO.mapRow(rs, n), json.readValue(rs.getString("state"), WorldState.class));
    }
}
