-- 003 공공 실종경보 자동 수집 (specs/003-public-alert-sync/data-model.md)
-- 001 마이그레이션은 고치지 않고 열·CHECK 값·테이블을 더한다. 기존 001 행은 PUBLIC·EXACT가 된다.

-- 1. alerts ---------------------------------------------------------------

ALTER TABLE alerts DROP CONSTRAINT ck_alerts_source;
ALTER TABLE alerts ADD CONSTRAINT ck_alerts_source CHECK (source IN ('TEST', 'DISASTER_SMS', 'SAFE182'));

-- 좌표·장소를 알 수 없으면 비운다(FR-015)
ALTER TABLE alerts ALTER COLUMN last_seen_lat DROP NOT NULL;
ALTER TABLE alerts ALTER COLUMN last_seen_lng DROP NOT NULL;
ALTER TABLE alerts ALTER COLUMN last_seen_addr DROP NOT NULL;

ALTER TABLE alerts ADD COLUMN msg_sn                 VARCHAR(50);
ALTER TABLE alerts ADD COLUMN safe182_id             VARCHAR(50);
ALTER TABLE alerts ADD COLUMN visibility             VARCHAR(20) NOT NULL DEFAULT 'PUBLIC';
ALTER TABLE alerts ADD COLUMN coord_precision        VARCHAR(10) NOT NULL DEFAULT 'EXACT';
ALTER TABLE alerts ADD COLUMN miss_count             SMALLINT    NOT NULL DEFAULT 0;
ALTER TABLE alerts ADD COLUMN last_seen_in_source_at TIMESTAMPTZ;
ALTER TABLE alerts ADD COLUMN expires_at             TIMESTAMPTZ;
ALTER TABLE alerts ADD COLUMN incident_id            BIGINT;

ALTER TABLE alerts ADD CONSTRAINT ck_alerts_visibility
    CHECK (visibility IN ('PUBLIC', 'PENDING_REVIEW', 'HIDDEN_MISSING', 'HIDDEN_EXPIRED'));
ALTER TABLE alerts ADD CONSTRAINT ck_alerts_coord_precision
    CHECK (coord_precision IN ('EXACT', 'REGION', 'NONE'));
-- 위도·경도는 둘 다 있거나 둘 다 없다. NONE이면 좌표가 비어 있고, 그 밖에는 좌표가 있다
ALTER TABLE alerts ADD CONSTRAINT ck_alerts_coord_pair
    CHECK ((last_seen_lat IS NULL) = (last_seen_lng IS NULL));
ALTER TABLE alerts ADD CONSTRAINT ck_alerts_coord_none
    CHECK ((coord_precision = 'NONE') = (last_seen_lat IS NULL));
ALTER TABLE alerts ADD CONSTRAINT ck_alerts_miss_count CHECK (miss_count >= 0);
-- TEST는 늘 PUBLIC이고 누락을 세지 않는다(FR-006)
ALTER TABLE alerts ADD CONSTRAINT ck_alerts_test_public
    CHECK (source <> 'TEST' OR (visibility = 'PUBLIC' AND miss_count = 0));

CREATE UNIQUE INDEX uk_alerts_source_msg_sn     ON alerts (source, msg_sn)     WHERE msg_sn IS NOT NULL;
CREATE UNIQUE INDEX uk_alerts_source_safe182_id ON alerts (source, safe182_id) WHERE safe182_id IS NOT NULL;
CREATE INDEX ix_alerts_status_visibility_issued_at ON alerts (status, visibility, issued_at DESC);
CREATE INDEX ix_alerts_incident ON alerts (incident_id);

-- 2. missing_persons ------------------------------------------------------

-- 재난문자에 실종 일시가 없으면 비우고 화면은 "미상"으로 보인다
ALTER TABLE missing_persons ALTER COLUMN missing_at DROP NOT NULL;

-- 3. incidents ------------------------------------------------------------

CREATE TABLE incidents (
    incident_id      BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    linked_by        VARCHAR(10)  NOT NULL,
    linked_admin_id  BIGINT,      -- 관리자 사용자 ID. auth 도메인 테이블에 외래 키를 걸지 않는다
    created_at       TIMESTAMPTZ  NOT NULL,
    CONSTRAINT ck_incidents_linked_by CHECK (linked_by IN ('AUTO', 'ADMIN')),
    CONSTRAINT ck_incidents_admin     CHECK ((linked_by = 'ADMIN') = (linked_admin_id IS NOT NULL))
);

ALTER TABLE alerts ADD CONSTRAINT fk_alerts_incident FOREIGN KEY (incident_id) REFERENCES incidents (incident_id);

-- 4. source_states --------------------------------------------------------

CREATE TABLE source_states (
    source                VARCHAR(20)  PRIMARY KEY,
    verified              BOOLEAN      NOT NULL DEFAULT FALSE,
    verified_at           TIMESTAMPTZ,
    verified_by           BIGINT,
    unverified_reason     VARCHAR(20),
    last_call_at          TIMESTAMPTZ,
    last_result           VARCHAR(20),
    last_success_at       TIMESTAMPTZ,
    consecutive_failures  SMALLINT     NOT NULL DEFAULT 0,
    CONSTRAINT ck_source_states_source CHECK (source IN ('DISASTER_SMS', 'SAFE182')),
    CONSTRAINT ck_source_states_reason
        CHECK (unverified_reason IN ('KEY_PENDING', 'KEY_INVALID', 'SOURCE_DOWN', 'NO_DATA_YET', 'MAPPING_WRONG')),
    -- 검증되면 사유를 비우고, 미검증이면 사유가 있다
    CONSTRAINT ck_source_states_verified CHECK (verified = (unverified_reason IS NULL)),
    CONSTRAINT ck_source_states_result
        CHECK (last_result IN ('OK', 'OK_EMPTY', 'HTTP_ERROR', 'TIMEOUT', 'PARSE_ERROR', 'SKIPPED_NO_KEY')),
    CONSTRAINT ck_source_states_failures CHECK (consecutive_failures >= 0)
);

INSERT INTO source_states (source, verified, unverified_reason)
VALUES ('DISASTER_SMS', FALSE, 'NO_DATA_YET'),
       ('SAFE182', FALSE, 'NO_DATA_YET');

-- 5. sync_calls -----------------------------------------------------------
-- 실명·좌표·원문·원본 응답 열은 두지 않는다(FR-009). 30일 지난 행은 하루 한 번 지운다.

CREATE TABLE sync_calls (
    call_id                 BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source                  VARCHAR(20)  NOT NULL,
    started_at              TIMESTAMPTZ  NOT NULL,
    finished_at             TIMESTAMPTZ,
    result                  VARCHAR(20)  NOT NULL,
    source_code             VARCHAR(20),
    received_count          INT          NOT NULL DEFAULT 0,
    matched_count           INT          NOT NULL DEFAULT 0,
    created_count           INT          NOT NULL DEFAULT 0,
    updated_count           INT          NOT NULL DEFAULT 0,
    skipped_released_count  INT          NOT NULL DEFAULT 0,
    missed_count            INT          NOT NULL DEFAULT 0,
    skipped_invalid_count   INT          NOT NULL DEFAULT 0,
    CONSTRAINT ck_sync_calls_source CHECK (source IN ('DISASTER_SMS', 'SAFE182')),
    CONSTRAINT ck_sync_calls_result
        CHECK (result IN ('OK', 'OK_EMPTY', 'HTTP_ERROR', 'TIMEOUT', 'PARSE_ERROR', 'SKIPPED_NO_KEY'))
);

CREATE INDEX ix_sync_calls_source_started_at ON sync_calls (source, started_at DESC);
