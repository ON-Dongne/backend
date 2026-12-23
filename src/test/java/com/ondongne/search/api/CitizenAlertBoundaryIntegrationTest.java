package com.ondongne.search.api;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.ondongne.common.config.TimeConfig;
import com.ondongne.report.application.ReportPurgeService;
import com.ondongne.search.application.SearchDensityPurgeService;
import com.ondongne.search.application.SearchPurgeService;
import com.ondongne.search.infra.SearchSessionRepository;
import com.ondongne.support.PostgresTestBase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 003 시민 공개/참여 경계(T039, T059, FR-005a, FR-018a) 및 004 Flyway 마이그레이션 순서 통합 검증.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@DisplayName("003 시민 공개/참여 경계(isCitizenVisible, isJoinable) 및 Flyway 순서 검증")
class CitizenAlertBoundaryIntegrationTest extends PostgresTestBase {

	private static final long MISSING_ALERT_ID = 999_999L;

	@LocalServerPort
	int port;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	JdbcTemplate jdbc;

	@Autowired
	SearchSessionRepository searchSessionRepository;

	@Autowired
	SearchPurgeService searchPurgeService;

	@Autowired
	SearchDensityPurgeService searchDensityPurgeService;

	@Autowired
	ReportPurgeService reportPurgeService;

	private long publicId;

	private long hiddenMissingId;

	private long hiddenExpiredId;

	private long pendingId;

	private long releasedId;

	@BeforeEach
	void setUp() {
		cleanUpTestRows();
		this.publicId = insertCollected("PUBLIC", false, "950101");
		this.hiddenMissingId = insertCollected("HIDDEN_MISSING", false, "950102");
		this.hiddenExpiredId = insertCollected("HIDDEN_EXPIRED", false, "950103");
		this.pendingId = insertCollected("PENDING_REVIEW", false, "950104");
		this.releasedId = insertCollected("PUBLIC", true, "950105");
	}

	@AfterEach
	void tearDown() {
		cleanUpTestRows();
	}

