-- 002 시민 수색 참여와 이동 경로 기록 (specs/002-search-tracking/data-model.md)

CREATE TABLE search_sessions (
    session_id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    alert_id          BIGINT       NOT NULL, -- alert.alerts 참조(FK 없음, AlertQueryService로 확인)
    user_id           BIGINT       NOT NULL, -- auth.users 참조(FK 없음)
    status            VARCHAR(20)  NOT NULL,
    started_at        TIMESTAMPTZ  NOT NULL,
    ended_at          TIMESTAMPTZ,
    purged_at         TIMESTAMPTZ,
    distance_m        INTEGER      NOT NULL DEFAULT 0,
    valid_point_count INTEGER      NOT NULL DEFAULT 0,
    CONSTRAINT ck_search_sessions_status       CHECK (status IN ('ACTIVE', 'COMPLETED', 'PURGED')),
    CONSTRAINT ck_search_sessions_ended_at     CHECK ((status = 'ACTIVE') = (ended_at IS NULL)),
    CONSTRAINT ck_search_sessions_purged_at    CHECK ((status = 'PURGED') = (purged_at IS NOT NULL)),
    CONSTRAINT ck_search_sessions_distance     CHECK (distance_m >= 0),
    CONSTRAINT ck_search_sessions_valid_points CHECK (valid_point_count >= 0)
);

CREATE UNIQUE INDEX uq_search_sessions_active_user
    ON search_sessions (user_id)
    WHERE status = 'ACTIVE';

CREATE INDEX ix_search_sessions_user_started ON search_sessions (user_id, started_at DESC);
CREATE INDEX ix_search_sessions_alert_status ON search_sessions (alert_id, status);

CREATE TABLE track_points (
    point_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    session_id    BIGINT        NOT NULL,
    client_seq    INTEGER       NOT NULL,
    lat           NUMERIC(9, 6) NOT NULL,
    lng           NUMERIC(9, 6) NOT NULL,
    accuracy_m    NUMERIC(6, 2) NOT NULL,
    recorded_at   TIMESTAMPTZ   NOT NULL,
    filter_status VARCHAR(25)   NOT NULL,
    segment_no    INTEGER,
    created_at    TIMESTAMPTZ   NOT NULL,
    CONSTRAINT fk_track_points_session       FOREIGN KEY (session_id) REFERENCES search_sessions (session_id) ON DELETE CASCADE,
    CONSTRAINT uk_track_points_session_seq   UNIQUE (session_id, client_seq),
    CONSTRAINT ck_track_points_client_seq    CHECK (client_seq >= 1),
    CONSTRAINT ck_track_points_lat           CHECK (lat BETWEEN -90 AND 90),
    CONSTRAINT ck_track_points_lng           CHECK (lng BETWEEN -180 AND 180),
    CONSTRAINT ck_track_points_accuracy      CHECK (accuracy_m >= 0),
    CONSTRAINT ck_track_points_filter_status CHECK (filter_status IN ('ACCEPTED', 'REJECTED_ACCURACY', 'REJECTED_SPEED')),
    CONSTRAINT ck_track_points_segment_no    CHECK ((filter_status = 'ACCEPTED') = (segment_no IS NOT NULL AND segment_no >= 1))
);

CREATE INDEX ix_track_points_session_order ON track_points (session_id, recorded_at ASC, client_seq ASC);
