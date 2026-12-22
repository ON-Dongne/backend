package com.ondongne.alert.sync;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code ondongne.sync.*} 설정 (003 research 1-2, 1-3). 키는 서버 {@code .env}에서 오고, 비어 있으면 그 출처는 호출하지 않는다.
 * 키 값은 로그와 오류 메시지에 남기지 않는다.
 */
@Component
@ConfigurationProperties(prefix = "ondongne.sync")
public class SyncProperties {

	/** {@code false}면 수집 스케줄러가 돌지 않는다. 자동 테스트는 꺼 둔다. */
	private boolean enabled = true;

	private Duration connectTimeout = Duration.ofSeconds(3);

	private Duration readTimeout = Duration.ofSeconds(10);

	private final DisasterSms disasterSms = new DisasterSms();

	private final Safe182 safe182 = new Safe182();

	private final KakaoLocal kakaoLocal = new KakaoLocal();

	public boolean isEnabled() {
		return this.enabled;
	}

	public void setEnabled(boolean enabled) {
		this.enabled = enabled;
	}

	public Duration getConnectTimeout() {
		return this.connectTimeout;
	}

	public void setConnectTimeout(Duration connectTimeout) {
		this.connectTimeout = connectTimeout;
	}

	public Duration getReadTimeout() {
		return this.readTimeout;
	}

	public void setReadTimeout(Duration readTimeout) {
		this.readTimeout = readTimeout;
	}

	public DisasterSms getDisasterSms() {
		return this.disasterSms;
	}

	public Safe182 getSafe182() {
		return this.safe182;
	}

	public KakaoLocal getKakaoLocal() {
		return this.kakaoLocal;
	}

	/** 행정안전부 긴급재난문자. 요청 경로는 T003 실제 호출로 확정한다(contracts/public-sources.md 1절). */
	public static class DisasterSms {

		private Duration interval = Duration.ofMinutes(2);

		private String baseUrl = "https://www.safetydata.go.kr";

		private String serviceKey = "";

		public boolean hasKey() {
			return !this.serviceKey.isBlank();
		}

		public Duration getInterval() {
			return this.interval;
		}

		public void setInterval(Duration interval) {
			this.interval = interval;
		}

		public String getBaseUrl() {
			return this.baseUrl;
		}

		public void setBaseUrl(String baseUrl) {
			this.baseUrl = baseUrl;
		}

		public String getServiceKey() {
			return this.serviceKey;
		}

		public void setServiceKey(String serviceKey) {
			this.serviceKey = (serviceKey != null) ? serviceKey : "";
		}

	}

	/** 경찰청 안전Dream. 요청 경로는 T003 실제 호출로 확정한다(contracts/public-sources.md 2절). */
	public static class Safe182 {

		private Duration interval = Duration.ofMinutes(10);

		private String baseUrl = "https://www.safe182.go.kr";

		private String esntlId = "";

		private String authKey = "";

		public boolean hasKey() {
			return !this.esntlId.isBlank() && !this.authKey.isBlank();
		}

		public Duration getInterval() {
			return this.interval;
		}

		public void setInterval(Duration interval) {
			this.interval = interval;
		}

		public String getBaseUrl() {
			return this.baseUrl;
		}

		public void setBaseUrl(String baseUrl) {
			this.baseUrl = baseUrl;
		}

		public String getEsntlId() {
			return this.esntlId;
		}

		public void setEsntlId(String esntlId) {
			this.esntlId = (esntlId != null) ? esntlId : "";
		}

		public String getAuthKey() {
			return this.authKey;
		}

		public void setAuthKey(String authKey) {
			this.authKey = (authKey != null) ? authKey : "";
		}

	}

	/** 카카오 로컬 주소 검색 (contracts/public-sources.md 3절). 응답 제한은 5초다. */
	public static class KakaoLocal {

		private String baseUrl = "https://dapi.kakao.com";

		private Duration readTimeout = Duration.ofSeconds(5);

		private String restApiKey = "";

		public boolean hasKey() {
			return !this.restApiKey.isBlank();
		}

		public String getBaseUrl() {
			return this.baseUrl;
		}

		public void setBaseUrl(String baseUrl) {
			this.baseUrl = baseUrl;
		}

		public Duration getReadTimeout() {
			return this.readTimeout;
		}

		public void setReadTimeout(Duration readTimeout) {
			this.readTimeout = readTimeout;
		}

		public String getRestApiKey() {
			return this.restApiKey;
		}

		public void setRestApiKey(String restApiKey) {
			this.restApiKey = (restApiKey != null) ? restApiKey : "";
		}

	}

}
