package com.ondongne.report.api.dto;

import java.time.OffsetDateTime;

/**
 * 관리자 목격 제보 상태 변경 응답 DTO.
 */
public record UpdateReportStatusResponse(long reportId, long alertId, String status, Long handledBy,
		OffsetDateTime handledAt, long unhandledReports) {
}
