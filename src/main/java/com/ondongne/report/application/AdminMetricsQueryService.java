package com.ondongne.report.application;

import java.time.OffsetDateTime;

/**
 * 003 관제 화면 연동 지표 조회 인터페이스 (contracts/reports.md).
 */
public interface AdminMetricsQueryService {

	AdminMetrics getMetrics(Long alertId);

	record AdminMetrics(Long alertId, long activeSearchers, long unhandledReports, OffsetDateTime updatedAt) {
	}

}
