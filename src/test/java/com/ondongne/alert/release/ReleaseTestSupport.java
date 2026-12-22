package com.ondongne.alert.release;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.AbstractMockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 005 해제 통합 테스트 공통. 가상 경보를 만들고, 데모 로그인으로 토큰을 받고, 해제 API를 부른다. 값은 모두 가상이다.
 */
@AutoConfigureMockMvc
abstract class ReleaseTestSupport extends PostgresTestBase {

	/** 가상 목격 지점. 공개 목록 반경 조회의 중심으로도 쓴다. */
	static final double LAT = 37.5665;

	static final double LNG = 126.9780;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	JdbcTemplate jdbc;

	private AlertCleanup cleanup;

	private long lastIncidentId;

	private long lastReportId;

	@BeforeEach
	void rememberState() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastIncidentId = this.jdbc.queryForObject("SELECT coalesce(max(incident_id), 0) FROM incidents",
				Long.class);
		this.lastReportId = this.jdbc.queryForObject("SELECT coalesce(max(report_id), 0) FROM reports", Long.class);
	}

	@AfterEach
	void restoreState() {
		this.jdbc.update("DELETE FROM reports WHERE report_id > ?", this.lastReportId);
		this.jdbc.update("UPDATE alerts SET incident_id = NULL WHERE incident_id > ?", this.lastIncidentId);
		this.jdbc.update("DELETE FROM incidents WHERE incident_id > ?", this.lastIncidentId);
		this.cleanup.restore();
	}

	/** 공개된 진행 중 수집 경보 하나와 실종자 행. 좌표는 가상 목격 지점이다. */
	long insertPublicAlert(String source, String key) {
		Timestamp now = Timestamp.from(Instant.now());
		Timestamp expires = Timestamp.from(Instant.now().plus(6, ChronoUnit.DAYS));
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, msg_sn, safe182_id, visibility, coord_precision, miss_count,
				                    last_seen_in_source_at, expires_at)
				VALUES (?, FALSE, 'ACTIVE', '서울특별시 가상구', '가상동 1', ?, ?, ?, ?, ?, ?, 'PUBLIC', 'EXACT', 0, ?, ?)
				RETURNING alert_id
				""", Long.class, source, LAT, LNG, "[가상] " + key + " 원문", now,
				source.equals("DISASTER_SMS") ? key : null, source.equals("SAFE182") ? key : null, now, expires);
		this.jdbc.update("INSERT INTO missing_persons (alert_id, name_masked, gender, age) VALUES (?, '가○○', 'M', 79)",
				alertId);
		return alertId;
	}

	/** 두 경보를 같은 사건으로 묶는다. */
	long link(long first, long second) {
		long incidentId = this.jdbc.queryForObject(
				"INSERT INTO incidents (linked_by, created_at) VALUES ('AUTO', now()) RETURNING incident_id", Long.class);
		this.jdbc.update("UPDATE alerts SET incident_id = ? WHERE alert_id IN (?, ?)", incidentId, first, second);
		return incidentId;
	}

	String alertStatus(long alertId) {
		return this.jdbc.queryForObject("SELECT status FROM alerts WHERE alert_id = ?", String.class, alertId);
	}

	ResultActions release(long alertId, String reason, String token) throws Exception {
		return this.mockMvc.perform(withToken(post("/api/admin/alerts/" + alertId + "/release"), token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"reason\":\"" + reason + "\"}"));
	}

	JsonNode releaseOk(long alertId, String reason, String token) throws Exception {
		String body = release(alertId, reason, token).andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return this.jsonMapper.readTree(body);
	}

	static AbstractMockHttpServletRequestBuilder<?> withToken(AbstractMockHttpServletRequestBuilder<?> request,
			String token) {
		return (token == null) ? request : request.header(HttpHeaders.AUTHORIZATION, "Bearer " + token);
	}

	String login(String role) throws Exception {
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
