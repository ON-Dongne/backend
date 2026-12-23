package com.ondongne.search;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.auth.application.JwtTokenService;
import com.ondongne.auth.domain.AuthProvider;
import com.ondongne.auth.domain.User;
import com.ondongne.auth.domain.UserRole;
import com.ondongne.auth.infra.UserRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.search.application.DensityRefreshService;
import com.ondongne.search.application.RoadRebuildRunner;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.domain.Geohash;
import com.ondongne.search.domain.PublicTrackFilter;
import com.ondongne.search.domain.RoadMatcher;
import com.ondongne.search.domain.RoadPiece;
import com.ondongne.search.domain.RoadPiece.Kind;
import com.ondongne.search.domain.RoadPiece.Point;
import com.ondongne.search.domain.RoadStore;
import com.ondongne.search.domain.SearchSessionStatus;
import com.ondongne.search.domain.TrackEvaluator.AcceptedSegmentPoint;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 008 T-1, T-3: 길 단위 발길이 공개해도 되는 만큼만 나가고, 길 자료나 맞추기가 없어도 수색이 되는지 본다.
 */
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("T-1, T-3 길 단위 발길 공개")
class RoadFootprintIntegrationTest extends PostgresTestBase {

	private static final double GUARD_M = 50;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	JdbcTemplate jdbcTemplate;

	@Autowired
	AlertRepository alertRepository;

	@Autowired
	UserRepository userRepository;

	@Autowired
	JwtTokenService jwtTokenService;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	SearchPurgeService searchPurgeService;

	@Autowired
	SearchDensityPurgeService searchDensityPurgeService;

	@Autowired
	DensityRefreshService densityRefreshService;

	@Autowired
	RoadRebuildRunner rebuildRunner;

	@MockitoSpyBean
	RoadStore roads;

	@MockitoSpyBean
	RoadMatcher matcher;

