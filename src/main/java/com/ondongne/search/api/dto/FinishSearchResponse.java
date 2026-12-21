package com.ondongne.search.api.dto;

import java.time.Duration;
import java.time.OffsetDateTime;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.SearchSession;

/**
 * 수색 종료 완료 요약 응답 (contracts/searches.md, FR-019). 개별 원경로 좌표는 포함하지 않는다.
 */
public record FinishSearchResponse(long sessionId, long alertId, String status, OffsetDateTime startedAt,
		OffsetDateTime endedAt, long durationSeconds, int distanceM, int validPointCount) {

	public static FinishSearchResponse of(SearchSession session) {
		OffsetDateTime startedAt = TimeConfig.toKst(session.getStartedAt());
		OffsetDateTime endedAt = TimeConfig.toKst(session.getEndedAt());
		long durationSeconds = Math.max(0L, Duration.between(startedAt, endedAt).getSeconds());
		return new FinishSearchResponse(session.getId(), session.getAlertId(), session.getStatus().name(), startedAt,
				endedAt, durationSeconds, session.getDistanceM(), session.getValidPointCount());
	}

}
