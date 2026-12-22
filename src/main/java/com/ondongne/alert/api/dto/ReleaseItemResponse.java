package com.ondongne.alert.api.dto;

import java.time.OffsetDateTime;
import java.util.List;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.ondongne.alert.domain.AlertRelease;
import com.ondongne.alert.domain.ReleasePurgeStep;
import com.ondongne.common.config.TimeConfig;

/**
 * 해제 기록 한 건 (005 contracts/admin-release.md 1장). 실명, 가린 이름, 좌표, 원문, 장소, 사진 경로를 두지 않는다(FR-019).
 */
public record ReleaseItemResponse(long releaseId, long alertId, String source,
		@JsonProperty("isTest") boolean isTest, String reason, String purgeStatus, List<PurgeStepResponse> steps,
		OffsetDateTime completedAt) {

	public static ReleaseItemResponse of(AlertRelease release, List<ReleasePurgeStep> steps) {
		return new ReleaseItemResponse(release.getId(), release.getAlertId(), release.getSource().name(),
				release.isTest(), release.getReason().name(), release.getPurgeStatus().name(),
				steps.stream().map(PurgeStepResponse::from).toList(), TimeConfig.toKst(release.getCompletedAt()));
	}

}
