package com.ondongne.report.api.dto;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.report.domain.Report;

/**
 * 관리자 전용 경보별 목격 제보 목록 응답 DTO (최신순, contracts/reports.md).
 */
public record AdminReportListResponse(long alertId, long unhandledCount, List<AdminReportItem> reports) {

	public record AdminReportItem(long reportId, long alertId, BigDecimal lat, BigDecimal lng, OffsetDateTime seenAt,
			String memo, boolean hasPhoto, String photoUrl, String status, Long handledBy, OffsetDateTime handledAt,
			OffsetDateTime createdAt) {

		public static AdminReportItem from(Report report) {
			boolean hasPhoto = report.getPhotoPath() != null;
			String photoUrl = hasPhoto ? "/api/admin/reports/" + report.getId() + "/photo" : null;
			return new AdminReportItem(report.getId(), report.getAlertId(), report.getLat(), report.getLng(),
					TimeConfig.toKst(report.getSeenAt()), report.getMemo(), hasPhoto, photoUrl,
					report.getStatus().name(), report.getHandledBy(), TimeConfig.toKst(report.getHandledAt()),
					TimeConfig.toKst(report.getCreatedAt()));
		}

	}

}
