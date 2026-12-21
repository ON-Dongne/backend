package com.ondongne.report.api;

import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse;
import com.ondongne.report.api.dto.AdminReportListResponse;
import com.ondongne.report.api.dto.UpdateReportStatusRequest;
import com.ondongne.report.api.dto.UpdateReportStatusResponse;
import com.ondongne.report.application.ReportService;
import com.ondongne.report.application.ReportService.ReportPhoto;
import com.ondongne.report.domain.ReportStatus;
import jakarta.validation.Valid;

import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 관리자 전용 목격 제보 피드, 사진 열람, 상태 변경 컨트롤러 (F20, Q3=A, T-5).
 */
@RestController
@RequestMapping("/api/admin")
public class AdminReportController {

	private final ReportService reportService;

	public AdminReportController(ReportService reportService) {
		this.reportService = reportService;
	}

	@GetMapping("/alerts/{alertId}/reports")
	public ResponseEntity<AdminReportListResponse> listByAlert(@PathVariable long alertId) {
		AdminReportListResponse body = this.reportService.getAdminReports(alertId);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	@GetMapping("/reports/{reportId}/photo")
	public ResponseEntity<Resource> getPhoto(@PathVariable long reportId) {
		ReportPhoto photo = this.reportService.getReportPhoto(reportId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.contentType(photo.mediaType())
			.body(new FileSystemResource(photo.path()));
	}

	@PatchMapping("/reports/{reportId}/status")
	public ResponseEntity<UpdateReportStatusResponse> updateStatus(@PathVariable long reportId,
			@AuthenticationPrincipal AuthUser admin,
			@Valid @RequestBody UpdateReportStatusRequest request) {
		ReportStatus newStatus = parseStatus(request.status());
		UpdateReportStatusResponse body = this.reportService.updateStatus(reportId, admin.userId(), newStatus);
		return ResponseEntity.ok(body);
	}

	private static ReportStatus parseStatus(String raw) {
		if (raw == null || raw.isBlank()) {
			throw BusinessException.invalidField("status", ErrorResponse.Reason.REQUIRED);
		}
		try {
			return ReportStatus.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw BusinessException.invalidField("status", ErrorResponse.Reason.INVALID_FORMAT);
		}
	}

}
