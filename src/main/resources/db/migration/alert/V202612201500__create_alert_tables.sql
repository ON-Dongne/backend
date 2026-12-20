-- 001 경보 발령·조회, 착의 추출 (specs/001-alert-appearance/data-model.md)
-- 003(실제 수집)·005(해제·파기)는 새 마이그레이션 파일로 열과 CHECK 값을 더한다.

CREATE TABLE alerts (
    alert_id        BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    source          VARCHAR(20)   NOT NULL,
    is_seed         BOOLEAN       NOT NULL DEFAULT FALSE,
    status          VARCHAR(20)   NOT NULL,
    region_name     VARCHAR(100),
    last_seen_addr  VARCHAR(200)  NOT NULL,
    last_seen_lat   NUMERIC(9, 6) NOT NULL,
    last_seen_lng   NUMERIC(9, 6) NOT NULL,
    raw_message     TEXT          NOT NULL,
    issued_at       TIMESTAMPTZ   NOT NULL,
    released_at     TIMESTAMPTZ,
    issued_by       BIGINT,       -- 관리자 사용자 ID. auth 도메인 테이블에 외래 키를 걸지 않는다
    CONSTRAINT ck_alerts_source      CHECK (source IN ('TEST')),
    CONSTRAINT ck_alerts_status      CHECK (status IN ('ACTIVE', 'RELEASED')),
    CONSTRAINT ck_alerts_released_at CHECK ((status = 'RELEASED') = (released_at IS NOT NULL)),
    CONSTRAINT ck_alerts_lat         CHECK (last_seen_lat BETWEEN -90 AND 90),
    CONSTRAINT ck_alerts_lng         CHECK (last_seen_lng BETWEEN -180 AND 180),
    CONSTRAINT ck_alerts_raw_message CHECK (char_length(raw_message) BETWEEN 1 AND 1000)
);

CREATE INDEX ix_alerts_status_issued_at ON alerts (status, issued_at DESC);

CREATE TABLE missing_persons (
    person_id    BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    alert_id     BIGINT       NOT NULL,
    missing_at   TIMESTAMPTZ  NOT NULL,  -- 발령 시각 이후일 수 없다(서비스에서 확인)
    name_masked  VARCHAR(20),
    gender       VARCHAR(1),
    age          SMALLINT,
    photo_path   VARCHAR(300),           -- 업로드 폴더 기준 상대 경로
    CONSTRAINT uk_missing_persons_alert UNIQUE (alert_id),
    CONSTRAINT fk_missing_persons_alert FOREIGN KEY (alert_id) REFERENCES alerts (alert_id),
    CONSTRAINT ck_missing_persons_gender CHECK (gender IN ('M', 'F')),
    CONSTRAINT ck_missing_persons_age    CHECK (age BETWEEN 0 AND 120)
);

CREATE TABLE appearances (
    appearance_id     BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    person_id         BIGINT       NOT NULL,
    extract_status    VARCHAR(20)  NOT NULL,
    height_cm         SMALLINT,
    body_type_text    VARCHAR(50),
    body_type_level   VARCHAR(10),
    top               VARCHAR(100),
    top_color_key     VARCHAR(20),
    bottom            VARCHAR(100),
    bottom_color_key  VARCHAR(20),
    shoes             VARCHAR(100),
    shoes_color_key   VARCHAR(20),
    features          VARCHAR(200),
    rejected_fields   VARCHAR(100),
    model             VARCHAR(50),
    extracted_at      TIMESTAMPTZ,
    CONSTRAINT uk_appearances_person UNIQUE (person_id),
    -- 005가 실종자 행을 파기하면 착의도 함께 지운다
    CONSTRAINT fk_appearances_person FOREIGN KEY (person_id) REFERENCES missing_persons (person_id) ON DELETE CASCADE,
    CONSTRAINT ck_appearances_extract_status  CHECK (extract_status IN ('PENDING', 'SUCCESS', 'FAILED')),
    CONSTRAINT ck_appearances_height_cm       CHECK (height_cm BETWEEN 50 AND 250),
    CONSTRAINT ck_appearances_body_type_level CHECK (body_type_level IN ('THIN', 'AVERAGE', 'HEAVY'))
);

CREATE TABLE app_meta (
    meta_key    VARCHAR(50)  PRIMARY KEY,
    meta_value  VARCHAR(200),
    updated_at  TIMESTAMPTZ  NOT NULL
);
