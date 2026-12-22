package com.ondongne.alert.sync;

import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.domain.AlertSource;
import com.ondongne.alert.domain.VerificationResult;
import com.ondongne.alert.sync.infra.DisasterSmsClient;
import com.ondongne.alert.sync.infra.Safe182Client;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * T-7 (US3): 안전Dream 누락 2회 숨김, 다시 나오면 되돌림, 실패·일부 페이지·결과 코드 {@code 80} 회차는 세지 않음, 표시 기한 만료,
 * 해제된 경보는 되살리지 않음, 같은 키 중복 없음, 긴급재난문자는 누락을 세지 않음(FR-016~018·020, research 3-3·3-4). 공공 API는
 * 부르지 않고 가짜 서버가 답한다. 값은 모두 가상이다.
 */
@DisplayName("T-7 누락·만료·해제 규칙")
class MissAndReleaseRuleTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private static final long ADMIN_ID = 9_990_201L;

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
	AlertQueryService alertQueryService;

	@Autowired
	FakeAppearanceExtractor extractor;

	private AlertCleanup cleanup;

	private long lastCallId;

	private Clock clock;

	private LocalDate today;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
		this.today = LocalDate.now(this.clock);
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
	@DisplayName("안전Dream 정상 누락 1회는 그대로, 2회는 HIDDEN_MISSING(참여만 막힘), 다시 나오면 PUBLIC이고 중복 행이 없다")
	void missTwiceHidesAndReappearRestores() {
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300001", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300001", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300001", this.today))));
		Safe182Collector collector = safe182Collector(sources);

		collector.collect();
		long alertId = alertId("9300001");
		assertVisibility(alertId, "PUBLIC", 0);

		collector.collect();
		assertVisibility(alertId, "PUBLIC", 1);
		assertThat(this.alertQueryService.isJoinable(alertId)).isTrue();

		collector.collect();
		assertVisibility(alertId, "HIDDEN_MISSING", 2);
		assertThat(this.alertQueryService.isJoinable(alertId)).isFalse();
		assertThat(this.alertQueryService.isActive(alertId)).isTrue();
		assertThat(this.alertQueryService.isCitizenVisible(alertId)).isTrue();

		collector.collect();
		assertVisibility(alertId, "PUBLIC", 0);
		assertThat(this.alertQueryService.isJoinable(alertId)).isTrue();

		collector.collect();
		assertThat(countBySafe182Id("9300001")).isEqualTo(1);
		assertThat(missedCounts()).containsExactly(0, 1, 1, 0, 0);
		sources.verify();
	}

	@Test
	@DisplayName("실패 회차와 결과 코드 80 회차는 누락을 세지 않는다")
	void failedAndQuotaRoundsAreNotCounted() {
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300011", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(0, "80", List.of()));
		respondStatus(sources.safe182(), HttpStatus.INTERNAL_SERVER_ERROR);
		respondJson(sources.safe182(), safe182Json(List.of()));
		Safe182Collector collector = safe182Collector(sources);

		collector.collect();
		long alertId = alertId("9300011");
		collector.collect();
		collector.collect();
		collector.collect();
		assertVisibility(alertId, "PUBLIC", 1);

		collector.collect();
		assertVisibility(alertId, "HIDDEN_MISSING", 2);
		assertThat(results()).containsExactly("OK", "OK_EMPTY", "RATE_LIMITED", "HTTP_ERROR", "OK_EMPTY");
		assertThat(sourceCodes().get(2)).isEqualTo("80");
		sources.verify();
	}

	@Test
	@DisplayName("페이지 중간 실패와 전체 건수보다 덜 받은 회차는 누락을 세지 않는다")
	void partialPagesAreNotCounted() {
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300021", this.today))));
		// 1쪽 100건(모두 등록 범위 밖) 뒤 2쪽 실패
		List<Safe182Row> oldPage = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			oldPage.add(Safe182Row.of(String.valueOf(9_400_000 + i), this.today.minusDays(8)));
		}
		respondJson(sources.safe182(), safe182Json(150, "00", oldPage));
		respondStatus(sources.safe182(), HttpStatus.BAD_GATEWAY);
		// 전체 2건이라면서 0건만 준 회차
		respondJson(sources.safe182(), safe182Json(2, "00", List.of()));
		Safe182Collector collector = safe182Collector(sources);

		collector.collect();
		long alertId = alertId("9300021");
		collector.collect();
		collector.collect();

		assertVisibility(alertId, "PUBLIC", 0);
		assertThat(results()).containsExactly("OK", "HTTP_ERROR", "OK_EMPTY");
		assertThat(missedCounts()).containsExactly(0, 0, 0);
		assertThat(this.jdbc.queryForObject(
				"SELECT count(*) FROM alerts WHERE source = 'SAFE182' AND safe182_id LIKE '94%'", Integer.class))
			.isZero();
		sources.verify();
	}

	@Test
	@DisplayName("긴급재난문자 경보는 다음 조회에 없어도 miss_count 0·PUBLIC이다")
	void disasterSmsIsNotCounted() {
		markVerified("DISASTER_SMS");
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.disasterSms(), todaySms());
		respondJson(sources.disasterSms(), fixture("disaster-sms-empty.json"));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(List.of()));
		DisasterSmsCollector sms = disasterSmsCollector(sources);
		Safe182Collector safe182 = safe182Collector(sources);

		sms.collect();
		long alertId = this.jdbc.queryForObject(
				"SELECT alert_id FROM alerts WHERE source = 'DISASTER_SMS' AND msg_sn = '900001'", Long.class);
		sms.collect();
		safe182.collect();
		safe182.collect();

		assertVisibility(alertId, "PUBLIC", 0);
		sources.verify();
	}

	@Test
	@DisplayName("표시 기한이 지나면 HIDDEN_EXPIRED이고, 누락을 세지 않으며, 목록에 다시 나와도 그대로다")
	void expiredStaysHidden() {
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.safe182(),
				safe182Json(List.of(Safe182Row.of("9300031", this.today), Safe182Row.of("9300032", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300031", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300031", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(),
				safe182Json(List.of(Safe182Row.of("9300031", this.today), Safe182Row.of("9300032", this.today))));
		Safe182Collector collector = safe182Collector(sources);

		collector.collect();
		long publicId = alertId("9300031");
		long missingId = alertId("9300032");
		collector.collect();
		collector.collect();
		assertVisibility(missingId, "HIDDEN_MISSING", 2);

		OffsetDateTime now = OffsetDateTime.now(this.clock);
		this.jdbc.update("UPDATE alerts SET expires_at = ? WHERE alert_id IN (?, ?)", now.minusHours(1), publicId,
				missingId);
		assertThat(this.expiryChecker.hideExpired(now)).isEqualTo(2);
		assertVisibility(publicId, "HIDDEN_EXPIRED", 0);
		assertVisibility(missingId, "HIDDEN_EXPIRED", 2);
		assertThat(this.alertQueryService.isJoinable(publicId)).isFalse();
		assertThat(this.alertQueryService.isActive(publicId)).isTrue();

		collector.collect();
		assertVisibility(publicId, "HIDDEN_EXPIRED", 0);

		collector.collect();
		assertVisibility(publicId, "HIDDEN_EXPIRED", 0);
		assertVisibility(missingId, "HIDDEN_EXPIRED", 2);
		assertThat(missedCounts()).containsExactly(0, 1, 1, 0, 0);
		sources.verify();
	}

	@Test
	@DisplayName("기한 지난 HIDDEN_MISSING 경보가 목록에 다시 나오면 만료 검사 전이라도 HIDDEN_EXPIRED다")
	void reappearAfterExpiryIsExpired() {
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300041", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300041", this.today))));
		Safe182Collector collector = safe182Collector(sources);

		collector.collect();
		long alertId = alertId("9300041");
		collector.collect();
		collector.collect();
		this.jdbc.update("UPDATE alerts SET expires_at = ? WHERE alert_id = ?",
				OffsetDateTime.now(this.clock).minusHours(1), alertId);

		collector.collect();

		assertVisibility(alertId, "HIDDEN_EXPIRED", 2);
		sources.verify();
	}

	@Test
	@DisplayName("만료 검사는 PENDING_REVIEW·TEST·해제 경보를 건드리지 않고, 기한 지난 대기 경보는 검증 뒤에도 HIDDEN_EXPIRED다")
	void expiryLeavesPendingAndVerifyHidesExpiredPending() {
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300051", this.today))));
		safe182Collector(sources).collect();
		long alertId = alertId("9300051");
		assertVisibility(alertId, "PENDING_REVIEW", 0);
		OffsetDateTime past = OffsetDateTime.now().minusDays(1);
		this.jdbc.update("UPDATE alerts SET expires_at = ? WHERE alert_id = ?", past, alertId);
		List<Map<String, Object>> testBefore = testAlerts();

		this.expiryChecker.hideExpired(OffsetDateTime.now());
		assertVisibility(alertId, "PENDING_REVIEW", 0);
		assertThat(testAlerts()).isEqualTo(testBefore);

		this.sourceStateService.verify(AlertSource.SAFE182, alertId, VerificationResult.CORRECT, ADMIN_ID);
		assertVisibility(alertId, "HIDDEN_EXPIRED", 0);
		sources.verify();
	}

	@Test
	@DisplayName("해제된 경보는 다시 와도 그대로이고 누락도 세지 않는다")
	void releasedIsNeverRevived() {
		markVerified("SAFE182");
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300061", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9300061", this.today))));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondJson(sources.safe182(), safe182Json(List.of()));
		Safe182Collector collector = safe182Collector(sources);

		collector.collect();
		long alertId = alertId("9300061");
		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = now() WHERE alert_id = ?", alertId);
		OffsetDateTime seenBefore = this.jdbc.queryForObject(
				"SELECT last_seen_in_source_at FROM alerts WHERE alert_id = ?", OffsetDateTime.class, alertId);

		collector.collect();
		collector.collect();
		collector.collect();

		Map<String, Object> row = this.jdbc.queryForMap(
				"SELECT status, visibility, miss_count, last_seen_in_source_at FROM alerts WHERE alert_id = ?",
				alertId);
		assertThat(row.get("status")).isEqualTo("RELEASED");
		assertThat(row.get("visibility")).isEqualTo("PUBLIC");
		assertThat(((Number) row.get("miss_count")).intValue()).isZero();
		assertThat(this.jdbc.queryForObject("SELECT last_seen_in_source_at FROM alerts WHERE alert_id = ?",
				OffsetDateTime.class, alertId))
			.isEqualTo(seenBefore);
		assertThat(countBySafe182Id("9300061")).isEqualTo(1);
		assertThat(this.jdbc.queryForObject(
				"SELECT skipped_released_count FROM sync_calls WHERE call_id > ? ORDER BY call_id OFFSET 1 LIMIT 1",
				Integer.class, this.lastCallId))
			.isEqualTo(1);
		assertThat(missedCounts()).containsExactly(0, 0, 0, 0);
		sources.verify();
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

	/** 고정 문자 응답의 발송 날짜를 오늘로 바꾼다. */
	private String todaySms() {
		String day = this.today.format(DateTimeFormatter.ofPattern("yyyy/MM/dd"));
		return fixture("disaster-sms-missing.json").replace("2026/12/22", day);
	}

	private void markVerified(String source) {
		this.jdbc.update("UPDATE source_states SET verified = TRUE, verified_at = now(), unverified_reason = NULL "
				+ "WHERE source = ?", source);
	}

	private long alertId(String safe182Id) {
		return this.jdbc.queryForObject("SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = ?",
				Long.class, safe182Id);
	}

	private int countBySafe182Id(String safe182Id) {
		return this.jdbc.queryForObject("SELECT count(*) FROM alerts WHERE source = 'SAFE182' AND safe182_id = ?",
				Integer.class, safe182Id);
	}

	private void assertVisibility(long alertId, String visibility, int missCount) {
		Map<String, Object> row = this.jdbc.queryForMap(
				"SELECT status, visibility, miss_count FROM alerts WHERE alert_id = ?", alertId);
		assertThat(row.get("status")).isEqualTo("ACTIVE");
		assertThat(row.get("visibility")).as("visibility").isEqualTo(visibility);
		assertThat(((Number) row.get("miss_count")).intValue()).as("miss_count").isEqualTo(missCount);
	}

	private List<String> results() {
		return this.jdbc.queryForList("SELECT result FROM sync_calls WHERE call_id > ? ORDER BY call_id",
				String.class, this.lastCallId);
	}

	private List<String> sourceCodes() {
		return this.jdbc.queryForList("SELECT source_code FROM sync_calls WHERE call_id > ? ORDER BY call_id",
				String.class, this.lastCallId);
	}

	private List<Integer> missedCounts() {
		return this.jdbc.queryForList("SELECT missed_count FROM sync_calls WHERE call_id > ? ORDER BY call_id",
				Integer.class, this.lastCallId);
	}

	private List<Map<String, Object>> testAlerts() {
		return this.jdbc.queryForList(
				"SELECT alert_id, status, visibility, miss_count FROM alerts WHERE source = 'TEST' ORDER BY alert_id");
	}

}
