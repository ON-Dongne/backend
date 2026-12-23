package com.ondongne.push.application;

import java.time.Duration;

import com.ondongne.push.support.PushTestSupport;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T025: 누구에게 언제 보내는지 (T-1, T-2, T-5의 대상, 기다림).
 */
@DisplayName("T025 받을 휴대폰 고르기")
class PushPlannerTest extends PushTestSupport {

	@Test
	@DisplayName("T-1 고른 거리 바로 안쪽만 받고 거리가 적힌다")
	void onlyWithinRadius() {
		String inside = device(1.95, 2);
		String outside = device(2.05, 2);
		String wide = device(4.9, 5);
		String tooFar = device(5.1, 5);
		alert("SAFE182");

		tick();

		assertThat(this.gateway.kinds(inside)).containsExactly("ALERT");
		assertThat(body(inside)).isEqualTo("78세 남성 · 검정 반소매, 남색 반바지\n가상공원 정문 · 우리 동네에서 2km");
		assertThat(this.gateway.kinds(outside)).isEmpty();
		assertThat(this.gateway.kinds(wide)).containsExactly("ALERT");
		assertThat(this.gateway.kinds(tooFar)).isEmpty();
	}

	@Test
	@DisplayName("T-1 대략 위치인 경보는 정리가 끝나고 5초 뒤에 거리 없이 보낸다")
	void regionAlertHasNoDistance() {
		String phone = device(0.5, 1);
		long alertId = pendingAlert("DISASTER_SMS", "REGION");
		tick();
		tickAfter(Duration.ofSeconds(5));
		finishExtraction(alertId);
		tick();
		assertThat(this.gateway.kinds(phone)).isEmpty();

		tickAfter(Duration.ofSeconds(5));
		assertThat(body(phone)).contains("가상공원 정문").doesNotContain("우리 동네에서");
	}

	@Test
	@DisplayName("T-1 위치를 모르는 경보는 찾으면 보내고, 30분 동안 못 찾으면 0대다")
	void waitsForLocation() {
		String phone = device(0.5, 1);
		long found = pendingAlert("SAFE182", "NONE");
		finishExtraction(found);
		tick();
		tickAfter(Duration.ofMinutes(29));
		assertThat(this.gateway.kinds(phone)).isEmpty();
		this.jdbc.update("UPDATE alerts SET last_seen_lat = ?, last_seen_lng = ?, coord_precision = 'EXACT' "
				+ "WHERE alert_id = ?", LAT, LNG, found);
		tick();
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT");

		long never = pendingAlert("SAFE182", "NONE");
		tick();
		tickAfter(Duration.ofMinutes(30));
		this.jdbc.update("UPDATE alerts SET last_seen_lat = ?, last_seen_lng = ?, coord_precision = 'EXACT' "
				+ "WHERE alert_id = ?", LAT, LNG, never);
		tickAfter(Duration.ofMinutes(1));
		assertThat(this.gateway.kinds(phone)).hasSize(1);
	}

	@Test
	@DisplayName("T-1 기다리는 사이에 켜거나 동네를 바꾼 휴대폰은 빼고, 같은 값으로 다시 등록한 휴대폰은 보낸다")
	void skipsPhonesTurnedOnAfterAlert() {
		String same = device(0.5, 2);
		String changed = device(0.5, 2);
		pendingAlert("SAFE182", "EXACT");
		tick();
		this.clock.advance(Duration.ofSeconds(10));
		String late = device(0.5, 2);
		this.jdbc.update("UPDATE push_devices SET region_set_at = ? WHERE endpoint IN (?, ?)", now(), late, changed);

		tickAfter(Duration.ofSeconds(10));

		assertThat(this.gateway.kinds(same)).containsExactly("ALERT");
		assertThat(this.gateway.kinds(changed)).isEmpty();
		assertThat(this.gateway.kinds(late)).isEmpty();
	}

