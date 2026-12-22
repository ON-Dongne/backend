package com.ondongne.search.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 003 T039: 수색 시작은 {@code isJoinable}로 판정한다 (003 contracts/alerts-delta.md 3절). 검증 전 경보는 없는 경보와 같은
 * {@code 404 ALERT_NOT_FOUND}, 숨긴 경보는 {@code 409 ALERT_NOT_JOINABLE}이고 새 세션을 만들지 않는다. 이미 그 경보를 수색
 * 중이면 숨긴 뒤에도 이어하기와 진행 중 조회가 그대로 된다(FR-018a).
 */
@AutoConfigureMockMvc
@DisplayName("003 T039 수색 시작의 공개·숨김 판정")
class SearchJoinableRuleTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	JdbcTemplate jdbc;

	private Long alertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert alert = Alert.issueTest(false, "서울특별시 가상구", "가상역 1번 출구", new BigDecimal("37.500000"),
				new BigDecimal("127.000000"), "[실종경보] 공개 판정 테스트 경보", now, null);
		this.alertId = this.alertRepository.saveAndFlush(alert).getId();
		// TEST 경보는 늘 공개라(ck_alerts_test_public) 수집 경보로 바꿔 둔다. 값은 모두 가상이다
		this.jdbc.update("UPDATE alerts SET source = 'DISASTER_SMS', msg_sn = ? WHERE alert_id = ?",
				"T039-" + this.alertId, this.alertId);
	}

	@AfterEach
	void tearDown() {
		this.searchSessionRepository.deleteAll();
		if (this.alertId != null) {
			this.alertRepository.deleteById(this.alertId);
		}
	}

	@Test
	@DisplayName("검증 전 경보의 수색 시작은 없는 경보와 같은 404이고 세션이 생기지 않는다")
	void pendingReviewLooksLikeMissingAlert() throws Exception {
		JsonNode auth = demoCitizen(1);
		visibility("PENDING_REVIEW");

		String pending = start(auth).andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		String missing = this.mockMvc
			.perform(post("/api/alerts/999999/searches").header("Authorization", bearer(auth)))
			.andExpect(status().isNotFound())
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(this.jsonMapper.readTree(pending).get("message"))
			.isEqualTo(this.jsonMapper.readTree(missing).get("message"));
		assertThat(this.searchSessionRepository.count()).isZero();
	}

	@Test
	@DisplayName("숨긴 경보의 새 수색 시작은 409 ALERT_NOT_JOINABLE이고 세션이 생기지 않는다")
	void hiddenAlertRefusesNewSearch() throws Exception {
		JsonNode auth = demoCitizen(1);
		for (String hidden : new String[] { "HIDDEN_MISSING", "HIDDEN_EXPIRED" }) {
			visibility(hidden);
			start(auth).andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALERT_NOT_JOINABLE"))
				.andExpect(jsonPath("$.message").value("현재 새 참여를 받지 않는 경보입니다."));
		}
		assertThat(this.searchSessionRepository.count()).isZero();
	}

	@Test
	@DisplayName("공개일 때 시작한 수색은 경보를 숨긴 뒤에도 이어하기와 진행 중 조회가 된다")
	void existingSearchContinuesAfterHiding() throws Exception {
		JsonNode auth = demoCitizen(1);
		long userId = auth.get("user").get("userId").asLong();
		MvcResult first = start(auth).andExpect(status().isCreated()).andReturn();
		long sessionId = this.jsonMapper.readTree(first.getResponse().getContentAsString()).get("sessionId").asLong();

		visibility("HIDDEN_MISSING");

		start(auth).andExpect(status().isOk())
			.andExpect(jsonPath("$.sessionId").value(sessionId))
			.andExpect(jsonPath("$.resumed").value(true));
		this.mockMvc.perform(get("/api/searches/active").header("Authorization", bearer(auth)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.sessionId").value(sessionId));
		assertThat(this.searchSessionRepository.findByUserIdAndStatus(userId, SearchSessionStatus.ACTIVE)).isPresent();

		// 다른 사용자는 숨긴 경보에 새로 참여하지 못한다
		start(demoCitizen(2)).andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_JOINABLE"));
	}

	private org.springframework.test.web.servlet.ResultActions start(JsonNode auth) throws Exception {
		return this.mockMvc.perform(post("/api/alerts/" + this.alertId + "/searches").header("Authorization", bearer(auth)));
	}

	private void visibility(String value) {
		this.jdbc.update("UPDATE alerts SET visibility = ? WHERE alert_id = ?", value, this.alertId);
	}

	private static String bearer(JsonNode auth) {
		return "Bearer " + auth.get("accessToken").asText();
	}

	private JsonNode demoCitizen(int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"USER\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString());
	}

}
