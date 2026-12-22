package com.ondongne.search.api;

import java.util.List;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-1: 수색 시작·조회·경로 전송·종료·마이 이력의 비로그인(401) 및 타인(403) 차단을 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-1 수색 API 인증·소유권 차단")
class SearchOwnershipAndAuthTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	private long activeSeedAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		this.activeSeedAlertId = active.get(0).getId();
	}

	@Test
	@DisplayName("비로그인 사용자는 모든 수색·마이 API에서 401 UNAUTHORIZED로 차단된다")
	void unauthenticatedUserIsRejected() throws Exception {
		this.mockMvc.perform(post("/api/alerts/" + this.activeSeedAlertId + "/searches"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.mockMvc.perform(get("/api/searches/active"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.mockMvc.perform(get("/api/searches/1"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.mockMvc
			.perform(post("/api/searches/1/tracks").contentType(MediaType.APPLICATION_JSON)
				.content(
						"{\"points\":[{\"clientSeq\":1,\"lat\":37.5006,\"lng\":127.0364,\"accuracyM\":10,\"recordedAt\":\"2026-12-21T14:20:00+09:00\"}]}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.mockMvc.perform(patch("/api/searches/1/finish").contentType(MediaType.APPLICATION_JSON).content("{}"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));

		this.mockMvc.perform(get("/api/users/me/searches"))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
	}

	@Test
	@DisplayName("다른 시민은 타인의 수색 세션 조회, 위치 전송, 종료에서 403 FORBIDDEN을 받고 /active는 204, 마이 목록은 격리된다")
	void otherCitizenIsForbiddenFromForeignSession() throws Exception {
		String citizen1Token = demoCitizenToken(1);
		String citizen2Token = demoCitizenToken(2);

		MvcResult created = this.mockMvc
			.perform(post("/api/alerts/" + this.activeSeedAlertId + "/searches")
				.header("Authorization", "Bearer " + citizen1Token))
			.andExpect(status().isCreated())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andReturn();
		long sessionId = this.jsonMapper.readTree(created.getResponse().getContentAsString()).get("sessionId").asLong();

		this.mockMvc.perform(get("/api/searches/active").header("Authorization", "Bearer " + citizen2Token))
			.andExpect(status().isNoContent());

		this.mockMvc.perform(get("/api/searches/" + sessionId).header("Authorization", "Bearer " + citizen2Token))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks")
				.header("Authorization", "Bearer " + citizen2Token)
				.contentType(MediaType.APPLICATION_JSON)
				.content(
						"{\"points\":[{\"clientSeq\":1,\"lat\":37.5006,\"lng\":127.0364,\"accuracyM\":10,\"recordedAt\":\"2026-12-21T14:20:00+09:00\"}]}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		this.mockMvc
			.perform(patch("/api/searches/" + sessionId + "/finish")
				.header("Authorization", "Bearer " + citizen2Token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));

		this.mockMvc.perform(get("/api/users/me/searches").header("Authorization", "Bearer " + citizen2Token))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.totalCompletedCount").value(0))
			.andExpect(jsonPath("$.totalDistanceM").value(0))
			.andExpect(jsonPath("$.items.length()").value(0));

		this.mockMvc.perform(get("/api/users/me/searches").header("Authorization", "Bearer " + citizen1Token))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.totalCompletedCount").value(0))
			.andExpect(jsonPath("$.items.length()").value(1))
			.andExpect(jsonPath("$.items[0].sessionId").value(sessionId))
			.andExpect(jsonPath("$.items[0].displayStatus").value("ACTIVE"));

		this.mockMvc.perform(get("/api/searches/999999").header("Authorization", "Bearer " + citizen1Token))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
	}

	@Test
	@DisplayName("0 이하 경보, 세션 번호는 로그인한 시민에게도 400 INVALID_INPUT으로 거부된다")
	void nonPositivePathIdIsBadRequest() throws Exception {
		String citizenToken = demoCitizenToken(1);

		this.mockMvc.perform(post("/api/alerts/0/searches").header("Authorization", "Bearer " + citizenToken))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));

		this.mockMvc.perform(get("/api/searches/0").header("Authorization", "Bearer " + citizenToken))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));

		this.mockMvc
			.perform(patch("/api/searches/0/finish").header("Authorization", "Bearer " + citizenToken)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
	}

	private String demoCitizenToken(int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"USER\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode node = this.jsonMapper.readTree(res.getResponse().getContentAsString());
		return node.get("accessToken").asText();
	}

}
