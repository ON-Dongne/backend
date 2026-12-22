-- 003 T064: 하루 호출 한도 초과를 따로 기록한다(contracts/public-sources.md 4절).
-- 긴급재난문자 게이트웨이 22, 안전Dream 80, HTTP 429를 RATE_LIMITED로 남긴다.

ALTER TABLE sync_calls DROP CONSTRAINT ck_sync_calls_result;
ALTER TABLE sync_calls ADD CONSTRAINT ck_sync_calls_result
    CHECK (result IN ('OK', 'OK_EMPTY', 'HTTP_ERROR', 'TIMEOUT', 'PARSE_ERROR', 'RATE_LIMITED', 'SKIPPED_NO_KEY'));

ALTER TABLE source_states DROP CONSTRAINT ck_source_states_result;
ALTER TABLE source_states ADD CONSTRAINT ck_source_states_result
    CHECK (last_result IN ('OK', 'OK_EMPTY', 'HTTP_ERROR', 'TIMEOUT', 'PARSE_ERROR', 'RATE_LIMITED', 'SKIPPED_NO_KEY'));
