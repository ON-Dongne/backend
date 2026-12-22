package com.ondongne.alert.sync;

import java.net.SocketTimeoutException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.SourceState;
import com.ondongne.alert.domain.SyncResult;
import com.ondongne.alert.domain.UnverifiedReason;
import com.ondongne.alert.domain.VerificationResult;
import com.ondongne.alert.sync.infra.DisasterSmsClient;
import com.ondongne.alert.sync.infra.SyncHttpClients;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import com.ondongne.common.error.BusinessException;
import com.ondongne.common.error.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withStatus;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * T-5 (US2): 호출마다 비식별 기록이 한 행 남고, 출처 상태(연속 실패, 미검증 사유)가 바뀌며, 관리자가 변환을 확인해야 출처가
 * 검증된다. 공공 API는 부르지 않고 가짜 서버가 고정 응답을 돌려준다. 원문·이름·주소는 모두 가상 값이다. 수집은 건마다 따로
 * 트랜잭션을 열어서 이 테스트는 끝나면 넣은 행과 출처 상태를 직접 되돌린다.
 */
@AutoConfigureMockMvc
@DisplayName("T-5 호출 기록과 출처 검증")
class SyncCallRecordTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private static final long ADMIN_ID = 9_990_001L;

	@Autowired
	MockMvc mockMvc;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	MissingAlertFilter filter;

	@Autowired
	CollectedAlertUpserter upserter;

	@Autowired
	SyncCallRecorder recorder;

	@Autowired
	SourceStateService sourceStateService;

	@Autowired
	SyncCallCleanup cleanupJob;

	@Autowired
	FakeAppearanceExtractor extractor;

	private AlertCleanup cleanup;

	private long lastCallId;

	private Clock clock;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
	}

	@AfterEach
	void restore() {
		this.extractor.reset();
		this.jdbc.update("DELETE FROM appearances WHERE person_id IN (SELECT person_id FROM missing_persons p "
				+ "JOIN alerts a USING (alert_id) WHERE a.source <> 'TEST')");
		this.cleanup.restore();
		this.jdbc.update("DELETE FROM sync_calls WHERE call_id > ?", this.lastCallId);
		this.jdbc.update("""
				UPDATE source_states SET verified = FALSE, verified_at = NULL, verified_by = NULL,
				       unverified_reason = 'NO_DATA_YET', last_call_at = NULL, last_result = NULL,
				       last_success_at = NULL, consecutive_failures = 0
				""");
	}

	@Test
	@DisplayName("정상 0건은 OK_EMPTY 한 행이고 연속 실패가 0이다")
	void emptyResponseLeavesOneOkEmptyRow() {
		MockSources sources = mockSources();
		respondFixture(sources.disasterSms(), "disaster-sms-empty.json");

		collector(sources, true).collect();

		List<Map<String, Object>> rows = newCalls();
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).get("result")).isEqualTo("OK_EMPTY");
		assertThat(((Number) rows.get(0).get("received_count")).intValue()).isZero();
		SourceState state = this.sourceStateService.get(AlertSource.DISASTER_SMS);
		assertThat(state.getConsecutiveFailures()).isZero();
		assertThat(state.getLastSuccessAt()).isNotNull();
		assertThat(state.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);
		sources.verify();
	}

	@Test
	@DisplayName("키가 없으면 호출하지 않고 SKIPPED_NO_KEY 한 행, 사유 KEY_PENDING")
	void missingKeyLeavesSkippedRow() {
		MockSources sources = mockSources();

		collector(sources, false).collect();

		List<Map<String, Object>> rows = newCalls();
		assertThat(rows).hasSize(1);
		assertThat(rows.get(0).get("result")).isEqualTo("SKIPPED_NO_KEY");
		SourceState state = this.sourceStateService.get(AlertSource.DISASTER_SMS);
		assertThat(state.getUnverifiedReason()).isEqualTo(UnverifiedReason.KEY_PENDING);
		assertThat(state.getConsecutiveFailures()).isZero();
		sources.verify();
	}

	@Test
	@DisplayName("HTTP 오류·시간 초과·해석 실패는 각각 한 행이고 연속 실패가 오르며, 3회째에 SOURCE_DOWN이 된다")
	void failuresCountUpAndMarkSourceDownOnThird() {
		MockSources sources = mockSources();
		respondStatus(sources.disasterSms(), HttpStatus.SERVICE_UNAVAILABLE);
		sources.disasterSms().expect(anything()).andRespond((request) -> {
			throw new SocketTimeoutException("read timed out");
		});
		sources.disasterSms().expect(anything()).andRespond(withSuccess("{not json", MediaType.APPLICATION_JSON));
		DisasterSmsCollector collector = collector(sources, true);

		collector.collect();
		SourceState first = this.sourceStateService.get(AlertSource.DISASTER_SMS);
		assertThat(first.getConsecutiveFailures()).isEqualTo(1);
		assertThat(first.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);

		collector.collect();
		SourceState second = this.sourceStateService.get(AlertSource.DISASTER_SMS);
		assertThat(second.getConsecutiveFailures()).isEqualTo(2);
		assertThat(second.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);

		collector.collect();
		SourceState third = this.sourceStateService.get(AlertSource.DISASTER_SMS);
		assertThat(third.getConsecutiveFailures()).isEqualTo(3);
		assertThat(third.getUnverifiedReason()).isEqualTo(UnverifiedReason.SOURCE_DOWN);
		assertThat(third.getLastSuccessAt()).isNull();

		assertThat(newCalls()).extracting((row) -> row.get("result"))
			.containsExactly("HTTP_ERROR", "TIMEOUT", "PARSE_ERROR");
		assertThat(newCalls().get(0).get("source_code")).isEqualTo("503");
		sources.verify();
	}

	@Test
	@DisplayName("하루 호출 한도 초과(게이트웨이 22를 정상·오류 상태로, HTTP 429)는 RATE_LIMITED이고 3회 연속이어도 SOURCE_DOWN이 아니다 (T064)")
	void rateLimitIsRecordedApart() {
		MockSources sources = mockSources();
		String limit = gatewayXml("LIMITED_NUMBER_OF_SERVICE_REQUESTS_EXCEEDS_ERROR", "22");
		sources.disasterSms().expect(anything()).andRespond(withSuccess(limit, MediaType.TEXT_XML));
		sources.disasterSms()
			.expect(anything())
			.andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE).contentType(MediaType.TEXT_XML).body(limit));
		respondStatus(sources.disasterSms(), HttpStatus.TOO_MANY_REQUESTS);
		DisasterSmsCollector collector = collector(sources, true);

		collector.collect();
		collector.collect();
		collector.collect();

		SourceState state = this.sourceStateService.get(AlertSource.DISASTER_SMS);
		assertThat(state.getLastResult()).isEqualTo(SyncResult.RATE_LIMITED);
		assertThat(state.getConsecutiveFailures()).isEqualTo(3);
		assertThat(state.getUnverifiedReason()).isEqualTo(UnverifiedReason.NO_DATA_YET);
		assertThat(newCalls()).extracting((row) -> row.get("result"))
			.containsExactly("RATE_LIMITED", "RATE_LIMITED", "RATE_LIMITED");
		assertThat(newCalls()).extracting((row) -> row.get("source_code")).containsExactly("22", "22", "429");
		sources.verify();
	}

	@Test
	@DisplayName("게이트웨이의 다른 XML 오류는 HTTP_ERROR와 그 코드로 남고, 오류 상태의 다른 XML 오류는 HTTP 상태로 남는다 (T064)")
	void otherGatewayErrorsStayHttpError() {
		MockSources sources = mockSources();
		String expired = gatewayXml("DEADLINE_HAS_EXPIRED_ERROR", "31");
		sources.disasterSms().expect(anything()).andRespond(withSuccess(expired, MediaType.TEXT_XML));
		sources.disasterSms()
			.expect(anything())
			.andRespond(withStatus(HttpStatus.UNAUTHORIZED).contentType(MediaType.TEXT_XML).body(expired));
		DisasterSmsCollector collector = collector(sources, true);

		collector.collect();
		collector.collect();

		assertThat(newCalls()).extracting((row) -> row.get("result")).containsExactly("HTTP_ERROR", "HTTP_ERROR");
		assertThat(newCalls()).extracting((row) -> row.get("source_code")).containsExactly("31", "401");
		assertThat(this.sourceStateService.get(AlertSource.DISASTER_SMS).getUnverifiedReason())
			.isEqualTo(UnverifiedReason.KEY_INVALID);
		sources.verify();
	}

	/** 재난안전데이터공유플랫폼 오픈API 에러코드 표의 게이트웨이 XML 오류 모양. */
	private static String gatewayXml(String authMsg, String reasonCode) {
		return "<OpenAPI_ServiceResponse><cmmMsgHeader><errMsg>SERVICE ERROR</errMsg><returnAuthMsg>" + authMsg
				+ "</returnAuthMsg><returnReasonCode>" + reasonCode + "</returnReasonCode></cmmMsgHeader>"
				+ "</OpenAPI_ServiceResponse>";
	}

	@Test
	@DisplayName("401·403은 첫 회부터 KEY_INVALID다")
	void unauthorizedIsKeyInvalid() {
		MockSources sources = mockSources();
		respondStatus(sources.disasterSms(), HttpStatus.UNAUTHORIZED);

		collector(sources, true).collect();

		assertThat(this.sourceStateService.get(AlertSource.DISASTER_SMS).getUnverifiedReason())
			.isEqualTo(UnverifiedReason.KEY_INVALID);
		sources.verify();
	}

	@Test
	@DisplayName("0건·오류·실종경보 1건을 차례로 받으면 기록 세 줄이 남고, 기록에는 실명·좌표·원문이 없다")
	void threeCallsThreeRowsWithoutPersonalData() {
		MockSources sources = mockSources();
		respondFixture(sources.disasterSms(), "disaster-sms-empty.json");
		respondStatus(sources.disasterSms(), HttpStatus.BAD_GATEWAY);
		// 첫 호출의 성공 시각 뒤에 보낸 문자여야 세 번째 호출이 넘겨받는다
		respondJson(sources.disasterSms(),
				smsSentAt(OffsetDateTime.now(KST).format(DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss"))));
		DisasterSmsCollector collector = collector(sources, true);

		collector.collect();
		collector.collect();
		collector.collect();

		List<Map<String, Object>> rows = newCalls();
		assertThat(rows).extracting((row) -> row.get("result")).containsExactly("OK_EMPTY", "HTTP_ERROR", "OK");
		Map<String, Object> ok = rows.get(2);
		assertThat(((Number) ok.get("received_count")).intValue()).isEqualTo(2);
		assertThat(((Number) ok.get("matched_count")).intValue()).isEqualTo(1);
		assertThat(((Number) ok.get("created_count")).intValue()).isEqualTo(1);

		List<String> columns = this.jdbc.queryForList("""
				SELECT column_name FROM information_schema.columns WHERE table_name = 'sync_calls'
				""", String.class);
		assertThat(columns).noneMatch((c) -> c.contains("name") || c.contains("lat") || c.contains("lng")
				|| c.contains("raw") || c.contains("message") || c.contains("addr") || c.contains("photo"));
		// 시각 열은 검사에서 뺀다. 실행 시각의 초가 37이면 "…:37.123"처럼 좌표 조각과 같은 글자가 생겨 우연히 실패한다(T063).
		// 대신 두 열이 시각 값인지는 따로 본다.
		for (Map<String, Object> row : rows) {
			assertThat(row.get("started_at")).isInstanceOfAny(Timestamp.class, OffsetDateTime.class);
			assertThat(row.get("finished_at")).isInstanceOfAny(Timestamp.class, OffsetDateTime.class);
		}
		String dump = rows.stream()
			.map((row) -> row.entrySet()
				.stream()
				.filter((e) -> !"started_at".equals(e.getKey()) && !"finished_at".equals(e.getKey()))
				.toList())
			.toList()
			.toString();
		assertThat(dump).doesNotContain("가○○", "가상공원", "가상구", "찾습니다", "test-key", "37.", "126.");
		sources.verify();
	}

	@Test
	@DisplayName("관리자 \"변환 맞음\": 출처가 검증되고 대기 경보는 PUBLIC, 기한 지난 대기 경보는 HIDDEN_EXPIRED")
	void verifyCorrectPublishesPendingAlerts() {
		long alertId = collectOnePending();
		long expired = insertPendingAlert(AlertSource.DISASTER_SMS, "800001", OffsetDateTime.now(KST).minusDays(1));
		long otherSource = insertPendingAlert(AlertSource.SAFE182, "8000001", OffsetDateTime.now(KST).plusDays(3));

		SourceState state = this.sourceStateService.verify(AlertSource.DISASTER_SMS, alertId,
				VerificationResult.CORRECT, ADMIN_ID);

		assertThat(state.isVerified()).isTrue();
		assertThat(state.getVerifiedBy()).isEqualTo(ADMIN_ID);
		assertThat(state.getVerifiedAt()).isNotNull();
		assertThat(state.getUnverifiedReason()).isNull();
		assertThat(visibility(alertId)).isEqualTo("PUBLIC");
		assertThat(visibility(expired)).isEqualTo("HIDDEN_EXPIRED");
		assertThat(visibility(otherSource)).isEqualTo("PENDING_REVIEW");
	}

	@Test
	@DisplayName("관리자 \"변환 틀림\": 출처는 MAPPING_WRONG으로 남고 경보는 그대로이며, 다음 호출에도 사유가 바뀌지 않는다")
	void verifyWrongKeepsAlertsPending() {
		long alertId = collectOnePending();

		SourceState state = this.sourceStateService.verify(AlertSource.DISASTER_SMS, alertId,
				VerificationResult.WRONG, ADMIN_ID);

		assertThat(state.isVerified()).isFalse();
		assertThat(state.getUnverifiedReason()).isEqualTo(UnverifiedReason.MAPPING_WRONG);
		assertThat(visibility(alertId)).isEqualTo("PENDING_REVIEW");

		MockSources sources = mockSources();
		respondFixture(sources.disasterSms(), "disaster-sms-empty.json");
		collector(sources, true).collect();
		assertThat(this.sourceStateService.get(AlertSource.DISASTER_SMS).getUnverifiedReason())
			.isEqualTo(UnverifiedReason.MAPPING_WRONG);
	}

	@Test
	@DisplayName("다른 출처 경보면 ALERT_NOT_FOUND, 이미 검증된 출처면 SOURCE_ALREADY_VERIFIED")
	void verifyRejectsWrongSourceAndRepeat() {
		long alertId = collectOnePending();

		assertThatThrownBy(() -> this.sourceStateService.verify(AlertSource.SAFE182, alertId,
				VerificationResult.CORRECT, ADMIN_ID))
			.isInstanceOfSatisfying(BusinessException.class,
					(ex) -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ALERT_NOT_FOUND));
		assertThatThrownBy(() -> this.sourceStateService.verify(AlertSource.DISASTER_SMS, Long.MAX_VALUE,
				VerificationResult.CORRECT, ADMIN_ID))
			.isInstanceOfSatisfying(BusinessException.class,
					(ex) -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.ALERT_NOT_FOUND));

		this.sourceStateService.verify(AlertSource.DISASTER_SMS, alertId, VerificationResult.CORRECT, ADMIN_ID);
		assertThatThrownBy(() -> this.sourceStateService.verify(AlertSource.DISASTER_SMS, alertId,
				VerificationResult.CORRECT, ADMIN_ID))
			.isInstanceOfSatisfying(BusinessException.class,
					(ex) -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.SOURCE_ALREADY_VERIFIED));
	}

	@Test
	@DisplayName("관리자 API로 변환을 확인하면 200·no-store로 출처 상태를 돌려주고, 대기 경보가 시민 상세에 나온다")
	void verifyEndpointPublishesAlert() throws Exception {
		long alertId = collectOnePending();
		this.mockMvc.perform(get("/api/alerts/" + alertId)).andExpect(status().isNotFound());
		String token = login("ADMIN");

		this.mockMvc
			.perform(post("/api/admin/sync/sources/DISASTER_SMS/verify")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertId\":" + alertId + ",\"result\":\"CORRECT\"}"))
			.andExpect(status().isOk())
			.andExpect(header().string(HttpHeaders.CACHE_CONTROL, "no-store"))
			.andExpect(jsonPath("$.source").value("DISASTER_SMS"))
			.andExpect(jsonPath("$.verified").value(true))
			.andExpect(jsonPath("$.unverifiedReason").doesNotExist())
			.andExpect(jsonPath("$.verifiedAt").isNotEmpty())
			.andExpect(jsonPath("$.health").value("OK"));

		this.mockMvc.perform(get("/api/alerts/" + alertId)).andExpect(status().isOk());

		this.mockMvc
			.perform(post("/api/admin/sync/sources/DISASTER_SMS/verify")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertId\":" + alertId + ",\"result\":\"CORRECT\"}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("SOURCE_ALREADY_VERIFIED"));
	}

	@Test
	@DisplayName("관리자 API는 잘못된 결과 값·출처에 400 INVALID_INPUT")
	void verifyEndpointRejectsBadInput() throws Exception {
		long alertId = collectOnePending();
		String token = login("ADMIN");

		this.mockMvc
			.perform(post("/api/admin/sync/sources/DISASTER_SMS/verify")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertId\":" + alertId + ",\"result\":\"MAYBE\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		this.mockMvc
			.perform(post("/api/admin/sync/sources/TEST/verify")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertId\":" + alertId + ",\"result\":\"CORRECT\"}"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("INVALID_INPUT"));
		assertThat(visibility(alertId)).isEqualTo("PENDING_REVIEW");
	}

	@Test
	@DisplayName("30일 지난 호출 기록만 지운다")
	void cleanupRemovesOnlyOldRows() {
		long old = insertCall(OffsetDateTime.now(KST).minusDays(31));
		long recent = insertCall(OffsetDateTime.now(KST).minusDays(29));

		int removed = this.cleanupJob.purge();

		assertThat(removed).isGreaterThanOrEqualTo(1);
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM sync_calls WHERE call_id = ?", Integer.class, old))
			.isZero();
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM sync_calls WHERE call_id = ?", Integer.class,
				recent))
			.isEqualTo(1);
	}

	@Test
	@DisplayName("요청 로그 주소는 키뿐 아니라 주소 검색어·좌표 값도 가리고 쪽 번호·날짜만 남긴다")
	void maskedUriHidesSearchTermsAndCoordinates() {
		String masked = SyncHttpClients.masked(java.net.URI.create(
				"https://kakao-local.test/v2/local/search/address.json?query=%EA%B0%80%EC%83%81%EA%B5%AC&x=126.97&y=37.56&page=1"));
		assertThat(masked).isEqualTo("https://kakao-local.test/v2/local/search/address.json?query=***&x=***&y=***&page=1");

		String sms = SyncHttpClients.masked(java.net.URI
			.create("https://disaster-sms.test/V2/api/DSSP-IF-00247?serviceKey=abc&pageNo=1&numOfRows=1000&returnType=json&crtDt=20261222"));
		assertThat(sms).isEqualTo(
				"https://disaster-sms.test/V2/api/DSSP-IF-00247?serviceKey=***&pageNo=1&numOfRows=1000&returnType=json&crtDt=20261222");
	}

	// --- 도우미 ---

	/** 미검증 출처로 실종 문자 한 건을 수집해 PENDING_REVIEW 경보 번호를 돌려준다. */
	@Test
	@DisplayName("착의 추출이 끝나지 않은 경보로는 \"변환 맞음\"을 받지 않고(EXTRACTION_PENDING), 추출 실패(착의 미상)는 받는다")
	void verifyCorrectRejectsPendingExtraction() {
		long alertId = collectOnePending();
		setExtractStatus(alertId, "PENDING");

		assertThatThrownBy(() -> this.sourceStateService.verify(AlertSource.DISASTER_SMS, alertId,
				VerificationResult.CORRECT, ADMIN_ID))
			.isInstanceOfSatisfying(BusinessException.class,
					(ex) -> assertThat(ex.errorCode()).isEqualTo(ErrorCode.EXTRACTION_PENDING));
		assertThat(this.sourceStateService.get(AlertSource.DISASTER_SMS).isVerified()).isFalse();
		assertThat(visibility(alertId)).isEqualTo("PENDING_REVIEW");

		setExtractStatus(alertId, "FAILED");
		assertThat(this.sourceStateService
			.verify(AlertSource.DISASTER_SMS, alertId, VerificationResult.CORRECT, ADMIN_ID)
			.isVerified()).isTrue();
	}

	@Test
	@DisplayName("관리자 API는 추출 중 경보의 \"변환 맞음\"에 409 EXTRACTION_PENDING")
	void verifyEndpointRejectsPendingExtraction() throws Exception {
		long alertId = collectOnePending();
		setExtractStatus(alertId, "PENDING");

		this.mockMvc
			.perform(post("/api/admin/sync/sources/DISASTER_SMS/verify")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + login("ADMIN"))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"alertId\":" + alertId + ",\"result\":\"CORRECT\"}"))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.code").value("EXTRACTION_PENDING"));
	}

	/** 수집한 대기 경보 하나. 비동기 착의 추출이 끝날 때까지 기다린다. */
	private long collectOnePending() {
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());
		collector(sources, true).collect();
		Map<String, Object> row = this.jdbc.queryForMap(
				"SELECT alert_id, visibility FROM alerts WHERE source = 'DISASTER_SMS' AND msg_sn = '900001'");
		assertThat(row.get("visibility")).isEqualTo("PENDING_REVIEW");
		long alertId = ((Number) row.get("alert_id")).longValue();
		await().atMost(Duration.ofSeconds(5)).until(() -> !"PENDING".equals(extractStatus(alertId)));
		return alertId;
	}

	private String extractStatus(long alertId) {
		return this.jdbc.queryForObject("SELECT ap.extract_status FROM appearances ap "
				+ "JOIN missing_persons p USING (person_id) WHERE p.alert_id = ?", String.class, alertId);
	}

	private void setExtractStatus(long alertId, String status) {
		this.jdbc.update("UPDATE appearances SET extract_status = ? "
				+ "WHERE person_id = (SELECT person_id FROM missing_persons WHERE alert_id = ?)", status, alertId);
	}

	private long insertPendingAlert(AlertSource source, String key, OffsetDateTime expiresAt) {
		Timestamp now = Timestamp.from(OffsetDateTime.now(KST).toInstant());
		String keyColumn = (source == AlertSource.DISASTER_SMS) ? "msg_sn" : "safe182_id";
		return this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, region_name, raw_message, issued_at, status, visibility,
				                    coord_precision, %s, expires_at, miss_count)
				VALUES (?, FALSE, '서울특별시 가상구', '가상 원문', ?, 'ACTIVE', 'PENDING_REVIEW', 'NONE', ?, ?, 0)
				RETURNING alert_id
				""".formatted(keyColumn), Long.class, source.name(), now, key,
				Timestamp.from(expiresAt.toInstant()));
	}

	private long insertCall(OffsetDateTime startedAt) {
		Timestamp at = Timestamp.from(startedAt.toInstant());
		return this.jdbc.queryForObject("""
				INSERT INTO sync_calls (source, started_at, finished_at, result)
				VALUES ('SAFE182', ?, ?, 'OK_EMPTY') RETURNING call_id
				""", Long.class, at, at);
	}

	private String visibility(long alertId) {
		return this.jdbc.queryForObject("SELECT visibility FROM alerts WHERE alert_id = ?", String.class, alertId);
	}

	private List<Map<String, Object>> newCalls() {
		return this.jdbc.queryForList("SELECT * FROM sync_calls WHERE call_id > ? ORDER BY call_id",
				this.lastCallId);
	}

	private DisasterSmsCollector collector(MockSources sources, boolean withKey) {
		SyncProperties properties = new SyncProperties();
		if (withKey) {
			properties.getDisasterSms().setServiceKey("test-key");
		}
		return new DisasterSmsCollector(
				new DisasterSmsClient(sources.clients(), properties, this.jsonMapper, this.clock), this.filter,
				this.upserter, this.recorder, this.sourceStateService, properties, this.clock);
	}


	/** 고정 문자 응답의 발송 날짜를 오늘로 바꾼다. */
	private String todaySms() {
		return smsSentAt(LocalDate.now(this.clock).format(DateTimeFormatter.ofPattern("yyyy/MM/dd")) + " 09:10:00");
	}

	/** 실종 문자의 발송 시각({@code CRT_DT})을 주어진 값으로, 나머지 날짜를 오늘로 바꾼다. */
	private String smsSentAt(String crtDt) {
		String today = LocalDate.now(this.clock).format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
		return fixture("disaster-sms-missing.json").replace("\"CRT_DT\": \"2026/12/22 09:10:00\"",
				"\"CRT_DT\": \"" + crtDt + "\"")
			.replace("2026/12/22", today);
	}

	private String login(String role) throws Exception {
		String response = this.mockMvc
			.perform(post("/api/auth/demo").contentType(MediaType.APPLICATION_JSON)
				.content("{\"role\":\"" + role + "\"}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		return this.jsonMapper.readTree(response).get("accessToken").asText();
	}

}
