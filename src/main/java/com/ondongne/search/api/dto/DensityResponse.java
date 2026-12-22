package com.ondongne.search.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 공개 발길 밀집도 조회 응답 DTO (contracts/density.md, T-3 비식별 보장).
 * 사용자 식별자, 세션 키, 시각, 순서, 원경로, 완료율, 백분율을 절대 포함하지 않는다.
 */
public record DensityResponse(long alertId, OffsetDateTime updatedAt, List<CellItem> cells) {

	public record CellItem(String cellHash, int participantCount, int level) {
	}

}
