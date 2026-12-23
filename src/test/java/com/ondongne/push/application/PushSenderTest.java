package com.ondongne.push.application;

import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

import com.ondongne.push.domain.PushAlert;
import com.ondongne.push.domain.PushGateway.Outcome;
import com.ondongne.push.domain.PushGateway.Result;
import com.ondongne.push.support.PushTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T027: 다시 보내기, 그만두기, 더 받을 수 없는 휴대폰 (T-4). 전달 서비스는 가짜다.
 */
@DisplayName("T027 보내기와 다시 보내기")
class PushSenderTest extends PushTestSupport {

	@Test
	@DisplayName("5초, 10초, 20초로 늘려 다시 보내고 받으면 멈춘다")
	void retriesWithGrowingGap() {
		String phone = device(0.5, 1);
		this.gateway.answer(phone, Outcome.REJECTED);
		long alertId = alert("SAFE182");
		tick();
		assertThat(attempts(phone)).isEqualTo(1);
		for (int seconds : List.of(5, 10, 20)) {
			int before = attempts(phone);
			tickAfter(Duration.ofSeconds(seconds - 1));
			assertThat(attempts(phone)).isEqualTo(before);
			tickAfter(Duration.ofSeconds(1));
			assertThat(attempts(phone)).isEqualTo(before + 1);
		}
		this.gateway.answer(phone, Outcome.ACCEPTED);
		tickAfter(Duration.ofSeconds(40));
		tickAfter(Duration.ofMinutes(10));

		assertThat(attempts(phone)).isEqualTo(5);
		assertThat(counts(alertId).sentCount()).isEqualTo(1);
		assertThat(counts(alertId).failedCount()).isZero();
	}

	@Test
	@DisplayName("전달 서비스가 더 기다리라고 하면 그만큼 기다린다")
	void followsRetryAfter() {
		String phone = device(0.5, 1);
		this.gateway.answer(phone, new Result(Outcome.REJECTED, Duration.ofMinutes(2)));
		alert("SAFE182");
		tick();
		tickAfter(Duration.ofSeconds(119));
		assertThat(attempts(phone)).isEqualTo(1);
		tickAfter(Duration.ofSeconds(1));
		assertThat(attempts(phone)).isEqualTo(2);
	}

	@Test
	@DisplayName("1시간 동안 거절만 받으면 기록을 지우고, 응답을 못 받은 적이 있으면 기록을 남긴다")
	void givesUpAfterAnHour() {
		String rejected = device(0.5, 1);
		String maybe = device(0.5, 1);
		this.gateway.answer(rejected, Outcome.REJECTED);
		this.gateway.answer(maybe, Outcome.UNKNOWN);
		long alertId = alert("SAFE182");
		tick();
		this.gateway.answer(maybe, Outcome.REJECTED);
		tickAfter(Duration.ofMinutes(59));
		assertThat(count("push_deliveries")).isEqualTo(2);
		tickAfter(Duration.ofMinutes(1));

		assertThat(counts(alertId).failedCount()).isEqualTo(2);
		assertThat(this.jdbc.queryForList("SELECT reached FROM push_deliveries WHERE pending IS NULL", String.class))
			.containsExactly("MAYBE");
		int before = attempts(maybe);
		tickAfter(Duration.ofHours(1));
		assertThat(attempts(maybe)).isEqualTo(before);
		assertThat(count("push_devices")).isEqualTo(2);
	}

	@Test
	@DisplayName("T-4 더 받을 수 없는 휴대폰은 정보와 기록을 바로 지운다")
	void removesGoneDevice() {
		String phone = device(0.5, 1);
		this.gateway.answer(phone, Outcome.GONE);
		long alertId = alert("SAFE182");
		tick();

		assertThat(count("push_devices")).isZero();
		assertThat(count("push_deliveries")).isZero();
		assertThat(counts(alertId).failedCount()).isEqualTo(1);
	}

	@ParameterizedTest
	@EnumSource(Outcome.class)
	@DisplayName("T-4 보내는 사이에 끈 휴대폰은 결과와 상관없이 기록이 남지 않는다")
	void turnedOffWhileSending(Outcome outcome) {
		String phone = device(0.5, 1);
		this.gateway.answer(phone, outcome);
		this.gateway.whileSending(() -> this.jdbc.update("DELETE FROM push_devices"));
		long alertId = alert("SAFE182");
		tick();

		assertThat(count("push_devices")).isZero();
		assertThat(count("push_deliveries")).isZero();
		assertThat(counts(alertId).sentCount()).isZero();
	}

	@Test
	@DisplayName("서버를 다시 켜도 못 보낸 것부터 이어서 보내고, 보낸 것은 다시 보내지 않는다")
	void continuesAfterRestart() {
		String done = device(0.5, 1);
		String waiting = device(0.5, 1);
		this.gateway.answer(waiting, Outcome.REJECTED);
		alert("SAFE182");
		tick();
		restart();
		this.gateway.answer(waiting, Outcome.ACCEPTED);
		tickAfter(Duration.ofSeconds(5));

		assertThat(attempts(done)).isEqualTo(1);
		assertThat(attempts(waiting)).isEqualTo(2);
	}

	@Test
	@DisplayName("64대가 넘으면 이어서 보낸다")
	void sendsInBatches() {
		List<String> phones = IntStream.range(0, 70).mapToObj((i) -> device(0.5, 1)).toList();
		long alertId = alert("SAFE182");
		this.planner.planAlerts();

		assertThat(this.sender.sendDue()).isTrue();
		assertThat(this.sender.sendDue()).isFalse();
		assertThat(phones).allSatisfy((phone) -> assertThat(attempts(phone)).isEqualTo(1));
		assertThat(counts(alertId).sentCount()).isEqualTo(70);
	}

	@Test
	@DisplayName("애플로 가는 휴대폰에는 실종자 정보를 보내지 않고, 설정을 켜면 보낸다")
	void appleGetsNoDetails() {
		String iphone = device("https://web.push.apple.com/abc", 0.5, 1, false);
		alert("SAFE182");
		tick();
		assertThat(this.gateway.to(iphone).get(0).json().toString()).doesNotContain("78세", "검정", "가상공원");

		this.properties.setAppleDetails(true);
		alert("SAFE182");
		tick();
		assertThat(this.gateway.to(iphone).get(1).json().toString()).contains("78세", "검정", "가상공원");
	}

	private int attempts(String endpoint) {
		return this.gateway.to(endpoint).size();
	}

	private PushAlert counts(long alertId) {
		return this.pushAlerts.findById(alertId).orElseThrow();
	}

}
