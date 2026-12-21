package com.ondongne.auth.api;

import com.ondongne.auth.api.dto.AuthConfigResponse;
import com.ondongne.auth.api.dto.AuthResponse;
import com.ondongne.auth.api.dto.DemoLoginRequest;
import com.ondongne.auth.api.dto.KakaoLoginRequest;
import com.ondongne.auth.application.AuthService;
import jakarta.validation.Valid;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 인증 설정·카카오 로그인·시험용 로그인 엔드포인트 (contracts/auth.md).
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthService authService;

	public AuthController(AuthService authService) {
		this.authService = authService;
	}

	@GetMapping("/config")
	public AuthConfigResponse getConfig() {
		return this.authService.getConfig();
	}

	@PostMapping("/kakao")
	public AuthResponse loginWithKakao(@Valid @RequestBody KakaoLoginRequest request) {
		return this.authService.loginWithKakao(request);
	}

	@PostMapping("/demo")
	public AuthResponse loginDemo(@Valid @RequestBody DemoLoginRequest request) {
		return this.authService.loginDemo(request);
	}

}
