package com.ondongne.push.application;

import java.time.Duration;

import com.ondongne.alert.domain.ReleaseReason;
import com.ondongne.alert.release.AlertReleaseService;
import com.ondongne.alert.release.ReleasePurgeRunner;
import com.ondongne.push.config.PushProperties;
import com.ondongne.push.config.PushWorker;
import com.ondongne.push.domain.PushGateway.Outcome;
import com.ondongne.push.infra.VapidSigner;
import com.ondongne.push.support.PushTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.beans.factory.annotation.Autowired;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T042 (T-3): 해제하면 처음 알림을 받은 휴대폰에만 해제 알림이 간다. 005의 해제와 파기를 그대로 부른다.
 */
@DisplayName("T042 해제 알림")
class PushReleaseTest extends PushTestSupport {

	@Autowired
	AlertReleaseService releaseService;

	@Autowired
	ReleasePurgeRunner purgeRunner;

	@Test
	@DisplayName("받은 휴대폰에만 한 번 가고, 전달 서비스가 받으면 기록이 0건이다")
	void onlyToPhonesThatGotTheAlert() {
		String got = device(0.5, 1);
		String maybe = device(0.5, 1);
		String rejected = device(0.5, 1);
		String outside = device(3, 1);
		this.gateway.answer(maybe, Outcome.UNKNOWN);
		this.gateway.answer(rejected, Outcome.REJECTED);
		long alertId = alert("SAFE182");
		tick();
		this.gateway.answer(maybe, Outcome.ACCEPTED);
		this.gateway.answer(rejected, Outcome.ACCEPTED);
		release(alertId);
		tickAfter(Duration.ofSeconds(1));

		assertThat(this.gateway.kinds(got)).containsExactly("ALERT", "RELEASED");
		assertThat(this.gateway.kinds(maybe)).containsExactly("ALERT", "RELEASED");
		assertThat(this.gateway.kinds(rejected)).containsExactly("ALERT");
		assertThat(this.gateway.kinds(outside)).isEmpty();
		JsonNode json = this.gateway.to(got).get(1).json();
		assertThat(json.toString()).doesNotContain("78세", "검정", "가상공원", "가○○");
		assertThat(this.gateway.to(got).get(1).message().topic())
			.isEqualTo(this.gateway.to(got).get(0).message().topic());
		assertThat(count("push_deliveries")).isZero();
		assertThat(count("push_devices")).isEqualTo(4);
		assertThat(this.pushAlerts.findById(alertId).orElseThrow().releasedSentCount()).isEqualTo(2);

		tickAfter(Duration.ofMinutes(5));
		assertThat(this.gateway.kinds(got)).hasSize(2);
	}

	@Test
	@DisplayName("묶인 경보를 함께 해제해도, 각각 보낸 뒤 묶어 해제해도 휴대폰마다 한 번이고 모두 닫는다")
	void oncePerIncident() {
		String phone = device(0.5, 1);
		long sms = alert("DISASTER_SMS");
		long safe = alert("SAFE182");
		tick();
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "ALERT");
		link(sms, safe);
		release(safe);
		tick();
		tickAfter(Duration.ofSeconds(5));

		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "ALERT", "RELEASED");
		assertThat(this.gateway.to(phone).get(2).json().get("clear").toString()).isEqualTo("[" + sms + "," + safe + "]");
		assertThat(count("push_deliveries")).isZero();
	}

	@Test
	@DisplayName("계속 실패해도 해제한 지 하루가 지나면 기록이 0건이다")
	void givesUpAfterADay() {
		String phone = device(0.5, 1);
		long alertId = alert("SAFE182");
		tick();
		this.gateway.answer(phone, Outcome.UNKNOWN);
		release(alertId);
		this.jdbc.update("UPDATE alerts SET released_at = ? WHERE alert_id = ?", now(), alertId);
		tick();
		for (int i = 0; i < 47; i++) {
			tickAfter(Duration.ofMinutes(30));
		}
		assertThat(count("push_deliveries")).isEqualTo(1);
		assertThat(this.gateway.kinds(phone).size()).isGreaterThan(40);
		tickAfter(Duration.ofMinutes(30));

		assertThat(count("push_deliveries")).isZero();
		assertThat(count("push_devices")).isEqualTo(1);
		assertThat(this.pushAlerts.findById(alertId).orElseThrow().releasedFailedCount()).isEqualTo(1);
	}

	@Test
	@DisplayName("서버가 하루 넘게 꺼져 있었어도 해제 알림을 한 번은 보낸다")
	void triesOnceEvenIfLate() {
		String phone = device(0.5, 1);
		long alertId = alert("SAFE182");
		tick();
		release(alertId);
		this.jdbc.update("UPDATE alerts SET released_at = ? WHERE alert_id = ?", now(), alertId);
		tickAfter(Duration.ofDays(2));

		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "RELEASED");
		assertThat(count("push_deliveries")).isZero();
	}

	@Test
	@DisplayName("서명 키를 뺀 서버도 해제한 지 하루가 지난 기록을 지우고, 보내지는 않는다")
	void cleansWithoutKeys() throws Exception {
		String phone = device(0.5, 1);
		long alertId = alert("SAFE182");
		tick();
		release(alertId);
		this.jdbc.update("UPDATE alerts SET released_at = ? WHERE alert_id = ?", now(), alertId);
		PushProperties noKeys = new PushProperties();
		noKeys.setPollInterval(Duration.ofMillis(20));

		this.clock.advance(Duration.ofHours(23));
		runWorker(noKeys, "SELECT count(*) FROM push_deliveries WHERE pending = 'RELEASED'", 1);
		this.clock.advance(Duration.ofHours(1));
		runWorker(noKeys, "SELECT count(*) FROM push_deliveries", 0);
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT");
		assertThat(count("push_devices")).isEqualTo(1);
	}

	private void runWorker(PushProperties noKeys, String sql, int expected) throws Exception {
		PushWorker worker = new PushWorker(this.planner, this.sender, new RegisterLimiter(noKeys, this.clock),
				new VapidSigner(noKeys, this.clock), noKeys);
		worker.start();
		try {
			for (int i = 0; i < 100 && this.jdbc.queryForObject(sql, Integer.class) != expected; i++) {
				Thread.sleep(50);
			}
			Thread.sleep(100); // 몇 번 더 돌아도 그대로인지 본다
		}
		finally {
			worker.stop();
		}
		assertThat(this.jdbc.queryForObject(sql, Integer.class)).isEqualTo(expected);
	}

	@Test
	@DisplayName("보내기가 실패해도 해제와 파기는 끝난다")
	void failureDoesNotBlockRelease() {
		String phone = device(0.5, 1);
		this.gateway.answer(phone, Outcome.UNKNOWN);
		long alertId = alert("SAFE182");
		tick();
		release(alertId);
		tick();

		assertThat(this.jdbc.queryForObject("SELECT status FROM alerts WHERE alert_id = ?", String.class, alertId))
			.isEqualTo("RELEASED");
		assertThat(this.jdbc.queryForObject("SELECT purge_status FROM alert_releases WHERE alert_id = ?", String.class,
				alertId))
			.isIn("VERIFYING", "COMPLETED");
	}

	private void release(long alertId) {
		long groupId = this.releaseService.release(alertId, ReleaseReason.FOUND, 1L).releaseGroupId();
		this.purgeRunner.runFirstAttempt(groupId);
	}

}
