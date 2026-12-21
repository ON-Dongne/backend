package com.ondongne.search.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.SearchSession;
import com.ondongne.search.domain.TrackEvaluator.EvaluationResult;

/**
 * 수색 세션 시작·복구·진행 상태 응답 (contracts/searches.md).
 */
public record SearchSessionResponse(long sessionId, long alertId, String status, boolean resumed,
		OffsetDateTime startedAt, int distanceM, int validPointCount, int lastClientSeq,
		List<List<SegmentPointResponse>> segments) {

	public static SearchSessionResponse of(SearchSession session, boolean resumed, EvaluationResult evaluation) {
		List<List<SegmentPointResponse>> segments = evaluation.segments()
			.stream()
			.map((seg) -> seg.stream().map(SegmentPointResponse::from).toList())
			.toList();
		return new SearchSessionResponse(session.getId(), session.getAlertId(), session.getStatus().name(), resumed,
				TimeConfig.toKst(session.getStartedAt()), evaluation.distanceM(), evaluation.validPointCount(),
				evaluation.lastClientSeq(), segments);
	}

}
