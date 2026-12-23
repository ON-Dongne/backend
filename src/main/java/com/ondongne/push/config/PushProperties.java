package com.ondongne.push.config;

import java.time.Duration;
import java.time.LocalTime;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code ondongne.push.*} 설정 (007 contracts/push-delivery.md 5장).
 */
@Component
@ConfigurationProperties(prefix = "ondongne.push")
public class PushProperties {

	/** 서명 공개 키(base64url, 65바이트). 비어 있으면 기능을 끈다. */
	private String publicKey = "";

	/** 서명 개인 키(base64url, 32바이트). */
	private String privateKey = "";

	/** 전달 서비스에 알리는 연락처. 사이트 주소를 쓴다. */
	private String subject = "";

	/** 아이폰 알림에도 실종자 정보를 적을지. */
	private boolean appleDetails = false;

	/** 보낼 수 있는 전달 서비스. {@code *.}로 시작하면 그 아래 주소를 모두 뜻한다. */
	private List<String> allowedHosts = List.of();

	/** 경보를 보는 간격. */
	private Duration pollInterval = Duration.ofSeconds(5);

	/** 옷차림 정리를 기다리는 시간. */
	private Duration extractWait = Duration.ofSeconds(20);

	/** 정리가 끝났는데 대략 위치뿐일 때 더 기다리는 시간. */
	private Duration regionWait = Duration.ofSeconds(5);

	/** 위치를 모르는 경보를 기다리는 시간. */
	private Duration locationWait = Duration.ofMinutes(30);

	/** 소리 없이 보내기 시작하는 한국 시각. */
	private LocalTime nightStart = LocalTime.of(21, 0);

	/** 소리 없이 보내기를 마치는 한국 시각. */
	private LocalTime nightEnd = LocalTime.of(7, 0);

	/** 같은 IP에서 {@link #registerWindow} 동안 받는 등록 횟수. */
	private int registerLimit = 30;

	/** 등록 횟수를 세는 시간. */
	private Duration registerWindow = Duration.ofMinutes(10);

	/** 보내는 작업을 돌릴지. */
	private boolean schedulerEnabled = true;

	public String getPublicKey() {
		return this.publicKey;
	}

	public void setPublicKey(String publicKey) {
		this.publicKey = publicKey;
	}

	public String getPrivateKey() {
		return this.privateKey;
	}

	public void setPrivateKey(String privateKey) {
		this.privateKey = privateKey;
	}

	public String getSubject() {
		return this.subject;
	}

	public void setSubject(String subject) {
		this.subject = subject;
	}

	public boolean isAppleDetails() {
		return this.appleDetails;
	}

	public void setAppleDetails(boolean appleDetails) {
		this.appleDetails = appleDetails;
	}

	public List<String> getAllowedHosts() {
		return this.allowedHosts;
	}

	public void setAllowedHosts(List<String> allowedHosts) {
		this.allowedHosts = allowedHosts;
	}

	public Duration getPollInterval() {
		return this.pollInterval;
	}

	public void setPollInterval(Duration pollInterval) {
		this.pollInterval = pollInterval;
	}

	public Duration getExtractWait() {
		return this.extractWait;
	}

	public void setExtractWait(Duration extractWait) {
		this.extractWait = extractWait;
	}

	public Duration getRegionWait() {
		return this.regionWait;
	}

	public void setRegionWait(Duration regionWait) {
		this.regionWait = regionWait;
	}

	public Duration getLocationWait() {
		return this.locationWait;
	}

	public void setLocationWait(Duration locationWait) {
		this.locationWait = locationWait;
	}

	public LocalTime getNightStart() {
		return this.nightStart;
	}

	public void setNightStart(LocalTime nightStart) {
		this.nightStart = nightStart;
	}

	public LocalTime getNightEnd() {
		return this.nightEnd;
	}

	public void setNightEnd(LocalTime nightEnd) {
		this.nightEnd = nightEnd;
	}

	public int getRegisterLimit() {
		return this.registerLimit;
	}

	public void setRegisterLimit(int registerLimit) {
		this.registerLimit = registerLimit;
	}

	public Duration getRegisterWindow() {
		return this.registerWindow;
	}

	public void setRegisterWindow(Duration registerWindow) {
		this.registerWindow = registerWindow;
	}

	public boolean isSchedulerEnabled() {
		return this.schedulerEnabled;
	}

	public void setSchedulerEnabled(boolean schedulerEnabled) {
		this.schedulerEnabled = schedulerEnabled;
	}

}
