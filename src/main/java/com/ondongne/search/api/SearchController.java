package com.ondongne.search.api;

import java.util.List;

import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.search.api.dto.FinishSearchRequest;
import com.ondongne.search.api.dto.FinishSearchResponse;
import com.ondongne.search.api.dto.SearchSessionResponse;
import com.ondongne.search.api.dto.TrackBatchRequest;
import com.ondongne.search.api.dto.TrackBatchResponse;
import com.ondongne.search.api.dto.TrackPointInput;
import com.ondongne.search.application.SearchSessionService;
import com.ondongne.search.application.SearchSessionService.StartResult;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Positive;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 시민 수색 세션 시작·복구·이동 경로 기록 API (contracts/searches.md).
 *
 * <p>개인 위치 경로 보호를 위해 모든 응답에 {@code Cache-Control: no-store}를 붙인다.
 *
 * <p>경로 변수의 {@code @Positive}는 Spring MVC 기본 메서드 검증이 처리해 400 INVALID_INPUT으로 돌려준다. 클래스에
 * {@code @Validated}를 붙이면 AOP 검증으로 넘어가 500이 되므로 붙이지 않는다.
 */
@RestController
@RequestMapping("/api")
public class SearchController {

	private final SearchSessionService searchSessionService;

	public SearchController(SearchSessionService searchSessionService) {
		this.searchSessionService = searchSessionService;
	}

	@PostMapping("/alerts/{alertId}/searches")
	public ResponseEntity<SearchSessionResponse> startOrResume(@AuthenticationPrincipal AuthUser authUser,
			@PathVariable @Positive long alertId) {
		long userId = requireUserId(authUser);
		StartResult result = this.searchSessionService.startOrResume(userId, alertId);
		HttpStatus status = result.created() ? HttpStatus.CREATED : HttpStatus.OK;
		return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(result.body());
	}

	@GetMapping("/searches/active")
	public ResponseEntity<SearchSessionResponse> getActive(@AuthenticationPrincipal AuthUser authUser) {
		long userId = requireUserId(authUser);
		return this.searchSessionService.getActive(userId)
			.map((body) -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body))
			.orElseGet(() -> ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build());
	}

	@GetMapping("/searches/{sessionId}")
	public ResponseEntity<SearchSessionResponse> getSession(@AuthenticationPrincipal AuthUser authUser,
			@PathVariable @Positive long sessionId) {
		long userId = requireUserId(authUser);
		SearchSessionResponse body = this.searchSessionService.getSession(userId, sessionId);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	@PostMapping("/searches/{sessionId}/tracks")
	public ResponseEntity<TrackBatchResponse> appendTracks(@AuthenticationPrincipal AuthUser authUser,
			@PathVariable @Positive long sessionId, @Valid @RequestBody TrackBatchRequest request) {
		long userId = requireUserId(authUser);
		TrackBatchResponse body = this.searchSessionService.appendTracks(userId, sessionId, request.points());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	@PatchMapping("/searches/{sessionId}/finish")
	public ResponseEntity<FinishSearchResponse> finish(@AuthenticationPrincipal AuthUser authUser,
			@PathVariable @Positive long sessionId, @Valid @RequestBody(required = false) FinishSearchRequest request) {
		long userId = requireUserId(authUser);
		List<TrackPointInput> points = (request == null) ? List.of() : request.pointsOrEmpty();
		FinishSearchResponse body = this.searchSessionService.finishSession(userId, sessionId, points);
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

	private static long requireUserId(AuthUser authUser) {
		if (authUser == null) {
			throw new BusinessException(ErrorCode.UNAUTHORIZED);
		}
		return authUser.userId();
	}

}
