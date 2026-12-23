package com.ondongne.push.application;

import java.time.Duration;

import com.ondongne.push.domain.PushGateway.Outcome;
import com.ondongne.push.support.PushTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T043 (T-7): 숨기거나 기한이 지나면 처음 알림을 실종자 정보 없는 문구로 한 번 바꾼다.
 */
@DisplayName("T043 숨긴 뒤의 문구")
class PushHiddenTest extends PushTestSupport {

	@ParameterizedTest
	@ValueSource(strings = { "HIDDEN_MISSING", "HIDDEN_EXPIRED" })
	@DisplayName("한 번만 소리 없이 가고, 다시 보이거나 또 숨겨도 더 가지 않으며, 뒤에 해제하면 해제 알림이 간다")
	void replacesOnce(String hidden) {
		String phone = device(0.5, 1);
		String iphone = device("https://web.push.apple.com/abc", 0.5, 1, false);
		long alertId = alert("SAFE182");
		tick();
		for (int i = 0; i < 2; i++) {
			visibility(alertId, hidden);
			tickAfter(Duration.ofSeconds(5));
			visibility(alertId, "PUBLIC");
			tickAfter(Duration.ofSeconds(5));
		}

		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "HIDDEN");
		assertThat(this.gateway.to(phone).get(1).json().get("silent").asBoolean()).isTrue();
		assertThat(this.gateway.to(phone).get(1).json().toString()).doesNotContain("78세", "검정", "가상공원");
		assertThat(this.gateway.kinds(iphone)).containsExactly("ALERT");
		assertThat(count("push_deliveries")).isEqualTo(2);

		releaseNow(alertId);
		tickAfter(Duration.ofSeconds(5));
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "HIDDEN", "RELEASED");
		assertThat(this.gateway.kinds(iphone)).containsExactly("ALERT", "RELEASED");
		assertThat(count("push_deliveries")).isZero();
	}

	@Test
	@DisplayName("숨긴 동안에는 못 보낸 경보 알림을 보내지 않고, 1시간 안에 다시 보이면 보낸다")
	void holdsAlertWhileHidden() {
		String phone = device(0.5, 1);
		this.gateway.answer(phone, Outcome.REJECTED);
		long alertId = alert("SAFE182");
		tick();
		visibility(alertId, "HIDDEN_MISSING");
		this.gateway.answer(phone, Outcome.ACCEPTED);
		tickAfter(Duration.ofMinutes(10));
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT");

		visibility(alertId, "PUBLIC");
		tickAfter(Duration.ofSeconds(5));
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "ALERT");
	}

	@Test
	@DisplayName("하루 동안 못 보내면 그만두고 기록은 남긴다")
	void givesUpButKeepsRecord() {
		String phone = device(0.5, 1);
		long alertId = alert("SAFE182");
		tick();
		this.gateway.answer(phone, Outcome.REJECTED);
		visibility(alertId, "HIDDEN_MISSING");
		tick();
		tickAfter(Duration.ofDays(1));
		int before = this.gateway.to(phone).size();
		tickAfter(Duration.ofHours(1));

		assertThat(this.gateway.to(phone)).hasSize(before);
		assertThat(count("push_deliveries")).isEqualTo(1);
		assertThat(this.pushAlerts.findById(alertId).orElseThrow().failedCount()).isZero();
		releaseNow(alertId);
		tickAfter(Duration.ofSeconds(5));
		assertThat(this.gateway.kinds(phone)).endsWith("RELEASED");
	}

	private void releaseNow(long alertId) {
		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = ? WHERE alert_id = ?", now(), alertId);
	}

}
