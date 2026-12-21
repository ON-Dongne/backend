package com.ondongne.report.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 목격 제보 JSON 등록 요청 DTO (contracts/reports.md).
 */
public record CreateReportJsonRequest(
		@NotNull @DecimalMin("-90.0") @DecimalMax("90.0") BigDecimal lat,
		@NotNull @DecimalMin("-180.0") @DecimalMax("180.0") BigDecimal lng,
		OffsetDateTime seenAt,
		@NotBlank @Size(max = 1000) String memo) {
}
