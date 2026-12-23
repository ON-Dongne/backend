package com.ondongne.search;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.auth.application.JwtTokenService;
import com.ondongne.auth.domain.AuthProvider;
import com.ondongne.auth.domain.User;
import com.ondongne.auth.domain.UserRole;
import com.ondongne.auth.infra.UserRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.application.DensityRefreshService;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.domain.Geohash;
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
 * T-1, T-2, T-3, T-8: 중복 구간 1인 집계, 제외 지점/단절 직선 미반영, 공개 밀집도 비식별, 진행 중 실시간 추적 방지 보호 장치를 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-1~T-3, T-8 발길 밀집도 집계, 비식별 및 보호 장치 검증")
class DensityRefreshIntegrationTest extends PostgresTestBase {

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	SearchPurgeService searchPurgeService;

	@Autowired
	SearchDensityPurgeService searchDensityPurgeService;

	@Autowired
	DensityRefreshService densityRefreshService;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@Autowired
	UserRepository userRepository;

	@Autowired
	JwtTokenService jwtTokenService;

	private Long targetAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert target = Alert.issueTest(false, "서울특별시 강남구 역삼동", "역삼역 2번 출구", new BigDecimal("37.500600"),
				new BigDecimal("127.036400"), "[실종경보] 밀집도 테스트 경보", now.minusMinutes(30), null);
		this.targetAlertId = this.alertRepository.saveAndFlush(target).getId();
	}

	@AfterEach
	void tearDown() {
		if (this.targetAlertId != null) {
			this.searchDensityPurgeService.purgeByAlertId(this.targetAlertId);
			this.searchPurgeService.purgeByAlertId(this.targetAlertId);
			this.searchSessionRepository.deleteAll();
			this.alertRepository.deleteById(this.targetAlertId);
		}
	}

	@Test
	@DisplayName("T-1: 한 참여자가 같은 셀을 반복 방문해도 1명으로 집계되고 3명 level 2, 5명 level 3으로 올라간다")
	void duplicateVisitsCountOnceAndLevelsMatchDistinctParticipants() throws Exception {
		double lat = 37.500600;
		double lng = 127.036400;
		String expectedHash = Geohash.encode8(lat, lng);

		// 시민 1이 같은 셀을 4번 왕복
		String c1 = demoCitizenToken(1);
		long s1 = startSession(c1, this.targetAlertId);
		sendTracks(c1, s1, """
				{
				  "points": [
				    { "clientSeq": 1, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:00:00+09:00" },
				    { "clientSeq": 2, "lat": 37.500602, "lng": 127.036402, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:00:10+09:00" },
				    { "clientSeq": 3, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:00:20+09:00" },
				    { "clientSeq": 4, "lat": 37.500601, "lng": 127.036401, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:00:30+09:00" }
				  ]
				}
				""");
		finishSession(c1, s1);

		JsonNode cellAfter1 = findCell(getDensityPublic(this.targetAlertId), expectedHash);
		assertThat(cellAfter1.get("participantCount").asInt()).isEqualTo(1);
		assertThat(cellAfter1.get("level").asInt()).isEqualTo(1);

		// 시민 2, 3 추가 (종료 시 즉시 반영 및 중복 없는 참여자 집계)
		for (int slot = 2; slot <= 3; slot++) {
			String token = demoCitizenToken(slot);
			long sid = startSession(token, this.targetAlertId);
			sendTracks(token, sid, """
					{
					  "points": [
					    { "clientSeq": 1, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:01:00+09:00" }
					  ]
					}
					""");
			finishSession(token, sid);
		}

		JsonNode cellAfter3 = findCell(getDensityPublic(this.targetAlertId), expectedHash);
		assertThat(cellAfter3.get("participantCount").asInt()).isEqualTo(3);
		assertThat(cellAfter3.get("level").asInt()).isEqualTo(2);

		// 시민 4, 5 추가 -> 5명 level 3
		for (int slot = 4; slot <= 5; slot++) {
			String token = demoCitizenToken(slot);
			long sid = startSession(token, this.targetAlertId);
			sendTracks(token, sid, """
					{
					  "points": [
					    { "clientSeq": 1, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:02:00+09:00" }
					  ]
					}
					""");
			finishSession(token, sid);
		}

		JsonNode cellAfter5 = findCell(getDensityPublic(this.targetAlertId), expectedHash);
		assertThat(cellAfter5.get("participantCount").asInt()).isEqualTo(5);
		assertThat(cellAfter5.get("level").asInt()).isEqualTo(3);
	}

	@Test
	@DisplayName("T-2: 정확도 50m 초과, 속도 15m/s 초과, 60초 이상 단절 구간 직선은 밀집도에 반영되지 않는다")
	void rejectedPointsAndGapLinesAreExcludedFromDensity() throws Exception {
		String citizen = demoCitizenToken(10);
		long sid = startSession(citizen, this.targetAlertId);

		double latA = 37.500000;
		double lngA = 127.036000;
		double latRejectedAccuracy = 37.505000;
		double lngRejectedAccuracy = 127.040000;
		double latRejectedSpeed = 37.515000;
		double lngRejectedSpeed = 127.050000;
		// 60초 이상 단절 후 이동한 지점 B (중간 직선 셀은 포함되면 안 된다)
		double latB = 37.503000;
		double lngB = 127.036000;
		double midLat = (latA + latB) / 2.0;

		sendTracks(citizen, sid, """
				{
				  "points": [
				    { "clientSeq": 1, "lat": 37.500000, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:10:00+09:00" },
				    { "clientSeq": 2, "lat": 37.505000, "lng": 127.040000, "accuracyM": 80.0, "recordedAt": "2026-12-21T15:10:10+09:00" },
				    { "clientSeq": 3, "lat": 37.515000, "lng": 127.050000, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:10:15+09:00" },
				    { "clientSeq": 4, "lat": 37.503000, "lng": 127.036000, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:12:00+09:00" }
				  ]
				}
				""");
		finishSession(citizen, sid);

		JsonNode density = getDensityPublic(this.targetAlertId);
		List<String> hashes = collectHashes(density);

		assertThat(hashes).containsExactlyInAnyOrder(Geohash.encode8(latA, lngA), Geohash.encode8(latB, lngB));
		assertThat(hashes).doesNotContain(Geohash.encode8(latRejectedAccuracy, lngRejectedAccuracy));
		assertThat(hashes).doesNotContain(Geohash.encode8(latRejectedSpeed, lngRejectedSpeed));
		assertThat(hashes).doesNotContain(Geohash.encode8(midLat, lngA));
	}

	@Test
	@DisplayName("T-3: 공개 밀집도 응답은 비로그인 허용, 식별 정보/원경로/완료율 0건, 대표 좌표 반경 무제한 집계다")
	void publicDensityResponseIsNonIdentifyingAndUnboundedByRadius() throws Exception {
		String citizen = demoCitizenToken(20);
		long sid = startSession(citizen, this.targetAlertId);

		// 경보 대표 좌표(37.5006, 127.0364)로부터 약 10km 떨어진 위치에서도 밀집도 집계 유지
		double farLat = 37.590000;
		double farLng = 127.036400;
		sendTracks(citizen, sid, """
				{
				  "points": [
				    { "clientSeq": 1, "lat": 37.590000, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:20:00+09:00" }
				  ]
				}
				""");
		finishSession(citizen, sid);

		MvcResult res = this.mockMvc.perform(get("/api/alerts/" + this.targetAlertId + "/density"))
			.andExpect(status().isOk())
			.andExpect(header().string("Cache-Control", containsString("no-store")))
			.andExpect(jsonPath("$.alertId").value(this.targetAlertId))
			.andReturn();

		String raw = res.getResponse().getContentAsString();
		JsonNode root = this.jsonMapper.readTree(raw);
		assertThat(root.propertyNames()).containsExactlyInAnyOrder("alertId", "updatedAt", "cells");
		assertThat(collectHashes(root)).contains(Geohash.encode8(farLat, farLng));

		JsonNode cell = root.get("cells").get(0);
		assertThat(cell.propertyNames()).containsExactlyInAnyOrder("cellHash", "participantCount", "level");

		Set<String> forbiddenTokens = Set.of("userId", "sessionId", "sessionKey", "participantKey", "sourceType",
				"recordedAt", "seq", "lat", "lng", "segments", "REAL:", "SYNTH:", "S:", "완료율", "%");
		for (String token : forbiddenTokens) {
			assertThat(raw).doesNotContain(token);
		}
	}

	@Test
	@DisplayName("해제된 경보의 밀집도 조회는 404를 돌려주고 잔여 밀집도를 지연 파기한다")
	void releasedAlertDensityReturns404AndLazilyPurges() throws Exception {
		String citizen = demoCitizenToken(30);
		long sid = startSession(citizen, this.targetAlertId);
		sendTracks(citizen, sid, """
				{
				  "points": [
				    { "clientSeq": 1, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "2026-12-21T15:30:00+09:00" }
				  ]
				}
				""");
		finishSession(citizen, sid);
		assertThat(densityCellCount(this.targetAlertId)).isGreaterThan(0);

		Alert alert = this.alertRepository.findById(this.targetAlertId).orElseThrow();
		assertThat(alert.getStatus()).isEqualTo(AlertStatus.ACTIVE);
		alert.release(OffsetDateTime.now(TimeConfig.KST));
		this.alertRepository.saveAndFlush(alert);

		this.mockMvc.perform(get("/api/alerts/" + this.targetAlertId + "/density"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));

		assertThat(densityCellCount(this.targetAlertId)).isZero();
	}

	@Test
	@DisplayName("T-8: 진행 중 단독 수색은 최근 3칸과 이탈 5분 미달 셀을 숨기고 재방문 시 회수하며 종료 시 즉시 전부 공개한다")
	void activeSoloSessionHidesRecentAndUnmaturedCellsUntilDelayOrFinish() throws Exception {
		double lng = 127.036000;
		double c1Lat = 37.500000;
		double c2Lat = 37.500300;
		double c3Lat = 37.500600;
		double c4Lat = 37.500900;
		double c5Lat = 37.501200;
		String c1 = Geohash.encode8(c1Lat, lng);
		String c2 = Geohash.encode8(c2Lat, lng);
		String c3 = Geohash.encode8(c3Lat, lng);
		String c4 = Geohash.encode8(c4Lat, lng);
		String c5 = Geohash.encode8(c5Lat, lng);
		assertThat(Set.of(c1, c2, c3, c4, c5)).hasSize(5);

		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST).truncatedTo(ChronoUnit.SECONDS);
		String citizen = demoCitizenToken(80);
		long sid = startSession(citizen, this.targetAlertId);

		// 60초 이상 간격으로 5개 세그먼트로 분리되어 각 셀 이탈 시각이 다음 지점 기록 시각과 정확히 일치한다.
		String body = """
				{
				  "points": [
				    { "clientSeq": 1, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 2, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 3, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 4, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 5, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" }
				  ]
				}
				""".formatted(c1Lat, lng, now.minusMinutes(8), c2Lat, lng, now.minusMinutes(7), c3Lat, lng,
				now.minusMinutes(6), c4Lat, lng, now.minusMinutes(4), c5Lat, lng, now.minusMinutes(2));
		sendTracks(citizen, sid, body);

		// 공개 밀집도에는 C1, C2만 노출된다 (C3, C4, C5는 최근 3칸 제외)
		assertThat(collectHashes(getDensityPublic(this.targetAlertId))).containsExactlyInAnyOrder(c1, c2);

		// 본인 파란 경로 조회에는 5개 지점이 모두 그대로 유지된다
		MvcResult activeRes = this.mockMvc
			.perform(get("/api/searches/active").header("Authorization", "Bearer " + citizen))
			.andExpect(status().isOk())
			.andReturn();
		JsonNode activeRoot = this.jsonMapper.readTree(activeRes.getResponse().getContentAsString());
		int totalActivePoints = activeRoot.get("segments").valueStream().mapToInt(JsonNode::size).sum();
		assertThat(totalActivePoints).isEqualTo(5);

		// C1 재방문 -> C1이 끝으로 이동하며 공개 밀집도에서 회수되고 C2만 남는다 (C3은 이탈 -4m 미성숙)
		sendTracks(citizen, sid, """
				{
				  "points": [
				    { "clientSeq": 6, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" }
				  ]
				}
				""".formatted(c1Lat, lng, now.minusSeconds(30)));
		assertThat(collectHashes(getDensityPublic(this.targetAlertId))).containsExactly(c2);

		// 세션 종료 -> 5개 셀 모두 즉시 공개 밀집도에 반영된다
		finishSession(citizen, sid);
		assertThat(collectHashes(getDensityPublic(this.targetAlertId))).containsExactlyInAnyOrder(c1, c2, c3, c4, c5);
	}

	@Test
	@DisplayName("T-8: 새 위치 전송이 없어도 스윕이 이탈 지연 경과 셀을 공개 밀집도로 승격한다")
	void sweepMaturedActiveSessionsPromotesCellsAfterDelayWithoutNewTracks() throws Exception {
		double lng = 127.036000;
		double c1Lat = 37.500000;
		double c2Lat = 37.500300;
		double c3Lat = 37.500600;
		double c4Lat = 37.500900;
		double c5Lat = 37.501200;
		String c1 = Geohash.encode8(c1Lat, lng);
		String c2 = Geohash.encode8(c2Lat, lng);

		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST).truncatedTo(ChronoUnit.SECONDS);
		String citizen = demoCitizenToken(81);
		long sid = startSession(citizen, this.targetAlertId);

		// C1 이탈 시각 = now - 4m50s (5분 미달 -> 공개 0칸)
		String body = """
				{
				  "points": [
				    { "clientSeq": 1, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 2, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 3, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 4, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" },
				    { "clientSeq": 5, "lat": %f, "lng": %f, "accuracyM": 10.0, "recordedAt": "%s" }
				  ]
				}
				""".formatted(c1Lat, lng, now.minusMinutes(5).minusSeconds(50), c2Lat, lng,
				now.minusMinutes(4).minusSeconds(50), c3Lat, lng, now.minusMinutes(3).minusSeconds(50), c4Lat, lng,
				now.minusMinutes(2).minusSeconds(50), c5Lat, lng, now.minusMinutes(1).minusSeconds(50));
		sendTracks(citizen, sid, body);

		assertThat(collectHashes(getDensityPublic(this.targetAlertId))).isEmpty();

		// 새 POST /tracks 없이 2분 경과 시뮬레이션 후 성숙 스윕 실행
		this.jdbcTemplate.update("UPDATE track_points SET recorded_at = recorded_at - INTERVAL '2 minutes' WHERE session_id = ?",
				sid);
		int updatedSessions = this.densityRefreshService.sweepMaturedActiveSessions();

		assertThat(updatedSessions).isGreaterThanOrEqualTo(1);
		assertThat(collectHashes(getDensityPublic(this.targetAlertId))).containsExactlyInAnyOrder(c1, c2);
	}

	@Test
	@DisplayName("칸이 빠지면 그 칸의 참여자 수만 줄고, 그대로인 칸의 행은 다시 쓰지 않는다")
	void onlyChangedCellsAreRewritten() throws Exception {
		double lng = 127.036000;
		double c1Lat = 37.500000;
		double c2Lat = 37.500300;
		String c1 = Geohash.encode8(c1Lat, lng);
		String c2 = Geohash.encode8(c2Lat, lng);
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST).truncatedTo(ChronoUnit.SECONDS);

		// 다른 시민이 C1, C2를 걷고 마쳤다
		String other = demoCitizenToken(90);
		long otherSid = startSession(other, this.targetAlertId);
		sendTracks(other, otherSid, pointsBody(1, lng, new double[] { c1Lat, c2Lat }, now.minusMinutes(9)));
		finishSession(other, otherSid);

		String citizen = demoCitizenToken(91);
		long sid = startSession(citizen, this.targetAlertId);
		sendTracks(citizen, sid, pointsBody(1, lng, new double[] { c1Lat, c2Lat, 37.500600, 37.500900, 37.501200 },
				now.minusMinutes(10)));
		JsonNode both = getDensityPublic(this.targetAlertId);
		assertThat(findCell(both, c1).get("participantCount").asInt()).isEqualTo(2);
		assertThat(findCell(both, c2).get("participantCount").asInt()).isEqualTo(2);
		List<String> keptRows = rowVersions(c2);

		// C1을 다시 밟아 C1만 공개에서 빠진다. 다른 시민의 1명은 남는다
		sendTracks(citizen, sid, pointsBody(6, lng, new double[] { c1Lat }, now.minusSeconds(30)));
		JsonNode after = getDensityPublic(this.targetAlertId);
		assertThat(findCell(after, c1).get("participantCount").asInt()).isEqualTo(1);
		assertThat(findCell(after, c2).get("participantCount").asInt()).isEqualTo(2);
		assertThat(rowVersions(c2)).hasSize(3).isEqualTo(keptRows);
	}

	/** 1분 간격 위치 묶음. */
	private static String pointsBody(int firstSeq, double lng, double[] lats, OffsetDateTime start) {
		List<String> points = new ArrayList<>();
		for (int i = 0; i < lats.length; i++) {
			points.add("{\"clientSeq\":%d,\"lat\":%f,\"lng\":%f,\"accuracyM\":10.0,\"recordedAt\":\"%s\"}"
				.formatted(firstSeq + i, lats[i], lng, start.plusMinutes(i)));
		}
		return "{\"points\":[" + String.join(",", points) + "]}";
	}

	/** 그 칸의 방문 행과 집계 행의 {@code xmin}. 행을 고치면 바뀐다. */
	private List<String> rowVersions(String cellHash) {
		return this.jdbcTemplate.queryForList("""
				SELECT session_key || ':' || xmin::text FROM density_cell_visits WHERE alert_id = ? AND cell_hash = ?
				UNION ALL
				SELECT 'cell:' || xmin::text FROM density_cells WHERE alert_id = ? AND cell_hash = ?
				ORDER BY 1
				""", String.class, this.targetAlertId, cellHash, this.targetAlertId, cellHash);
	}

	private JsonNode getDensityPublic(long alertId) throws Exception {
		MvcResult res = this.mockMvc.perform(get("/api/alerts/" + alertId + "/density"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString());
	}

	private static JsonNode findCell(JsonNode root, String hash) {
		for (JsonNode cell : root.get("cells")) {
			if (hash.equals(cell.get("cellHash").asText())) {
				return cell;
			}
		}
		throw new AssertionError("cell not found: " + hash);
	}

	private static List<String> collectHashes(JsonNode root) {
		return root.get("cells").valueStream().map((c) -> c.get("cellHash").asText()).toList();
	}

	private int densityCellCount(long alertId) {
		Integer count = this.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM density_cells WHERE alert_id = ?",
				Integer.class, alertId);
		return (count == null) ? 0 : count;
	}

	private long startSession(String token, long alertId) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/alerts/" + alertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isCreated())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("sessionId").asLong();
	}

	private void sendTracks(String token, long sessionId, String body) throws Exception {
		this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
			.andExpect(status().isOk());
	}

	private void finishSession(String token, long sessionId) throws Exception {
		this.mockMvc
			.perform(patch("/api/searches/" + sessionId + "/finish").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isOk());
	}

	private String demoCitizenToken(int slot) {
		String providerUserId = "density-test-" + slot;
		User user = this.userRepository.findByProviderAndProviderUserId(AuthProvider.DEMO, providerUserId)
			.orElseGet(() -> this.userRepository.saveAndFlush(User.register(AuthProvider.DEMO, providerUserId,
					"밀집도테스트" + slot, UserRole.USER, OffsetDateTime.now(TimeConfig.KST))));
		return this.jwtTokenService.issue(user);
	}

}
