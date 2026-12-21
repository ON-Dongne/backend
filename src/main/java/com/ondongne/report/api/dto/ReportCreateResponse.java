package com.ondongne.report.api.dto;

import java.time.OffsetDateTime;

/**
 * 시민 목격 제보 등록 응답 DTO (비공개 필드 미포함).
 */
public record ReportCreateResponse(long reportId, long alertId, OffsetDateTime createdAt) {
}
