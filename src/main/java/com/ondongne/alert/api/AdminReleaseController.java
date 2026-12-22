package com.ondongne.alert.api;

import java.util.Locale;

import com.ondongne.alert.api.dto.ReleaseGroupResponse;
import com.ondongne.alert.api.dto.ReleaseHistoryResponse;
import com.ondongne.alert.api.dto.ReleaseItemResponse;
import com.ondongne.alert.api.dto.ReleaseRequest;
import com.ondongne.alert.domain.PurgeStatus;
import com.ondongne.alert.domain.ReleaseReason;
import com.ondongne.alert.release.AlertReleaseService;
import com.ondongne.alert.release.AlertReleaseService.ReleaseOutcome;
import com.ondongne.alert.release.ReleaseHistoryService;
import com.ondongne.alert.release.ReleasePurgeRunner;
import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorResponse;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 005 관리자 해제 API (contracts/admin-release.md). 권한은 {@code /api/admin/**}에 걸린 보안 설정이 관리자만 허용한다(FR-003).
 * 응답은 {@code no-store}다.
 */
@RestController
@RequestMapping("/api/admin")
public class AdminReleaseController {

	private final AlertReleaseService releaseService;

	private final ReleasePurgeRunner purgeRunner;

	private final ReleaseHistoryService historyService;

	public AdminReleaseController(AlertReleaseService releaseService, ReleasePurgeRunner purgeRunner,
			ReleaseHistoryService historyService) {
		this.releaseService = releaseService;
		this.purgeRunner = purgeRunner;
		this.historyService = historyService;
	}

	/**
	 * 해제 이력 (3장, US4). 최근 해제 순이고 {@code releasedBy}는 관리자 번호만 준다. {@code 400 INVALID_INPUT}: 쪽 번호가
	 * 음수이거나, 크기가 1~100 밖이거나, 모르는 파기 상태다.
	 */
	@GetMapping("/releases")
	public ResponseEntity<ReleaseHistoryResponse> history(@RequestParam(defaultValue = "0") int page,
			@RequestParam(defaultValue = "20") int size, @RequestParam(required = false) String purgeStatus) {
		if (page < 0) {
			throw BusinessException.invalidField("page", ErrorResponse.Reason.OUT_OF_RANGE);
		}
		if (size < 1 || size > ReleaseHistoryService.MAX_SIZE) {
			throw BusinessException.invalidField("size", ErrorResponse.Reason.OUT_OF_RANGE);
		}
		PurgeStatus status = parsePurgeStatus(purgeStatus);
		ReleaseHistoryService.HistoryPage result = this.historyService.history(page, size, status);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(ReleaseHistoryResponse.of(result.items(), page, size, result.total()));
	}

	/**
	 * 공식 해제 (1장). 해제 확정 커밋 → 첫 파기 시도와 해제 통지 → 묶음의 현재 상태 순이다. 이미 해제된 경보면 파기와 통지를 다시 하지 않는다.
	 * {@code 400 INVALID_INPUT}: 근거가 없거나 세 값이 아니다. {@code 404 ALERT_NOT_FOUND}: 경보가 없다.
	 */
	@PostMapping("/alerts/{alertId}/release")
	public ResponseEntity<ReleaseGroupResponse> release(@PathVariable long alertId,
			@RequestBody(required = false) ReleaseRequest request, @AuthenticationPrincipal AuthUser admin) {
		ReleaseReason reason = parseReason(request);
		ReleaseOutcome outcome = this.releaseService.release(alertId, reason, admin.userId());
		if (!outcome.alreadyReleased()) {
			this.purgeRunner.runFirstAttempt(outcome.releaseGroupId());
		}
		ReleaseGroupResponse body = new ReleaseGroupResponse(outcome.alreadyReleased(), outcome.releaseGroupId(),
				TimeConfig.toKst(outcome.releasedAt()),
				this.releaseService.group(outcome.releaseGroupId(), alertId)
					.stream()
					.map((view) -> ReleaseItemResponse.of(view.release(), view.steps()))
					.toList());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	/**
	 * 다시 시도 (2장, FR-012). 다음 시도 시각을 지금으로 당기고 바로 한 번 진행한 뒤 해제 한 건의 상태를 돌려준다. 스케줄러가 같은 해제를
	 * 잡고 있으면 이번 진행은 건너뛰고 그 시점의 상태를 준다. {@code 404 NOT_FOUND}: 해제 기록이 없다.
	 * {@code 409 RELEASE_ALREADY_COMPLETED}: 이미 완료됐다.
	 */
	@PostMapping("/releases/{releaseId}/retry")
	public ResponseEntity<ReleaseItemResponse> retry(@PathVariable long releaseId) {
		this.releaseService.requestRetry(releaseId);
		this.purgeRunner.runOnce(releaseId);
		AlertReleaseService.ReleaseView view = this.releaseService.view(releaseId);
		return ResponseEntity.ok()
			.cacheControl(CacheControl.noStore())
			.body(ReleaseItemResponse.of(view.release(), view.steps()));
	}

	private static ReleaseReason parseReason(ReleaseRequest request) {
		if (request == null || request.reason() == null || request.reason().isBlank()) {
			throw BusinessException.invalidField("reason", ErrorResponse.Reason.REQUIRED);
		}
		String value = request.reason();
		// 정해진 대문자 값만 받는다
		if (!value.equals(value.toUpperCase(Locale.ROOT))) {
			throw BusinessException.invalidField("reason", ErrorResponse.Reason.INVALID_FORMAT);
		}
		try {
			return ReleaseReason.valueOf(value);
		}
		catch (IllegalArgumentException ex) {
			throw BusinessException.invalidField("reason", ErrorResponse.Reason.INVALID_FORMAT);
		}
	}

	private static PurgeStatus parsePurgeStatus(String value) {
		if (value == null || value.isBlank()) {
			return null;
		}
		// 정해진 대문자 값만 받는다
		if (!value.equals(value.toUpperCase(Locale.ROOT))) {
			throw BusinessException.invalidField("purgeStatus", ErrorResponse.Reason.INVALID_FORMAT);
		}
		try {
			return PurgeStatus.valueOf(value);
		}
		catch (IllegalArgumentException ex) {
			throw BusinessException.invalidField("purgeStatus", ErrorResponse.Reason.INVALID_FORMAT);
		}
	}

}
