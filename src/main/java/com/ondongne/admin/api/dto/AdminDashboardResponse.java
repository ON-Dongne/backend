package com.ondongne.admin.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * 관제 KPI와 동기화 상태 (contracts/admin-sync.md 1절). 수색 인원·미처리 제보 수는 004 {@code GET /api/admin/metrics}가 준다.
 */
public record AdminDashboardResponse(ActiveAlerts activeAlerts, List<SourceStateResponse> sources,
		OffsetDateTime updatedAt) {

	/**
	 * 진행 중 경보 수. {@code public}은 TEST를 뺀 공개 수집 경보, {@code hidden}은 {@code HIDDEN_MISSING}과
	 * {@code HIDDEN_EXPIRED}를 합한 수다.
	 */
	public record ActiveAlerts(@JsonProperty("public") int publicCount, int pendingReview, int hidden, int test) {

	}

}
