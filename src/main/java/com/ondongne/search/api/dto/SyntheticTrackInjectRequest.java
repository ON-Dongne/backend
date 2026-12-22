package com.ondongne.search.api.dto;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

/**
 * 합성 참여자 경로 투입 요청 DTO (contracts/density.md, C8).
 */
public record SyntheticTrackInjectRequest(@Min(1) @Max(500) int participantCount,
		@Min(2) @Max(200) Integer pointsPerParticipant,
		@DecimalMin("-90.0") @DecimalMax("90.0") Double centerLat,
		@DecimalMin("-180.0") @DecimalMax("180.0") Double centerLng,
		@Min(50) @Max(2000) Integer radiusM,
		Long seed) {
}
