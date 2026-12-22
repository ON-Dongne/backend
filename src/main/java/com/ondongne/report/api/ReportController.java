package com.ondongne.report.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;

import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse;
import com.ondongne.report.api.dto.CreateReportJsonRequest;
import com.ondongne.report.api.dto.ReportCreateResponse;
import com.ondongne.report.application.ReportService;
import com.ondongne.report.application.ReportService.CreateReportCommand;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 시민 목격 제보 등록 컨트롤러 (F18, T-4).
 * 단일 경로에서 application/json과 multipart/form-data를 모두 지원한다.
 */
@RestController
@RequestMapping("/api/alerts")
public class ReportController {

	private final ReportService reportService;

	public ReportController(ReportService reportService) {
		this.reportService = reportService;
	}

	@PostMapping(path = "/{alertId}/reports", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ReportCreateResponse> createJson(@PathVariable long alertId,
			@AuthenticationPrincipal AuthUser authUser,
			@Valid @RequestBody CreateReportJsonRequest request) {
		CreateReportCommand command = new CreateReportCommand(request.lat(), request.lng(), request.seenAt(),
				request.memo(), null);
		ReportCreateResponse response = this.reportService.createReport(alertId, authUser.userId(), command);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	@PostMapping(path = "/{alertId}/reports", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public ResponseEntity<ReportCreateResponse> createMultipart(@PathVariable long alertId,
			@AuthenticationPrincipal AuthUser authUser,
			@RequestParam("memo") String memo,
			@RequestParam("lat") BigDecimal lat,
			@RequestParam("lng") BigDecimal lng,
			@RequestParam(value = "seenAt", required = false) String seenAtRaw,
			@RequestPart(value = "photo", required = false) MultipartFile photo) {
		OffsetDateTime seenAt = parseSeenAt(seenAtRaw);
		CreateReportCommand command = new CreateReportCommand(lat, lng, seenAt, memo, photo);
		ReportCreateResponse response = this.reportService.createReport(alertId, authUser.userId(), command);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	private static OffsetDateTime parseSeenAt(String raw) {
		if (raw == null || raw.isBlank()) {
			return null;
		}
		try {
			return OffsetDateTime.parse(raw.trim());
		}
		catch (DateTimeParseException ex) {
			throw BusinessException.invalidField("seenAt", ErrorResponse.Reason.INVALID_FORMAT);
		}
	}

}
