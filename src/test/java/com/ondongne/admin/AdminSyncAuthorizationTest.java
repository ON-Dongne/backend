package com.ondongne.admin;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-8 (US4): 관제 API 5개(contracts/admin-sync.md 1~5절)는 비로그인 {@code 401}, 일반 사용자 {@code 403}, 관리자
 * {@code 200}/{@code 201}/{@code 204}다(FR-026, SC-008). 관리자 응답은 {@code no-store}이고, 검증 대기 경보만 원문을 준다.
 * 값은 모두 가상이다.
 */
@AutoConfigureMockMvc
@DisplayName("T-8 관제 API 권한")
class AdminSyncAuthorizationTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	JdbcTemplate jdbc;

	private AlertCleanup cleanup;

	private long lastIncidentId;

	private long pendingSms;

	private long publicSafe182;

	private long hiddenSafe182;

	@BeforeEach
	void setUp() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastIncidentId = this.jdbc.queryForObject("SELECT coalesce(max(incident_id), 0) FROM incidents",
				Long.class);
		this.pendingSms = insertCollected("DISASTER_SMS", "M8001", "PENDING_REVIEW", 0);
		this.publicSafe182 = insertCollected("SAFE182", "S8001", "PUBLIC", 0);
		this.hiddenSafe182 = insertCollected("SAFE182", "S8002", "HIDDEN_MISSING", 2);
	}

	@AfterEach
	void restore() {
		this.jdbc.update("UPDATE alerts SET incident_id = NULL WHERE incident_id > ?", this.lastIncidentId);
		this.jdbc.update("DELETE FROM incidents WHERE incident_id > ?", this.lastIncidentId);
		this.cleanup.restore();
		this.jdbc.update("""
				UPDATE source_states SET verified = FALSE, verified_at = NULL, verified_by = NULL,
				       unverified_reason = 'NO_DATA_YET', last_call_at = NULL, last_result = NULL,
				       last_success_at = NULL, consecutive_failures = 0
				""");
	}

	@Test
	@DisplayName("비로그인 401, 일반 사용자 403")
	void citizensAreRejected() throws Exception {
		String user = login("USER");
		for (AbstractMockHttpServletRequestBuilder<?> request : requests(this.publicSafe182, this.pendingSms, 1L)) {
			this.mockMvc.perform(request).andExpect(status().isUnauthorized());
		}
		for (AbstractMockHttpServletRequestBuilder<?> request : requests(this.publicSafe182, this.pendingSms, 1L)) {
			this.mockMvc.perform(withToken(request, user)).andExpect(status().isForbidden());
		}
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM incidents WHERE incident_id > ?", Integer.class,
				this.lastIncidentId))
			.isZero();
	}

	@Test
	@DisplayName("관리자 대시보드는 경보 수와 출처별 상태·health를 no-store로 준다")
	void adminDashboard() throws Exception {
		this.mockMvc.perform(withToken(get("/api/admin/dashboard"), login("ADMIN")))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.activeAlerts.pendingReview").value(1))
			.andExpect(jsonPath("$.activeAlerts.hidden").value(1))
			.andExpect(jsonPath("$.activeAlerts.public").isNumber())
			.andExpect(jsonPath("$.activeAlerts.test").isNumber())
			.andExpect(jsonPath("$.sources.length()").value(2))
			.andExpect(jsonPath("$.sources[*].source", hasItem("DISASTER_SMS")))
			.andExpect(jsonPath("$.sources[*].source", hasItem("SAFE182")))
			.andExpect(jsonPath("$.sources[0].health").isNotEmpty())
			.andExpect(jsonPath("$.updatedAt").isNotEmpty());
	}

	@Test
	@DisplayName("관제 경보 목록은 진행 중 경보 전부이고, visibility로 거르며, 원문은 검증 대기 경보에만 준다")
	void adminAlertList() throws Exception {
		String admin = login("ADMIN");
		this.mockMvc.perform(withToken(get("/api/admin/alerts"), admin))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$[*].alertId", hasItem((int) this.pendingSms)))
			.andExpect(jsonPath("$[*].alertId", hasItem((int) this.publicSafe182)))
			.andExpect(jsonPath("$[*].alertId", hasItem((int) this.hiddenSafe182)))
			.andExpect(jsonPath("$[?(@.alertId == " + this.pendingSms + ")].rawMessage").value("[가상] M8001 원문"))
			.andExpect(jsonPath("$[?(@.alertId == " + this.publicSafe182 + ")].rawMessage").isEmpty())
			.andExpect(jsonPath("$[?(@.alertId == " + this.hiddenSafe182 + ")].missCount").value(2));

		this.mockMvc.perform(withToken(get("/api/admin/alerts").param("visibility", "HIDDEN_MISSING"), admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", hasItem((int) this.hiddenSafe182)))
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) this.publicSafe182))));

		this.mockMvc.perform(withToken(get("/api/admin/alerts").param("visibility", "WHATEVER"), admin))
			.andExpect(status().isBadRequest());
	}

	@Test
	@DisplayName("관리자는 변환 확인 200, 사건 연결 201, 연결 풀기 204")
	void adminWriteApis() throws Exception {
		String admin = login("ADMIN");
		this.mockMvc
			.perform(withToken(post("/api/admin/sync/sources/DISASTER_SMS/verify"), admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertId\":" + this.pendingSms + ",\"result\":\"CORRECT\"}"))
			.andExpect(status().isOk());

		String created = this.mockMvc
			.perform(withToken(post("/api/admin/incidents"), admin).contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertIds\":[" + this.publicSafe182 + "," + this.pendingSms + "]}"))
			.andExpect(status().isCreated())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andReturn()
			.getResponse()
			.getContentAsString();
		long incidentId = this.jsonMapper.readTree(created).get("incidentId").asLong();
		assertThat(incidentOf(this.pendingSms)).isEqualTo(incidentId);

		this.mockMvc
			.perform(withToken(post("/api/admin/incidents"), admin).contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertIds\":[" + this.hiddenSafe182 + "," + this.pendingSms + "]}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALREADY_LINKED"));

		this.mockMvc.perform(withToken(delete("/api/admin/incidents/" + incidentId), admin))
			.andExpect(status().isNoContent());
		assertThat(incidentOf(this.pendingSms)).isNull();
		assertThat(incidentOf(this.publicSafe182)).isNull();

		this.mockMvc.perform(withToken(delete("/api/admin/incidents/" + incidentId), admin))
			.andExpect(status().isNotFound());
	}

	@Test
	@DisplayName("같은 출처·TEST·두 개가 아닌 연결 요청은 400 INVALID_LINK")
	void invalidLinks() throws Exception {
		String admin = login("ADMIN");
		Long testId = this.jdbc.queryForObject(
				"SELECT min(alert_id) FROM alerts WHERE source = 'TEST' AND status = 'ACTIVE'", Long.class);
		List<String> bodies = new ArrayList<>(List.of(
				"{\"alertIds\":[" + this.publicSafe182 + "," + this.hiddenSafe182 + "]}",
				"{\"alertIds\":[" + this.publicSafe182 + "]}", "{\"alertIds\":[]}", "{}"));
		if (testId != null) {
			bodies.add("{\"alertIds\":[" + this.publicSafe182 + "," + testId + "]}");
		}
		for (String body : bodies) {
			this.mockMvc
				.perform(withToken(post("/api/admin/incidents"), admin).contentType(MediaType.APPLICATION_JSON)
					.content(body))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.code").value("INVALID_LINK"));
		}
	}

	private List<AbstractMockHttpServletRequestBuilder<?>> requests(long safe182, long sms, long incidentId) {
		return List.of(get("/api/admin/dashboard"), get("/api/admin/alerts"),
				post("/api/admin/sync/sources/DISASTER_SMS/verify").contentType(MediaType.APPLICATION_JSON)
					.content("{\"alertId\":" + sms + ",\"result\":\"CORRECT\"}"),
				post("/api/admin/incidents").contentType(MediaType.APPLICATION_JSON)
					.content("{\"alertIds\":[" + safe182 + "," + sms + "]}"),
				delete("/api/admin/incidents/" + incidentId));
	}

	private long insertCollected(String source, String key, String visibility, int missCount) {
		Timestamp now = Timestamp.from(Instant.now());
		Timestamp expires = Timestamp.from(Instant.now().plus(6, ChronoUnit.DAYS));
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, status, region_name, raw_message, issued_at, msg_sn, safe182_id,
				                    visibility, coord_precision, miss_count, last_seen_in_source_at, expires_at)
				VALUES (?, FALSE, 'ACTIVE', '서울특별시 가상구', ?, ?, ?, ?, ?, 'NONE', ?, ?, ?)
				RETURNING alert_id
				""", Long.class, source, "[가상] " + key + " 원문", now, source.equals("DISASTER_SMS") ? key : null,
				source.equals("SAFE182") ? key : null, visibility, missCount, now, expires);
		this.jdbc.update("INSERT INTO missing_persons (alert_id, name_masked, gender, age) VALUES (?, '가○○', 'M', 79)",
				alertId);
		return alertId;
	}

	private Long incidentOf(long alertId) {
		return this.jdbc.queryForObject("SELECT incident_id FROM alerts WHERE alert_id = ?", Long.class, alertId);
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

}
