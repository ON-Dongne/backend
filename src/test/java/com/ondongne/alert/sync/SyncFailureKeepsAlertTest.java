package com.ondongne.alert.sync;

import java.net.SocketTimeoutException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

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
import org.springframework.http.MediaType;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.anything;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/**
 * T-4 (US3): 조회 실패(HTTP 오류, 시간 초과, 해석 실패)만으로는 진행 중 수집 경보의 {@code status}·{@code visibility}·
 * {@code miss_count}가 바뀌지 않고 그 경보의 수색 기록도 남는다(FR-016·017). 공공 API는 부르지 않고 가짜 서버가 답한다. 값은
 * 모두 가상이다.
 */
@DisplayName("T-4 조회 실패는 경보를 지우지 않는다")
class SyncFailureKeepsAlertTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private static final long USER_ID = 9_990_101L;

	@Autowired
	JsonMapper jsonMapper;

	@Autowired
	CollectedAlertUpserter upserter;

	@Autowired
	MissTracker missTracker;

	@Autowired
	SyncCallRecorder recorder;

	@Autowired
	SourceStateService sourceStateService;

	@Autowired
	FakeAppearanceExtractor extractor;

	private AlertCleanup cleanup;

	private long lastCallId;

	private Long sessionId;

	private Clock clock;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
		this.jdbc.update("UPDATE source_states SET verified = TRUE, verified_at = now(), unverified_reason = NULL "
				+ "WHERE source = 'SAFE182'");
	}

	@AfterEach
	void restore() {
		if (this.sessionId != null) {
			deleteSearch(this.sessionId);
		}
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
	@DisplayName("HTTP 오류·시간 초과·해석 실패 뒤에도 경보 상태·공개 여부·누락 횟수와 수색 기록이 그대로다")
	void failuresKeepAlertAndSearch() {
		LocalDate today = LocalDate.now(this.clock);
		MockSources sources = mockSources();
		// 1회: 등록, 2회: 정상 조회에서 한 번 빠짐(miss_count 1), 3~5회: 실패 세 종류
		respondJson(sources.safe182(), safe182Json(List.of(Safe182Row.of("9200001", today))));
		respondJson(sources.safe182(), safe182Json(List.of()));
		respondStatus(sources.safe182(), HttpStatus.SERVICE_UNAVAILABLE);
		sources.safe182().expect(anything()).andRespond((request) -> {
			throw new SocketTimeoutException("read timed out");
		});
		sources.safe182().expect(anything()).andRespond(withSuccess("{not json", MediaType.APPLICATION_JSON));
		Safe182Collector collector = collector(sources);

		collector.collect();
		long alertId = alertId("9200001");
		this.sessionId = insertActiveSearch(alertId, USER_ID);
		collector.collect();
		Map<String, Object> before = alert(alertId);
		assertThat(before.get("visibility")).isEqualTo("PUBLIC");
		assertThat(((Number) before.get("miss_count")).intValue()).isEqualTo(1);

		collector.collect();
		collector.collect();
		collector.collect();

		Map<String, Object> after = alert(alertId);
		assertThat(after.get("status")).isEqualTo("ACTIVE");
		assertThat(after.get("visibility")).isEqualTo("PUBLIC");
		assertThat(((Number) after.get("miss_count")).intValue()).isEqualTo(1);
		assertThat(after.get("released_at")).isNull();
		assertThat(searchStatus(this.sessionId)).isEqualTo("ACTIVE");
		assertThat(countTrackPoints(this.sessionId)).isEqualTo(1);
		assertThat(this.jdbc.queryForList("SELECT result FROM sync_calls WHERE call_id > ? ORDER BY call_id",
				String.class, this.lastCallId))
			.containsExactly("OK", "OK_EMPTY", "HTTP_ERROR", "TIMEOUT", "PARSE_ERROR");
		assertThat(this.jdbc.queryForList(
				"SELECT missed_count FROM sync_calls WHERE call_id > ? ORDER BY call_id", Integer.class,
				this.lastCallId))
			.containsExactly(0, 1, 0, 0, 0);
		sources.verify();
	}

	private Safe182Collector collector(MockSources sources) {
		SyncProperties properties = keyedProperties();
		return new Safe182Collector(new Safe182Client(sources.clients(), properties, this.jsonMapper, this.clock),
				this.upserter, this.missTracker, this.recorder, this.sourceStateService, properties, this.clock);
	}

	private long alertId(String safe182Id) {
		return this.jdbc.queryForObject("SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = ?",
				Long.class, safe182Id);
	}

	private Map<String, Object> alert(long alertId) {
		return this.jdbc.queryForMap(
				"SELECT status, visibility, miss_count, released_at FROM alerts WHERE alert_id = ?", alertId);
	}

}
