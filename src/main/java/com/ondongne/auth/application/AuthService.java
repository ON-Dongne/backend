package com.ondongne.auth.application;

import java.time.Clock;
import java.time.OffsetDateTime;

import com.ondongne.auth.api.dto.AuthConfigResponse;
import com.ondongne.auth.api.dto.AuthResponse;
import com.ondongne.auth.api.dto.DemoLoginRequest;
import com.ondongne.auth.api.dto.KakaoLoginRequest;
import com.ondongne.auth.api.dto.UserSummaryResponse;
import com.ondongne.auth.domain.AuthProvider;
import com.ondongne.auth.domain.User;
import com.ondongne.auth.domain.UserRole;
import com.ondongne.auth.infra.AuthProperties;
import com.ondongne.auth.infra.KakaoOAuthClient;
import com.ondongne.auth.infra.UserRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * C2 인증·시험용 로그인·내 정보 조회 서비스 (contracts/auth.md).
 */
@Service
public class AuthService {

	private final AuthProperties properties;

	private final UserRepository userRepository;

	private final JwtTokenService jwtTokenService;

	private final KakaoOAuthClient kakaoOAuthClient;

	private final Clock clock;

	public AuthService(AuthProperties properties, UserRepository userRepository, JwtTokenService jwtTokenService,
			KakaoOAuthClient kakaoOAuthClient, Clock clock) {
		this.properties = properties;
		this.userRepository = userRepository;
		this.jwtTokenService = jwtTokenService;
		this.kakaoOAuthClient = kakaoOAuthClient;
		this.clock = clock;
	}

	@Transactional(readOnly = true)
	public AuthConfigResponse getConfig() {
		String clientId = this.properties.getKakao().getClientId();
		boolean kakaoEnabled = clientId != null && !clientId.isBlank();
		return new AuthConfigResponse(kakaoEnabled, kakaoEnabled ? clientId : null, this.properties.isDemoEnabled());
	}

	@Transactional
	public AuthResponse loginWithKakao(KakaoLoginRequest request) {
		KakaoOAuthClient.KakaoProfile profile = this.kakaoOAuthClient.fetchProfile(request.code(),
				request.redirectUri());
		User user = upsertUser(AuthProvider.KAKAO, profile.providerUserId(), profile.nickname(), UserRole.USER);
		return toAuthResponse(user);
	}

	@Transactional
	public AuthResponse loginDemo(DemoLoginRequest request) {
		if (!this.properties.isDemoEnabled()) {
			throw new BusinessException(ErrorCode.DEMO_LOGIN_DISABLED);
		}
		int slot = (request.slot() != null) ? request.slot() : 1;
		String providerUserId;
		String nickname;
		if (request.role() == UserRole.ADMIN) {
			providerUserId = "demo-admin-1";
			nickname = "시험관리자";
		}
		else {
			providerUserId = "demo-user-" + slot;
			nickname = "시험시민" + slot;
		}
		User user = upsertUser(AuthProvider.DEMO, providerUserId, nickname, request.role());
		return toAuthResponse(user);
	}

	@Transactional(readOnly = true)
	public UserSummaryResponse getMe(long userId) {
		User user = this.userRepository.findById(userId)
			.orElseThrow(() -> new BusinessException(ErrorCode.UNAUTHORIZED));
		return UserSummaryResponse.from(user);
	}

	private User upsertUser(AuthProvider provider, String providerUserId, String nickname, UserRole role) {
		return this.userRepository.findByProviderAndProviderUserId(provider, providerUserId).map((existing) -> {
			existing.updateNickname(nickname);
			return existing;
		}).orElseGet(() -> {
			OffsetDateTime now = OffsetDateTime.now(this.clock).atZoneSameInstant(TimeConfig.KST).toOffsetDateTime();
			return this.userRepository.save(User.register(provider, providerUserId, nickname, role, now));
		});
	}

	private AuthResponse toAuthResponse(User user) {
		String token = this.jwtTokenService.issue(user);
		return new AuthResponse(token, this.jwtTokenService.accessTokenTtlSeconds(), UserSummaryResponse.from(user));
	}

}
