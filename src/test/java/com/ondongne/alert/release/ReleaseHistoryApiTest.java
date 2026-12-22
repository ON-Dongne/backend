package com.ondongne.alert.release;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T036 (US4): 해제 이력 {@code GET /api/admin/releases}의 순서, 쪽 나눔, 상태 필터, 권한(contracts/admin-release.md 3장,
 * FR-003, FR-019).
 */
@DisplayName("T036 해제 이력 API")
class ReleaseHistoryApiTest extends ReleaseTestSupport {

	/** 다른 테스트가 남긴 해제보다 항상 앞에 오도록 먼 미래로 해제 시각을 옮긴다. */
	private static final Instant FUTURE = Instant.parse("2099-01-01T00:00:00Z");

	@Test
	@DisplayName("비로그인 401, 시민 403")
	void citizensAreRejected() throws Exception {
		history("", null).andExpect(status().isUnauthorized());
		history("", login("USER")).andExpect(status().isForbidden());
	}

	@Test
	@DisplayName("최근 해제 순으로 주고, 같은 시각이면 해제 번호가 큰 것이 먼저다. page·size·total을 돌려준다")
	void newestFirstWithPaging() throws Exception {
		String admin = login("ADMIN");
		long first = releaseAt(insertPublicAlert("SAFE182", "R7101"), admin, FUTURE);
		long second = releaseAt(insertPublicAlert("SAFE182", "R7102"), admin, FUTURE.plus(1, ChronoUnit.HOURS));
		long third = releaseAt(insertPublicAlert("DISASTER_SMS", "R7103"), admin, FUTURE.plus(1, ChronoUnit.HOURS));

		JsonNode page0 = historyOk("?page=0&size=2", admin);
		assertThat(page0.get("page").asInt()).isZero();
		assertThat(page0.get("size").asInt()).isEqualTo(2);
		assertThat(page0.get("total").asLong()).isGreaterThanOrEqualTo(3);
		assertThat(page0.get("items")).hasSize(2);
		// 같은 시각인 second·third 중 번호가 큰 third가 먼저
		assertThat(third).isGreaterThan(second);
		assertThat(page0.get("items").get(0).get("releaseId").asLong()).isEqualTo(third);
		assertThat(page0.get("items").get(1).get("releaseId").asLong()).isEqualTo(second);

		JsonNode page1 = historyOk("?page=1&size=2", admin);
		assertThat(page1.get("page").asInt()).isEqualTo(1);
		assertThat(page1.get("items").get(0).get("releaseId").asLong()).isEqualTo(first);
	}

	@Test
	@DisplayName("항목은 계약의 필드를 갖고, releasedBy는 관리자 번호뿐이며 이름·원문·장소·좌표를 주지 않는다. no-store다")
	void itemShape() throws Exception {
		String admin = login("ADMIN");
		long alertId = insertPublicAlert("SAFE182", "R7104");
		long releaseId = releaseAt(alertId, admin, FUTURE.plus(2, ChronoUnit.HOURS));

		history("?size=1", admin).andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.items[0].releaseId").value(releaseId))
			.andExpect(jsonPath("$.items[0].releaseGroupId").value(releaseId))
			.andExpect(jsonPath("$.items[0].alertId").value(alertId))
			.andExpect(jsonPath("$.items[0].source").value("SAFE182"))
			.andExpect(jsonPath("$.items[0].isTest").value(false))
			.andExpect(jsonPath("$.items[0].releasedBy").isNumber())
			.andExpect(jsonPath("$.items[0].reason").value("FOUND"))
			.andExpect(jsonPath("$.items[0].releasedAt").value(org.hamcrest.Matchers.endsWith("+09:00")))
			.andExpect(jsonPath("$.items[0].purgeStatus").isNotEmpty())
			.andExpect(jsonPath("$.items[0].steps.length()").value(4))
			.andExpect(jsonPath("$.items[0].steps[0].domain").value("ALERT"))
			.andExpect(jsonPath("$.items[0].steps[0].status").isNotEmpty())
			.andExpect(jsonPath("$.items[0].steps[0].deletedCount").isNumber())
			.andExpect(jsonPath("$.items[0].steps[0].attempts").isNumber())
			.andExpect(jsonPath("$.items[0].steps[0]", org.hamcrest.Matchers.hasKey("lastAttemptAt")))
			.andExpect(jsonPath("$.items[0].steps[0]", org.hamcrest.Matchers.hasKey("lastError")))
			.andExpect(jsonPath("$.items[0]", org.hamcrest.Matchers.hasKey("completedAt")))
			.andExpect(jsonPath("$..nameMasked").isEmpty())
			.andExpect(jsonPath("$..rawMessage").isEmpty())
			.andExpect(jsonPath("$..lastSeenAddr").isEmpty())
			.andExpect(jsonPath("$..lastSeenLat").isEmpty())
			.andExpect(jsonPath("$..detail").isEmpty());
	}

