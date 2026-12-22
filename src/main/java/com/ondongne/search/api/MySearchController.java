package com.ondongne.search.api;

import com.ondongne.auth.api.AuthUser;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import com.ondongne.search.api.dto.MySearchesResponse;
import com.ondongne.search.application.SearchSessionService;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 마이 누적 수색 통계 및 기록 목록 API (contracts/searches.md, FR-023, FR-024).
 */
@RestController
@RequestMapping("/api/users/me")
public class MySearchController {

	private final SearchSessionService searchSessionService;

	public MySearchController(SearchSessionService searchSessionService) {
		this.searchSessionService = searchSessionService;
	}

	@GetMapping("/searches")
	public ResponseEntity<MySearchesResponse> getMySearches(@AuthenticationPrincipal AuthUser authUser) {
		if (authUser == null) {
			throw new BusinessException(ErrorCode.UNAUTHORIZED);
		}
		MySearchesResponse body = this.searchSessionService.getMySearches(authUser.userId());
		return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
	}

}
