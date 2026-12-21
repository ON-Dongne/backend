-- 002 인증·권한 (specs/002-search-tracking/data-model.md)

CREATE TABLE users (
    user_id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider          VARCHAR(20)  NOT NULL,
    provider_user_id  VARCHAR(100) NOT NULL,
    nickname          VARCHAR(40)  NOT NULL,
    role              VARCHAR(20)  NOT NULL,
    created_at        TIMESTAMPTZ  NOT NULL,
    CONSTRAINT uk_users_provider_id UNIQUE (provider, provider_user_id),
    CONSTRAINT ck_users_provider    CHECK (provider IN ('KAKAO', 'DEMO')),
    CONSTRAINT ck_users_role        CHECK (role IN ('USER', 'ADMIN'))
);
