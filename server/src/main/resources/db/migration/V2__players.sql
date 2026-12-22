-- Contas de jogadores e sessões de login.
-- name_key é o nome em minúsculas: "Ana" e "ana" são a mesma conta.
CREATE TABLE player (
    id            BIGINT AUTO_INCREMENT PRIMARY KEY,
    name          VARCHAR(20)  NOT NULL,
    name_key      VARCHAR(40)  NOT NULL,  -- em minúsculas, algumas letras viram duas
    password_hash VARCHAR(200) NOT NULL,  -- pbkdf2-sha256$iterações$sal$hash (Base64)
    admin         BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at    TIMESTAMP WITH TIME ZONE NOT NULL,
    last_login_at TIMESTAMP WITH TIME ZONE,
    CONSTRAINT uq_player_name UNIQUE (name_key)
);

-- O cookie leva um token aleatório; aqui fica só o SHA-256 dele, para um vazamento do banco
-- não permitir entrar como outro jogador.
CREATE TABLE player_session (
    token_hash VARCHAR(64) PRIMARY KEY,
    player_id  BIGINT NOT NULL REFERENCES player (id) ON DELETE CASCADE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);

CREATE INDEX ix_player_session_expires ON player_session (expires_at);
