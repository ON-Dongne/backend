package com.ondongne.alert.api;

import java.nio.charset.StandardCharsets;

import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-1: 관리자만 모의 경보를 발령하고 시드 경보를 다시 만들 수 있다(FR-003, FR-006a). 거부된 요청은 경보를 만들지 않는다.
 * 토큰은 002 base의 시험용 로그인으로 받고, 언어 모델은 {@code FakeAppearanceExtractor}가 대신한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-1 관리자만 모의 발령·시드 다시 만들기")
class AdminAlertAuthorizationTest extends PostgresTestBase {

	private static final String ISSUE = "/api/admin/alerts/mock";

	private static final String SEED = "/api/admin/alerts/mock/seed";

	private static final String BODY = """
			{
			  "lastSeenLat": 37.566, "lastSeenLng": 126.978, "lastSeenAddr": "가상공원 정문",
			  "rawMessage": "[실종경보] 가상 원문. 170cm, 마른 체형, 빨간 후드티, 검정 운동화.",
			  "missingAt": "2026-01-02T13:30:00+09:00",
			  "missingPerson": { "nameMasked": "가○○", "gender": "M", "age": 70 }
			}
			""";

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	JdbcTemplate jdbc;

	private AlertCleanup cleanup;

	@BeforeEach
	void releaseActiveAlerts() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		// 시드 다시 만들기는 진행 중인 시드가 없어야 201이다
		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = now() WHERE status = 'ACTIVE'");
	}

	@AfterEach
	void restoreAlerts() {
		this.cleanup.restore();
	}

	@Test
	@DisplayName("관리자는 모의 경보를 발령한다: 201, TEST 표시, 발령자 기록")
	void adminIssuesMockAlert() throws Exception {
		long before = countAlerts();

		String response = this.mockMvc.perform(withToken(issueRequest(), login("ADMIN")))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.alertId").isNumber())
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.isTest").value(true))
			.andExpect(jsonPath("$.extractStatus").value("PENDING"))
			.andReturn()
			.getResponse()
			.getContentAsString();

		assertThat(countAlerts()).isEqualTo(before + 1);
		long alertId = this.jsonMapper.readTree(response).get("alertId").longValue();
		assertThat(this.jdbc.queryForMap("SELECT source, is_seed FROM alerts WHERE alert_id = ?", alertId))
			.containsEntry("source", "TEST")
			.containsEntry("is_seed", false);
		assertThat(this.jdbc.queryForObject("""
				SELECT u.role FROM alerts a JOIN users u ON u.user_id = a.issued_by WHERE a.alert_id = ?
				""", String.class, alertId)).isEqualTo("ADMIN");
	}

	@Test
	@DisplayName("관리자는 시드 경보를 다시 만든다: 201, 이미 진행 중이면 409")
	void adminRecreatesSeed() throws Exception {
		long before = countAlerts();
		String token = login("ADMIN");

		this.mockMvc.perform(withToken(post(SEED), token))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.isTest").value(true))
			.andExpect(jsonPath("$.extractStatus").value("SUCCESS"));
		assertThat(countAlerts()).isEqualTo(before + 1);

		this.mockMvc.perform(withToken(post(SEED), token))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SEED_ALREADY_ACTIVE"));
		assertThat(countAlerts()).isEqualTo(before + 1);
	}

	@ParameterizedTest
	@ValueSource(strings = { ISSUE, SEED })
	@DisplayName("일반 사용자는 403이고 경보가 생기지 않는다")
	void citizenIsForbidden(String url) throws Exception {
		long before = countAlerts();
		this.mockMvc.perform(withToken(request(url), login("USER")))
			.andExpect(status().isForbidden())
			.andExpect(jsonPath("$.code").value("FORBIDDEN"));
		assertThat(countAlerts()).isEqualTo(before);
	}

	@ParameterizedTest
	@ValueSource(strings = { ISSUE, SEED })
	@DisplayName("비로그인은 401이고 경보가 생기지 않는다")
	void anonymousIsUnauthorized(String url) throws Exception {
		long before = countAlerts();
		this.mockMvc.perform(request(url))
			.andExpect(status().isUnauthorized())
			.andExpect(jsonPath("$.code").value("UNAUTHORIZED"));
		assertThat(countAlerts()).isEqualTo(before);
	}

	private static AbstractMockHttpServletRequestBuilder<?> request(String url) {
		return url.equals(SEED) ? post(SEED) : issueRequest();
	}

	private static AbstractMockHttpServletRequestBuilder<?> issueRequest() {
		return multipart(ISSUE).file(new MockMultipartFile("data", "", MediaType.APPLICATION_JSON_VALUE,
				BODY.getBytes(StandardCharsets.UTF_8)));
	}

	private static AbstractMockHttpServletRequestBuilder<?> withToken(AbstractMockHttpServletRequestBuilder<?> request,
			String token) {
		return request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
	}

	private String login(String role) throws Exception {
		String response = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\"}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return this.jsonMapper.readTree(response).get("accessToken").asString();
	}

	private long countAlerts() {
		return this.jdbc.queryForObject("SELECT count(*) FROM alerts", Long.class);
	}

}
