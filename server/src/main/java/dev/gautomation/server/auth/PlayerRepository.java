package dev.gautomation.server.auth;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.stereotype.Repository;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

@Repository
public class PlayerRepository {

    private static final RowMapper<Player> PLAYER = (rs, n) ->
            new Player(rs.getLong("id"), rs.getString("name"), rs.getBoolean("admin"));

    /** Conta com o hash da senha, só para a verificação do login. */
    record Account(Player player, String passwordHash, boolean blocked) {
    }

    private final JdbcClient jdbc;

    public PlayerRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    long count() {
        return jdbc.sql("SELECT COUNT(*) FROM player").query(Long.class).single();
    }

    boolean exists(String nameKey) {
        return jdbc.sql("SELECT COUNT(*) FROM player WHERE name_key = :k").param("k", nameKey)
                .query(Long.class).single() > 0;
    }

    Player insert(String name, String nameKey, String passwordHash, boolean admin) {
        KeyHolder key = new GeneratedKeyHolder();
        jdbc.sql("""
                        INSERT INTO player (name, name_key, password_hash, admin, created_at)
                        VALUES (:name, :key, :hash, :admin, :now)""")
                .param("name", name).param("key", nameKey).param("hash", passwordHash)
                .param("admin", admin).param("now", OffsetDateTime.now())
                .update(key, "id");
        return new Player(key.getKey().longValue(), name, admin);
    }

    Optional<Account> findAccount(String nameKey) {
        return jdbc.sql("SELECT id, name, admin, password_hash, blocked FROM player WHERE name_key = :k")
                .param("k", nameKey)
                .query((rs, n) -> new Account(PLAYER.mapRow(rs, n), rs.getString("password_hash"), rs.getBoolean("blocked")))
                .optional();
    }

    void touchLogin(long playerId) {
        jdbc.sql("UPDATE player SET last_login_at = :now WHERE id = :id")
                .param("now", OffsetDateTime.now()).param("id", playerId).update();
    }

    void insertSession(String tokenHash, long playerId, OffsetDateTime expiresAt) {
        jdbc.sql("""
                        INSERT INTO player_session (token_hash, player_id, created_at, expires_at)
                        VALUES (:t, :p, :now, :exp)""")
                .param("t", tokenHash).param("p", playerId)
                .param("now", OffsetDateTime.now()).param("exp", expiresAt)
                .update();
    }

    Optional<Player> findBySession(String tokenHash) {
        return jdbc.sql("""
                        SELECT p.id, p.name, p.admin FROM player_session s JOIN player p ON p.id = s.player_id
                        WHERE s.token_hash = :t AND s.expires_at > :now AND NOT p.blocked""")
                .param("t", tokenHash).param("now", OffsetDateTime.now())
                .query(PLAYER).optional();
    }

    private static final RowMapper<AccountInfo> INFO = (rs, n) -> new AccountInfo(rs.getLong("id"), rs.getString("name"),
            rs.getBoolean("admin"), rs.getBoolean("blocked"), rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("last_login_at", OffsetDateTime.class));

    List<AccountInfo> list() {
        return jdbc.sql("SELECT id, name, admin, blocked, created_at, last_login_at FROM player ORDER BY name_key")
                .query(INFO).list();
    }

    Optional<AccountInfo> find(long id) {
        return jdbc.sql("SELECT id, name, admin, blocked, created_at, last_login_at FROM player WHERE id = :id")
                .param("id", id).query(INFO).optional();
    }

    long countAdmins() {
        return jdbc.sql("SELECT COUNT(*) FROM player WHERE admin AND NOT blocked").query(Long.class).single();
    }

    void setAdmin(long id, boolean on) {
        jdbc.sql("UPDATE player SET admin = :on WHERE id = :id").param("on", on).param("id", id).update();
    }

    void setBlocked(long id, boolean on) {
        jdbc.sql("UPDATE player SET blocked = :on WHERE id = :id").param("on", on).param("id", id).update();
    }

    void deleteSessionsOf(long playerId) {
        jdbc.sql("DELETE FROM player_session WHERE player_id = :id").param("id", playerId).update();
    }

    void deleteSession(String tokenHash) {
        jdbc.sql("DELETE FROM player_session WHERE token_hash = :t").param("t", tokenHash).update();
    }

    int deleteExpiredSessions() {
        return jdbc.sql("DELETE FROM player_session WHERE expires_at <= :now")
                .param("now", OffsetDateTime.now()).update();
    }
}
