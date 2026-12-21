package com.ondongne.auth.api;

import com.ondongne.auth.api.dto.UserSummaryResponse;
import com.ondongne.auth.application.AuthService;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 현재 로그인 사용자 정보 복원 (contracts/auth.md).
 */
@RestController
@RequestMapping("/api/users")
public class UserController {

	private final AuthService authService;

	public UserController(AuthService authService) {
		this.authService = authService;
	}

	@GetMapping("/me")
	public UserSummaryResponse getMe(@AuthenticationPrincipal AuthUser authUser) {
		if (authUser == null) {
			throw new BusinessException(ErrorCode.UNAUTHORIZED);
		}
		return this.authService.getMe(authUser.userId());
	}

}
