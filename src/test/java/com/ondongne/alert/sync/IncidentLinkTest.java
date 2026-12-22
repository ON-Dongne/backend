package com.ondongne.alert.sync;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import com.ondongne.alert.application.AlertQueryService;
import com.ondongne.alert.sync.infra.Safe182Client;
import com.ondongne.alert.support.AlertCleanup;
import com.ondongne.alert.support.FakeAppearanceExtractor;
import com.ondongne.common.error.BusinessException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * US3 사건 연결(T037)과 시민 목록 묶기(T038): 다섯 가지가 모두 같을 때만 자동으로 묶고, 묶인 경보는 목록에 안전Dream 한 장으로
 * 나오며, 대표가 숨김이면 카드도 숨는다. 관리자 연결·풀기는 수색 기록을 건드리지 않는다(FR-018·019·019a). 값은 모두 가상이다.
 */
@AutoConfigureMockMvc
@DisplayName("US3 사건 연결과 목록 묶기")
class IncidentLinkTest extends SyncTestSupport {

	private static final ZoneId KST = ZoneId.of("Asia/Seoul");

	private static final long ADMIN_ID = 9_990_301L;

	private static final long USER_ID = 9_990_302L;

	@Autowired
	MockMvc mockMvc;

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
	IncidentLinker incidentLinker;

	@Autowired
	FakeAppearanceExtractor extractor;

	@Autowired
	AlertQueryService alertQueryService;

	private AlertCleanup cleanup;

	private long lastCallId;

	private long lastIncidentId;

	private Long sessionId;

	private Clock clock;

	private LocalDate today;

	@BeforeEach
	void remember() {
		this.cleanup = AlertCleanup.remember(this.jdbc);
		this.lastCallId = this.jdbc.queryForObject("SELECT coalesce(max(call_id), 0) FROM sync_calls", Long.class);
		this.lastIncidentId = this.jdbc.queryForObject("SELECT coalesce(max(incident_id), 0) FROM incidents",
				Long.class);
		this.clock = Clock.fixed(LocalDate.now(KST).atTime(12, 0).atZone(KST).toInstant(), KST);
		this.today = LocalDate.now(this.clock);
		this.jdbc.update("UPDATE source_states SET verified = TRUE, verified_at = now(), unverified_reason = NULL");
	}

