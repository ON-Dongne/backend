package com.ondongne.search.api;

import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.stream.Stream;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.domain.AlertStatus;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.SampleWalks;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.domain.Geohash;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.TrackEvaluator;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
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
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.ResultMatcher;

import static org.assertj.core.api.Assertions.assertThat;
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

	/** 길 자료가 있는 곳의 경보. 만든 시험에서만 값이 있다. */
	private Long yeoksamAlertId;

	@Autowired
	SearchDensityPurgeService searchDensityPurgeService;

	@Autowired
	RoadStore roads;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		List<Alert> active = this.alertRepository.findWithDetailsByStatus(AlertStatus.ACTIVE);
		this.activeSeedAlertId = active.get(0).getId();
	}

	@AfterEach
	void tearDown() {
		this.searchSessionRepository.deleteAll();
		if (this.yeoksamAlertId != null) {
			this.searchDensityPurgeService.purgeByAlertId(this.yeoksamAlertId);
			this.alertRepository.deleteById(this.yeoksamAlertId);
		}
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

	@Test
	@DisplayName("본인 길은 수색 주인에게만 시작부터 방금 걸은 곳까지 가고, 같은 때 공개 발길에는 아직 가린 길이 없다")
	void myRoadGoesOnlyToTheOwnerFromStartToEnd() throws Exception {
		this.yeoksamAlertId = this.alertRepository
			.saveAndFlush(Alert.issueTest(false, "서울특별시 강남구 역삼동", "가상 장소", BigDecimal.valueOf(SampleWalks.LAT),
					BigDecimal.valueOf(SampleWalks.LNG), "[실종경보] 본인 길 시험 경보",
					OffsetDateTime.now(TimeConfig.KST).minusHours(1), null))
			.getId();
		String owner = "Bearer " + demoCitizenToken(1);
		String other = "Bearer " + demoCitizenToken(2);
		String searches = "/api/alerts/" + this.yeoksamAlertId + "/searches";
		JsonNode created = json(post(searches).header("Authorization", owner), status().isCreated());
		assertThat(created.get("myRoad").get("roadVersion").asString()).isEqualTo("20261223-1");
		assertThat(created.get("myRoad").get("lines")).isEmpty();
		assertThat(created.get("myRoad").get("loose")).isEmpty();
		long sessionId = created.get("sessionId").asLong();

		// 마지막 위치가 방금이다
		List<Point> alley = SampleWalks.alley(this.roads);
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST).truncatedTo(ChronoUnit.SECONDS);
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(alley,
				now.minusSeconds(3L * (SampleWalks.walk(alley, now).size() - 1)));
		JsonNode sent = null;
		for (String body : SampleWalks.bodies(walk)) {
			sent = json(post("/api/searches/" + sessionId + "/tracks").header("Authorization", owner)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body), status().isOk());
		}
		JsonNode myRoad = sent.get("myRoad");
		assertThat(myRoad.propertyNames()).containsExactlyInAnyOrder("roadVersion", "lines", "loose");
		assertThat(myRoad.get("lines").get(0).propertyNames()).containsExactlyInAnyOrder("id", "path");
		assertThat(walk).allSatisfy((point) -> assertThat(metersTo(myRoad, point)).isLessThan(15));

		assertThat(json(get("/api/searches/active").header("Authorization", owner), status().isOk()).get("myRoad"))
			.isEqualTo(myRoad);
		assertThat(json(get("/api/searches/" + sessionId).header("Authorization", owner), status().isOk()).get("myRoad"))
			.isEqualTo(myRoad);
		assertThat(json(post(searches).header("Authorization", owner), status().isOk()).get("myRoad"))
			.isEqualTo(myRoad);
		assertThat(json(get("/api/searches/" + sessionId).header("Authorization", other), status().isForbidden())
			.has("myRoad")).isFalse();

		JsonNode density = json(get("/api/alerts/" + this.yeoksamAlertId + "/density"), status().isOk());
		assertThat(density.has("myRoad")).isFalse();
		AcceptedSegmentPoint first = walk.get(0);
		AcceptedSegmentPoint last = walk.get(walk.size() - 1);
		for (JsonNode line : density.get("roads").get("lines")) {
			assertThat(line.get("path").valueStream()
				.map((p) -> Geohash.encode8(p.get(0).asDouble(), p.get(1).asDouble()))).doesNotContain(
						Geohash.encode8(first.lat(), first.lng()), Geohash.encode8(last.lat(), last.lng()));
		}
		assertThat(density.get("roads").get("lines").size()).isLessThan(myRoad.get("lines").size());
	}

	/** 본인 길의 선에서 가장 가까운 거리. */
	private static double metersTo(JsonNode myRoad, AcceptedSegmentPoint point) {
		return Stream
			.concat(myRoad.get("lines").valueStream().map((line) -> line.get("path")), myRoad.get("loose").valueStream())
			.mapToDouble((path) -> {
				double nearest = Double.MAX_VALUE;
				for (int i = 1; i < path.size(); i++) {
					for (int step = 0; step <= 20; step++) {
						double t = step / 20.0;
						double lat = path.get(i - 1).get(0).asDouble() * (1 - t) + path.get(i).get(0).asDouble() * t;
						double lng = path.get(i - 1).get(1).asDouble() * (1 - t) + path.get(i).get(1).asDouble() * t;
						nearest = Math.min(nearest, TrackEvaluator.haversineMeters(lat, lng, point.lat(), point.lng()));
					}
				}
				return nearest;
			})
			.min()
			.orElse(Double.MAX_VALUE);
	}

	private JsonNode json(RequestBuilder request, ResultMatcher expected) throws Exception {
		return this.jsonMapper.readTree(
				this.mockMvc.perform(request).andExpect(expected).andReturn().getResponse().getContentAsString());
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