	private final OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST).truncatedTo(ChronoUnit.SECONDS);

	private long alertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		this.alertId = createAlert(SampleWalks.LAT, SampleWalks.LNG);
	}

	@AfterEach
	void tearDown() {
		this.searchDensityPurgeService.purgeByAlertId(this.alertId);
		this.searchPurgeService.purgeByAlertId(this.alertId);
		this.searchSessionRepository.deleteAll();
		this.alertRepository.deleteById(this.alertId);
	}

	@Test
	@DisplayName("종료된 수색은 걸은 골목이 나오고 시작과 끝 50m는 길, 길 밖, 네모 칸 어디에도 없다")
	void completedWalkShowsTheAlleyWithoutBothEnds() throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30));
		String token = citizen(1);
		finish(token, send(token, start(token), walk));

		JsonNode density = density();
		JsonNode roadsNode = density.get("roads");
		assertThat(roadsNode.propertyNames()).containsExactlyInAnyOrder("roadVersion", "lines", "offRoadCells");
		assertThat(roadsNode.get("roadVersion").asString()).isEqualTo("20261223-1");
		assertThat(roadsNode.get("lines").get(0).propertyNames()).containsExactlyInAnyOrder("id", "participantCount",
				"level", "path");

		List<String> ids = lineIds(density);
		long alleyPieces = ids.stream().filter((id) -> id.startsWith(SampleWalks.ALLEY + "-")).count();
		assertThat(alleyPieces).isGreaterThan(10);
		assertThat(ids).isSorted().doesNotContainAnyElementsOf(linkIds());
		assertNothingHiddenIsPublic(density, walk, SearchSessionStatus.COMPLETED);
	}

	@Test
	@DisplayName("진행 중에는 최근 구간이 없고, 종료 직후에도 시작과 끝 50m는 나오지 않는다")
	void nothingHiddenLeaksWhileWalkingOrRightAfterFinishing() throws Exception {
		List<Point> alley = SampleWalks.alley(this.roads);
		// 마지막 위치가 방금이라 뒤쪽은 5분이 지나지 않았다
		OffsetDateTime startedAt = this.now.minusSeconds(3L * (SampleWalks.walk(alley, this.now).size() - 1));
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(alley, startedAt);
		String token = citizen(2);
		long session = send(token, start(token), walk);

		JsonNode walking = density();
		assertNothingHiddenIsPublic(walking, walk, SearchSessionStatus.ACTIVE);

		finish(token, session);
		JsonNode finished = density();
		assertThat(lineIds(finished)).containsAll(lineIds(walking)).hasSizeGreaterThan(lineIds(walking).size());
		assertNothingHiddenIsPublic(finished, walk, SearchSessionStatus.COMPLETED);
	}

	@Test
	@DisplayName("같은 사람이 두 번 걸어도 1명이고, 세 사람이면 2단계다")
	void countsPeopleNotWalks() throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30));
		String token = citizen(3);
		finish(token, send(token, start(token), walk));
		finish(token, send(token, start(token), walk));
		assertThat(density().get("roads").get("lines").valueStream()).isNotEmpty()
			.allMatch((line) -> line.get("participantCount").asInt() == 1 && line.get("level").asInt() == 1);

		for (int slot = 4; slot <= 5; slot++) {
			String other = citizen(slot);
			finish(other, send(other, start(other), walk));
		}
		assertThat(density().get("roads").get("lines").valueStream()).isNotEmpty()
			.allMatch((line) -> line.get("participantCount").asInt() == 3 && line.get("level").asInt() == 2);
	}

	@Test
	@DisplayName("길 자료가 없는 곳을 걸으면 길 밖 칸으로 나온다")
	void walkingWhereThereAreNoRoadsBecomesOffRoadCells() throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.north(SampleWalks.OUTSIDE, 300),
				this.now.minusMinutes(30));
		String token = citizen(6);
		finish(token, send(token, start(token), walk));

		JsonNode density = density();
		JsonNode offRoad = density.get("roads").get("offRoadCells");
		assertThat(density.get("roads").get("lines")).isEmpty();
		assertThat(offRoad.valueStream().map((c) -> c.get("cellHash").asString()).toList()).isNotEmpty().isSorted();
		assertThat(offRoad.get(0).propertyNames()).containsExactlyInAnyOrder("cellHash", "participantCount", "level");
		assertNothingHiddenIsPublic(density, walk, SearchSessionStatus.COMPLETED);
	}

	@Test
	@DisplayName("길 맞추기에서 예외가 나도 위치 저장과 종료가 되고 길은 이전 결과로 남는다")
	void matcherFailureKeepsTheSearchGoing(CapturedOutput output) throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30));
		String token = citizen(7);
		long session = start(token);
		List<String> bodies = SampleWalks.bodies(walk);
		sendBody(token, session, bodies.get(0));
		int before = roadRows();
		assertThat(before).isPositive();

		doThrow(new IllegalStateException("37.5006")).when(this.matcher).match(any(), any());
		assertThat(sendBody(token, session, bodies.get(1)).get("myRoad").isNull()).isTrue();
		finish(token, session);

		assertThat(roadRows()).isEqualTo(before);
		assertThat(density().get("cells")).isNotEmpty();
		assertThat(output).contains("alertId=" + this.alertId, "session=S:" + session, "IllegalStateException")
			.doesNotContain("37.5006");
	}

	@Test
	@DisplayName("서버에 길 자료가 없으면 roads는 null이고 길 행을 쓰지 않으며 네모 칸은 그대로 나온다")
	void withoutAnyRoadDataOnlyCellsRemain() throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30));
		doReturn(Optional.empty()).when(this.roads).version();
		doReturn(false).when(this.roads).covers(anyDouble(), anyDouble());
		String token = citizen(8);
		long session = start(token);
		JsonNode sent = sendBody(token, session, SampleWalks.bodies(walk).get(0));
		assertThat(sent.get("myRoad").isNull()).isTrue();
		assertThat(sent.get("segments")).isNotEmpty();
		finish(token, session);

		JsonNode density = density();
		assertThat(density.has("roads")).isTrue();
		assertThat(density.get("roads").isNull()).isTrue();
		assertThat(density.get("cells")).isNotEmpty();
		assertThat(roadRows()).isZero();
	}

	@Test
	@DisplayName("정확한 목격 지점에 길 자료가 없거나, 정확한 지점이 없고 걸은 곳 모두 길 자료가 없으면 roads는 null이다")
	void roadsAreNullWhenThereIsNothingToDrawThemOn() throws Exception {
		assertThat(density().get("roads").get("lines")).isEmpty();

		this.jdbcTemplate.update("UPDATE alerts SET last_seen_lat = 37.59 WHERE alert_id = ?", this.alertId);
		assertThat(density().get("roads").isNull()).isTrue();

		this.jdbcTemplate.update("UPDATE alerts SET coord_precision = 'REGION' WHERE alert_id = ?", this.alertId);
		assertThat(density().get("roads").isNull()).as("발길이 아직 없음").isFalse();

		String token = citizen(9);
		finish(token, send(token, start(token), SampleWalks.walk(SampleWalks.north(SampleWalks.OUTSIDE, 300),
				this.now.minusMinutes(30))));
		assertThat(density().get("roads").isNull()).isTrue();

		finish(token, send(token, start(token), SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(20))));
		JsonNode mixed = density().get("roads");
		assertThat(mixed.get("lines")).isNotEmpty();
		assertThat(mixed.get("offRoadCells")).isNotEmpty();
	}

	@Test
	@DisplayName("위치가 그대로면 길 맞추기를 다시 하지 않는다")
	void sameInputIsMatchedOnce() throws Exception {
		String token = citizen(10);
		send(token, start(token), SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30)));

		clearInvocations(this.matcher);
		this.densityRefreshService.sweepMaturedActiveSessions();
		this.densityRefreshService.sweepMaturedActiveSessions();
		verify(this.matcher, times(0)).match(any(), any());
	}

	@Test
	@DisplayName("서버를 새로 띄우면 배포 전 기록의 길이 생기고, 그때 보이던 시작과 끝 칸이 사라진다")
	void rebuildAppliesTheRulesToOldRecords() throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30));
		String token = citizen(11);
		long session = send(token, start(token), walk);
		finish(token, session);
		JsonNode expected = density();
		pretendOldDeployment(session, walk);
		assertThat(density().get("roads").get("lines")).isEmpty();

		assertThat(this.rebuildRunner.rebuildAll()).isPositive();
		JsonNode rebuilt = density();
		assertThat(rebuilt.get("cells")).isEqualTo(expected.get("cells"));
		assertThat(rebuilt.get("roads")).isEqualTo(expected.get("roads"));
		assertNothingHiddenIsPublic(rebuilt, walk, SearchSessionStatus.COMPLETED);

		// 이미 맞춘 수색은 건너뛴다
		clearInvocations(this.matcher);
		this.rebuildRunner.rebuildAll();
		verify(this.matcher, times(0)).match(any(), any());

		// 길 자료를 바꾸면 다시 맞춘다
		this.jdbcTemplate.update("UPDATE road_footprint_visits SET road_version = '20250101-1' WHERE alert_id = ?",
				this.alertId);
		assertThat(density().get("roads").get("lines")).isEmpty();
		this.rebuildRunner.rebuildAll();
		assertThat(density().get("roads")).isEqualTo(expected.get("roads"));
	}

	@Test
	@DisplayName("길 자료가 없는 서버에서도 배포 전 네모 칸의 시작과 끝을 가린다")
	void rebuildHidesBothEndsEvenWithoutRoadData() throws Exception {
		List<AcceptedSegmentPoint> walk = SampleWalks.walk(SampleWalks.alley(this.roads), this.now.minusMinutes(30));
		String token = citizen(12);
		long session = send(token, start(token), walk);
		finish(token, session);
		JsonNode expected = density();
		pretendOldDeployment(session, walk);

		doReturn(Optional.empty()).when(this.roads).version();
		doReturn(false).when(this.roads).covers(anyDouble(), anyDouble());
		assertThat(this.rebuildRunner.rebuildAll()).isPositive();
		assertThat(density().get("cells")).isEqualTo(expected.get("cells"));
		assertThat(roadRows()).isZero();
	}

	/** 004만 있던 때처럼 걸은 칸을 모두 공개하고 길 결과는 없게 만든다. */
	private void pretendOldDeployment(long session, List<AcceptedSegmentPoint> walk) {
		this.jdbcTemplate.update("DELETE FROM road_footprint_visits WHERE alert_id = ?", this.alertId);
		for (String cell : Geohash.collectVisitedCells(List.of(walk))) {
			this.jdbcTemplate.update("""
					INSERT INTO density_cell_visits
					    (alert_id, cell_hash, session_key, participant_key, source_type, updated_at)
					SELECT ?, ?, ?, 'REAL:' || user_id, 'REAL', now() FROM search_sessions WHERE session_id = ?
					ON CONFLICT DO NOTHING
					""", this.alertId, cell, "S:" + session, session);
			this.jdbcTemplate.update("""
					INSERT INTO density_cells (alert_id, cell_hash, participant_count, level, updated_at)
					VALUES (?, ?, 1, 1, now())
					ON CONFLICT DO NOTHING
					""", this.alertId, cell);
		}
	}

	/** 가려야 할 칸에 걸친 길, 길 밖 칸, 네모 칸이 하나도 없어야 한다. */
	private void assertNothingHiddenIsPublic(JsonNode density, List<AcceptedSegmentPoint> walk,
			SearchSessionStatus status) {
		OffsetDateTime at = OffsetDateTime.now(TimeConfig.KST);
		Set<String> hidden = new HashSet<>(Geohash.collectVisitedCells(List.of(walk)));
		hidden.removeAll(
				PublicTrackFilter.select(List.of(walk), status, at, Duration.ofMinutes(5), 3, GUARD_M, 15).publicCells());
		assertThat(hidden).contains(Geohash.encode8(walk.get(0).lat(), walk.get(0).lng()),
				Geohash.encode8(walk.get(walk.size() - 1).lat(), walk.get(walk.size() - 1).lng()));

		assertThat(cellHashes(density.get("cells"))).doesNotContainAnyElementsOf(hidden);
		assertThat(cellHashes(density.get("roads").get("offRoadCells"))).doesNotContainAnyElementsOf(hidden);
		for (JsonNode line : density.get("roads").get("lines")) {
			assertThat(line.get("path").valueStream()
				.map((p) -> Geohash.encode8(p.get(0).asDouble(), p.get(1).asDouble()))
				.toList()).doesNotContainAnyElementsOf(hidden);
		}
	}

	private static List<String> cellHashes(JsonNode cells) {
		return cells.valueStream().map((c) -> c.get("cellHash").asString()).toList();
	}

	private static List<String> lineIds(JsonNode density) {
		return density.get("roads").get("lines").valueStream().map((line) -> line.get("id").asString()).toList();
	}

	private Set<String> linkIds() {
		Map<String, RoadPiece> pieces = this.roads.findNear(SampleWalks.LAT, SampleWalks.LNG, 700)
			.stream()
			.collect(Collectors.toMap(RoadPiece::id, Function.identity()));
		return pieces.values().stream().filter((p) -> p.kind() == Kind.LINK).map(RoadPiece::id).collect(Collectors.toSet());
	}

	private int roadRows() {
		return this.jdbcTemplate.queryForObject("SELECT COUNT(*) FROM road_footprint_visits WHERE alert_id = ?",
				Integer.class, this.alertId);
	}

	private JsonNode density() throws Exception {
		MvcResult result = this.mockMvc.perform(get("/api/alerts/" + this.alertId + "/density"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(result.getResponse().getContentAsString());
	}

	private long start(String token) throws Exception {
		MvcResult result = this.mockMvc
			.perform(post("/api/alerts/" + this.alertId + "/searches").header("Authorization", "Bearer " + token))
			.andExpect(status().isCreated())
			.andReturn();
		return this.jsonMapper.readTree(result.getResponse().getContentAsString()).get("sessionId").asLong();
	}

	private long send(String token, long session, List<AcceptedSegmentPoint> walk) throws Exception {
		for (String body : SampleWalks.bodies(walk)) {
			sendBody(token, session, body);
		}
		return session;
	}

	private JsonNode sendBody(String token, long session, String body) throws Exception {
		MvcResult result = this.mockMvc
			.perform(post("/api/searches/" + session + "/tracks").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(result.getResponse().getContentAsString());
	}

	private void finish(String token, long session) throws Exception {
		this.mockMvc
			.perform(patch("/api/searches/" + session + "/finish").header("Authorization", "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isOk());
	}

	private long createAlert(double lat, double lng) {
		return this.alertRepository
			.saveAndFlush(Alert.issueTest(false, "서울특별시 강남구 역삼동", "가상 장소", BigDecimal.valueOf(lat),
					BigDecimal.valueOf(lng), "[실종경보] 길 발길 시험 경보", this.now.minusHours(1), null))
			.getId();
	}

	private String citizen(int slot) {
		String providerUserId = "road-test-" + slot;
		User user = this.userRepository.findByProviderAndProviderUserId(AuthProvider.DEMO, providerUserId)
			.orElseGet(() -> this.userRepository.saveAndFlush(User.register(AuthProvider.DEMO, providerUserId,
					"길시험" + slot, UserRole.USER, OffsetDateTime.now(TimeConfig.KST))));
		return this.jwtTokenService.issue(user);
	}

}
