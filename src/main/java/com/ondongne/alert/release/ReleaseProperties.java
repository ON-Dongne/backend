package com.ondongne.alert.release;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * {@code ondongne.release.*} 설정 (005 contracts/admin-release.md 5장, research 2).
 */
@Component
@ConfigurationProperties(prefix = "ondongne.release")
public class ReleaseProperties {

	/** 재시도 첫 간격이자 스케줄러 주기. */
	private Duration retryInterval = Duration.ofSeconds(30);

	/** 해제 뒤 확인 파기까지 기다리는 시간. {@code alert_releases.verify_after} = 해제 시각 + 이 값. */
	private Duration verifyDelay = Duration.ofSeconds(30);

	/** 재시도 간격 상한. */
	private Duration maxBackoff = Duration.ofMinutes(5);

	/** {@code false}면 파기 스케줄러가 돌지 않는다. 자동 테스트는 꺼 둔다. */
	private boolean schedulerEnabled = true;

	public Duration getRetryInterval() {
		return this.retryInterval;
	}

	public void setRetryInterval(Duration retryInterval) {
		this.retryInterval = retryInterval;
	}

	public Duration getVerifyDelay() {
		return this.verifyDelay;
	}

	public void setVerifyDelay(Duration verifyDelay) {
		this.verifyDelay = verifyDelay;
	}

	public Duration getMaxBackoff() {
		return this.maxBackoff;
	}

	public void setMaxBackoff(Duration maxBackoff) {
		this.maxBackoff = maxBackoff;
	}

	public boolean isSchedulerEnabled() {
		return this.schedulerEnabled;
	}

	public void setSchedulerEnabled(boolean schedulerEnabled) {
		this.schedulerEnabled = schedulerEnabled;
	}

}
