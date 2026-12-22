package com.ondongne.alert.release;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.WebSocket;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import com.ondongne.alert.application.AlertIssuedEvent;
import com.ondongne.alert.application.AppearanceExtractionService;
import com.ondongne.alert.domain.ExtractedAppearance;
import com.ondongne.alert.domain.PurgeStatus;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import com.ondongne.alert.sync.CollectedAlertUpserter;
import com.ondongne.alert.sync.DisasterSmsCollector;
import com.ondongne.alert.sync.ExpiryChecker;
import com.ondongne.alert.sync.MissTracker;
import com.ondongne.alert.sync.MissingAlertFilter;
import com.ondongne.alert.sync.Safe182Collector;
import com.ondongne.alert.sync.SourceStateService;
import com.ondongne.alert.sync.SyncCallRecorder;
import com.ondongne.alert.sync.SyncProperties;
import com.ondongne.alert.sync.SyncTestSupport;
import com.ondongne.alert.sync.infra.DisasterSmsClient;
import com.ondongne.alert.sync.infra.Safe182Client;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 005 T034 해제 경합 (research 11 T-2, T-6). 해제 확정 뒤에 늦게 도착한 요청, 착의 추출 결과, 다시 수집, 재접속이 해제된 경보를
 * 되살리지 않는지, 그리고 공식 해제가 아닌 일(수집 실패, 누락, 기한 만료, 112 안내 문자)은 해제를 만들지 않는지 본다. 해제는 실제
 * 관리자 API로 한다. 공공 출처는 가짜 서버다. 값은 모두 가상이다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@DisplayName("T-2·T-6 해제 경합: 늦은 요청과 재접속이 해제된 경보를 되살리지 않는다")
class ReleaseRaceTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	@LocalServerPort
	int port;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	MissingAlertFilter filter;

	@Autowired
	CollectedAlertUpserter upserter;

	@Autowired
	MissTracker missTracker;

	@Autowired
	ExpiryChecker expiryChecker;

	@Autowired
	SyncCallRecorder recorder;

	@Autowired
	SourceStateService sourceStateService;

	@Autowired
	FakeAppearanceExtractor extractor;

	@Autowired
	AppearanceExtractionService extractionService;

	@Autowired
	ReleasePurgeRunner purgeRunner;

	private AlertCleanup cleanup;

	private long lastCallId;

	private long lastReportId;

	private long lastSessionId;

	private Clock clock;

	private LocalDate today;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.lastReportId = this.jdbc.queryForObject("SELECT coalesce(max(report_id), 0) FROM reports", Long.class);
		this.lastSessionId = this.jdbc.queryForObject("SELECT coalesce(max(session_id), 0) FROM search_sessions",
				Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
		this.today = LocalDate.now(this.clock);
	}

	@AfterEach
	void restore() {
		this.extractor.reset();
		this.jdbc.update("DELETE FROM reports WHERE report_id > ?", this.lastReportId);
		this.jdbc.update("DELETE FROM track_points WHERE session_id > ?", this.lastSessionId);
		this.jdbc.update("DELETE FROM search_sessions WHERE session_id > ?", this.lastSessionId);
		this.cleanup.restore();
		this.jdbc.update("DELETE FROM sync_calls WHERE call_id > ?", this.lastCallId);
		this.jdbc.update("""
				UPDATE source_states SET verified = FALSE, verified_at = NULL, verified_by = NULL,
				       unverified_reason = 'NO_DATA_YET', last_call_at = NULL, last_result = NULL,
				       last_success_at = NULL, consecutive_failures = 0
				""");
	}

	@Test
	@DisplayName("T-2: 해제 뒤 수색 시작은 404 ALERT_NOT_FOUND, 위치 전송·수색 종료·제보 등록은 409 ALERT_RELEASED이고 새 기록이 생기지 않는다")
	void lateRequestsAreRejected() throws Exception {
		long alertId = insertPublicAlert("T034-R1");
		String admin = login("ADMIN", 1);
		String searcher = login("USER", 1);
		String latecomer = login("USER", 2);
		long sessionId = this.jsonMapper
			.readTree(this.mockMvc.perform(post("/api/alerts/{id}/searches", alertId).header("Authorization", bearer(searcher)))
				.andExpect(status().isCreated())
				.andReturn()
				.getResponse()
				.getContentAsString())
			.get("sessionId")
			.asLong();

		release(alertId, admin);

		this.mockMvc.perform(post("/api/alerts/{id}/searches", alertId).header("Authorization", bearer(latecomer)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.code").value("ALERT_NOT_FOUND"));
		this.mockMvc
			.perform(post("/api/searches/{id}/tracks", sessionId).header("Authorization", bearer(searcher))
				.contentType(MediaType.APPLICATION_JSON)
				.content(trackBody()))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));
		this.mockMvc
			.perform(patch("/api/searches/{id}/finish", sessionId).header("Authorization", bearer(searcher))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));
		this.mockMvc
			.perform(post("/api/alerts/{id}/reports", alertId).header("Authorization", bearer(latecomer))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"lat\":37.5665,\"lng\":126.978,\"memo\":\"가상 늦은 제보\"}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("ALERT_RELEASED"));

		assertThat(count("SELECT count(*) FROM track_points WHERE session_id = ?", sessionId)).isZero();
		assertThat(count("SELECT count(*) FROM reports WHERE alert_id = ?", alertId)).isZero();
		assertThat(count("SELECT count(*) FROM search_sessions WHERE alert_id = ? AND status = 'ACTIVE'", alertId))
			.isZero();
		assertThat(alertStatus(alertId)).isEqualTo("RELEASED");
	}

	@Test
	@DisplayName("T-6 (1): 해제 뒤 도착한 착의 추출 결과는 저장하지 않고, 파기된 실종자·착의·목격 장소·좌표를 되살리지 않는다")
	void lateExtractionIsSkipped(CapturedOutput output) throws Exception {
		String raw = "[가상경찰서] 가상공원 정문에서 가○○씨(남, 79세)를 찾습니다. 빨간 후드티, 검정 운동화";
		long alertId = insertRegionAlertWithPendingAppearance("T034-E1", raw);
		CountDownLatch released = new CountDownLatch(1);
		CountDownLatch started = new CountDownLatch(1);
		this.extractor.behave((text) -> {
			started.countDown();
			awaitQuietly(released);
			return Optional.of(new ExtractedAppearance(null, null, "빨간 후드티", null, "검정 운동화", null, "가상공원 정문",
					"가○○", "남", 79));
		});

		this.extractionService.onAlertIssued(new AlertIssuedEvent(alertId));
		assertThat(started.await(5, TimeUnit.SECONDS)).isTrue();
		release(alertId, login("ADMIN", 1));
		released.countDown();

		await().atMost(Duration.ofSeconds(5))
			.until(() -> output.getAll().contains("alertId=" + alertId + " status=skipped_released"));
		// 해제 때 경보 쪽 파기(US2)가 실종자·착의 행을 지웠고, 늦은 결과가 아무것도 되살리지 않는다
		assertThat(count("SELECT count(*) FROM missing_persons WHERE alert_id = ?", alertId)).isZero();
		assertThat(count("""
				SELECT count(*) FROM appearances p JOIN missing_persons m ON m.person_id = p.person_id
				WHERE m.alert_id = ?
				""", alertId)).isZero();
		Map<String, Object> alert = this.jdbc.queryForMap(
				"SELECT status, raw_message, last_seen_addr, last_seen_lat, coord_precision FROM alerts WHERE alert_id = ?",
				alertId);
		assertThat(alert).containsEntry("status", "RELEASED")
			.containsEntry("raw_message", null)
			.containsEntry("last_seen_addr", null)
			.containsEntry("last_seen_lat", null)
			.containsEntry("coord_precision", "NONE");
	}

	@Test
	@DisplayName("T-6 (2): 해제한 경보와 같은 출처 레코드 번호를 다시 수집해도 ACTIVE로 되살아나지 않고 행도 늘지 않는다")
	void recollectDoesNotRevive() throws Exception {
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9340021", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9340021", this.today))));
		respondJson(sources.disasterSms(), todaySms("보신 분은 112"));
		respondJson(sources.disasterSms(), todaySms("보신 분은 112"));
		Safe182Collector safe182 = safe182Collector(sources);
		DisasterSmsCollector sms = disasterSmsCollector(sources);
		safe182.collect();
		sms.collect();
		long safe182AlertId = this.jdbc.queryForObject(
				"SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = '9340021'", Long.class);
		long smsAlertId = this.jdbc.queryForObject(
				"SELECT alert_id FROM alerts WHERE source = 'DISASTER_SMS' AND msg_sn = '900001'", Long.class);
		String admin = login("ADMIN", 1);

		release(safe182AlertId, admin);
		release(smsAlertId, admin);
		// 문자는 직전 성공 시각 이후만 받으므로, 같은 문자를 다시 받게 기준을 지운다
		this.jdbc.update("UPDATE source_states SET last_success_at = NULL WHERE source = 'DISASTER_SMS'");
		safe182.collect();
		sms.collect();

		assertThat(alertStatus(safe182AlertId)).isEqualTo("RELEASED");
		assertThat(alertStatus(smsAlertId)).isEqualTo("RELEASED");
		assertThat(count("SELECT count(*) FROM alerts WHERE source = 'SAFE182' AND safe182_id = ?", "9340021"))
			.isEqualTo(1);
		assertThat(count("SELECT count(*) FROM alerts WHERE source = 'DISASTER_SMS' AND msg_sn = ?", "900001"))
			.isEqualTo(1);
		assertThat(this.jdbc.queryForList(
				"SELECT skipped_released_count FROM sync_calls WHERE call_id > ? ORDER BY call_id OFFSET 2",
				Integer.class, this.lastCallId))
			.containsExactly(1, 1);
		sources.verify();
	}

	@Test
	@DisplayName("T-6 (3): 첫 파기 뒤 커밋된 위치 기록은 확인 파기가 지우고, 그 주기에는 COMPLETED가 되지 않으며 다음 주기에 완료된다")
	void verifyPurgesLateTrackWrite() throws Exception {
		long alertId = insertPublicAlert("T034-V1");
		JsonNode released = release(alertId, login("ADMIN", 1));
		long releaseId = released.get("releases").get(0).get("releaseId").asLong();
		assertThat(released.get("releases").get(0).get("purgeStatus").asString()).isEqualTo("VERIFYING");
		int searchDeletedBefore = searchStepDeleted(releaseId);

		// 해제 직전에 활성 확인을 통과한 위치 저장이 첫 파기 뒤에 커밋된 상황
		long lateSession = insertActiveSearch(alertId, 9_990_341L);
		assertThat(countTrackPoints(lateSession)).isEqualTo(1);

		OffsetDateTime verifyAfter = this.jdbc.queryForObject(
				"SELECT verify_after FROM alert_releases WHERE release_id = ?", OffsetDateTime.class, releaseId);
		OffsetDateTime firstVerify = verifyAfter.plusSeconds(1);
		assertThat(this.purgeRunner.runOnce(releaseId, firstVerify)).isEqualTo(PurgeStatus.VERIFYING);
		assertThat(countTrackPoints(lateSession)).isZero();
		assertThat(searchStepDeleted(releaseId)).isGreaterThan(searchDeletedBefore);
		assertThat(this.jdbc.queryForObject("SELECT completed_at FROM alert_releases WHERE release_id = ?",
				OffsetDateTime.class, releaseId))
			.isNull();

		OffsetDateTime next = this.jdbc.queryForObject(
				"SELECT next_attempt_at FROM alert_releases WHERE release_id = ?", OffsetDateTime.class, releaseId);
		assertThat(next).isAfter(firstVerify);
		assertThat(this.purgeRunner.runOnce(releaseId, next)).isEqualTo(PurgeStatus.COMPLETED);
		assertThat(alertStatus(alertId)).isEqualTo("RELEASED");
	}

	@Test
	@DisplayName("T-6 (4): 해제 뒤 공개 실시간에 다시 연결하면 바로 ALERT_RELEASED를 받고 닫힌다")
	void reconnectGetsReleased() throws Exception {
		long alertId = insertPublicAlert("T034-W1");
		release(alertId, login("ADMIN", 1));

		BlockingQueue<String> messages = new LinkedBlockingQueue<>();
		CompletableFuture<Integer> closed = new CompletableFuture<>();
		WebSocket ws = HttpClient.newHttpClient()
			.newWebSocketBuilder()
			.buildAsync(URI.create("ws://localhost:" + this.port + "/ws/alerts/" + alertId), new WebSocket.Listener() {
				@Override
				public CompletionStage<?> onText(WebSocket webSocket, CharSequence data, boolean last) {
					messages.add(data.toString());
					webSocket.request(1);
					return null;
				}

				@Override
				public CompletionStage<?> onClose(WebSocket webSocket, int statusCode, String reason) {
					closed.complete(statusCode);
					return null;
				}
			})
			.get(5, TimeUnit.SECONDS);

		String first = messages.poll(5, TimeUnit.SECONDS);
		assertThat(first).isNotNull();
		JsonNode frame = this.jsonMapper.readTree(first);
		assertThat(frame.get("type").asString()).isEqualTo("ALERT_RELEASED");
		assertThat(frame.get("alertId").asLong()).isEqualTo(alertId);
		assertThat(closed.get(5, TimeUnit.SECONDS)).isEqualTo(WebSocket.NORMAL_CLOSURE);
		ws.abort();
	}

	@Test
	@DisplayName("T-6 (5): 수집 실패, 안전Dream 2회 연속 누락, 표시 기한 만료, \"발견 시 112 신고\" 문자는 해제를 만들지 않는다")
	void nonReleaseEventsDoNotRelease() {
		this.jdbc.update("UPDATE source_states SET verified = TRUE, verified_at = now(), unverified_reason = NULL "
				+ "WHERE source = 'SAFE182'");
		MockSources sources = mockSources();
		List<Safe182Row> both = List.of(Safe182Row.of("9340051", this.today), Safe182Row.of("9340052", this.today));
		respondJson(sources.safe182(), safe182Json(both));
		respondStatus(sources.safe182(), HttpStatus.INTERNAL_SERVER_ERROR);
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9340051", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9340051", this.today))));
		respondJson(sources.disasterSms(), todaySms("발견 시 112 신고 바랍니다"));
		Safe182Collector safe182 = safe182Collector(sources);

		safe182.collect();
		safe182.collect();
		safe182.collect();
		safe182.collect();
		disasterSmsCollector(sources).collect();
		long keptId = this.jdbc.queryForObject(
				"SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = '9340051'", Long.class);
		long missedId = this.jdbc.queryForObject(
				"SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = '9340052'", Long.class);
		long smsId = this.jdbc.queryForObject(
				"SELECT alert_id FROM alerts WHERE source = 'DISASTER_SMS' AND msg_sn = '900001'", Long.class);
		OffsetDateTime now = OffsetDateTime.now(this.clock);
		this.jdbc.update("UPDATE alerts SET expires_at = ? WHERE alert_id = ?", now.minusHours(1), keptId);
		this.expiryChecker.hideExpired(now);

		assertThat(this.jdbc.queryForList("SELECT result FROM sync_calls WHERE call_id > ? AND source = 'SAFE182' "
				+ "ORDER BY call_id", String.class, this.lastCallId))
			.element(1)
			.isNotEqualTo("OK");
		assertThat(visibility(missedId)).isEqualTo("HIDDEN_MISSING");
		assertThat(visibility(keptId)).isEqualTo("HIDDEN_EXPIRED");
		for (long alertId : List.of(keptId, missedId, smsId)) {
			assertThat(alertStatus(alertId)).as("alert %d status", alertId).isEqualTo("ACTIVE");
			assertThat(count("SELECT count(*) FROM alert_releases WHERE alert_id = ?", alertId)).isZero();
		}
		sources.verify();
	}

	private long insertPublicAlert(String key) {
		Timestamp now = Timestamp.from(Instant.now());
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, msg_sn, visibility, coord_precision, miss_count,
				                    last_seen_in_source_at, expires_at)
				VALUES ('DISASTER_SMS', FALSE, 'ACTIVE', '서울특별시 가상구', '가상동 1', 37.5665, 126.978, ?, ?, ?, 'PUBLIC',
				        'EXACT', 0, ?, ?)
				RETURNING alert_id
				""", Long.class, "[가상] " + key + " 원문", now, key, now,
				Timestamp.from(Instant.now().plus(6, ChronoUnit.DAYS)));
		this.jdbc.update("INSERT INTO missing_persons (alert_id, missing_at, name_masked, gender, age) "
				+ "VALUES (?, ?, '가○○', 'M', 79)", alertId, now);
		return alertId;
	}

	/** 장소가 비어 있고 지역 좌표(REGION)인 수집 경보와, 추출을 기다리는 착의. 실종자 항목도 비어 있다. */
	private long insertRegionAlertWithPendingAppearance(String key, String raw) {
		Timestamp now = Timestamp.from(Instant.now());
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, status, region_name, last_seen_addr, last_seen_lat, last_seen_lng,
				                    raw_message, issued_at, msg_sn, visibility, coord_precision, miss_count,
				                    last_seen_in_source_at, expires_at)
				VALUES ('DISASTER_SMS', FALSE, 'ACTIVE', '서울특별시 가상구', NULL, 37.5665, 126.978, ?, ?, ?, 'PUBLIC',
				        'REGION', 0, ?, ?)
				RETURNING alert_id
				""", Long.class, raw, now, key, now, Timestamp.from(Instant.now().plus(6, ChronoUnit.DAYS)));
		long personId = this.jdbc.queryForObject(
				"INSERT INTO missing_persons (alert_id, missing_at) VALUES (?, ?) RETURNING person_id", Long.class,
				alertId, now);
		this.jdbc.update("INSERT INTO appearances (person_id, extract_status) VALUES (?, 'PENDING')", personId);
		return alertId;
	}

	private JsonNode release(long alertId, String adminToken) throws Exception {
		String body = this.mockMvc
			.perform(post("/api/admin/alerts/{id}/release", alertId).header("Authorization", bearer(adminToken))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"reason\":\"FOUND\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.alreadyReleased").value(false))
			.andReturn()
			.getResponse()
			.getContentAsString();
		return this.jsonMapper.readTree(body);
	}

	private String login(String role, int slot) throws Exception {
		String body = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\",\"slot\":" + slot + "}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return this.jsonMapper.readTree(body).get("accessToken").asString();
	}

	private static String bearer(String token) {
		return "Bearer " + token;
	}

	private String trackBody() {
		OffsetDateTime at = OffsetDateTime.now(KST).minusSeconds(20);
		return """
				{"points":[{"clientSeq":1,"lat":37.5665,"lng":126.978,"accuracyM":10.0,"recordedAt":"%s"}]}
				""".formatted(at);
	}

	private Safe182Collector safe182Collector(MockSources sources) {
		SyncProperties properties = keyedProperties();
		return new Safe182Collector(new Safe182Client(sources.clients(), properties, this.jsonMapper, this.clock),
				this.upserter, this.missTracker, this.recorder, this.sourceStateService, properties, this.clock);
	}

	private DisasterSmsCollector disasterSmsCollector(MockSources sources) {
		SyncProperties properties = keyedProperties();
		return new DisasterSmsCollector(
				new DisasterSmsClient(sources.clients(), properties, this.jsonMapper, this.clock), this.filter,
				this.upserter, this.recorder, this.sourceStateService, properties, this.clock);
	}

	/** 고정 실종 문자의 발송 날짜를 오늘로, 끝 안내 문구를 {@code ending}으로 바꾼다. */
	private String todaySms(String ending) {
		String day = this.today.format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
		return fixture("disaster-sms-missing.json").replace("2026/12/22", day).replace("보신 분은 112", ending);
	}

	private String alertStatus(long alertId) {
		return this.jdbc.queryForObject("SELECT status FROM alerts WHERE alert_id = ?", String.class, alertId);
	}

	private int searchStepDeleted(long releaseId) {
		return this.jdbc.queryForObject(
				"SELECT deleted_count FROM release_purge_steps WHERE release_id = ? AND domain = 'SEARCH'",
				Integer.class, releaseId);
	}

	private String visibility(long alertId) {
		return this.jdbc.queryForObject("SELECT visibility FROM alerts WHERE alert_id = ?", String.class, alertId);
	}

	private int count(String sql, Object... args) {
		return this.jdbc.queryForObject(sql, Integer.class, args);
	}

	private static void awaitQuietly(CountDownLatch latch) {
		try {
			latch.await(10, TimeUnit.SECONDS);
		}
		catch (InterruptedException ex) {
			Thread.currentThread().interrupt();
		}
	}

}
