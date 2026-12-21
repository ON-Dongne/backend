package com.ondongne.auth.support;

import com.ondongne.auth.infra.KakaoOAuthClient;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;

import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

/**
 * 테스트용 가짜 카카오 OAuth2 클라이언트. 실제 외부 카카오 서버를 부르지 않는다.
 */
@Primary
@Component
public class FakeKakaoOAuthClient implements KakaoOAuthClient {

	private KakaoProfile nextProfile = new KakaoProfile("kakao-test-1", "이웃시민");

	private boolean failNext = false;

	public void setNextProfile(String providerUserId, String nickname) {
		this.nextProfile = new KakaoProfile(providerUserId, nickname);
		this.failNext = false;
	}

	public void failNext() {
		this.failNext = true;
	}

	@Override
	public KakaoProfile fetchProfile(String code, String redirectUri) {
		if (this.failNext) {
			this.failNext = false;
			throw new BusinessException(ErrorCode.KAKAO_AUTH_FAILED);
		}
		return this.nextProfile;
	}

}