	@Test
	@DisplayName("purgeStatus를 주면 그 상태의 해제만 준다")
	void filtersByPurgeStatus() throws Exception {
		String admin = login("ADMIN");
		long done = releaseAt(insertPublicAlert("SAFE182", "R7105"), admin, FUTURE.plus(3, ChronoUnit.HOURS));
		long retry = releaseAt(insertPublicAlert("SAFE182", "R7106"), admin, FUTURE.plus(3, ChronoUnit.HOURS));
		this.jdbc.update("UPDATE alert_releases SET purge_status = 'COMPLETED', completed_at = now(), "
				+ "next_attempt_at = NULL WHERE release_id = ?", done);
		this.jdbc.update("UPDATE alert_releases SET purge_status = 'RETRY_NEEDED' WHERE release_id = ?", retry);

		JsonNode completed = historyOk("?purgeStatus=COMPLETED&size=100", admin);
		assertThat(completed.get("items").valueStream().map((item) -> item.get("purgeStatus").asString()))
			.isNotEmpty()
			.allMatch("COMPLETED"::equals);
		assertThat(completed.get("items").get(0).get("releaseId").asLong()).isEqualTo(done);
		assertThat(completed.get("items").get(0).get("completedAt").isNull()).isFalse();

		JsonNode retryNeeded = historyOk("?purgeStatus=RETRY_NEEDED&size=100", admin);
		assertThat(retryNeeded.get("items").valueStream().map((item) -> item.get("purgeStatus").asString()))
			.allMatch("RETRY_NEEDED"::equals);
		assertThat(retryNeeded.get("items").get(0).get("releaseId").asLong()).isEqualTo(retry);
	}

	@Test
	@DisplayName("기본값은 page 0, size 20이고, size는 100까지다. 범위 밖이나 모르는 상태는 400 INVALID_INPUT")
	void validatesQuery() throws Exception {
		String admin = login("ADMIN");
		JsonNode defaults = historyOk("", admin);
		assertThat(defaults.get("page").asInt()).isZero();
		assertThat(defaults.get("size").asInt()).isEqualTo(20);

		historyOk("?size=100", admin);
		for (String query : new String[] { "?size=101", "?size=0", "?page=-1", "?purgeStatus=DONE",
				"?purgeStatus=completed", "?size=abc" }) {
			history(query, admin).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		}
	}

	/** 해제 API로 해제한 뒤 해제 시각만 옮긴다. 해제 번호를 돌려준다. */
	@Test
	@DisplayName("T048: 실패했다가 다시 시도로 끝난 단계는 DONE이어도 lastError가 남고, 실패한 적 없는 단계는 null이다")
	void recoveredStepKeepsLastError() throws Exception {
		String admin = login("ADMIN");
		long alertId = insertPublicAlert("DISASTER_SMS", "T048-recovered");
		long releaseId = releaseAt(alertId, admin, FUTURE.plus(3, ChronoUnit.HOURS));
		// SEARCH 단계가 한 번 실패해 재시도 필요가 된 상태로 만든다
		this.jdbc.update("""
				UPDATE release_purge_steps SET status = 'FAILED', last_error = 'IllegalStateException'
				WHERE release_id = ? AND domain = 'SEARCH'
				""", releaseId);
		this.jdbc.update("UPDATE alert_releases SET purge_status = 'RETRY_NEEDED' WHERE release_id = ?", releaseId);

		// 관리자 다시 시도로 SEARCH가 성공한다
		this.mockMvc.perform(withToken(post("/api/admin/releases/" + releaseId + "/retry"), admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.purgeStatus").value("VERIFYING"));

		JsonNode item = historyOk("?size=1", admin).get("items").get(0);
		assertThat(item.get("releaseId").asLong()).isEqualTo(releaseId);
		assertThat(item.get("steps").size()).isEqualTo(4);
		for (JsonNode step : item.get("steps")) {
			String domain = step.get("domain").asString();
			assertThat(step.get("status").asString()).as(domain).isEqualTo("DONE");
			if (domain.equals("SEARCH")) {
				assertThat(step.get("lastError").asString()).isEqualTo("IllegalStateException");
			}
			else {
				assertThat(step.get("lastError").isNull()).as(domain).isTrue();
			}
		}
	}

	private long releaseAt(long alertId, String admin, Instant releasedAt) throws Exception {
		releaseOk(alertId, "FOUND", admin);
		long releaseId = this.jdbc.queryForObject("SELECT release_id FROM alert_releases WHERE alert_id = ?",
				Long.class, alertId);
		this.jdbc.update("UPDATE alert_releases SET released_at = ? WHERE release_id = ?", Timestamp.from(releasedAt),
				releaseId);
		return releaseId;
	}

	private ResultActions history(String query, String token) throws Exception {
		return this.mockMvc.perform(withToken(get("/api/admin/releases" + query), token));
	}

	private JsonNode historyOk(String query, String token) throws Exception {
		String body = history(query, token).andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return this.jsonMapper.readTree(body);
	}

}
