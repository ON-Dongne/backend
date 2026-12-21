package com.ondongne.search.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.List;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.application.SearchPurgeService.PurgeResult;
import com.ondongne.search.domain.SearchSession;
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
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-4: 경보 해제 시 쓰기/복구 차단, 원기록 파기 멱등성, 타 경보 재참여 허용, 마이 비식별 응답(alertId null)을 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-4 경보 해제 차단, 파기 및 마이 비식별 응답")
class SearchReleaseAndPurgeTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	AlertQueryService alertQueryService;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	SearchPurgeService searchPurgeService;

	@Autowired
	JdbcTemplate jdbcTemplate;

	private long activeSeedAlertId;

	private Long targetAlertId;

	private Long releasedAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		this.activeSeedAlertId = active.get(0).getId();

		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert target = Alert.issueTest(false, "서울특별시 강남구 역삼동", "역삼역 2번 출구", new BigDecimal("37.500600"),
				new BigDecimal("127.036400"), "[실종경보] 해제 파기 테스트 경보", now.minusMinutes(30), null);
		this.targetAlertId = this.alertRepository.saveAndFlush(target).getId();

		Alert released = Alert.issueTest(false, "서울특별시 서초구 서초동", "강남역 9번 출구", new BigDecimal("37.497900"),
				new BigDecimal("127.027600"), "[실종경보] 이미 해제된 테스트 경보", now.minusHours(3), null);
		released.release(now.minusHours(1));
		this.releasedAlertId = this.alertRepository.saveAndFlush(released).getId();
	}

	@AfterEach
	void tearDown() {
		this.searchSessionRepository.deleteAll();
		if (this.targetAlertId != null) {
			this.alertRepository.deleteById(this.targetAlertId);
		}
		if (this.releasedAlertId != null) {
			this.alertRepository.deleteById(this.releasedAlertId);
		}
	}

	@Test
	@DisplayName("해제된 경보는 시작 404, 기존 세션 조회/위치 전송/종료는 409 ALERT_RELEASED로 차단된다")
	void releasedAlertBlocksStartGetTracksAndFinish() throws Exception {
		String citizen = demoCitizenToken(1);

		// 이미 해제된 경보 시작 시도 -> 404 ALERT_NOT_FOUND
		this.mockMvc
			.perform(post("/api/alerts/" + this.releasedAlertId + "/searches").header("Authorization",
					"Bearer " + citizen))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));

		// 활성 상태에서 세션 시작 + 위치 2점 기록
		long sessionId = startSession(citizen, this.targetAlertId);
		sendSampleTracks(citizen, sessionId);
		assertThat(trackPointCount(sessionId)).isEqualTo(2);

		// 경보 해제 (아직 purgeByAlertId 호출 전 -> 지연 자가 정리 검증)
		releaseAlert(this.targetAlertId);

		// 단건 조회 -> 409 ALERT_RELEASED 및 track_points 자가 파기
		this.mockMvc.perform(get("/api/searches/" + sessionId).header("Authorization", "Bearer " + citizen))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));
		assertThat(trackPointCount(sessionId)).isZero();

		// 위치 전송 -> 409 ALERT_RELEASED
		this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 3, "lat": 37.500800, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T14:20:20+09:00" }
						  ]
						}
						"""))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));

		// 수색 종료 -> 409 ALERT_RELEASED
		this.mockMvc
			.perform(patch("/api/searches/" + sessionId + "/finish").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));

		// 재진입(복구) 시도 -> 404 ALERT_NOT_FOUND, /active -> 204
		this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/searches").header("Authorization",
					"Bearer " + citizen))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));

		this.mockMvc.perform(get("/api/searches/active").header("Authorization", "Bearer " + citizen))
			.andExpect(status().isNoContent());
	}

	@Test
	@DisplayName("purgeByAlertId는 track_points를 전량 삭제하고 ACTIVE/COMPLETED를 모두 PURGED로 전환하며 멱등이다")
	void purgeDeletesAllTrackPointsTransitionsSessionsAndAllowsNewSearch() throws Exception {
		String citizen1 = demoCitizenToken(1);
		String citizen2 = demoCitizenToken(2);

		// 시민1: targetAlert에서 ACTIVE (점 2개)
		long activeSessionId = startSession(citizen1, this.targetAlertId);
		sendSampleTracks(citizen1, activeSessionId);

		// 시민2: targetAlert에서 COMPLETED (점 2개)
		long completedSessionId = startSession(citizen2, this.targetAlertId);
		sendSampleTracks(citizen2, completedSessionId);
		this.mockMvc
			.perform(patch("/api/searches/" + completedSessionId + "/finish").header("Authorization",
					"Bearer " + citizen2))
			.andExpect(status().isOk());
		OffsetDateTime originalEndedAt = this.searchSessionRepository.findById(completedSessionId)
			.orElseThrow()
			.getEndedAt();

		assertThat(trackPointCount(activeSessionId)).isEqualTo(2);
		assertThat(trackPointCount(completedSessionId)).isEqualTo(2);

		// 경보 해제 후 파기 실행
		releaseAlert(this.targetAlertId);
		PurgeResult first = this.searchPurgeService.purgeByAlertId(this.targetAlertId);
		assertThat(first).isEqualTo(new PurgeResult(this.targetAlertId, 4, 1, 2));

		assertThat(trackPointCount(activeSessionId)).isZero();
		assertThat(trackPointCount(completedSessionId)).isZero();

		SearchSession purgedActive = this.searchSessionRepository.findById(activeSessionId).orElseThrow();
		assertThat(purgedActive.getStatus()).isEqualTo(SearchSessionStatus.PURGED);
		assertThat(purgedActive.getEndedAt()).isNotNull();
		assertThat(purgedActive.getPurgedAt()).isNotNull();

		SearchSession purgedCompleted = this.searchSessionRepository.findById(completedSessionId).orElseThrow();
		assertThat(purgedCompleted.getStatus()).isEqualTo(SearchSessionStatus.PURGED);
		assertThat(purgedCompleted.getEndedAt()).isEqualTo(originalEndedAt);
		assertThat(purgedCompleted.getPurgedAt()).isNotNull();

		// 두 번째 호출 멱등 반환
		PurgeResult second = this.searchPurgeService.purgeByAlertId(this.targetAlertId);
		assertThat(second).isEqualTo(new PurgeResult(this.targetAlertId, 0, 0, 0));

		// 세션 없는 경보 호출 멱등 반환
		PurgeResult empty = this.searchPurgeService.purgeByAlertId(this.releasedAlertId);
		assertThat(empty).isEqualTo(new PurgeResult(this.releasedAlertId, 0, 0, 0));

		// 시민1이 다른 활성 경보로 새 수색 시작 가능 (201 Created)
		long newActiveSessionId = startSession(citizen1, this.activeSeedAlertId);

		// 시민1 마이 조회: PURGED는 명시적 "alertId": null이며 누적 통계에 포함되고, ACTIVE는 누적 통계에서 제외된다
		MvcResult myRes = this.mockMvc
			.perform(get("/api/users/me/searches").header("Authorization", "Bearer " + citizen1))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.totalCompletedCount").value(1))
			.andExpect(jsonPath("$.totalDistanceM").value(purgedActive.getDistanceM()))
			.andReturn();
		String myBody = myRes.getResponse().getContentAsString();
		JsonNode root = this.jsonMapper.readTree(myBody);
		JsonNode items = root.get("items");
		assertThat(items).hasSize(2);

		JsonNode activeItem = findItemBySessionId(items, newActiveSessionId);
		assertThat(activeItem.get("displayStatus").asText()).isEqualTo("ACTIVE");
		assertThat(activeItem.get("alertId").asLong()).isEqualTo(this.activeSeedAlertId);
		assertThat(activeItem.has("endedAt") && activeItem.get("endedAt").isNull()).isTrue();
		assertThat(activeItem.get("durationSeconds").asLong()).isGreaterThanOrEqualTo(0);

		JsonNode purgedItem = findItemBySessionId(items, activeSessionId);
		assertThat(purgedItem.get("displayStatus").asText()).isEqualTo("PURGED");
		assertThat(purgedItem.has("alertId")).isTrue();
		assertThat(purgedItem.get("alertId").isNull()).isTrue();
		assertThat(purgedItem.get("endedAt").isNull()).isFalse();
		assertThat(purgedItem.get("distanceM").asInt()).isEqualTo(purgedActive.getDistanceM());
		assertThat(myBody).doesNotContain("37.500");
		assertThat(myBody).doesNotContain("127.036");
	}

	@Test
	@DisplayName("isReleased와 findActiveSource는 활성, 공식 해제, 미존재 경보를 구분해 조회 실패/미검출에 의한 오탐 파기를 막는다")
	void alertQueryDistinguishesReleasedFromNonReleased() {
		assertThat(this.alertQueryService.isActive(this.activeSeedAlertId)).isTrue();
		assertThat(this.alertQueryService.isReleased(this.activeSeedAlertId)).isFalse();
		assertThat(this.alertQueryService.findActiveSource(this.activeSeedAlertId)).contains(AlertSource.TEST);

		assertThat(this.alertQueryService.isActive(this.releasedAlertId)).isFalse();
		assertThat(this.alertQueryService.isReleased(this.releasedAlertId)).isTrue();
		assertThat(this.alertQueryService.findActiveSource(this.releasedAlertId)).isEmpty();

		long missingAlertId = 999_999L;
		assertThat(this.alertQueryService.isActive(missingAlertId)).isFalse();
		assertThat(this.alertQueryService.isReleased(missingAlertId)).isFalse();
		assertThat(this.alertQueryService.findActiveSource(missingAlertId)).isEmpty();
	}

	@Test
	@DisplayName("마이 조회 시 해제된 경보의 비파기 세션은 자가 정리되고 0m COMPLETED 세션도 누적 횟수에 포함된다")
	void mySearchesSelfPurgesReleasedAlertAndCountsZeroMeterCompletion() throws Exception {
		String citizen = demoCitizenToken(1);

		// 1) targetAlert에서 위치 기록 후 해제 (purgeByAlertId 직접 호출 안 함)
		long releasedSessionId = startSession(citizen, this.targetAlertId);
		sendSampleTracks(citizen, releasedSessionId);
		releaseAlert(this.targetAlertId);

		// 마이 조회 호출 시 targetAlert 세션 자가 정리 -> PURGED & 명시적 alertId: null
		MvcResult selfPurgedRes = this.mockMvc
			.perform(get("/api/users/me/searches").header("Authorization", "Bearer " + citizen))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.totalCompletedCount").value(1))
			.andExpect(jsonPath("$.totalDistanceM").value(44))
			.andExpect(jsonPath("$.items[0].sessionId").value(releasedSessionId))
			.andExpect(jsonPath("$.items[0].displayStatus").value("PURGED"))
			.andReturn();
		JsonNode selfPurgedItem = this.jsonMapper.readTree(selfPurgedRes.getResponse().getContentAsString())
			.get("items")
			.get(0);
		assertThat(selfPurgedItem.has("alertId")).isTrue();
		assertThat(selfPurgedItem.get("alertId").isNull()).isTrue();
		assertThat(trackPointCount(releasedSessionId)).isZero();
		assertThat(this.searchSessionRepository.findById(releasedSessionId).orElseThrow().getStatus())
			.isEqualTo(SearchSessionStatus.PURGED);

		// 2) 활성 경보에서 0m 종료
		long zeroSessionId = startSession(citizen, this.activeSeedAlertId);
		this.mockMvc
			.perform(patch("/api/searches/" + zeroSessionId + "/finish").header("Authorization", "Bearer " + citizen))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.distanceM").value(0));

		MvcResult res = this.mockMvc
			.perform(get("/api/users/me/searches").header("Authorization", "Bearer " + citizen))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.totalCompletedCount").value(2))
			.andExpect(jsonPath("$.totalDistanceM").value(44))
			.andReturn();
		JsonNode items = this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("items");
		JsonNode purgedItem = findItemBySessionId(items, releasedSessionId);
		assertThat(purgedItem.has("alertId")).isTrue();
		assertThat(purgedItem.get("alertId").isNull()).isTrue();
		JsonNode zeroItem = findItemBySessionId(items, zeroSessionId);
		assertThat(zeroItem.get("displayStatus").asText()).isEqualTo("COMPLETED");
		assertThat(zeroItem.get("alertId").asLong()).isEqualTo(this.activeSeedAlertId);
		assertThat(zeroItem.get("distanceM").asInt()).isZero();
	}

	private long startSession(String token, long alertId) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/alerts/" + alertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isCreated())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("sessionId").asLong();
	}

	private void sendSampleTracks(String token, long sessionId) throws Exception {
		this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 1, "lat": 37.500000, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T14:20:00+09:00" },
						    { "clientSeq": 2, "lat": 37.500400, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T14:20:10+09:00" }
						  ]
						}
						"""))
			.andExpect(status().isOk());
	}

	private void releaseAlert(long alertId) {
		Alert alert = this.alertRepository.findById(alertId).orElseThrow();
		alert.release(OffsetDateTime.now(TimeConfig.KST));
		this.alertRepository.saveAndFlush(alert);
	}

	private int trackPointCount(long sessionId) {
		Integer count = this.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM track_points WHERE session_id = ?",
				Integer.class, sessionId);
		return (count == null) ? 0 : count;
	}

	private static JsonNode findItemBySessionId(JsonNode items, long sessionId) {
		for (JsonNode item : items) {
			if (item.get("sessionId").asLong() == sessionId) {
				return item;
			}
		}
		throw new AssertionError("sessionId not found in items: " + sessionId);
	}

	private String demoCitizenToken(int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"USER\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}

}