	@Test
	@DisplayName("FR-005a: 검증 전(PENDING_REVIEW) 경보는 HTTP 3곳과 WebSocket에서 없는 경보와 동일한 응답/종료 코드를 준다")
	void pendingReviewMatchesMissingAlertAcrossCitizenEntries() throws Exception {
		String userToken = demoToken("USER", 1);
		String otherUserToken = demoToken("USER", 2);

		// 타 경보를 수색 중인 시민이 검증 전 경보에 시작을 시도해도 ALREADY_SEARCHING이 아니라 404 ALERT_NOT_FOUND여야 한다.
		this.mockMvc.perform(post("/api/alerts/{id}/searches", this.publicId)
			.header("Authorization", "Bearer " + otherUserToken))
			.andExpect(status().isCreated());

		MvcResult missingSearch = this.mockMvc.perform(post("/api/alerts/{id}/searches", MISSING_ALERT_ID)
			.header("Authorization", "Bearer " + userToken)).andReturn();
		MvcResult pendingSearch = this.mockMvc.perform(post("/api/alerts/{id}/searches", this.pendingId)
			.header("Authorization", "Bearer " + userToken)).andReturn();
		MvcResult pendingSearchWhileBusy = this.mockMvc.perform(post("/api/alerts/{id}/searches", this.pendingId)
			.header("Authorization", "Bearer " + otherUserToken)).andReturn();

		assertSameErrorResponse(pendingSearch, missingSearch, 404, "ALERT_NOT_FOUND");
		assertSameErrorResponse(pendingSearchWhileBusy, missingSearch, 404, "ALERT_NOT_FOUND");

		String reportBody = """
				{
				  "lat": 37.5006,
				  "lng": 127.0364,
				  "memo": "검증 전 경보 제보 차단 확인"
				}
				""";
		MvcResult missingReport = this.mockMvc.perform(post("/api/alerts/{id}/reports", MISSING_ALERT_ID)
			.header("Authorization", "Bearer " + userToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content(reportBody)).andReturn();
		MvcResult pendingReport = this.mockMvc.perform(post("/api/alerts/{id}/reports", this.pendingId)
			.header("Authorization", "Bearer " + userToken)
			.contentType(MediaType.APPLICATION_JSON)
			.content(reportBody)).andReturn();

		assertSameErrorResponse(pendingReport, missingReport, 409, "ALERT_RELEASED");

		MvcResult missingDensity = this.mockMvc.perform(get("/api/alerts/{id}/density", MISSING_ALERT_ID))
			.andReturn();
		MvcResult pendingDensity = this.mockMvc.perform(get("/api/alerts/{id}/density", this.pendingId))
			.andReturn();

		assertSameErrorResponse(pendingDensity, missingDensity, 404, "ALERT_NOT_FOUND");

		// 공개 WebSocket: 없는 경보와 검증 전 경보 모두 ALERT_RELEASED 없이 close 4404로 종료된다.
		WsOutcome missingWs = connectPublicWs(MISSING_ALERT_ID);
		WsOutcome pendingWs = connectPublicWs(this.pendingId);
		assertThat(pendingWs.closeCode()).isEqualTo(4404);
		assertThat(pendingWs.closeCode()).isEqualTo(missingWs.closeCode());
		assertThat(pendingWs.messages()).isEmpty();
		assertThat(missingWs.messages()).isEmpty();

		// DB에 세션이나 제보가 생성되지 않아야 한다.
		assertThat(countRows("search_sessions", this.pendingId)).isZero();
		assertThat(countRows("reports", this.pendingId)).isZero();

		// 공식 해제 경보는 여전히 ALERT_RELEASED 프레임을 보낸 뒤 NORMAL(1000)로 닫는다.
		WsOutcome releasedWs = connectPublicWs(this.releasedId);
		assertThat(releasedWs.closeCode()).isEqualTo(1000);
		assertThat(releasedWs.messages()).hasSize(1);
		assertThat(this.jsonMapper.readTree(releasedWs.messages().get(0)).get("type").asText())
			.isEqualTo("ALERT_RELEASED");
	}

	@Test
	@DisplayName("FR-018a: 숨긴 경보는 기존 수색 유지 및 제보/밀집도/실시간을 허용하고 신규 수색 참여만 409 ALERT_NOT_JOINABLE로 막는다")
	void hiddenAlertKeepsExistingSearchAndCitizenFlowsButBlocksNewJoin() throws Exception {
		String existingCitizen = demoToken("USER", 1);
		String newCitizen = demoToken("USER", 2);

		// PUBLIC 상태에서 기존 시민이 수색 시작
		MvcResult startRes = this.mockMvc.perform(post("/api/alerts/{id}/searches", this.publicId)
			.header("Authorization", "Bearer " + existingCitizen))
			.andExpect(status().isCreated())
			.andReturn();
		long sessionId = this.jsonMapper.readTree(startRes.getResponse().getContentAsString())
			.get("sessionId").asLong();

		// 해당 경보를 HIDDEN_MISSING으로 전환
		this.jdbc.update("UPDATE alerts SET visibility = 'HIDDEN_MISSING' WHERE alert_id = ?", this.publicId);

		// 기존 시민: 복구(200), 활성 조회(200), 위치 기록(200), 종료(200) 모두 유지
		this.mockMvc.perform(post("/api/alerts/{id}/searches", this.publicId)
			.header("Authorization", "Bearer " + existingCitizen))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.resumed").value(true));

		this.mockMvc.perform(get("/api/searches/active")
			.header("Authorization", "Bearer " + existingCitizen))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.sessionId").value(sessionId));

		OffsetDateTime now = OffsetDateTime.now(TimeConfig.KST);
		String trackBody = """
				{
				  "points": [
				    {
				      "clientSeq": 1,
				      "lat": 37.5006,
				      "lng": 127.0364,
				      "accuracyM": 10.0,
				      "recordedAt": "%s"
				    }
				  ]
				}
				""".formatted(now.minusSeconds(20));
		this.mockMvc.perform(post("/api/searches/{sessionId}/tracks", sessionId)
			.header("Authorization", "Bearer " + existingCitizen)
			.contentType(MediaType.APPLICATION_JSON)
			.content(trackBody))
			.andExpect(status().isOk());

		this.mockMvc.perform(patch("/api/searches/{sessionId}/finish", sessionId)
			.header("Authorization", "Bearer " + existingCitizen)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("COMPLETED"));

		// 신규 시민: HIDDEN_MISSING, HIDDEN_EXPIRED 모두 새 수색 시작만 409 ALERT_NOT_JOINABLE
		for (long hiddenId : List.of(this.publicId, this.hiddenMissingId, this.hiddenExpiredId)) {
			this.mockMvc.perform(post("/api/alerts/{id}/searches", hiddenId)
				.header("Authorization", "Bearer " + newCitizen))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.code").value("ALERT_NOT_JOINABLE"))
				.andExpect(jsonPath("$.message").value("현재 새 참여를 받지 않는 경보입니다."));

			// 제보, 밀집도, 공개 실시간 연결은 그대로 허용
			String reportBody = """
					{
					  "lat": 37.5008,
					  "lng": 127.0366,
					  "memo": "숨김 경보 목격 제보"
					}
					""";
			this.mockMvc.perform(post("/api/alerts/{id}/reports", hiddenId)
				.header("Authorization", "Bearer " + newCitizen)
				.contentType(MediaType.APPLICATION_JSON)
				.content(reportBody))
				.andExpect(status().isCreated());

			this.mockMvc.perform(get("/api/alerts/{id}/density", hiddenId))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.alertId").value(hiddenId));

			assertPublicWsPingPong(hiddenId);
		}
	}

	@Test
	@DisplayName("발길이 있는 경보 목록은 로그인 없이 번호만 주고, 검증 전이거나 해제된 경보는 뺀다")
	void footprintAlertsListsOnlyCitizenVisibleAlertIds() throws Exception {
		for (long id : List.of(this.publicId, this.pendingId, this.releasedId)) {
			this.jdbc.update("""
					INSERT INTO density_cells (alert_id, cell_hash, participant_count, level, updated_at)
					VALUES (?, 'wydm6fc4', 1, 1, now())
					""", id);
		}

		JsonNode body = this.jsonMapper.readTree(this.mockMvc.perform(get("/api/alerts/footprints"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString());

		assertThat(body.propertyNames()).containsExactly("alertIds");
		List<Long> ids = new ArrayList<>();
		body.get("alertIds").forEach((id) -> ids.add(id.asLong()));
		assertThat(ids).contains(this.publicId)
			.doesNotContain(this.hiddenMissingId, this.pendingId, this.releasedId);
	}

	@Test
	@DisplayName("Flyway: 004 마이그레이션(202612221100, 202612221110)이 003(202612221000) 뒤에 순서대로 적용된다")
	void flywayApplies004After003() {
		List<String> versions = this.jdbc.queryForList(
				"SELECT version FROM flyway_schema_history WHERE success = TRUE AND version IS NOT NULL ORDER BY installed_rank ASC",
				String.class);

		int idx003 = versions.indexOf("202612221000");
		int idx004Density = versions.indexOf("202612221100");
		int idx004Report = versions.indexOf("202612221110");

		assertThat(idx003).isGreaterThanOrEqualTo(0);
		assertThat(idx004Density).isGreaterThan(idx003);
		assertThat(idx004Report).isGreaterThan(idx004Density);
	}

	private void assertSameErrorResponse(MvcResult actual, MvcResult expected, int expectedStatus, String expectedCode)
			throws Exception {
		assertThat(actual.getResponse().getStatus()).isEqualTo(expectedStatus);
		assertThat(expected.getResponse().getStatus()).isEqualTo(expectedStatus);
		JsonNode actualJson = this.jsonMapper.readTree(actual.getResponse().getContentAsString());
		JsonNode expectedJson = this.jsonMapper.readTree(expected.getResponse().getContentAsString());
		assertThat(actualJson.get("code").asText()).isEqualTo(expectedCode);
		assertThat(actualJson.get("code").asText()).isEqualTo(expectedJson.get("code").asText());
		assertThat(actualJson.get("message").asText()).isEqualTo(expectedJson.get("message").asText());
	}

	private WsOutcome connectPublicWs(long alertId) throws Exception {
		BlockingQueue<String> messages = new LinkedBlockingQueue<>();
		CompletableFuture<Integer> closedCode = new CompletableFuture<>();
		HttpClient client = HttpClient.newHttpClient();
		WebSocket ws = client.newWebSocketBuilder()
			.buildAsync(URI.create("ws://localhost:" + this.port + "/ws/alerts/" + alertId), new WebSocket.Listener() {
				@Override
				public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
					messages.add(data.toString());
					webSocket.request(1);
					return null;
				}

				@Override
				public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
					closedCode.complete(statusCode);
					return null;
				}
			})
			.get(5, TimeUnit.SECONDS);
		int code = closedCode.get(5, TimeUnit.SECONDS);
		try {
			ws.abort();
		}
		catch (RuntimeException ignored) {
			// 이미 서버가 닫은 연결
		}
		return new WsOutcome(code, List.copyOf(messages));
	}

	private void assertPublicWsPingPong(long alertId) throws Exception {
		BlockingQueue<String> messages = new LinkedBlockingQueue<>();
		HttpClient client = HttpClient.newHttpClient();
		WebSocket ws = client.newWebSocketBuilder()
			.buildAsync(URI.create("ws://localhost:" + this.port + "/ws/alerts/" + alertId), new WebSocket.Listener() {
				@Override
				public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
					messages.add(data.toString());
					webSocket.request(1);
					return null;
				}
			})
			.get(5, TimeUnit.SECONDS);
		try {
			ws.sendText("{\"type\":\"PING\"}", true).get(5, TimeUnit.SECONDS);
			String reply = messages.poll(5, TimeUnit.SECONDS);
			assertThat(reply).isNotNull();
			assertThat(this.jsonMapper.readTree(reply).get("type").asText()).isEqualTo("PONG");
		}
		finally {
			ws.sendClose(WebSocket.NORMAL_CLOSURE, "done").get(5, TimeUnit.SECONDS);
		}
	}

