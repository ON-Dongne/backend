package com.ondongne.alert.release;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 005 T032 다시 시도 API (contracts/admin-release.md 2장). 관리자만 부를 수 있고, 없으면 404, 완료됐으면 409
 * {@code RELEASE_ALREADY_COMPLETED}, 그 밖에는 해제 한 건의 현재 상태를 준다. 값은 모두 가상이다.
 */
class ReleaseRetryApiTest extends ReleaseTestSupport {

	@Test
	void retryReturnsCurrentReleaseState() throws Exception {
		long alertId = insertPublicAlert("DISASTER_SMS", "T032-retry");
		String admin = login("ADMIN");
		JsonNode released = releaseOk(alertId, "FOUND", admin);
		long releaseId = released.get("releases").get(0).get("releaseId").asLong();

		this.mockMvc.perform(withToken(post("/api/admin/releases/" + releaseId + "/retry"), admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.releaseId").value(releaseId))
			.andExpect(jsonPath("$.alertId").value(alertId))
			// 네 단계가 모두 끝났고 확인 파기 시각 전이다
			.andExpect(jsonPath("$.purgeStatus").value("VERIFYING"))
			.andExpect(jsonPath("$.steps.length()").value(4));
	}

	@Test
	void completedReleaseIsConflict() throws Exception {
		long alertId = insertPublicAlert("DISASTER_SMS", "T032-done");
		String admin = login("ADMIN");
		long releaseId = releaseOk(alertId, "FOUND", admin).get("releases").get(0).get("releaseId").asLong();
		this.jdbc.update("""
				UPDATE alert_releases SET purge_status = 'COMPLETED', completed_at = now(), next_attempt_at = NULL
				WHERE release_id = ?
				""", releaseId);

		this.mockMvc.perform(withToken(post("/api/admin/releases/" + releaseId + "/retry"), admin))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("RELEASE_ALREADY_COMPLETED"));
	}

	@Test
	void unknownReleaseIsNotFoundAndCitizenIsForbidden() throws Exception {
		String admin = login("ADMIN");
		String citizen = login("USER");

		this.mockMvc.perform(withToken(post("/api/admin/releases/987654321/retry"), admin))
			.andExpect(status().isNotFound());
		this.mockMvc.perform(withToken(post("/api/admin/releases/987654321/retry"), citizen))
			.andExpect(status().isForbidden());
		this.mockMvc.perform(post("/api/admin/releases/987654321/retry")).andExpect(status().isUnauthorized());
	}

}
