package com.ondongne.admin.api;

import java.util.Locale;

import com.ondongne.admin.api.dto.IncidentResponse;
import com.ondongne.admin.api.dto.LinkIncidentRequest;
import com.ondongne.admin.api.dto.SourceStateResponse;
import com.ondongne.admin.api.dto.VerifySourceRequest;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.VerificationResult;
import com.ondongne.alert.domain.Incident;
import com.ondongne.alert.sync.IncidentLinker;
import com.ondongne.alert.sync.SourceStateService;
import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.common.error.ErrorResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 003 관제 수집 API (contracts/admin-sync.md). 권한은 {@code /api/admin/**}에 걸린 보안 설정이 관리자만 허용한다(FR-026).
 * 응답은 {@code no-store}다.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminSyncController {

	private final SourceStateService sourceStateService;

	private final IncidentLinker incidentLinker;

	public AdminSyncController(SourceStateService sourceStateService, IncidentLinker incidentLinker) {
		this.sourceStateService = sourceStateService;
		this.incidentLinker = incidentLinker;
	}

	/**
	 * 변환 확인 (3절). {@code CORRECT}면 출처를 검증하고 대기 경보를 공개하며, {@code WRONG}이면 {@code MAPPING_WRONG}으로 둔다.
	 * {@code 404 ALERT_NOT_FOUND}: 경보 없음 또는 다른 출처. {@code 409 SOURCE_ALREADY_VERIFIED}.
	 */
	@PostMapping("/sync/sources/{source}/verify")
	public ResponseEntity<SourceStateResponse> verify(@PathVariable String source,
			@RequestBody(required = false) VerifySourceRequest request, @AuthenticationPrincipal AuthUser admin) {
		AlertSource parsedSource = parseSource(source);
		if (request == null || request.alertId() == null) {
			throw BusinessException.invalidField("alertId", ErrorResponse.Reason.REQUIRED);
		}
		VerificationResult result = parseResult(request.result());
		SourceStateResponse body = SourceStateResponse
			.of(this.sourceStateService.verify(parsedSource, request.alertId(), result, admin.userId()));
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	/**
	 * 두 경보를 같은 사건으로 연결 (4절, FR-019a). 출처가 다른 진행 중 수집 경보 두 개만 된다. {@code 400 INVALID_LINK}: 개수·같은
	 * 출처·TEST, {@code 409 ALREADY_LINKED}, {@code 404 ALERT_NOT_FOUND}: 없거나 해제된 경보.
	 */
	@PostMapping("/incidents")
	public ResponseEntity<IncidentResponse> link(@RequestBody(required = false) LinkIncidentRequest request,
			@AuthenticationPrincipal AuthUser admin) {
		if (request == null || request.alertIds() == null || request.alertIds().size() != 2
				|| request.alertIds().contains(null) || request.alertIds().get(0).equals(request.alertIds().get(1))) {
			throw new BusinessException(ErrorCode.INVALID_LINK);
		}
		Incident incident = this.incidentLinker.linkByAdmin(request.alertIds().get(0), request.alertIds().get(1),
				admin.userId());
		return ResponseEntity.status(HttpStatus.CREATED)
			.cacheControl(CacheControl.noStore())
			.body(new IncidentResponse(incident.getId()));
	}

	/** 연결 풀기 (5절). 경보와 수색 기록은 그대로다. 없는 사건은 {@code 404 NOT_FOUND}. */
	@DeleteMapping("/incidents/{incidentId}")
	public ResponseEntity<Void> unlink(@PathVariable long incidentId) {
		this.incidentLinker.unlinkIncident(incidentId);
		return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
	}

	/** 수집 출처만 받는다. {@code TEST}는 검증 대상이 아니다. */
	private static AlertSource parseSource(String raw) {
		try {
			AlertSource source = AlertSource.valueOf(raw.trim().toUpperCase(Locale.ROOT));
			if (source != AlertSource.TEST) {
				return source;
			}
		}
		catch (IllegalArgumentException ex) {
			// 아래에서 같은 오류로 끝낸다
		}
		throw BusinessException.invalidField("source", ErrorResponse.Reason.INVALID_FORMAT);
	}

	private static VerificationResult parseResult(String raw) {
		if (raw == null || raw.isBlank()) {
			throw BusinessException.invalidField("result", ErrorResponse.Reason.REQUIRED);
		}
		try {
			return VerificationResult.valueOf(raw.trim().toUpperCase(Locale.ROOT));
		}
		catch (IllegalArgumentException ex) {
			throw BusinessException.invalidField("result", ErrorResponse.Reason.INVALID_FORMAT);
		}
	}

}
