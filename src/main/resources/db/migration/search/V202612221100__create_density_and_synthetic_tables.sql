-- 004 발길 밀집도 및 시연용 합성 참여자 경로 테이블 (specs/004-density-report/data-model.md)

CREATE TABLE density_cell_visits (
    alert_id        BIGINT      NOT NULL, -- alert.alerts 논리 참조 (FK 없음)
    cell_hash       CHAR(8)     NOT NULL,
    session_key     VARCHAR(40) NOT NULL,
    participant_key VARCHAR(40) NOT NULL,
    source_type     VARCHAR(16) NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (alert_id, cell_hash, session_key),
    CONSTRAINT ck_density_cell_visits_hash CHECK (cell_hash ~ '^[0-9bcdefghjkmnpqrstuvwxyz]{8}$'),
    CONSTRAINT ck_density_cell_visits_source_type CHECK (source_type IN ('REAL', 'SYNTHETIC')),
    CONSTRAINT ck_density_cell_visits_source_prefix CHECK (
        (source_type = 'REAL' AND session_key LIKE 'S:%' AND participant_key LIKE 'REAL:%')
        OR (source_type = 'SYNTHETIC' AND session_key LIKE 'SYN:%' AND participant_key LIKE 'SYNTH:%')
    )
);

CREATE INDEX ix_density_cell_visits_alert_cell_participant
    ON density_cell_visits (alert_id, cell_hash, participant_key);
CREATE INDEX ix_density_cell_visits_alert_session
    ON density_cell_visits (alert_id, session_key);
CREATE INDEX ix_density_cell_visits_alert_source
    ON density_cell_visits (alert_id, source_type);

CREATE TABLE density_cells (
    alert_id          BIGINT      NOT NULL, -- alert.alerts 논리 참조 (FK 없음)
    cell_hash         CHAR(8)     NOT NULL,
    participant_count INTEGER     NOT NULL,
    level             SMALLINT    NOT NULL,
    updated_at        TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (alert_id, cell_hash),
    CONSTRAINT ck_density_cells_hash CHECK (cell_hash ~ '^[0-9bcdefghjkmnpqrstuvwxyz]{8}$'),
    CONSTRAINT ck_density_cells_participant_count CHECK (participant_count >= 1),
    CONSTRAINT ck_density_cells_level CHECK (level IN (1, 2, 3)),
    CONSTRAINT ck_density_cells_level_match CHECK (
        (level = 1 AND participant_count BETWEEN 1 AND 2)
        OR (level = 2 AND participant_count BETWEEN 3 AND 4)
        OR (level = 3 AND participant_count >= 5)
    )
);

CREATE INDEX ix_density_cells_alert_updated
    ON density_cells (alert_id, updated_at DESC);

CREATE TABLE synthetic_sessions (
    synthetic_session_id BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    alert_id             BIGINT      NOT NULL, -- TEST 경보 논리 참조 (FK 없음)
    participant_no       INTEGER     NOT NULL,
    batch_id             UUID        NOT NULL,
    created_by           BIGINT      NOT NULL, -- 관리자 userId 논리 참조 (FK 없음)
    created_at           TIMESTAMPTZ NOT NULL,
    CONSTRAINT ck_synthetic_sessions_participant_no CHECK (participant_no >= 1)
);

CREATE INDEX ix_synthetic_sessions_alert
    ON synthetic_sessions (alert_id, synthetic_session_id);

CREATE TABLE synthetic_track_points (
    point_id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    synthetic_session_id BIGINT        NOT NULL,
    seq                  INTEGER       NOT NULL,
    lat                  NUMERIC(9, 6) NOT NULL,
    lng                  NUMERIC(9, 6) NOT NULL,
    segment_no           INTEGER       NOT NULL,
    recorded_at          TIMESTAMPTZ   NOT NULL,
    CONSTRAINT fk_synthetic_track_points_session FOREIGN KEY (synthetic_session_id)
        REFERENCES synthetic_sessions (synthetic_session_id) ON DELETE CASCADE,
    CONSTRAINT uk_synthetic_track_points_session_seq UNIQUE (synthetic_session_id, seq),
    CONSTRAINT ck_synthetic_track_points_seq CHECK (seq >= 1),
    CONSTRAINT ck_synthetic_track_points_lat CHECK (lat BETWEEN -90 AND 90),
    CONSTRAINT ck_synthetic_track_points_lng CHECK (lng BETWEEN -180 AND 180),
    CONSTRAINT ck_synthetic_track_points_segment_no CHECK (segment_no >= 1)
);
