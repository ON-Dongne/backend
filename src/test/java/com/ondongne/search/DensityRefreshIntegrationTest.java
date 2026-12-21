package com.ondongne.search;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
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
 * T-1, T-2, T-3: 중복 구간 1인 집계, 제외 지점/단절 직선 미반영, 공개 밀집도 비식별 및 대표 좌표 무제한 집계를 검증한다.
 */
@AutoConfigureMockMvc
@DisplayName("T-1~T-3 발길 밀집도 집계 및 비식별 검증")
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

		JsonNode cellAfter1 = findCell(getDensityPublic(this.targetAlertId), expectedHash);
		assertThat(cellAfter1.get("participantCount").asInt()).isEqualTo(1);
		assertThat(cellAfter1.get("level").asInt()).isEqualTo(1);

		// 시민 2, 3 추가 (종료된 세션 포함 -> Q2=B 즉시 및 종료 후 유지)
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
			if (slot == 2) {
				this.mockMvc
					.perform(patch("/api/searches/" + sid + "/finish").header("Authorization", "Bearer " + token)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
					.andExpect(status().isOk());
			}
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

	private String demoCitizenToken(int slot) {
		String providerUserId = "density-test-" + slot;
		User user = this.userRepository.findByProviderAndProviderUserId(AuthProvider.DEMO, providerUserId)
			.orElseGet(() -> this.userRepository.saveAndFlush(User.register(AuthProvider.DEMO, providerUserId,
					"밀집도테스트" + slot, UserRole.USER, OffsetDateTime.now(TimeConfig.KST))));
		return this.jwtTokenService.issue(user);
	}

}
