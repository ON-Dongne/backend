package com.ondongne.search.api.dto;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;

/**
 * 위치 묶음 전송 요청의 개별 점 (contracts/searches.md).
 */
public record TrackPointInput(@NotNull @Min(1) Integer clientSeq,
		@NotNull @DecimalMin("-90.0") @DecimalMax("90.0") Double lat,
		@NotNull @DecimalMin("-180.0") @DecimalMax("180.0") Double lng,
		@NotNull @DecimalMin("0.0") Double accuracyM, @NotNull OffsetDateTime recordedAt) {

}
