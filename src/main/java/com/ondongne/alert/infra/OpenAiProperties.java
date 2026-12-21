package com.ondongne.alert.infra;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code openai.*} 설정. 값은 서버 {@code .env}의 {@code OPENAI_API_KEY}, {@code OPENAI_MODEL},
 * {@code OPENAI_BASE_URL}에서 온다. 키는 로그와 오류 메시지에 남기지 않는다.
 */
@Component
@ConfigurationProperties(prefix = "openai")
public class OpenAiProperties {

	private String apiKey = "";

	private String model = "gpt-6-luna";

	/** {@code /responses} 앞까지의 주소. SSAFY GMS처럼 중계 서비스를 쓰면 바꾼다. */
	private String baseUrl = "https://api.openai.com/v1";

	private Duration connectTimeout = Duration.ofSeconds(3);

	/** 요청을 보낸 뒤 응답을 다 받을 때까지의 제한 시간 (research 3-2). */
	private Duration timeout = Duration.ofSeconds(10);

	public String getApiKey() {
		return this.apiKey;
	}

	public void setApiKey(String apiKey) {
		this.apiKey = apiKey;
	}

	public String getModel() {
		return this.model;
	}

	public void setModel(String model) {
		this.model = model;
	}

	public String getBaseUrl() {
		return this.baseUrl;
	}

	public void setBaseUrl(String baseUrl) {
		this.baseUrl = baseUrl;
	}

	public Duration getConnectTimeout() {
		return this.connectTimeout;
	}

	public void setConnectTimeout(Duration connectTimeout) {
		this.connectTimeout = connectTimeout;
	}

	public Duration getTimeout() {
		return this.timeout;
	}

	public void setTimeout(Duration timeout) {
		this.timeout = timeout;
	}

}