	@Test
	@DisplayName("기다림: 옷차림을 정리하는 중이면 기다리고, 20초가 지나면 옷 없이 보낸다")
	void waitsForClothing() {
		String phone = device(0.5, 1);
		long alertId = pendingAlert("SAFE182", "EXACT");
		tick();
		tickAfter(Duration.ofSeconds(19));
		assertThat(this.gateway.kinds(phone)).isEmpty();
		tickAfter(Duration.ofSeconds(1));
		assertThat(body(phone)).startsWith("78세 남성\n");

		finishExtraction(alertId);
		tickAfter(Duration.ofSeconds(5));
		assertThat(this.gateway.kinds(phone)).hasSize(1);
	}

	@Test
	@DisplayName("기다림: 정리하는 사이 위치가 정확해지면 그 위치로 거리를 잰다")
	void usesRefinedLocation() {
		String near = device(0, 1);
		String farFromRefined = device(-0.9, 1);
		long alertId = pendingAlert("DISASTER_SMS", "REGION");
		tick();
		this.clock.advance(Duration.ofSeconds(5));
		this.jdbc.update("UPDATE alerts SET last_seen_lat = ?, coord_precision = 'EXACT' WHERE alert_id = ?",
				LAT + 0.5 * KM, alertId);
		finishExtraction(alertId);
		tick();

		assertThat(body(near)).contains("우리 동네에서 500m");
		assertThat(this.gateway.kinds(farFromRefined)).isEmpty();
	}

	@Test
	@DisplayName("T-2 다시 돌려도, 다시 수집하고 숨겼다 다시 보여도 경보 알림은 한 번이다")
	void sendsOnce() {
		String phone = device(0.5, 1);
		long alertId = alert("SAFE182");
		tick();
		tickAfter(Duration.ofSeconds(5));
		this.jdbc.update("UPDATE alerts SET last_seen_in_source_at = now(), miss_count = 0 WHERE alert_id = ?", alertId);
		visibility(alertId, "HIDDEN_MISSING");
		tickAfter(Duration.ofSeconds(5));
		visibility(alertId, "PUBLIC");
		tickAfter(Duration.ofSeconds(5));
		tickAfter(Duration.ofHours(2));

		assertThat(this.gateway.kinds(phone).stream().filter("ALERT"::equals)).hasSize(1);
		assertThat(this.pushAlerts.findById(alertId).orElseThrow().sentCount()).isEqualTo(1);
	}

	@Test
	@DisplayName("T-2 두 출처로 묶인 경보는 휴대폰마다 한 번이다. 한 번에 떠도, 나중에 묶여도 같다")
	void sendsOncePerIncident() {
		String phone = device(0.5, 1);
		long sms = alert("DISASTER_SMS");
		long safe = alert("SAFE182");
		link(sms, safe);
		tick();
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT");

		long first = alert("DISASTER_SMS");
		tick();
		long second = pendingAlert("SAFE182", "EXACT");
		link(first, second);
		finishExtraction(second);
		tickAfter(Duration.ofSeconds(5));
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT", "ALERT");
	}

	@Test
	@DisplayName("검증 전인 경보와 숨긴 경보는 보내지 않고, 공개되면 보낸다")
	void waitsUntilPublic() {
		String phone = device(0.5, 1);
		long alertId = alert("SAFE182");
		visibility(alertId, "PENDING_REVIEW");
		tick();
		assertThat(this.gateway.kinds(phone)).isEmpty();
		visibility(alertId, "PUBLIC");
		tickAfter(Duration.ofSeconds(5));
		assertThat(this.gateway.kinds(phone)).containsExactly("ALERT");
	}

	@Test
	@DisplayName("T-5 TEST 경보는 시연 휴대폰에만, 실제 경보는 모두에 간다")
	void testAlertOnlyToDemoDevices() {
		String citizen = device(0.5, 1);
		String demo = device("https://fcm.googleapis.com/demo", 0.5, 1, true);
		alert("TEST");
		tick();
		assertThat(this.gateway.kinds(citizen)).isEmpty();
		assertThat(this.gateway.to(demo).get(0).json().get("title").asString()).startsWith("[TEST] ");

		alert("SAFE182");
		tick();
		assertThat(this.gateway.kinds(citizen)).containsExactly("ALERT");
		assertThat(this.gateway.kinds(demo)).containsExactly("ALERT", "ALERT");
	}

	private String body(String endpoint) {
		return this.gateway.to(endpoint).get(0).json().get("body").asString();
	}

}
