package com.ondongne.search;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.domain.Geohash;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.TrackEvaluator;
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
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-6 및 C8 3단계 벤치마크(10/50/200명): TEST 전용 합성 참여자 경로 투입, 실제 경보 거부, REAL 보존 삭제,
 * 비식별 소요 시간 측정을 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-6 합성 참여자 경로 TEST 전용 및 C8 3단계 성능 측정")
class SyntheticTrackIntegrationTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@MockitoSpyBean
	AlertQueryService alertQueryService;

	@MockitoSpyBean
	RoadStore roads;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	SearchPurgeService searchPurgeService;

	@Autowired
	SearchDensityPurgeService searchDensityPurgeService;

	@Autowired
	JdbcTemplate jdbcTemplate;

	private Long testAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert alert = Alert.issueTest(false, "서울특별시 강남구 역삼동", "역삼역 2번 출구", new BigDecimal("37.500600"),
				new BigDecimal("127.036400"), "[실종경보] 합성 경로 테스트 경보", now.minusMinutes(30), null);
		this.testAlertId = this.alertRepository.saveAndFlush(alert).getId();
	}

	@AfterEach
	void tearDown() {
		reset(this.alertQueryService);
		if (this.testAlertId != null) {
			this.searchDensityPurgeService.purgeByAlertId(this.testAlertId);
			this.searchPurgeService.purgeByAlertId(this.testAlertId);
			this.searchSessionRepository.deleteAll();
			this.alertRepository.deleteById(this.testAlertId);
		}
	}

	@Test
	@DisplayName("T-6: 비관리자 거부, 실제 경보 409 거부, TEST 투입 시 level 3 재현 및 삭제 시 REAL 보존")
	void syntheticTracksAreAdminOnlyAndTestOnlyAndPreserveRealData() throws Exception {
		String citizen = demoToken("USER", 1);
		String admin = demoToken("ADMIN", 1);

		// 비로그인 401, 시민 403
		this.mockMvc
			.perform(post("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"participantCount\":10}"))
			.andExpect(status().isUnauthorized());
		this.mockMvc.perform(delete("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks"))
			.andExpect(status().isUnauthorized());
		this.mockMvc
			.perform(post("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"participantCount\":10}"))
			.andExpect(status().isForbidden());
		this.mockMvc
			.perform(delete("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isForbidden());

		// 실제 경보(TEST가 아닌 출처) 거부 -> 409 SYNTHETIC_NOT_ALLOWED_FOR_REAL_ALERT, 생성 0건
		AlertSource nonTestSource = mock(AlertSource.class);
		doReturn(Optional.of(nonTestSource)).when(this.alertQueryService).findActiveSource(this.testAlertId);
		this.mockMvc
			.perform(post("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"participantCount\":10}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SYNTHETIC_NOT_ALLOWED_FOR_REAL_ALERT"));
		assertThat(syntheticSessionCount(this.testAlertId)).isZero();
		reset(this.alertQueryService);

		// 실제 시민 1명의 이동 기록 먼저 적재. 시작과 끝은 가려지고 가운데 칸 하나만 공개된다
		double realLat = 37.500600;
		double realLng = 127.036400;
		String realHash = Geohash.encode8(realLat, realLng);
		MvcResult startRes = this.mockMvc
			.perform(post("/api/alerts/" + this.testAlertId + "/searches")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated())
			.andReturn();
		long sessionId = this.jsonMapper.readTree(startRes.getResponse().getContentAsString())
			.get("sessionId")
			.asLong();
		this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 1, "lat": 37.499900, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:59:00+09:00" },
						    { "clientSeq": 2, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T16:00:00+09:00" },
						    { "clientSeq": 3, "lat": 37.501300, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T16:01:00+09:00" }
						  ]
						}
						"""))
			.andExpect(status().isOk());
		this.mockMvc
			.perform(patch("/api/searches/" + sessionId + "/finish").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isOk());

		// TEST 경보에 합성 참여자 12명 투입 -> REAL/SYNTHETIC 분리 저장 및 level 3 셀 생성
		MvcResult injectRes = this.mockMvc
			.perform(post("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "participantCount": 12,
						  "pointsPerParticipant": 60,
						  "centerLat": 37.5006,
						  "centerLng": 127.0364,
						  "radiusM": 300,
						  "seed": 42
						}
						"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.participantCount").value(12))
			.andExpect(jsonPath("$.pointsInserted").value(720))
			.andReturn();
		String injectRaw = injectRes.getResponse().getContentAsString();
		assertThat(injectRaw).doesNotContain("37.500");
		assertThat(injectRaw).doesNotContain("127.036");

		assertThat(visitCountBySource(this.testAlertId, "REAL")).isEqualTo(1);
		assertThat(visitCountBySource(this.testAlertId, "SYNTHETIC")).isGreaterThan(0);

		JsonNode densityBeforeDelete = this.jsonMapper.readTree(
				this.mockMvc.perform(get("/api/alerts/" + this.testAlertId + "/density"))
					.andExpect(status().isOk())
					.andReturn()
					.getResponse()
					.getContentAsString());
		boolean hasLevel3 = densityBeforeDelete.get("cells")
			.valueStream()
			.anyMatch((cell) -> cell.get("level").asInt() == 3);
		assertThat(hasLevel3).isTrue();

		// 합성 경로 삭제 -> SYNTHETIC 0건, REAL 1건 및 실제 셀 그대로 보존
		this.mockMvc
			.perform(delete("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + admin))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.deletedSyntheticSessions").value(12))
			.andExpect(jsonPath("$.deletedSyntheticPoints").value(720));

		assertThat(syntheticSessionCount(this.testAlertId)).isZero();
		assertThat(visitCountBySource(this.testAlertId, "SYNTHETIC")).isZero();
		assertThat(visitCountBySource(this.testAlertId, "REAL")).isEqualTo(1);

		JsonNode densityAfterDelete = this.jsonMapper.readTree(
				this.mockMvc.perform(get("/api/alerts/" + this.testAlertId + "/density"))
					.andExpect(status().isOk())
					.andReturn()
					.getResponse()
					.getContentAsString());
		assertThat(densityAfterDelete.get("cells")).hasSize(1);
		assertThat(densityAfterDelete.get("cells").get(0).get("cellHash").asText()).isEqualTo(realHash);
		assertThat(densityAfterDelete.get("cells").get(0).get("participantCount").asInt()).isEqualTo(1);
	}

	@Test
	@DisplayName("10명을 위치 60개로 넣으면 골목길에 세 단계가 모두 나오고, 지우면 길 집계도 사라진다")
	void tenWalkersShowEveryLevelOnTheRoads() throws Exception {
		String admin = demoToken("ADMIN", 1);
		// 기본값이 60개다
		inject(admin, "{\"participantCount\":10}").andExpect(jsonPath("$.pointsInserted").value(600));

		JsonNode roadsNode = density().get("roads");
		assertThat(roadsNode.get("lines").valueStream().map((line) -> line.get("level").asInt()).toList())
			.contains(1, 2, 3);

		this.mockMvc
			.perform(delete("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks").header("Authorization",
					"Bearer " + admin))
			.andExpect(status().isOk());
		assertThat(density().get("roads").get("lines")).isEmpty();
	}

	@Test
	@DisplayName("같은 seed면 같은 경로고, 마지막 위치의 시각은 넣은 시각을 넘지 않는다")
	void sameSeedGivesTheSameRoutes() throws Exception {
		String admin = demoToken("ADMIN", 1);
		String body = "{\"participantCount\":7,\"pointsPerParticipant\":200,\"seed\":%d}";
		inject(admin, body.formatted(7)).andExpect(jsonPath("$.pointsInserted").value(1400));
		List<String> first = syntheticRoute();
		assertThat(this.jdbcTemplate.queryForObject("""
				SELECT COUNT(*) FROM synthetic_track_points p JOIN synthetic_sessions s USING (synthetic_session_id)
				WHERE s.alert_id = ? AND p.recorded_at > s.created_at
				""", Integer.class, this.testAlertId)).isZero();

		this.searchDensityPurgeService.purgeByAlertId(this.testAlertId);
		inject(admin, body.formatted(7));
		assertThat(syntheticRoute()).isEqualTo(first);

		this.searchDensityPurgeService.purgeByAlertId(this.testAlertId);
		inject(admin, body.formatted(8));
		assertThat(syntheticRoute()).isNotEqualTo(first);
	}

	@Test
	@DisplayName("중심을 안 보내면 경보의 마지막 목격 지점 둘레를 걷는다")
	void walksAroundTheLastSeenPointByDefault() throws Exception {
		this.jdbcTemplate.update("UPDATE alerts SET last_seen_lat = 37.498, last_seen_lng = 127.039 WHERE alert_id = ?",
				this.testAlertId);
		inject(demoToken("ADMIN", 1), "{\"participantCount\":9,\"radiusM\":200}");

		assertThat(syntheticPoints()).hasSize(540)
			.allMatch((p) -> TrackEvaluator.haversineMeters(p[0], p[1], 37.498, 127.039) < 230);
	}

	@Test
	@DisplayName("길 자료가 없으면 004처럼 중심에서 곧게 뻗어 나간다")
	void withoutRoadDataWalksStraightFromTheCenter() throws Exception {
		doReturn(Optional.empty()).when(this.roads).version();
		doReturn(false).when(this.roads).covers(anyDouble(), anyDouble());
		inject(demoToken("ADMIN", 1), "{\"participantCount\":10,\"pointsPerParticipant\":60}");

		List<double[]> points = syntheticPoints();
		assertThat(points).hasSize(600);
		for (int walker = 0; walker < 10; walker++) {
			double[] start = points.get(walker * 60);
			assertThat(TrackEvaluator.haversineMeters(start[0], start[1], 37.5006, 127.0364)).isLessThan(20);
		}
		JsonNode density = density();
		assertThat(density.get("cells")).isNotEmpty();
		assertThat(density.get("roads").isNull()).isTrue();
	}

	private ResultActions inject(String admin, String body) throws Exception {
		return this.mockMvc
			.perform(post("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
			.andExpect(status().isCreated());
	}

	private JsonNode density() throws Exception {
		return this.jsonMapper.readTree(this.mockMvc.perform(get("/api/alerts/" + this.testAlertId + "/density"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString());
	}

	private List<String> syntheticRoute() {
		return syntheticPoints().stream().map(Arrays::toString).toList();
	}

	private List<double[]> syntheticPoints() {
		return this.jdbcTemplate.query("""
				SELECT p.lat, p.lng
				FROM synthetic_track_points p JOIN synthetic_sessions s USING (synthetic_session_id)
				WHERE s.alert_id = ?
				ORDER BY s.participant_no, p.seq
				""", (rs, rowNum) -> new double[] { rs.getDouble(1), rs.getDouble(2) }, this.testAlertId);
	}

	@Test
	@DisplayName("C8 벤치마크: 10, 50, 200명 합성 참여자 밀집도 갱신 시간을 비식별 수치로 측정한다")
	void benchmarkThreeTiers10And50And200() throws Exception {
		String admin = demoToken("ADMIN", 1);
		int[] tiers = { 10, 50, 200 };
		System.out.println("=== C8 SYNTHETIC DENSITY BENCHMARK (non-identifying) ===");
		for (int count : tiers) {
			this.mockMvc
				.perform(delete("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
					.header("Authorization", "Bearer " + admin))
				.andExpect(status().isOk());

			MvcResult res = this.mockMvc
				.perform(post("/api/admin/alerts/" + this.testAlertId + "/synthetic-tracks")
					.header("Authorization", "Bearer " + admin)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
							{
							  "participantCount": %d,
							  "pointsPerParticipant": 20,
							  "radiusM": 300,
							  "seed": 42
							}
							""".formatted(count)))
				.andExpect(status().isCreated())
				.andReturn();
			JsonNode body = this.jsonMapper.readTree(res.getResponse().getContentAsString());
			int participantCount = body.get("participantCount").asInt();
			int pointsInserted = body.get("pointsInserted").asInt();
			int cellsUpdated = body.get("cellsUpdated").asInt();
			long elapsedMs = body.get("elapsedMs").asLong();

			assertThat(participantCount).isEqualTo(count);
			assertThat(pointsInserted).isEqualTo(count * 20);
			assertThat(cellsUpdated).isGreaterThan(0);
			assertThat(elapsedMs).isGreaterThanOrEqualTo(0L);

			System.out.printf("tier=%d participantCount=%d pointsInserted=%d cellsUpdated=%d elapsedMs=%d%n", count,
					participantCount, pointsInserted, cellsUpdated, elapsedMs);
		}
		System.out.println("=========================================================");
	}

	private int syntheticSessionCount(long alertId) {
		Integer count = this.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM synthetic_sessions WHERE alert_id = ?",
				Integer.class, alertId);
		return (count == null) ? 0 : count;
	}

	private int visitCountBySource(long alertId, String sourceType) {
		Integer count = this.jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM density_cell_visits WHERE alert_id = ? AND source_type = ?", Integer.class,
				alertId, sourceType);
		return (count == null) ? 0 : count;
	}

	private String demoToken(String role, int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}

}
