package com.ondongne.auth.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code ondongne.auth.*} 설정 (research.md 1-3, 2-2, 2-4절).
 */
@Component
@ConfigurationProperties(prefix = "ondongne.auth")
public class AuthProperties {

	private String jwtSecret = "";

	private long accessTokenTtlSeconds = 86_400L;

	private boolean demoEnabled = false;

	private Kakao kakao = new Kakao();

	public String getJwtSecret() {
		return this.jwtSecret;
	}

	public void setJwtSecret(String jwtSecret) {
		this.jwtSecret = jwtSecret;
	}

	public long getAccessTokenTtlSeconds() {
		return this.accessTokenTtlSeconds;
	}

	public void setAccessTokenTtlSeconds(long accessTokenTtlSeconds) {
		this.accessTokenTtlSeconds = accessTokenTtlSeconds;
	}

	public boolean isDemoEnabled() {
		return this.demoEnabled;
	}

	public void setDemoEnabled(boolean demoEnabled) {
		this.demoEnabled = demoEnabled;
	}

	public Kakao getKakao() {
		return this.kakao;
	}

	public void setKakao(Kakao kakao) {
		this.kakao = kakao;
	}

	public static class Kakao {

		private String clientId = "";

		private String clientSecret = "";

		private String tokenUri = "https://kauth.kakao.com/oauth/token";

		private String userInfoUri = "https://kapi.kakao.com/v2/user/me";

		public String getClientId() {
			return this.clientId;
		}

		public void setClientId(String clientId) {
			this.clientId = clientId;
		}

		public String getClientSecret() {
			return this.clientSecret;
		}

		public void setClientSecret(String clientSecret) {
			this.clientSecret = clientSecret;
		}

		public String getTokenUri() {
			return this.tokenUri;
		}

		public void setTokenUri(String tokenUri) {
			this.tokenUri = tokenUri;
		}

		public String getUserInfoUri() {
			return this.userInfoUri;
		}

		public void setUserInfoUri(String userInfoUri) {
			this.userInfoUri = userInfoUri;
		}

	}

}
