package com.ondongne.auth.infra;

/**
 * 카카오 OAuth2 인가 코드 교환 및 최소 프로필 조회 계약.
 */
public interface KakaoOAuthClient {

	KakaoProfile fetchProfile(String code, String redirectUri);

	record KakaoProfile(String providerUserId, String nickname) {
	}

}
