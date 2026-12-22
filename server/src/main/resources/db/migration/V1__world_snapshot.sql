-- Snapshots do mundo. O estado vai como JSON (WorldState), versionado por format_version,
-- para o formato do jogo poder evoluir sem migração de schema a cada mudança.
CREATE TABLE world_snapshot (
    id             BIGINT AUTO_INCREMENT PRIMARY KEY,
    created_at     TIMESTAMP WITH TIME ZONE NOT NULL,
    reason         VARCHAR(20)   NOT NULL,  -- auto | manual | shutdown
    tick           BIGINT        NOT NULL,
    format_version INT           NOT NULL,
    packs          VARCHAR(1000) NOT NULL,  -- packs carregados ao salvar, ex.: base@0.1.0
    state          CLOB          NOT NULL
);

CREATE INDEX ix_world_snapshot_reason ON world_snapshot (reason, id);
