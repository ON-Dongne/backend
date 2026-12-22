package com.ondongne.alert.release;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

import com.ondongne.realtime.application.AlertRealtimePublisher;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

/**
 * T-5 (US1): 같은 사건으로 묶인 경보는 함께 해제되고, 해제 기록은 같은 묶음 번호를 갖는다(FR-005c, research 1). 해제 뒤 경보마다
 * 해제 통지를 한 번 보낸다(research 3, FR-014).
 */
@DisplayName("T-5 묶인 사건 함께 해제")
class IncidentReleaseTest extends ReleaseTestSupport {

	@MockitoSpyBean
	AlertRealtimePublisher publisher;

	@Test
	@DisplayName("묶인 두 경보 중 하나를 해제하면 둘 다 RELEASED이고 같은 묶음 번호를 갖는다. 묶이지 않은 경보는 그대로다")
	void linkedAlertsAreReleasedTogether() throws Exception {
		reset(this.publisher);
		long safe182 = insertPublicAlert("SAFE182", "R5001");
		long sms = insertPublicAlert("DISASTER_SMS", "R5002");
		long other = insertPublicAlert("SAFE182", "R5003");
		link(safe182, sms);

		JsonNode body = releaseOk(sms, "FOUND", login("ADMIN"));

		assertThat(alertStatus(safe182)).isEqualTo("RELEASED");
		assertThat(alertStatus(sms)).isEqualTo("RELEASED");
		assertThat(alertStatus(other)).isEqualTo("ACTIVE");

		// 첫 원소가 요청한 경보이고, 묶음 번호는 그 해제 번호다
		assertThat(body.get("releases")).hasSize(2);
		JsonNode first = body.get("releases").get(0);
		assertThat(first.get("alertId").asLong()).isEqualTo(sms);
		assertThat(body.get("releaseGroupId").asLong()).isEqualTo(first.get("releaseId").asLong());
		assertThat(body.get("releases").get(1).get("alertId").asLong()).isEqualTo(safe182);

		List<Map<String, Object>> rows = this.jdbc.queryForList(
				"SELECT alert_id, release_id, release_group_id, reason, released_at FROM alert_releases "
						+ "WHERE alert_id IN (?, ?, ?) ORDER BY release_id",
				safe182, sms, other);
		assertThat(rows).hasSize(2);
		assertThat(rows).extracting((row) -> ((Number) row.get("release_group_id")).longValue())
			.containsOnly(body.get("releaseGroupId").asLong());
		assertThat(rows).extracting((row) -> row.get("reason")).containsOnly("FOUND");
		assertThat(rows.get(0).get("released_at")).isEqualTo(rows.get(1).get("released_at"));
		assertThat(this.jdbc.queryForObject("""
				SELECT count(*) FROM release_purge_steps s JOIN alert_releases r USING (release_id)
				WHERE r.alert_id IN (?, ?)""", Integer.class, safe182, sms)).isEqualTo(8);

		verify(this.publisher, times(1)).publishAlertReleased(eq(sms), any(OffsetDateTime.class));
		verify(this.publisher, times(1)).publishAlertReleased(eq(safe182), any(OffsetDateTime.class));
		verify(this.publisher, never()).publishAlertReleased(eq(other), any(OffsetDateTime.class));
	}

	@Test
	@DisplayName("묶이지 않은 경보는 혼자 해제되고 묶음 번호가 자기 해제 번호다")
	void unlinkedAlertIsReleasedAlone() throws Exception {
		long alone = insertPublicAlert("SAFE182", "R5004");
		long other = insertPublicAlert("DISASTER_SMS", "R5005");

		JsonNode body = releaseOk(alone, "ERROR_OR_TEST", login("ADMIN"));

		assertThat(body.get("releases")).hasSize(1);
		assertThat(body.get("releaseGroupId").asLong())
			.isEqualTo(body.get("releases").get(0).get("releaseId").asLong());
		assertThat(alertStatus(alone)).isEqualTo("RELEASED");
		assertThat(alertStatus(other)).isEqualTo("ACTIVE");
	}

	@Test
	@DisplayName("해제 통지가 실패해도 해제는 확정되고 200이다")
	void notifyFailureDoesNotBreakRelease() throws Exception {
		long alertId = insertPublicAlert("SAFE182", "R5006");
		doThrow(new IllegalStateException("가상 통지 실패")).when(this.publisher)
			.publishAlertReleased(eq(alertId), any(OffsetDateTime.class));

		releaseOk(alertId, "FOUND", login("ADMIN"));

		assertThat(alertStatus(alertId)).isEqualTo("RELEASED");
		reset(this.publisher);
	}

}
