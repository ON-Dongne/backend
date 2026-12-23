package com.ondongne.realtime;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.ondongne.alert.domain.Alert;
import com.ondongne.alert.infra.AlertRepository;
import com.ondongne.common.config.TimeConfig;
import com.ondongne.realtime.application.AlertRealtimePublisher;
import com.ondongne.report.application.ReportPurgeService;
import com.ondongne.report.application.ReportPurgeService.ReportPurgeResult;
import com.ondongne.search.SampleWalks;
import com.ondongne.search.application.DensityRefreshService;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.application.SearchDensityPurgeService.DensityPurgeResult;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.domain.RoadStore;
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
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-7 및 실시간 WebSocket(/ws/alerts/{alertId}, /ws/admin 첫 프레임 AUTH 4401/4403/AUTH_OK, ALERT_RELEASED) 통합 검증.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DisplayName("T-7 해제 파기 후 0건/복원 차단 및 실시간 WebSocket 검증")
class PurgeAndRealtimeIntegrationTest extends PostgresTestBase {

	private static final byte[] PNG_BYTES = { (byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A };

	@LocalServerPort
	int port;

	@Value("${ondongne.upload-dir}")
	String uploadDir;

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
	ReportPurgeService reportPurgeService;

	@Autowired
	DensityRefreshService densityRefreshService;

	@Autowired
	RoadStore roads;

	@Autowired
	AlertRealtimePublisher realtimePublisher;

	@Autowired
	JdbcTemplate jdbcTemplate;

	private Long targetAlertId;

	@BeforeEach
	void setUp() {
		this.searchSessionRepository.deleteAll();
		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		Alert alert = Alert.issueTest(false, "서울특별시 강남구 역삼동", "역삼역 2번 출구", new BigDecimal("37.500600"),
				new BigDecimal("127.036400"), "[실종경보] 파기 및 실시간 테스트 경보", now.minusMinutes(30), null);
		this.targetAlertId = this.alertRepository.saveAndFlush(alert).getId();
	}

	@AfterEach
	void tearDown() {
		if (this.targetAlertId != null) {
			this.reportPurgeService.purgeByAlertId(this.targetAlertId);
			this.searchDensityPurgeService.purgeByAlertId(this.targetAlertId);
			this.searchPurgeService.purgeByAlertId(this.targetAlertId);
			this.searchSessionRepository.deleteAll();
			this.alertRepository.deleteById(this.targetAlertId);
		}
	}

	@Test
	@DisplayName("T-7: 파기 실행 후 제보/사진/밀집도/합성 데이터가 모두 0건이 되고 재호출 멱등이며 늦은 요청 복원이 차단된다")
	void purgeLeavesZeroRowsAndFilesAndBlocksLateRestoration() throws Exception {
		String citizen = demoToken("USER", 1);
		String admin = demoToken("ADMIN", 1);

		// 실제 수색 기록
		MvcResult startRes = this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/searches")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated())
			.andReturn();
		long sessionId = this.jsonMapper.readTree(startRes.getResponse().getContentAsString())
			.get("sessionId")
			.asLong();
		for (String body : SampleWalks.bodies(walk())) {
			this.mockMvc
				.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + citizen)
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
				.andExpect(status().isOk());
		}
		this.mockMvc
			.perform(patch("/api/searches/" + sessionId + "/finish").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isOk());

		// 합성 경로 투입
		this.mockMvc
			.perform(post("/api/admin/alerts/" + this.targetAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"participantCount\":6,\"pointsPerParticipant\":60}"))
			.andExpect(status().isCreated());

		// 사진 포함 제보 등록
		MockMultipartFile pngFile = new MockMultipartFile("photo", "evidence.png", "image/png", PNG_BYTES);
		this.mockMvc
			.perform(multipart("/api/alerts/" + this.targetAlertId + "/reports").file(pngFile)
				.param("memo", "파기 테스트 사진 제보")
				.param("lat", "37.500800")
				.param("lng", "127.036600")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated());

		Path reportAlertDir = Path.of(this.uploadDir).toAbsolutePath().normalize()
			.resolve("reports/" + this.targetAlertId);
		assertThat(Files.isDirectory(reportAlertDir)).isTrue();

		// 길 조각별 발길 (008 T-5). 실제 수색과 합성 경로가 모두 남아 있다
		for (String sourceType : List.of("REAL", "SYNTHETIC")) {
			assertThat(countTable("SELECT COUNT(*) FROM road_footprint_visits WHERE source_type = '" + sourceType
					+ "' AND alert_id = ?", this.targetAlertId)).isPositive();
		}
		int roadVisits = countTable("SELECT COUNT(*) FROM road_footprint_visits WHERE alert_id = ?",
				this.targetAlertId);

		// 경보 해제 및 3종 파기 실행
		Alert alert = this.alertRepository.findById(this.targetAlertId).orElseThrow();
		alert.release(OffsetDateTime.now(TimeConfig.KST));
		this.alertRepository.saveAndFlush(alert);

		this.searchPurgeService.purgeByAlertId(this.targetAlertId);
		DensityPurgeResult densityPurge = this.searchDensityPurgeService.purgeByAlertId(this.targetAlertId);
		ReportPurgeResult reportPurge = this.reportPurgeService.purgeByAlertId(this.targetAlertId);

		assertThat(densityPurge.deletedVisits()).isGreaterThan(0);
		assertThat(densityPurge.deletedCells()).isGreaterThan(0);
		assertThat(densityPurge.deletedSyntheticSessions()).isEqualTo(6);
		assertThat(densityPurge.deletedRoadVisits()).isEqualTo(roadVisits);
		assertThat(reportPurge.deletedReports()).isEqualTo(1);
		assertThat(reportPurge.deletedPhotoFiles()).isEqualTo(1);
		assertThat(Files.exists(reportAlertDir)).isFalse();

		assertAllZero(this.targetAlertId);

		// 재호출 멱등성
		assertThat(this.searchDensityPurgeService.purgeByAlertId(this.targetAlertId))
			.isEqualTo(new DensityPurgeResult(this.targetAlertId, 0, 0, 0, 0, 0));
		assertThat(this.reportPurgeService.purgeByAlertId(this.targetAlertId))
			.isEqualTo(new ReportPurgeResult(this.targetAlertId, 0, 0));

		// 늦은 제보 등록 차단
		this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"lat\":37.500800,\"lng\":127.036600,\"memo\":\"늦은 제보\"}"))
			.andExpect(status().isConflict());

		// 늦은 트랙 전송 차단
		this.mockMvc
			.perform(post("/api/searches/" + sessionId + "/tracks").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 2, "lat": 37.500700, "lng": 127.036500, "accuracyM": 10.0, "recordedAt": "2026-12-21T17:01:00+09:00" }
						  ]
						}
						"""))
			.andExpect(status().isConflict());

		// 늦은 직접 밀집도 갱신 호출 무시
		DensityRefreshService.RefreshResult lateRefresh = this.densityRefreshService.reconcileRealSession(
				this.targetAlertId, sessionId, 999L, List.of(walk()));
		assertThat(lateRefresh.skippedDueToInactive()).isTrue();

		// 늦은 합성 투입 차단
		this.mockMvc
			.perform(post("/api/admin/alerts/" + this.targetAlertId + "/synthetic-tracks")
				.header("Authorization", "Bearer " + admin)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"participantCount\":5}"))
			.andExpect(status().isNotFound());

		// 다시 조회해도 길과 발길이 생기지 않는다
		this.mockMvc.perform(get("/api/alerts/" + this.targetAlertId + "/density")).andExpect(status().isNotFound());
		this.mockMvc.perform(get("/api/alerts/" + this.targetAlertId + "/roads")).andExpect(status().isNotFound());

		assertAllZero(this.targetAlertId);
	}

	@Test
	@DisplayName("WebSocket: 관리자 첫 프레임 AUTH(4401/4403/AUTH_OK), 공개/관리자 실시간 이벤트 및 ALERT_RELEASED")
	void webSocketAuthAndRealtimeEventsWork() throws Exception {
		String citizen = demoToken("USER", 1);
		String admin = demoToken("ADMIN", 1);
		HttpClient client = HttpClient.newHttpClient();

		// 1) /ws/admin 잘못된 토큰 -> 4401
		TestWsListener badAuth = connect(client, "/ws/admin");
		badAuth.socket.sendText("{\"type\":\"AUTH\",\"token\":\"invalid.jwt.token\"}", true).join();
		assertThat(badAuth.closeCode.get(5, TimeUnit.SECONDS)).isEqualTo(4401);

		// 2) /ws/admin 일반 시민 토큰 -> 4403
		TestWsListener citizenAuth = connect(client, "/ws/admin");
		citizenAuth.socket.sendText("{\"type\":\"AUTH\",\"token\":\"" + citizen + "\"}", true).join();
		assertThat(citizenAuth.closeCode.get(5, TimeUnit.SECONDS)).isEqualTo(4403);

		// 3) /ws/admin 관리자 토큰 -> AUTH_OK + PING/PONG
		TestWsListener adminWs = connect(client, "/ws/admin");
		adminWs.socket.sendText("{\"type\":\"AUTH\",\"token\":\"" + admin + "\"}", true).join();
		JsonNode authOk = nextJson(adminWs);
		assertThat(authOk.get("type").asText()).isEqualTo("AUTH_OK");

		adminWs.socket.sendText("{\"type\":\"PING\"}", true).join();
		assertThat(nextJson(adminWs).get("type").asText()).isEqualTo("PONG");

		// 4) /ws/alerts/{alertId} 공개 연결 + PING/PONG
		TestWsListener publicWs = connect(client, "/ws/alerts/" + this.targetAlertId);
		publicWs.socket.sendText("{\"type\":\"PING\"}", true).join();
		assertThat(nextJson(publicWs).get("type").asText()).isEqualTo("PONG");

		// 제보 등록 -> 관리자만 REPORT_UPDATED 수신 (원문/좌표/사진URL 미포함)
		this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/reports")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"lat\":37.501234,\"lng\":127.037891,\"memo\":\"비밀 목격 메모\"}"))
			.andExpect(status().isCreated());

		JsonNode reportEvent = waitForType(adminWs, "REPORT_UPDATED");
		assertThat(reportEvent.get("alertId").asLong()).isEqualTo(this.targetAlertId);
		assertThat(reportEvent.get("action").asText()).isEqualTo("CREATED");
		assertThat(reportEvent.get("status").asText()).isEqualTo("UNHANDLED");
		String reportEventRaw = reportEvent.toString();
		assertThat(reportEventRaw).doesNotContain("비밀 목격 메모");
		assertThat(reportEventRaw).doesNotContain("37.501234");
		assertThat(reportEventRaw).doesNotContain("photoUrl");
		assertThat(waitForType(adminWs, "KPI_UPDATED").get("activeSearchers").asLong()).isZero();

		// 진행 중 단독 수색자가 미성숙/최근 3칸 내 위치만 전송해 변경이 없으면 DENSITY_UPDATED를 발행하지 않는다
		MvcResult activeStartRes = this.mockMvc
			.perform(post("/api/alerts/" + this.targetAlertId + "/searches")
				.header("Authorization", "Bearer " + citizen))
			.andExpect(status().isCreated())
			.andReturn();
		long activeSessionId = this.jsonMapper.readTree(activeStartRes.getResponse().getContentAsString())
			.get("sessionId")
			.asLong();
		// 수색 시작 -> 관제의 "지금 찾는 이웃"이 바로 늘어난다
		assertThat(waitForType(adminWs, "KPI_UPDATED").get("activeSearchers").asLong()).isEqualTo(1L);
		OffsetDateTime recentAt = OffsetDateTime.now(TimeConfig.KST).minusSeconds(10);
		this.mockMvc
			.perform(post("/api/searches/" + activeSessionId + "/tracks")
				.header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
						{
						  "points": [
						    { "clientSeq": 1, "lat": 37.500600, "lng": 127.036400, "accuracyM": 10.0, "recordedAt": "%s" }
						  ]
						}
						""".formatted(recentAt)))
			.andExpect(status().isOk());
		assertNoEventOfType(publicWs, "DENSITY_UPDATED", 400L);

		// 밀집도 갱신 -> 공개와 관리자 모두 DENSITY_UPDATED 수신
		this.densityRefreshService.reconcileRealSession(this.targetAlertId, 777L, 777L, List.of(walk()));
		JsonNode publicDensityEvent = waitForType(publicWs, "DENSITY_UPDATED");
		assertThat(publicDensityEvent.get("alertId").asLong()).isEqualTo(this.targetAlertId);
		assertThat(publicDensityEvent.get("cells")).isNotEmpty();
		JsonNode publicRoads = publicDensityEvent.get("roads");
		assertThat(publicRoads.get("lines")).isNotEmpty();
		JsonNode adminDensityEvent = waitForType(adminWs, "DENSITY_UPDATED");
		assertThat(adminDensityEvent.get("alertId").asLong()).isEqualTo(this.targetAlertId);
		assertThat(adminDensityEvent.get("roads")).isEqualTo(publicRoads);

		// 수색 종료 -> 관제의 "지금 찾는 이웃"이 바로 줄어든다
		this.mockMvc
			.perform(patch("/api/searches/" + activeSessionId + "/finish").header("Authorization", "Bearer " + citizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"points\":[]}"))
			.andExpect(status().isOk());
		assertThat(waitForType(adminWs, "KPI_UPDATED").get("activeSearchers").asLong()).isZero();

		// ALERT_RELEASED -> 공개와 관리자 모두 수신, 공개 연결 종료(1000)
		OffsetDateTime releasedAt = OffsetDateTime.now(TimeConfig.KST);
		Alert alert = this.alertRepository.findById(this.targetAlertId).orElseThrow();
		alert.release(releasedAt);
		this.alertRepository.saveAndFlush(alert);
		this.realtimePublisher.publishAlertReleased(this.targetAlertId, releasedAt);

		JsonNode publicReleased = waitForType(publicWs, "ALERT_RELEASED");
		assertThat(publicReleased.get("alertId").asLong()).isEqualTo(this.targetAlertId);
		assertThat(publicReleased.has("releasedAt")).isTrue();
		assertThat(publicWs.closeCode.get(5, TimeUnit.SECONDS)).isEqualTo(1000);

		JsonNode adminReleased = waitForType(adminWs, "ALERT_RELEASED");
		assertThat(adminReleased.get("alertId").asLong()).isEqualTo(this.targetAlertId);

		// 해제 후 공개 채널 재접속 -> 즉시 ALERT_RELEASED 수신 후 종료(1000)
		TestWsListener latePublic = connect(client, "/ws/alerts/" + this.targetAlertId);
		assertThat(waitForType(latePublic, "ALERT_RELEASED").get("alertId").asLong()).isEqualTo(this.targetAlertId);
		assertThat(latePublic.closeCode.get(5, TimeUnit.SECONDS)).isEqualTo(1000);

		// 늦게 온 위치로 발길이 다시 나가지 않는다 (008 T-5)
		assertThat(this.densityRefreshService
			.reconcileRealSession(this.targetAlertId, 778L, 778L, List.of(walk()))
			.skippedDueToInactive()).isTrue();
		assertNoEventOfType(adminWs, "DENSITY_UPDATED", 400L);

		adminWs.socket.sendClose(WebSocket.NORMAL_CLOSURE, "done");
	}

	private List<AcceptedSegmentPoint> walk() {
		return SampleWalks.walk(SampleWalks.alley(this.roads), OffsetDateTime.now(TimeConfig.KST).minusMinutes(40));
	}

	private void assertAllZero(long alertId) {
		assertThat(countTable("SELECT COUNT(*) FROM density_cell_visits WHERE alert_id = ?", alertId)).isZero();
		assertThat(countTable("SELECT COUNT(*) FROM density_cells WHERE alert_id = ?", alertId)).isZero();
		assertThat(countTable("SELECT COUNT(*) FROM road_footprint_visits WHERE alert_id = ?", alertId)).isZero();
		assertThat(countTable("SELECT COUNT(*) FROM synthetic_sessions WHERE alert_id = ?", alertId)).isZero();
		assertThat(countTable("""
				SELECT COUNT(*) FROM synthetic_track_points
				WHERE synthetic_session_id IN (SELECT synthetic_session_id FROM synthetic_sessions WHERE alert_id = ?)
				""", alertId)).isZero();
		assertThat(countTable("SELECT COUNT(*) FROM reports WHERE alert_id = ?", alertId)).isZero();
	}

	private int countTable(String sql, long alertId) {
		Integer count = this.jdbcTemplate.queryForObject(sql, Integer.class, alertId);
		return (count == null) ? 0 : count;
	}

	private TestWsListener connect(HttpClient client, String path) {
		TestWsListener listener = new TestWsListener();
		URI uri = URI.create("ws://localhost:" + this.port + path);
		listener.socket = client.newWebSocketBuilder().buildAsync(uri, listener).join();
		return listener;
	}

	private JsonNode nextJson(TestWsListener listener) throws Exception {
		String text = listener.messages.poll(5, TimeUnit.SECONDS);
		assertThat(text).as("expected websocket message").isNotNull();
		return this.jsonMapper.readTree(text);
	}

	private JsonNode waitForType(TestWsListener listener, String expectedType) throws Exception {
		long deadline = System.currentTimeMillis() + 5_000L;
		while (System.currentTimeMillis() < deadline) {
			long remaining = Math.max(100L, deadline - System.currentTimeMillis());
			String text = listener.messages.poll(remaining, TimeUnit.MILLISECONDS);
			assertThat(text).as("timed out waiting for ws event type=" + expectedType).isNotNull();
			JsonNode node = this.jsonMapper.readTree(text);
			if (expectedType.equals(node.path("type").asText())) {
				return node;
			}
		}
		throw new AssertionError("did not receive ws event type=" + expectedType);
	}

	private void assertNoEventOfType(TestWsListener listener, String forbiddenType, long waitMillis) throws Exception {
		long deadline = System.currentTimeMillis() + waitMillis;
		while (System.currentTimeMillis() < deadline) {
			long remaining = deadline - System.currentTimeMillis();
			if (remaining <= 0L) {
				break;
			}
			String text = listener.messages.poll(remaining, TimeUnit.MILLISECONDS);
			if (text == null) {
				break;
			}
			JsonNode node = this.jsonMapper.readTree(text);
			assertThat(node.path("type").asText())
				.as("unexpected ws event type=" + forbiddenType)
				.isNotEqualTo(forbiddenType);
		}
	}

	private String demoToken(String role, int slot) throws Exception {
		MvcResult res = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}

	private static final class TestWsListener implements WebSocket.Listener {

		final BlockingQueue<String> messages = new LinkedBlockingQueue<>();

		final CompletableFuture<Integer> closeCode = new CompletableFuture<>();

		private final StringBuilder buffer = new StringBuilder();

		WebSocket socket;

		@Override
		public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
			this.buffer.append(data);
			if (last) {
				this.messages.add(this.buffer.toString());
				this.buffer.setLength(0);
			}
			webSocket.request(1);
			return null;
		}

		@Override
		public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
			this.closeCode.complete(statusCode);
			return null;
		}

		@Override
		public void onError(WebSocket webSocket, Throwable error) {
			this.closeCode.completeExceptionally(error);
		}

	}

}
