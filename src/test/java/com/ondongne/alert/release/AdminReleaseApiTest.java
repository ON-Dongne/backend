package com.ondongne.alert.release;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-7 (US1): 해제 API {@code POST /api/admin/alerts/{alertId}/release}의 권한과 입력 검사(contracts/admin-release.md 1장,
 * FR-003). 거부된 요청은 경보를 바꾸지 않는다.
 */
@DisplayName("T-7 해제 API 권한과 입력")
class AdminReleaseApiTest extends ReleaseTestSupport {

	@Test
	@DisplayName("비로그인 401, 시민 403이고 경보는 진행 중 그대로다")
	void citizensAreRejected() throws Exception {
		long alertId = insertPublicAlert("SAFE182", "R7001");

		release(alertId, "FOUND", null).andExpect(status().isUnauthorized());
		release(alertId, "FOUND", login("USER")).andExpect(status().isForbidden());

		assertThat(alertStatus(alertId)).isEqualTo("ACTIVE");
		assertThat(releaseCount(alertId)).isZero();
	}

	@Test
	@DisplayName("근거가 없거나 정해진 세 값이 아니면 400 INVALID_INPUT")
	void invalidReasonIsRejected() throws Exception {
		long alertId = insertPublicAlert("SAFE182", "R7002");
		String admin = login("ADMIN");

		for (String body : new String[] { "{\"reason\":\"WHATEVER\"}", "{\"reason\":\"\"}", "{\"reason\":null}", "{}",
				"{\"reason\":\"found\"}" }) {
			this.mockMvc
				.perform(withToken(post("/api/admin/alerts/" + alertId + "/release"), admin)
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		}
		this.mockMvc.perform(withToken(post("/api/admin/alerts/" + alertId + "/release"), admin))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));

		assertThat(alertStatus(alertId)).isEqualTo("ACTIVE");
		assertThat(releaseCount(alertId)).isZero();
	}

	@Test
	@DisplayName("없는 경보는 404 ALERT_NOT_FOUND")
	void unknownAlertIsNotFound() throws Exception {
		release(Long.MAX_VALUE, "FOUND", login("ADMIN")).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));
	}

	@Test
	@DisplayName("관리자는 200 no-store로 해제 묶음을 받고, 경보는 RELEASED, 해제 기록 한 건과 단계 네 개가 생긴다")
	void adminReleases() throws Exception {
		long alertId = insertPublicAlert("SAFE182", "R7003");

		release(alertId, "SOURCE_CONFIRMED", login("ADMIN")).andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.alreadyReleased").value(false))
			.andExpect(jsonPath("$.releasedAt").isNotEmpty())
			.andExpect(jsonPath("$.releases.length()").value(1))
			.andExpect(jsonPath("$.releases[0].alertId").value(alertId))
			.andExpect(jsonPath("$.releases[0].source").value("SAFE182"))
			.andExpect(jsonPath("$.releases[0].isTest").value(false))
			.andExpect(jsonPath("$.releases[0].reason").value("SOURCE_CONFIRMED"))
			.andExpect(jsonPath("$.releases[0].purgeStatus").isNotEmpty())
			.andExpect(jsonPath("$.releases[0].steps.length()").value(4))
			.andExpect(jsonPath("$.releases[0].steps[*].domain").value(
					org.hamcrest.Matchers.containsInAnyOrder("ALERT", "SEARCH", "DENSITY", "REPORT")))
			// 응답에는 원문, 장소, 이름이 없다(FR-019)
			.andExpect(jsonPath("$..rawMessage").isEmpty())
			.andExpect(jsonPath("$..nameMasked").isEmpty())
			.andExpect(jsonPath("$..lastSeenAddr").isEmpty());

		assertThat(alertStatus(alertId)).isEqualTo("RELEASED");
		assertThat(releaseCount(alertId)).isEqualTo(1);
		Long releaseId = this.jdbc.queryForObject("SELECT release_id FROM alert_releases WHERE alert_id = ?",
				Long.class, alertId);
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM release_purge_steps WHERE release_id = ?",
				Integer.class, releaseId))
			.isEqualTo(4);
		assertThat(this.jdbc.queryForObject(
				"SELECT released_by IS NOT NULL AND reason = 'SOURCE_CONFIRMED' AND NOT is_test FROM alert_releases "
						+ "WHERE release_id = ?",
				Boolean.class, releaseId))
			.isTrue();
	}

	private int releaseCount(long alertId) {
		return this.jdbc.queryForObject("SELECT count(*) FROM alert_releases WHERE alert_id = ?", Integer.class,
				alertId);
	}

}