	@AfterEach
	void restore() {
		if (this.sessionId != null) {
			deleteSearch(this.sessionId);
		}
		this.extractor.reset();
		this.jdbc.update("UPDATE alerts SET incident_id = NULL WHERE incident_id > ?", this.lastIncidentId);
		this.jdbc.update("DELETE FROM incidents WHERE incident_id > ?", this.lastIncidentId);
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
	@DisplayName("다섯 가지가 모두 같으면 AUTO로 묶이고 목록에 안전Dream 한 장, sources는 두 출처다")
	void autoLinksWhenAllKeysMatch() throws Exception {
		long smsId = insertSmsAlert("910001", "서울특별시 가상구", "가○○", "M", 79, this.today);
		collectSafe182(Safe182Row.of("9500001", this.today));
		long safeId = safe182AlertId("9500001");

		Long incidentId = incidentOf(safeId);
		assertThat(incidentId).isNotNull();
		assertThat(incidentOf(smsId)).isEqualTo(incidentId);
		assertThat(this.jdbc.queryForObject("SELECT linked_by FROM incidents WHERE incident_id = ?", String.class,
				incidentId))
			.isEqualTo("AUTO");

		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", hasItem((int) safeId)))
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) smsId))))
			.andExpect(jsonPath("$[?(@.alertId == " + safeId + ")].sources[0]").value("SAFE182"))
			.andExpect(jsonPath("$[?(@.alertId == " + safeId + ")].sources[1]").value("DISASTER_SMS"));
	}

	@Test
	@DisplayName("하나라도 다르거나 비었으면 묶지 않는다")
	void doesNotLinkWhenAnyKeyDiffers() {
		long otherAge = insertSmsAlert("910011", "서울특별시 가상구", "가○○", "M", 80, this.today);
		long otherRegion = insertSmsAlert("910012", "서울특별시 다른구", "가○○", "M", 79, this.today);
		long noDate = insertSmsAlert("910013", "서울특별시 가상구", "가○○", "M", 79, null);
		collectSafe182(Safe182Row.of("9500011", this.today));

		assertThat(incidentOf(safe182AlertId("9500011"))).isNull();
		assertThat(incidentOf(otherAge)).isNull();
		assertThat(incidentOf(otherRegion)).isNull();
		assertThat(incidentOf(noDate)).isNull();
	}

	@Test
	@DisplayName("같은 후보가 둘이면 근거가 부족하다고 보고 묶지 않는다")
	void doesNotLinkWhenAmbiguous() {
		insertSmsAlert("910021", "서울특별시 가상구", "가○○", "M", 79, this.today);
		insertSmsAlert("910022", "서울특별시 가상구", "가○○", "M", 79, this.today);
		collectSafe182(Safe182Row.of("9500021", this.today));

		assertThat(incidentOf(safe182AlertId("9500021"))).isNull();
	}

	@Test
	@DisplayName("묶인 사건의 대표가 숨김이면 목록 카드도 숨는다")
	void hiddenRepresentativeHidesCard() throws Exception {
		long smsId = insertSmsAlert("910031", "서울특별시 가상구", "가○○", "M", 79, this.today);
		collectSafe182(Safe182Row.of("9500031", this.today));
		long safeId = safe182AlertId("9500031");
		this.jdbc.update("UPDATE alerts SET visibility = 'HIDDEN_MISSING', miss_count = 2 WHERE alert_id = ?", safeId);

		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) safeId))))
			.andExpect(jsonPath("$[*].alertId", not(hasItem((int) smsId))));
	}

	@Test
	@DisplayName("관리자 연결·풀기는 수색 기록을 지우지 않고, 풀면 두 경보가 각자 카드로 나온다")
	void adminLinkAndUnlinkKeepSearch() throws Exception {
		long smsId = insertSmsAlert("910041", "부산광역시 가상구", "나○○", "F", 8, this.today);
		collectSafe182(Safe182Row.of("9500041", this.today));
		long safeId = safe182AlertId("9500041");
		assertThat(incidentOf(safeId)).isNull();
		this.sessionId = insertActiveSearch(smsId, USER_ID);

		this.incidentLinker.linkByAdmin(safeId, smsId, ADMIN_ID);
		Long incidentId = incidentOf(safeId);
		assertThat(incidentOf(smsId)).isEqualTo(incidentId);
		assertThat(this.jdbc.queryForMap("SELECT linked_by, linked_admin_id FROM incidents WHERE incident_id = ?",
				incidentId))
			.containsEntry("linked_by", "ADMIN")
			.containsEntry("linked_admin_id", ADMIN_ID);
		assertThatThrownBy(() -> this.incidentLinker.linkByAdmin(safeId, smsId, ADMIN_ID))
			.isInstanceOf(BusinessException.class);

		this.incidentLinker.unlinkIncident(incidentId);

		assertThat(incidentOf(safeId)).isNull();
		assertThat(incidentOf(smsId)).isNull();
		assertThat(this.jdbc.queryForObject("SELECT count(*) FROM incidents WHERE incident_id = ?", Integer.class,
				incidentId))
			.isZero();
		assertThat(searchStatus(this.sessionId)).isEqualTo("ACTIVE");
		assertThat(countTrackPoints(this.sessionId)).isEqualTo(1);
		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", hasItem((int) safeId)))
			.andExpect(jsonPath("$[*].alertId", hasItem((int) smsId)));
	}

	@Test
	@DisplayName("같은 출처끼리나 TEST 경보는 관리자도 묶을 수 없다")
	void adminCannotLinkSameSourceOrTest() {
		collectSafe182(Safe182Row.of("9500051", this.today), Safe182Row.of("9500052", this.today));
		long first = safe182AlertId("9500051");
		long second = safe182AlertId("9500052");
		Long testId = this.jdbc.queryForObject(
				"SELECT min(alert_id) FROM alerts WHERE source = 'TEST' AND status = 'ACTIVE'", Long.class);

		assertThatThrownBy(() -> this.incidentLinker.linkByAdmin(first, second, ADMIN_ID))
			.isInstanceOf(BusinessException.class);
		if (testId != null) {
			assertThatThrownBy(() -> this.incidentLinker.linkByAdmin(first, testId, ADMIN_ID))
				.isInstanceOf(BusinessException.class);
		}
		assertThat(incidentOf(first)).isNull();
	}

	@Test
	@DisplayName("T060 대표(안전Dream)가 숨김이면 묶인 문자 경보도 새 참여만 막히고 상세는 보인다")
	void linkedSmsFollowsHiddenRepresentative() throws Exception {
		long smsId = insertSmsAlert("910061", "서울특별시 가상구", "가○○", "M", 79, this.today);
		collectSafe182(Safe182Row.of("9500061", this.today));
		long safeId = safe182AlertId("9500061");
		assertThat(incidentOf(smsId)).isNotNull();
		this.sessionId = insertActiveSearch(smsId, USER_ID);
		assertThat(this.alertQueryService.isJoinable(smsId)).isTrue();

		this.jdbc.update("UPDATE alerts SET visibility = 'HIDDEN_MISSING', miss_count = 2 WHERE alert_id = ?", safeId);

		assertThat(this.alertQueryService.isJoinable(smsId)).isFalse();
		assertThat(this.alertQueryService.isActive(smsId)).isTrue();
		assertThat(this.alertQueryService.isCitizenVisible(smsId)).isTrue();
		this.mockMvc.perform(get("/api/alerts/" + smsId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.joinable").value(false));
		assertThat(searchStatus(this.sessionId)).isEqualTo("ACTIVE");
		assertThat(countTrackPoints(this.sessionId)).isEqualTo(1);
	}

	@Test
	@DisplayName("T060 대표가 해제되면 묶인 문자 경보는 자기 visibility로 돌아간다")
	void linkedSmsUsesOwnVisibilityAfterRepresentativeReleased() throws Exception {
		long smsId = insertSmsAlert("910071", "서울특별시 가상구", "가○○", "M", 79, this.today);
		collectSafe182(Safe182Row.of("9500071", this.today));
		long safeId = safe182AlertId("9500071");
		this.jdbc.update("UPDATE alerts SET visibility = 'HIDDEN_MISSING', miss_count = 2 WHERE alert_id = ?", safeId);
		assertThat(this.alertQueryService.isJoinable(smsId)).isFalse();

		this.jdbc.update("UPDATE alerts SET status = 'RELEASED', released_at = now() WHERE alert_id = ?", safeId);

		assertThat(this.alertQueryService.isJoinable(smsId)).isTrue();
		this.mockMvc.perform(get("/api/alerts/" + smsId))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.joinable").value(true));
		this.mockMvc.perform(get("/api/alerts"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[*].alertId", hasItem((int) smsId)));
	}

	@Test
	@DisplayName("T060 연결을 풀면 묶였던 문자 경보는 자기 visibility로 돌아가고, 검증 전 문자 경보는 대표가 공개여도 보이지 않는다")
	void unlinkRestoresOwnVisibilityAndPendingStaysHidden() throws Exception {
		long smsId = insertSmsAlert("910081", "서울특별시 가상구", "가○○", "M", 79, this.today);
		collectSafe182(Safe182Row.of("9500081", this.today));
		long safeId = safe182AlertId("9500081");
		Long incidentId = incidentOf(smsId);
		this.jdbc.update("UPDATE alerts SET visibility = 'HIDDEN_EXPIRED' WHERE alert_id = ?", safeId);
		assertThat(this.alertQueryService.isJoinable(smsId)).isFalse();

		this.incidentLinker.unlinkIncident(incidentId);
		assertThat(this.alertQueryService.isJoinable(smsId)).isTrue();

		this.jdbc.update("UPDATE alerts SET visibility = 'PUBLIC' WHERE alert_id = ?", safeId);
		this.jdbc.update("UPDATE alerts SET visibility = 'PENDING_REVIEW' WHERE alert_id = ?", smsId);
		this.incidentLinker.linkByAdmin(safeId, smsId, ADMIN_ID);
		assertThat(this.alertQueryService.isCitizenVisible(smsId)).isFalse();
		assertThat(this.alertQueryService.isJoinable(smsId)).isFalse();
		this.mockMvc.perform(get("/api/alerts/" + smsId)).andExpect(status().isNotFound());
	}

	private void collectSafe182(Safe182Row... rows) {
		MockSources sources = mockSources();
		respondJson(sources.safe182(), safe182Json(List.of(rows)));
		SyncProperties properties = keyedProperties();
		new Safe182Collector(new Safe182Client(sources.clients(), properties, this.jsonMapper, this.clock),
				this.upserter, this.missTracker, this.recorder, this.sourceStateService, properties, this.clock)
			.collect();
		sources.verify();
	}

	/**
	 * 착의 추출까지 끝난 것처럼 실종자 정보를 채운 공개 긴급재난문자 경보를 넣는다. 실제 문자에는 실종 날짜가 없어 {@code missingOn}을
	 * 비우는 경우도 시험한다.
	 */
	private long insertSmsAlert(String msgSn, String region, String nameMasked, String gender, int age,
			LocalDate missingOn) {
		Timestamp now = Timestamp.from(this.clock.instant());
		long alertId = this.jdbc.queryForObject("""
				INSERT INTO alerts (source, is_seed, status, region_name, raw_message, issued_at, msg_sn, visibility,
				                    coord_precision, miss_count, last_seen_in_source_at, expires_at)
				VALUES ('DISASTER_SMS', FALSE, 'ACTIVE', ?, '[가상경찰서] 가상 실종 문자', ?, ?, 'PUBLIC', 'NONE', 0, ?, ?)
				RETURNING alert_id
				""", Long.class, region, now, msgSn, now,
				Timestamp.from(this.clock.instant().plus(Duration.ofDays(7))));
		Timestamp missingAt = (missingOn != null) ? Timestamp.from(missingOn.atStartOfDay(KST).toInstant()) : null;
		this.jdbc.update("""
				INSERT INTO missing_persons (alert_id, missing_at, name_masked, gender, age)
				VALUES (?, ?, ?, ?, ?)
				""", alertId, missingAt, nameMasked, gender, age);
		return alertId;
	}

	private long safe182AlertId(String safe182Id) {
		return this.jdbc.queryForObject("SELECT alert_id FROM alerts WHERE source = 'SAFE182' AND safe182_id = ?",
				Long.class, safe182Id);
	}

	private Long incidentOf(long alertId) {
		return this.jdbc.queryForObject("SELECT incident_id FROM alerts WHERE alert_id = ?", Long.class, alertId);
	}

}
