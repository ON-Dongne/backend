package com.ondongne.search.api.dto;

import java.time.OffsetDateTime;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 마이 화면 개별 수색 기록 항목 (contracts/searches.md, FR-023, FR-024).
 * {@code displayStatus}가 {@code PURGED}일 때 {@code alertId}는 항상 JSON {@code null}로 명시 직렬화한다.
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record MySearchItemResponse(long sessionId, String displayStatus, Long alertId, OffsetDateTime startedAt,
		OffsetDateTime endedAt, long durationSeconds, int distanceM) {

}
