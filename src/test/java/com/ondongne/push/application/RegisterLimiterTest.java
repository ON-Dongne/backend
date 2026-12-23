package com.ondongne.push.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.ondongne.push.config.PushProperties;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T012 (T-8): 10분에 30번. 시간이 지나면 다시 받고 IP를 버린다.
 */
@DisplayName("T012 등록 횟수 제한")
class RegisterLimiterTest {

	private Instant now = Instant.parse("2026-12-23T00:00:00Z");

	private final RegisterLimiter limiter = new RegisterLimiter(new PushProperties(), new Clock() {

		@Override
		public ZoneId getZone() {
			return ZoneOffset.UTC;
		}

		@Override
		public Clock withZone(ZoneId zone) {
			return this;
		}

		@Override
		public Instant instant() {
			return RegisterLimiterTest.this.now;
		}

	});

	@Test
	@DisplayName("30번까지 받고 31번째는 남은 시간을 알려 준다. 10분이 지나면 다시 받는다")
	void limitsWithinWindow() {
		for (int i = 0; i < 30; i++) {
			assertThat(this.limiter.acquire("a")).isEmpty();
		}
		this.now = this.now.plus(Duration.ofMinutes(4));
		assertThat(this.limiter.acquire("a")).hasValue(Duration.ofMinutes(6));
		assertThat(this.limiter.acquire("b")).isEmpty();

		this.now = this.now.plus(Duration.ofMinutes(6));
		assertThat(this.limiter.acquire("a")).isEmpty();
	}

}
