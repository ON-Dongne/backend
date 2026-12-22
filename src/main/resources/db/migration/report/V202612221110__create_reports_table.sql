-- 004 시민 목격 제보 테이블 (specs/004-density-report/data-model.md)

CREATE TABLE reports (
    report_id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    alert_id           BIGINT        NOT NULL, -- alert.alerts 논리 참조 (FK 없음)
    reporter_id        BIGINT        NOT NULL, -- auth.users 논리 참조 (FK 없음, 공개/비관리자 미노출)
    lat                NUMERIC(9, 6) NOT NULL,
    lng                NUMERIC(9, 6) NOT NULL,
    seen_at            TIMESTAMPTZ   NOT NULL,
    memo               VARCHAR(1000) NOT NULL,
    photo_path         VARCHAR(255),
    photo_content_type VARCHAR(50),
    status             VARCHAR(20)   NOT NULL DEFAULT 'UNHANDLED',
    handled_by         BIGINT,
    handled_at         TIMESTAMPTZ,
    created_at         TIMESTAMPTZ   NOT NULL,
    CONSTRAINT ck_reports_lat CHECK (lat BETWEEN -90 AND 90),
    CONSTRAINT ck_reports_lng CHECK (lng BETWEEN -180 AND 180),
    CONSTRAINT ck_reports_memo_not_blank CHECK (char_length(btrim(memo)) >= 1),
    CONSTRAINT ck_reports_photo_meta CHECK ((photo_path IS NULL) = (photo_content_type IS NULL)),
    CONSTRAINT ck_reports_photo_type CHECK (
        photo_content_type IS NULL
        OR photo_content_type IN ('image/jpeg', 'image/png', 'image/webp')
    ),
    CONSTRAINT ck_reports_status CHECK (status IN ('UNHANDLED', 'FORWARDED', 'HIDDEN'))
);

CREATE INDEX ix_reports_alert_created
    ON reports (alert_id, created_at DESC, report_id DESC);
CREATE INDEX ix_reports_status
    ON reports (status);
