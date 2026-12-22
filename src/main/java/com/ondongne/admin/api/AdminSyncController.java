package com.ondongne.admin.api;

import java.util.Locale;

import com.ondongne.admin.api.dto.SourceStateResponse;
import com.ondongne.admin.api.dto.VerifySourceRequest;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.VerificationResult;
import com.ondongne.alert.sync.SourceStateService;
import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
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

	public AdminSyncController(SourceStateService sourceStateService) {
		this.sourceStateService = sourceStateService;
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
