package dev.gautomation.server.auth;

import java.time.OffsetDateTime;

/** Uma conta como os administradores a veem. {@code lastLoginAt} é null se só entrou ao se cadastrar. */
public record AccountInfo(long id, String name, boolean admin, boolean blocked, OffsetDateTime createdAt,
                          OffsetDateTime lastLoginAt) {
}
