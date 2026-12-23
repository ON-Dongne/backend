-- 008 수색 하나가 지나간 길 조각과 길 밖 칸 (specs/008-road-footprints/data-model.md 2장)
-- 좌표와 지나간 시각은 담지 않는다. 경보가 해제되면 모두 지운다.

CREATE TABLE road_footprint_visits (
    alert_id        BIGINT      NOT NULL, -- alert.alerts 논리 참조 (FK 없음)
    unit_type       VARCHAR(8)  NOT NULL,
    unit_key        VARCHAR(40) NOT NULL,
    session_key     VARCHAR(40) NOT NULL,
    participant_key VARCHAR(40) NOT NULL,
    source_type     VARCHAR(16) NOT NULL,
    road_version    VARCHAR(20) NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL,
    PRIMARY KEY (alert_id, unit_type, unit_key, session_key),
    CONSTRAINT ck_road_footprint_visits_unit_type CHECK (unit_type IN ('ROAD', 'CELL')),
    CONSTRAINT ck_road_footprint_visits_cell_hash CHECK (
        unit_type <> 'CELL' OR unit_key ~ '^[0-9bcdefghjkmnpqrstuvwxyz]{8}$'
    ),
    CONSTRAINT ck_road_footprint_visits_source_type CHECK (source_type IN ('REAL', 'SYNTHETIC')),
    CONSTRAINT ck_road_footprint_visits_source_prefix CHECK (
        (source_type = 'REAL' AND session_key LIKE 'S:%' AND participant_key LIKE 'REAL:%')
        OR (source_type = 'SYNTHETIC' AND session_key LIKE 'SYN:%' AND participant_key LIKE 'SYNTH:%')
    )
);

CREATE INDEX ix_road_footprint_visits_alert_session
    ON road_footprint_visits (alert_id, session_key);
CREATE INDEX ix_road_footprint_visits_alert_source
    ON road_footprint_visits (alert_id, source_type);