	private long insertCollected(String visibility, boolean released, String safe182Id) {
		Timestamp now = Timestamp.from(Instant.now());
		return this.jdbc.queryForObject("""
				INSERT INTO alerts (source, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, released_at, safe182_id, visibility, coord_precision)
				VALUES ('SAFE182', ?, '가상구', '가상공원 정문', ?, ?, '가상 실종경보 원문', ?, ?, ?, ?, 'EXACT')
				RETURNING alert_id
				""", Long.class, released ? "RELEASED" : "ACTIVE", new BigDecimal("37.500600"),
				new BigDecimal("127.036400"), now, released ? now : null, safe182Id, visibility);
	}

	private int countRows(String table, long alertId) {
		Integer count = this.jdbc.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE alert_id = ?",
				Integer.class, alertId);
		return (count == null) ? 0 : count;
	}

	private void cleanUpTestRows() {
		List<Long> ids = this.jdbc.queryForList(
				"SELECT alert_id FROM alerts WHERE safe182_id LIKE '9501%'", Long.class);
		for (Long id : ids) {
			this.reportPurgeService.purgeByAlertId(id);
			this.searchDensityPurgeService.purgeByAlertId(id);
			this.searchPurgeService.purgeByAlertId(id);
			this.jdbc.update("DELETE FROM search_sessions WHERE alert_id = ?", id);
			this.jdbc.update("DELETE FROM alerts WHERE alert_id = ?", id);
		}
	}

	private String demoToken(String role, int slot) throws Exception {
		MvcResult res = this.mockMvc.perform(post("/api/auth/demo")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"role\":\"" + role + "\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn();
		return this.jsonMapper.readTree(res.getResponse().getContentAsString()).get("accessToken").asText();
	}

	private record WsOutcome(int closeCode, List<String> messages) {
	}

}
